//! K-Log: Camera2 RAW_SENSOR (LE), RAW10 or RAW12 to RGBA8. Four CFA planes are reconstructed
//! at the same sensor coordinate. No 8-bit RGB intermediate before the log LUT.
use jni::{
    objects::{JByteBuffer, JClass, JFloatArray, JIntArray},
    sys::{jboolean, JNI_FALSE, JNI_TRUE},
    JNIEnv,
};
use std::panic::{catch_unwind, AssertUnwindSafe};
const N: usize = 16384;
const SIZE: usize = N * 2 + 64 * 64;

// Stochastic rounding with a fixed, spatially distributed threshold. Common to RGB.
#[inline(always)]
fn quantize(code: u16, rank: u8) -> u8 {
    ((code as u32 * 255 + rank as u32 * 256 + 128) / 65535) as u8
}

#[derive(Clone, Copy)]
struct Span {
    a: usize,
    b: usize,
    t: f32,
}

fn axis(origin: usize, extent: usize, output: usize, index: usize, step: usize) -> [Span; 2] {
    let pos = (index as f32 + 0.5) * extent as f32 / output as f32 - 0.5;
    [0, 1].map(|phase| {
        let q = ((pos - phase as f32) * 0.5).clamp(0., (extent / 2 - 1) as f32);
        let i = q as usize;
        let j = (i + 1).min(extent / 2 - 1);
        Span {
            a: (origin + 2 * i + phase) * step,
            b: (origin + 2 * j + phase) * step,
            t: q - i as f32,
        }
    })
}

#[inline(always)]
fn sample<const BITS: usize>(data: &[u8], base: usize, x: usize) -> f32 {
    // Camera2 groups MSBs first, then the low bits in increasing pixel order.
    // x is a pixel coordinate. base already includes the driver's row padding.
    let v = match BITS {
        10 => {
            let i = base + (x >> 2) * 5;
            ((data[i + (x & 3)] as u16) << 2) | (((data[i + 4] >> ((x & 3) * 2)) & 3) as u16)
        }
        12 => {
            let i = base + (x >> 1) * 3;
            ((data[i + (x & 1)] as u16) << 4) | (((data[i + 2] >> ((x & 1) * 4)) & 15) as u16)
        }
        _ => {
            let i = base + x * 2;
            u16::from_le_bytes([data[i], data[i + 1]])
        }
    };
    v as f32
}

#[inline(always)]
fn read<const BITS: usize>(data: &[u8], x: Span, y: Span) -> f32 {
    let h = |base| {
        let l = sample::<BITS>(data, base, x.a);
        l + x.t * (sample::<BITS>(data, base, x.b) - l)
    };
    let v = h(y.a);
    v + y.t * (h(y.b) - v)
}

// Lens shading grid spans all active pixels, even when the video is cropped.
// Sample at the same sensor coordinate as the demosaiced RGB pixel.
fn grid_axis(
    crop: usize,
    span: usize,
    count: usize,
    index: usize,
    active: usize,
    extent: usize,
    nodes: usize,
) -> Span {
    let x = (crop - active) as f32 + (index as f32 + 0.5) * span as f32 / count as f32 - 0.5;
    let f = (x * (nodes - 1) as f32 / (extent - 1) as f32).clamp(0., (nodes - 1) as f32);
    let a = f as usize;
    Span {
        a,
        b: (a + 1).min(nodes - 1),
        t: f - a as f32,
    }
}

const HEADER: usize = 19;
const MAX_SIDE: usize = 128;

// Geometry = buffer, crop, output, CFA, workers, active rect, grid size.
// Color = four black levels, white, four WB gains, 3x3 CCM, boost, then RGGB grid.
#[cfg(test)]
fn develop(src: &[u8], dst: &mut [u8], lut: &[u8], geo: [i32; 17], c: &[f32]) -> Option<()> {
    render::<16>(src, dst, lut, geo, c)
}

fn render<const BITS: usize>(
    src: &[u8],
    dst: &mut [u8],
    lut: &[u8],
    geo: [i32; 17],
    c: &[f32],
) -> Option<()> {
    if geo.iter().any(|v| !(0..=131072).contains(v))
        || c.len() < HEADER
        || !c.iter().all(|x| x.is_finite())
    {
        return None;
    }
    let [sw, sh, stride, x0, y0, cw, ch, w, h, cfa, threads, ax, ay, aw, ah, cols, rows_count] =
        geo.map(|v| v as usize);
    if !(2..=16384).contains(&sw)
        || !(2..=16384).contains(&sh)
        || (BITS != 16 && (sw % 4 != 0 || sh % 2 != 0))
        || c[4] > ((1u32 << BITS) - 1) as f32
        || stride < BITS * sw / 8
        || cw < 2
        || ch < 2
        || x0 + cw > sw
        || y0 + ch > sh
        || (cw | ch | x0 | y0) & 1 != 0
        || w == 0
        || h == 0
        || w > 4096
        || h > 4096
        || cfa > 3
        || threads > 6
        || src.len() < (sh - 1) * stride + sw * BITS / 8
        || dst.len() < 4 * w * h
        || lut.len() != SIZE
        || ax + aw > sw
        || ay + ah > sh
        || x0 < ax
        || y0 < ay
        || x0 + cw > ax + aw
        || y0 + ch > ay + ah
        || (cols == 0) != (rows_count == 0)
        || cols > MAX_SIDE
        || rows_count > MAX_SIDE
        || c.len() != HEADER + 4 * cols * rows_count
        || c[18] <= 0.
        || c[HEADER..].iter().any(|&v| v <= 0.)
    {
        return None;
    }
    // Each tuple indexes the physical 2x2 tile as R, Geven, Godd, B.
    let order = [[0, 1, 2, 3], [1, 0, 3, 2], [2, 0, 3, 1], [3, 1, 2, 0]][cfa];
    let mut gain = [0.; 4];
    for k in 0..4 {
        let range = c[4] - c[order[k]];
        if range <= 0. || c[5 + k] <= 0. {
            return None;
        }
        gain[k] = c[5 + k] / range;
    }
    let xs: Vec<_> = (0..w).map(|x| axis(x0, cw, w, x, 1)).collect();
    let grid = &c[HEADER..];
    let grid_x: Vec<_> = if cols > 0 {
        (0..w)
            .map(|i| grid_axis(x0, cw, w, i, ax, aw, cols))
            .collect()
    } else {
        Vec::new()
    };
    // Fold post-sensor gain into the matrix once per frame, after channel clipping.
    let matrix: [f32; 9] = std::array::from_fn(|k| c[k + 9] * c[18]);
    crate::run_rows(
        &mut dst[..4 * w * h],
        w * 4,
        h,
        threads,
        |first, _, rows| {
            let mut gains = vec![[0.0f32; 4]; cols];
            for (row, out) in rows.chunks_exact_mut(w * 4).enumerate() {
                if cols > 0 {
                    let q = grid_axis(y0, ch, h, first + row, ay, ah, rows_count);
                    for (i, node) in gains.iter_mut().enumerate() {
                        for k in 0..4 {
                            let a = grid[(q.a * cols + i) * 4 + k];
                            let b = grid[(q.b * cols + i) * 4 + k];
                            node[k] = a + (b - a) * q.t;
                        }
                    }
                }
                let ys = axis(y0, ch, h, first + row, stride);
                for (col, px) in out.chunks_exact_mut(4).enumerate() {
                    let mut plane = [0.; 4];
                    for k in 0..4 {
                        let i = order[k];
                        let sample = read::<BITS>(src, xs[col][i & 1], ys[i >> 1]);
                        plane[k] = (sample - c[i]).max(0.) * gain[k];
                    }
                    if cols > 0 {
                        let q = grid_x[col];
                        let (a, b) = (gains[q.a], gains[q.b]);
                        for k in 0..4 {
                            plane[k] *= a[k] + (b[k] - a[k]) * q.t;
                        }
                    }
                    let [r, ga, gb, b] = plane;
                    // A channel above white must not subtract energy via a negative CCM coefficient.
                    let (r, g, b) = (r.min(1.), ((ga + gb) * 0.5).min(1.), b.min(1.));
                    let rank = lut[2 * N + ((first + row) & 63) * 64 + (col & 63)];
                    for k in 0..3 {
                        let j = 3 * k;
                        let v =
                            (matrix[j] * r + matrix[j + 1] * g + matrix[j + 2] * b).clamp(0., 1.);
                        let idx = 2 * ((v * ((N - 1) as f32) + 0.5) as usize);
                        px[k] = quantize(u16::from_le_bytes([lut[idx], lut[idx + 1]]), rank);
                    }
                    px[3] = 255;
                }
            }
        },
    );
    Some(())
}

#[no_mangle]
pub extern "system" fn Java_com_example_procam_NativeCore_klogRaw(
    env: JNIEnv,
    _class: JClass,
    src: JByteBuffer,
    dst: JByteBuffer,
    lut: JByteBuffer,
    geo: JIntArray,
    color: JFloatArray,
) -> jboolean {
    let run = || -> Option<()> {
        let mut dims = [0; 17];
        let count = env.get_array_length(&color).ok()? as usize;
        let n = env.get_array_length(&geo).ok()?;
        if !matches!(n, 17 | 18) || !(HEADER..=HEADER + MAX_SIDE * MAX_SIDE * 4).contains(&count) {
            return None;
        }
        env.get_int_array_region(&geo, 0, &mut dims).ok()?;
        let mut bits = [16];
        if n == 18 {
            env.get_int_array_region(&geo, 17, &mut bits).ok()?;
        }
        let develop = match bits[0] {
            16 => render::<16>,
            10 => render::<10>,
            12 => render::<12>,
            _ => return None,
        };
        let mut fixed = [0.0; HEADER];
        let mut dynamic;
        let params: &mut [f32] = if count == HEADER {
            &mut fixed
        } else {
            dynamic = vec![0.0; count];
            &mut dynamic
        };
        env.get_float_array_region(&color, 0, params).ok()?;
        let direct = |b: &JByteBuffer| -> Option<(*mut u8, usize)> {
            let p = env.get_direct_buffer_address(b).ok()?;
            let n = env.get_direct_buffer_capacity(b).ok()?;
            if p.is_null() || n == 0 || n > 256 * 1024 * 1024 {
                return None;
            }
            Some((p, n))
        };
        let (s, ns) = direct(&src)?;
        let (o, no) = direct(&dst)?;
        let (l, nl) = direct(&lut)?;
        let disjoint = |p: *mut u8, n: usize| {
            (o as usize).saturating_add(no) <= p as usize
                || (p as usize).saturating_add(n) <= o as usize
        };
        if !disjoint(s, ns) || !disjoint(l, nl) {
            return None;
        }
        // Direct buffers are kept alive by JNI. The caller owns the output and
        // leaves all three buffers untouched until the scoped workers finish.
        unsafe {
            develop(
                std::slice::from_raw_parts(s, ns),
                std::slice::from_raw_parts_mut(o, no),
                std::slice::from_raw_parts(l, nl),
                dims,
                params,
            )
        }
    };
    if matches!(catch_unwind(AssertUnwindSafe(run)), Ok(Some(()))) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    const UNIT: [f32; 19] = [
        0., 0., 0., 0., 1024., 1., 1., 1., 1., 1., 0., 0., 0., 1., 0., 0., 0., 1., 1.,
    ];
    const GEOM: [i32; 17] = [12, 12, 24, 4, 4, 4, 4, 4, 4, 0, 2, 2, 2, 8, 8, 0, 0];
    #[test]
    fn packed_formats_match_raw_sensor_with_padding_crop_and_partial_final_row() {
        let mut lut: Vec<_> = (0..N)
            .flat_map(|i| ((i * 65535 / (N - 1)) as u16).to_le_bytes())
            .collect();
        lut.resize(SIZE, 128);
        let mut params = UNIT;
        params[4] = 1023.;
        let mut raw = vec![];
        let mut ten = vec![];
        let mut twelve = vec![];
        for y in 0..12 {
            for col in (0..12).step_by(4) {
                let v: [u16; 4] =
                    std::array::from_fn(|k| ((13 * y + 59 * (col + k)) % 1024) as u16);
                for p in v {
                    raw.extend(p.to_le_bytes());
                    ten.push((p >> 2) as u8);
                }
                ten.push(
                    ((v[0] & 3) | ((v[1] & 3) << 2) | ((v[2] & 3) << 4) | ((v[3] & 3) << 6)) as u8,
                );
                for a in v.chunks_exact(2) {
                    twelve.extend([
                        (a[0] >> 4) as u8,
                        (a[1] >> 4) as u8,
                        ((a[0] & 15) | ((a[1] & 15) << 4)) as u8,
                    ]);
                }
            }
            if y != 11 {
                ten.extend([0xfe; 7]);
                twelve.extend([0xff; 3]);
            }
        }
        for cfa in 0..4 {
            let mut geo = [12, 12, 24, 2, 2, 10, 10, 8, 8, cfa, 2, 0, 0, 12, 12, 0, 0];
            let mut expected = [0; 256];
            let mut got = [0; 256];
            render::<16>(&raw, &mut expected, &lut, geo, &params).unwrap();
            geo[2] = 22;
            render::<10>(&ten, &mut got, &lut, geo, &params).unwrap();
            assert_eq!(expected, got);
            assert!(render::<10>(&ten[..ten.len() - 1], &mut got, &lut, geo, &params).is_none());
            geo[2] = 21;
            render::<12>(&twelve, &mut got, &lut, geo, &params).unwrap();
            assert_eq!(expected, got);
            geo[2] = 17;
            assert!(render::<12>(&twelve, &mut got, &lut, geo, &params).is_none());
        }
        assert_eq!(sample::<12>(&[255, 171, 0xcf], 0, 0), 4095.);
        assert_eq!(sample::<12>(&[255, 171, 0xcf], 0, 1), 2748.);
    }
    fn simulate(v: u16, geo: [i32; 17], params: &[f32]) -> Option<[u8; 64]> {
        let mut lut: Vec<u8> = (0..N)
            .flat_map(|i| ((i * 65535 / (N - 1)) as u16).to_le_bytes())
            .collect();
        lut.resize(SIZE, 128);
        let src = v.to_le_bytes().repeat(144);
        let mut dst = [0u8; 64];
        develop(&src, &mut dst, &lut, geo, params)?;
        Some(dst)
    }
    #[test]
    fn neutral_highlights_survive_negative_ccm_and_boost_is_after_white_limit() {
        let mut c = UNIT;
        c[5] = 2.;
        c[8] = 2.;
        c[12..15].copy_from_slice(&[-0.25, 1.5, -0.25]);
        assert_eq!(simulate(1024, GEOM, &c).unwrap(), [255; 64]);
        c[18] = 2.;
        let img = simulate(384, GEOM, &c).unwrap();
        assert_eq!(&img[..4], &[255, 96, 255, 255]);
        assert_eq!(
            &simulate(256, GEOM, &UNIT).unwrap()[..4],
            &[64, 64, 64, 255]
        );
    }
    #[test]
    fn shading_uses_active_coordinates_and_both_green_channels() {
        let mut geo = GEOM;
        geo[15] = 2;
        geo[16] = 2;
        let mut c = UNIT.to_vec();
        // Red grows to the right, blue grows down. Only G_even changes.
        c.extend([
            1., 1., 1., 1., 2., 1., 1., 1., 1., 1., 1., 2., 2., 3., 1., 2.,
        ]);
        for cfa in 0..4 {
            geo[9] = cfa;
            let img = simulate(256, geo, &c).unwrap();
            for y in 0..4 {
                for x in 0..4 {
                    let u = (x + 2) as f32 / 7.;
                    let v = (y + 2) as f32 / 7.;
                    for (k, t) in [u, u * v, v].iter().enumerate() {
                        assert!((img[4 * (y * 4 + x) + k] as f32 - 63.75 * (1. + t)).abs() < 1.);
                    }
                }
            }
        }
        geo[15] = 1;
        geo[16] = 1;
        c.truncate(23);
        assert_eq!(simulate(256, geo, &c), simulate(256, GEOM, &UNIT));
        c[19] = f32::NAN;
        assert!(simulate(256, geo, &c).is_none());
        assert!(simulate(256, geo, &UNIT).is_none());
        geo[15] = 0;
        assert!(simulate(256, geo, &UNIT).is_none());
    }
    #[test]
    fn noise_preserves_endpoints_and_mean() {
        for code in [0, 1, 137, 257, 29123, 65534, 65535] {
            let sum: u32 = (0..=255).map(|i| quantize(code, i) as u32).sum();
            assert!((sum as f64 / 256.0 - code as f64 / 257.0).abs() <= 0.002);
        }
    }
    #[test]
    fn planes_padding_levels_and_matrix() {
        let mut lut: Vec<u8> = (0..N)
            .flat_map(|i| (((i >> 6) as u16) * 257).to_le_bytes())
            .collect();
        lut.resize(SIZE, 128);
        let mut data = [0u8; 20 * 24];
        let mut out = [0u8; 6 * 18 * 4];
        let mut color: [f32; 19] = [
            10., 20., 30., 40., 1024., 1., 2., 1., 1., 0., 0., 1., 0., 1., 0., 1., 0., 0., 1.,
        ];
        for (cfa, order) in [[0, 1, 2, 3], [1, 0, 3, 2], [2, 0, 3, 1], [3, 1, 2, 0]]
            .into_iter()
            .enumerate()
        {
            for y in 0..20 {
                for x in (0..10).step_by(2) {
                    for (k, p) in order.into_iter().enumerate() {
                        if p / 2 != y % 2 {
                            continue;
                        }
                        let value = (color[p] + [0.25, 0.25, 0.5, 0.75][k] * (1024. - color[p]))
                            .round() as u16;
                        let index = y * 24 + 2 * (x + p % 2);
                        data[index..index + 2].copy_from_slice(&value.to_le_bytes());
                    }
                }
            }
            let geo = [
                10, 20, 24, 2, 2, 6, 18, 6, 18, cfa as i32, 2, 0, 0, 10, 20, 0, 0,
            ];
            develop(&data, &mut out, &lut, geo, &color).unwrap();
            for rgba in out.chunks_exact(4) {
                for (v, want) in rgba.iter().zip([192, 128, 64, 255]) {
                    assert!((*v as i32 - want).abs() <= 1);
                }
            }
            assert!(develop(&data[..50], &mut out, &lut, geo, &color).is_none());
            assert!(develop(&data, &mut out[..1], &lut, geo, &color).is_none());
        }
        color[0] = f32::NAN;
        assert!(develop(
            &data,
            &mut out,
            &lut,
            [10, 20, 24, 0, 0, 10, 20, 6, 18, 0, 1, 0, 0, 10, 20, 0, 0],
            &color
        )
        .is_none());
    }
}
