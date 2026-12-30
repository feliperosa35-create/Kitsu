//! Conversão final do Meu LUT. O visor e o JPEG leem o mesmo RGBA.
use jni::{
    objects::{JByteArray, JClass, JFloatArray, JShortArray},
    sys::{jboolean, JNI_FALSE, JNI_TRUE},
    JNIEnv,
};
use std::panic::{catch_unwind, AssertUnwindSafe};

const RAMP: usize = 4097;

fn convert(l: f32, a: f32, b: f32) -> [f32; 3] {
    let x = l + 0.39633778 * a + 0.21580376 * b;
    let y = l - 0.10556135 * a - 0.06385417 * b;
    let z = l - 0.08948418 * a - 1.2914855 * b;
    let (x, y, z) = (x * x * x, y * y * y, z * z * z);
    [
        4.0767417 * x - 3.3077116 * y + 0.23096994 * z,
        -1.268438 * x + 2.6097574 * y - 0.3413194 * z,
        -0.00419609 * x - 0.7034186 * y + 1.7076147 * z,
    ]
}
fn inside(rgb: &[f32; 3]) -> bool {
    rgb.iter().all(|v| (-0.00001..=1.00001).contains(v))
}
fn gamut(l: f32, a: f32, b: f32) -> [f32; 3] {
    let mut lo = 0.0;
    let mut hi = 1.0;
    for _ in 0..8 {
        let f = (lo + hi) * 0.5;
        if inside(&convert(l, a * f, b * f)) {
            lo = f
        } else {
            hi = f
        }
    }
    convert(l, a * lo, b * lo)
}

#[cfg(target_arch = "aarch64")]
fn four(s: &[f32], out: &mut [f32; 12]) {
    use std::arch::aarch64::*;
    assert!(s.len() >= 12);
    // SAFETY: quatro trincas L,a,b contíguas e quatro trincas de saída. NEON faz parte do ARM64.
    unsafe {
        let t = vld3q_f32(s.as_ptr());
        let mix = |a, b| {
            let k = vaddq_f32(vaddq_f32(t.0, vmulq_n_f32(t.1, a)), vmulq_n_f32(t.2, b));
            vmulq_f32(vmulq_f32(k, k), k)
        };
        let x = mix(0.39633778, 0.21580376);
        let y = mix(-0.10556135, -0.06385417);
        let z = mix(-0.08948418, -1.2914855);
        let dot = |a, b, c| {
            vaddq_f32(
                vaddq_f32(vmulq_n_f32(x, a), vmulq_n_f32(y, b)),
                vmulq_n_f32(z, c),
            )
        };
        vst3q_f32(
            out.as_mut_ptr(),
            float32x4x3_t(
                dot(4.0767417, -3.3077116, 0.23096994),
                dot(-1.268438, 2.6097574, -0.3413194),
                dot(-0.00419609, -0.7034186, 1.7076147),
            ),
        );
    }
}
// Same normalized binary16 rounding and subnormals as the Kotlin fallback.
fn unit_half(value: f32) -> i16 {
    let v = value.clamp(0., 1.);
    if v < 1.0 / 16384.0 {
        (v * 16777216.0 + 0.5) as i16
    } else {
        ((v.to_bits() - (112 << 23) + 0x1000) >> 13) as i16
    }
}

fn finish(s: &[f32], m: &[f32; 9], ramp: &[f32], out: &mut [i8], mut fp: Option<&mut [i16]>) {
    assert_eq!(ramp.len(), RAMP * 3);
    assert_eq!(s.len() * 4, out.len() * 3);
    for (block, (src, dst)) in s.chunks(12).zip(out.chunks_mut(16)).enumerate() {
        let mut group = [0f32; 12];
        #[cfg(target_arch = "aarch64")]
        let vector = src.len() == 12;
        #[cfg(not(target_arch = "aarch64"))]
        let vector = false;
        #[cfg(target_arch = "aarch64")]
        if vector {
            four(src, &mut group);
        }
        if !vector {
            for (v, d) in src.chunks_exact(3).zip(group.chunks_exact_mut(3)) {
                d.copy_from_slice(&convert(v[0], v[1], v[2]));
            }
        }
        for (j, pixel) in dst.chunks_exact_mut(4).enumerate() {
            let i = j * 3;
            let mut c = [group[i], group[i + 1], group[i + 2]];
            if !inside(&c) {
                c = gamut(src[i], src[i + 1], src[i + 2]);
            }
            for k in 0..3 {
                let row = &m[k * 3..];
                let x = (row[0] * c[0] + row[1] * c[1] + row[2] * c[2]).clamp(0., 1.) * 4096.;
                let ix = (x as usize).min(4095);
                let q = RAMP * k + ix;
                let value = ramp[q] + (x - ix as f32) * (ramp[q + 1] - ramp[q]);
                pixel[k] = (value + 0.5) as u8 as i8;
                if let Some(h) = fp.as_deref_mut() {
                    h[block * 16 + j * 4 + k] = unit_half(value / 255.);
                }
            }
            pixel[3] = -1;
            if let Some(h) = fp.as_deref_mut() {
                h[block * 16 + j * 4 + 3] = 0x3c00;
            }
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_example_procam_NativeCore_finishLutFp(
    env: JNIEnv,
    _class: JClass,
    lab: JFloatArray,
    matrix: JFloatArray,
    ramps: JFloatArray,
    rgba: JByteArray,
    half: JShortArray,
) -> jboolean {
    let result = catch_unwind(AssertUnwindSafe(|| -> Option<()> {
        let len = env.get_array_length(&rgba).ok()? as usize;
        if !(4..=4 * 49 * 49 * 49).contains(&len)
            || len % 4 != 0
            || (!half.is_null() && env.get_array_length(&half).ok()? as usize != len)
            || (env.get_array_length(&lab).ok()? as usize) < len / 4 * 3
            || env.get_array_length(&matrix).ok()? != 9
            || env.get_array_length(&ramps).ok()? as usize != RAMP * 3
        {
            return None;
        }
        let mut m = [0f32; 9];
        let mut s = vec![0f32; len / 4 * 3];
        let mut r = vec![0f32; RAMP * 3];
        env.get_float_array_region(&lab, 0, &mut s).ok()?;
        env.get_float_array_region(&matrix, 0, &mut m).ok()?;
        env.get_float_array_region(&ramps, 0, &mut r).ok()?;
        let mut out = vec![0i8; len];
        let mut fp = (!half.is_null()).then(|| vec![0i16; len]);
        finish(&s, &m, &r, &mut out, fp.as_deref_mut());
        if let Some(data) = fp {
            env.set_short_array_region(&half, 0, &data).ok()?;
        }
        env.set_byte_array_region(&rgba, 0, &out).ok()
    }));
    if matches!(result, Ok(Some(()))) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[test]
fn lut_tail_and_neutrals() {
    let m = [1., 0., 0., 0., 1., 0., 0., 0., 1.];
    let ramp: Vec<_> = (0..3 * RAMP)
        .map(|i| (i % RAMP) as f32 * 255. / 4096.)
        .collect();
    let samples = [
        0., 0., 0., 1., 0., 0., 0.5, 0., 0., 0.7, 0.6, -0.3, 0.5, 0., 0.,
    ];
    let mut out = [0; 20];
    let mut fp = [0i16; 20];
    finish(&samples, &m, &ramp, &mut out, Some(&mut fp));
    assert_eq!(&fp[..8], &[0, 0, 0, 0x3c00, 0x3c00, 0x3c00, 0x3c00, 0x3c00]);
    assert_eq!(&fp[16..], &[0x3000, 0x3000, 0x3000, 0x3c00]);
    assert_eq!(unit_half(1. / 16777216.), 1);
    assert_eq!(&out[..12], &[0, 0, 0, -1, -1, -1, -1, -1, 32, 32, 32, -1]);
    assert_eq!(&out[16..], &[32, 32, 32, -1]);
    assert!(inside(&gamut(0.7, 0.6, -0.3)));
}
