//! Aplica a LUT 3D (faixa RGBA 8 bits, mesmo arranjo da GPU) a um bloco de pixels ARGB. Serve às miniaturas do seletor e ao
//! monitor de cor, que antes rodavam em Kotlin. O visor e o arquivo NÃO passam por aqui: o look ao vivo é feito na GPU (FilmShader),
//! onde cada pixel já está; copiar o quadro para a CPU só para aplicar a LUT custaria mais que o shader inteiro.
//!
//! A conta é inteira e idêntica à de `LutSampler.map` (Kotlin): trilinear com 7 bits de fração, resultado bit a bit igual.
use jni::{
    objects::{JByteArray, JClass, JIntArray},
    sys::{jboolean, jint, JNI_FALSE, JNI_TRUE},
    JNIEnv,
};
use std::panic::{catch_unwind, AssertUnwindSafe};

fn pair(b: &[u8], i: usize, t: i32) -> i32 {
    b[i] as i32 * (128 - t) + b[i + 4] as i32 * t
}

/// `rgba`: n*n*n*4 bytes, pixel (g*(n*n) + b*n + r). `pixels`/`out`: ARGB (alfa descartado, sai opaco).
pub fn map_range(rgba: &[u8], n: usize, pixels: &[i32], out: &mut [i32]) {
    let q: Vec<i32> = (0..256)
        .map(|v| (v * (n as i32 - 1) * 128 + 127) / 255)
        .collect();
    let blue = 4 * n;
    let green = 4 * n * n;
    let top = n as i32 - 2;
    for (o, &p) in out.iter_mut().zip(pixels) {
        let r = q[(p >> 16 & 255) as usize];
        let g = q[(p >> 8 & 255) as usize];
        let b = q[(p & 255) as usize];
        let x = top.min(r >> 7);
        let y = top.min(g >> 7);
        let z = top.min(b >> 7);
        let (u, v, w) = (r - 128 * x, g - 128 * y, b - 128 * z);
        let offset = x as usize * 4 + y as usize * green + z as usize * blue;
        let mut rgb: i32 = 0xFF00_0000u32 as i32;
        for k in 0..3usize {
            let a = offset + k;
            let left = pair(rgba, a, u) * (128 - v) + pair(rgba, a + green, u) * v;
            let right = pair(rgba, a + blue, u) * (128 - v) + pair(rgba, a + green + blue, u) * v;
            let value = (left * (128 - w) + right * w + 1_048_576) >> 21;
            rgb |= value << (16 - k as i32 * 8);
        }
        *o = rgb;
    }
}

/// Divide as linhas entre as threads; devolve false se os tamanhos não batem.
pub fn map(rgba: &[u8], n: usize, pixels: &[i32], out: &mut [i32], threads: usize) -> bool {
    if n < 2 || n > 49 || rgba.len() != n * n * n * 4 || pixels.len() != out.len() {
        return false;
    }
    let t = threads.clamp(1, 8).min((pixels.len() / 4096).max(1));
    if t == 1 {
        map_range(rgba, n, pixels, out);
        return true;
    }
    let chunk = pixels.len().div_ceil(t);
    std::thread::scope(|s| {
        for (src, dst) in pixels.chunks(chunk).zip(out.chunks_mut(chunk)) {
            s.spawn(move || map_range(rgba, n, src, dst));
        }
    });
    true
}

#[no_mangle]
pub extern "system" fn Java_com_example_procam_NativeCore_lutMap(
    env: JNIEnv,
    _class: JClass,
    rgba: JByteArray,
    size: jint,
    pixels: JIntArray,
    out: JIntArray,
    threads: jint,
) -> jboolean {
    let r = catch_unwind(AssertUnwindSafe(|| -> Option<()> {
        let n = size as usize;
        let len = env.get_array_length(&pixels).ok()? as usize;
        if env.get_array_length(&out).ok()? as usize != len || !(2..=49).contains(&n) {
            return None;
        }
        let mut lut = vec![0i8; n * n * n * 4];
        if env.get_array_length(&rgba).ok()? as usize != lut.len() {
            return None;
        }
        env.get_byte_array_region(&rgba, 0, &mut lut).ok()?;
        let lut: Vec<u8> = lut.iter().map(|&b| b as u8).collect();
        let mut px = vec![0i32; len];
        env.get_int_array_region(&pixels, 0, &mut px).ok()?;
        let mut res = vec![0i32; len];
        if !map(&lut, n, &px, &mut res, threads.max(1) as usize) {
            return None;
        }
        env.set_int_array_region(&out, 0, &res).ok()
    }));
    if matches!(r, Ok(Some(()))) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn identity(n: usize) -> Vec<u8> {
        let mut v = vec![0u8; n * n * n * 4];
        for b in 0..n {
            for g in 0..n {
                for r in 0..n {
                    let o = (g * n * n + b * n + r) * 4;
                    let s = |x: usize| ((x as f32 / (n - 1) as f32) * 255.0 + 0.5) as u8;
                    v[o] = s(r);
                    v[o + 1] = s(g);
                    v[o + 2] = s(b);
                    v[o + 3] = 255;
                }
            }
        }
        v
    }

    #[test]
    fn identity_lut_keeps_colors_within_one_step() {
        for edge in [33, 49] {
            let lut = identity(edge);
            let px: Vec<i32> = (0..20_000)
                .map(|i| (0xFF00_0000u32 | (i as u32).wrapping_mul(2654435761) & 0xFFFFFF) as i32)
                .collect();
            let mut out = vec![0i32; px.len()];
            assert!(map(&lut, edge, &px, &mut out, 3));
            for (a, b) in px.iter().zip(&out) {
                for sh in [0, 8, 16] {
                    let d = ((a >> sh) & 255) - ((b >> sh) & 255);
                    assert!(d.abs() <= 1, "{a:x} -> {b:x}");
                }
                assert_eq!((*b as u32) >> 24, 0xFF);
            }
        }
    }

    #[test]
    fn threads_match_single_thread_and_bad_sizes_are_refused() {
        let lut = identity(17);
        let px: Vec<i32> = (0..50_000)
            .map(|i| (i * 7919) as i32 | 0xFF00_0000u32 as i32)
            .collect();
        let (mut a, mut b) = (vec![0; px.len()], vec![0; px.len()]);
        assert!(map(&lut, 17, &px, &mut a, 1) && map(&lut, 17, &px, &mut b, 6));
        assert_eq!(a, b);
        assert!(!map(&lut[..10], 17, &px, &mut a, 1));
        assert!(!map(&lut, 17, &px, &mut a[..5].to_vec(), 1));
    }
}
