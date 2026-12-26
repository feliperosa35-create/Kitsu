//! Ampliação Lanczos-3 (separável) de uma imagem RGBA 8 bits, com unsharp de luminância opcional logo depois.
//! Serve à selfie "Realçar resolução": denoise -> Lanczos-3 (até 2x) -> unsharp leve. Não cria detalhe novo: melhora a nitidez aparente.
//!
//! Memória: não existe imagem intermediária. Cada thread pega faixas de [`CHUNK`] linhas de saída e mantém só uma janela das linhas
//! de entrada já reamostradas na horizontal (poucas linhas), então o pico é entrada + saída, sem um terceiro buffer do tamanho da foto.
//! A API original mantém a curva sRGB. O novo motor em sr.rs usa estes mesmos pesos com LUTs de luz linear.
use std::sync::atomic::{AtomicUsize, Ordering};

const CHUNK: usize = 32; // linhas de saída por pedido de trabalho
const A: f32 = 3.0; // lobos do filtro

fn kernel(x: f32) -> f32 {
    let x = x.abs();
    if x < 1e-6 { return 1.0; }
    if x >= A { return 0.0; }
    let px = std::f32::consts::PI * x;
    A * px.sin() * (px / A).sin() / (px * px)
}

/// A conversão de volta usa 16.385 entradas, para preservar os primeiros níveis do preto.
pub struct Transfer { pub decode:[f32;256], encode:Vec<f32> }
impl Transfer {
    pub fn srgb()->Self {
        let decode=std::array::from_fn(|i| {
            let x=i as f32/255.;
            if x<=0.04045 {x/12.92} else {((x+0.055)/1.055).powf(2.4)}
        });
        let encode=(0..=16384).map(|i|{
            let x=i as f32/16384.;
            255.*if x<=0.0031308 {12.92*x} else {1.055*x.powf(1./2.4)-0.055}
        }).collect();
        Self{decode,encode}
    }
    pub fn encode(&self,v:f32)->f32 {
        self.encode[(v.clamp(0.,1.)*16384.+0.5)as usize]
    }
}

/// Pesos de um eixo: para cada posição de saída, a primeira amostra de entrada e os pesos normalizados.
pub(crate) struct Taps { pub start: Vec<i32>, pub n: usize, pub w: Vec<f32> }

pub(crate) fn taps(src: usize, dst: usize) -> Taps {
    let scale = src as f32 / dst as f32;
    let fs = scale.max(1.0);             // ao reduzir, o filtro alarga (evita serrilhado)
    let support = A * fs;
    let n = (2.0 * support).ceil() as usize + 1;
    let mut start = Vec::with_capacity(dst);
    let mut w = vec![0f32; dst * n];
    for o in 0..dst {
        let center = (o as f32 + 0.5) * scale - 0.5;           // centro do pixel de saída no espaço da entrada
        let first = (center - support).ceil() as i32;
        start.push(first);
        let row = &mut w[o * n..(o + 1) * n];
        let mut sum = 0f32;
        for (k, slot) in row.iter_mut().enumerate() {
            let pos = (first + k as i32) as f32;
            let v = kernel((pos - center) / fs);
            *slot = v; sum += v;
        }
        if sum.abs() > 1e-9 { for v in row.iter_mut() { *v /= sum; } }
    }
    Taps { start, n, w }
}

#[derive(Clone, Copy)]
pub struct Sharpen { pub amount: f32, pub radius: f32, pub threshold: f32 }

/// Pesos gaussianos 1D (soma 1) para o unsharp.
fn gauss(radius: f32) -> Vec<f32> {
    let sigma = radius.max(0.3);
    let half = (2.0 * sigma).ceil().max(1.0) as i32;
    let mut g: Vec<f32> = (-half..=half).map(|i| (-(i * i) as f32 / (2.0 * sigma * sigma)).exp()).collect();
    let s: f32 = g.iter().sum();
    for v in g.iter_mut() { *v /= s; }
    g
}

/// Reamostra a linha de entrada `sy` na horizontal para `dw` pixels (RGB em f32, 3 por pixel).
fn horiz(src: &[u8], sw: usize, sy: usize, tx: &Taps, dw: usize, out: &mut [f32]) {
    let row = &src[sy * sw * 4..(sy + 1) * sw * 4];
    for x in 0..dw {
        let w = &tx.w[x * tx.n..(x + 1) * tx.n];
        let first = tx.start[x];
        let (mut r, mut g, mut b) = (0f32, 0f32, 0f32);
        if first >= 0 && (first as usize + tx.n) <= sw {
            let base = first as usize * 4;
            for (k, &wk) in w.iter().enumerate() {
                let p = base + k * 4;
                r += wk * row[p] as f32; g += wk * row[p + 1] as f32; b += wk * row[p + 2] as f32;
            }
        } else {
            for (k, &wk) in w.iter().enumerate() {
                let xi = (first + k as i32).clamp(0, sw as i32 - 1) as usize * 4; // borda replicada
                r += wk * row[xi] as f32; g += wk * row[xi + 1] as f32; b += wk * row[xi + 2] as f32;
            }
        }
        out[x * 3] = r; out[x * 3 + 1] = g; out[x * 3 + 2] = b;
    }
}

/// Uma faixa de saída [y0, y1). `dst` é a fatia dessas linhas (RGBA).
#[allow(clippy::too_many_arguments)]
fn do_chunk(src: &[u8], sw: usize, sh: usize, tx: &Taps, ty: &Taps, dw: usize, y0: usize, y1: usize,
            sharp: Option<(Sharpen, &[f32])>, dst: &mut [u8]) {
    let margin = sharp.map_or(0, |(_, g)| g.len() / 2);
    let ya = y0.saturating_sub(margin);
    let yb = (y1 + margin).min(ty.start.len());
    let rows = yb - ya;
    // linhas de entrada necessárias para essas linhas de saída
    let lo = (ya..yb).map(|y| ty.start[y]).min().unwrap_or(0).max(0) as usize;
    let hi = (ya..yb).map(|y| ty.start[y] + ty.n as i32).max().unwrap_or(0).clamp(1, sh as i32) as usize;
    // reamostra na horizontal só as linhas de entrada dessa faixa (a janela é pequena: ~6 por 1 de saída ao ampliar 1x, menos ao ampliar mais)
    let mut hrows = vec![0f32; (hi - lo) * dw * 3];
    for sy in lo..hi { horiz(src, sw, sy, tx, dw, &mut hrows[(sy - lo) * dw * 3..(sy - lo + 1) * dw * 3]); }
    // vertical: linhas de saída [ya, yb) em f32
    let mut buf = vec![0f32; rows * dw * 3];
    for (j, y) in (ya..yb).enumerate() {
        let w = &ty.w[y * ty.n..(y + 1) * ty.n];
        let first = ty.start[y];
        let out = &mut buf[j * dw * 3..(j + 1) * dw * 3];
        for (k, &wk) in w.iter().enumerate() {
            let sy = ((first + k as i32).clamp(0, sh as i32 - 1) as usize).clamp(lo, hi - 1);
            let r = &hrows[(sy - lo) * dw * 3..(sy - lo + 1) * dw * 3];
            for (o, &v) in out.iter_mut().zip(r) { *o += wk * v; }
        }
    }
    let clamp8 = |v: f32| -> u8 { (v + 0.5).clamp(0.0, 255.0) as u8 };
    match sharp {
        None => {
            for y in y0..y1 {
                let src_row = &buf[(y - ya) * dw * 3..(y - ya + 1) * dw * 3];
                let d = &mut dst[(y - y0) * dw * 4..(y - y0 + 1) * dw * 4];
                for x in 0..dw {
                    d[x * 4] = clamp8(src_row[x * 3]); d[x * 4 + 1] = clamp8(src_row[x * 3 + 1]);
                    d[x * 4 + 2] = clamp8(src_row[x * 3 + 2]); d[x * 4 + 3] = 255;
                }
            }
        }
        Some((s, g)) => {
            // luminância das linhas da faixa (com margem), borrão horizontal e depois vertical
            let half = g.len() / 2;
            let luma = |i: usize| 0.299 * buf[i * 3] + 0.587 * buf[i * 3 + 1] + 0.114 * buf[i * 3 + 2];
            let mut yl = vec![0f32; rows * dw];
            for i in 0..rows * dw { yl[i] = luma(i); }
            let mut hb = vec![0f32; rows * dw];
            for j in 0..rows {
                let r = &yl[j * dw..(j + 1) * dw];
                let o = &mut hb[j * dw..(j + 1) * dw];
                for x in 0..dw {
                    let mut a = 0f32;
                    for (k, &wk) in g.iter().enumerate() {
                        let xi = (x as i32 + k as i32 - half as i32).clamp(0, dw as i32 - 1) as usize;
                        a += wk * r[xi];
                    }
                    o[x] = a;
                }
            }
            let limit = 32.0; // teto do realce por pixel: evita halo forte em borda dura
            for y in y0..y1 {
                let j = y - ya;
                let d = &mut dst[(y - y0) * dw * 4..(y - y0 + 1) * dw * 4];
                for x in 0..dw {
                    let mut blur = 0f32;
                    for (k, &wk) in g.iter().enumerate() {
                        let jj = (j as i32 + k as i32 - half as i32).clamp(0, rows as i32 - 1) as usize;
                        blur += wk * hb[jj * dw + x];
                    }
                    let i = j * dw + x;
                    let diff = yl[i] - blur;
                    // limiar suave: abaixo dele (ruído, poro) não realça; acima, só o excedente
                    let a = diff.abs();
                    let e = if a <= s.threshold { 0.0 } else { (a - s.threshold).copysign(diff) };
                    let add = (s.amount * e).clamp(-limit, limit);
                    d[x * 4] = clamp8(buf[i * 3] + add); d[x * 4 + 1] = clamp8(buf[i * 3 + 1] + add);
                    d[x * 4 + 2] = clamp8(buf[i * 3 + 2] + add); d[x * 4 + 3] = 255;
                }
            }
        }
    }
}

/// `src`: sw*sh RGBA; `dst`: dw*dh RGBA (alfa sai 255). `sharpen.amount <= 0` pula o unsharp. false se os tamanhos não batem.
pub fn resample(src: &[u8], sw: usize, sh: usize, dst: &mut [u8], dw: usize, dh: usize, sharpen: Sharpen, threads: usize) -> bool {
    if sw == 0 || sh == 0 || dw == 0 || dh == 0 || src.len() != sw * sh * 4 || dst.len() != dw * dh * 4 { return false; }
    if dw > 16384 || dh > 16384 { return false; }
    let tx = taps(sw, dw);
    let ty = taps(sh, dh);
    let g = gauss(sharpen.radius);
    let sharp = if sharpen.amount > 0.0 { Some((sharpen, g.as_slice())) } else { None };
    let threads = threads.clamp(1, 8).min(dh.div_ceil(CHUNK));
    let next = AtomicUsize::new(0);
    let base = dst.as_mut_ptr() as usize;
    let work = || loop {
        let y0 = next.fetch_add(CHUNK, Ordering::Relaxed);
        if y0 >= dh { break; }
        let y1 = (y0 + CHUNK).min(dh);
        // SAFETY: faixas [y0,y1) disjuntas (contador atômico) e dentro de `dst`.
        let slice = unsafe { std::slice::from_raw_parts_mut((base as *mut u8).add(y0 * dw * 4), (y1 - y0) * dw * 4) };
        do_chunk(src, sw, sh, &tx, &ty, dw, y0, y1, sharp, slice);
    };
    if threads == 1 { work(); } else {
        std::thread::scope(|s| { for _ in 0..threads { s.spawn(&work); } });
    }
    true
}

#[cfg(test)]
mod tests {
    use super::*;
    const OFF: Sharpen = Sharpen { amount: 0.0, radius: 1.0, threshold: 0.0 };

    fn image(w: usize, h: usize, f: impl Fn(usize, usize) -> [u8; 3]) -> Vec<u8> {
        let mut v = vec![255u8; w * h * 4];
        for y in 0..h { for x in 0..w { let c = f(x, y); v[(y * w + x) * 4..(y * w + x) * 4 + 3].copy_from_slice(&c); } }
        v
    }
    fn run(src: &[u8], sw: usize, sh: usize, dw: usize, dh: usize, s: Sharpen, t: usize) -> Vec<u8> {
        let mut d = vec![0u8; dw * dh * 4];
        assert!(resample(src, sw, sh, &mut d, dw, dh, s, t));
        d
    }

    #[test]
    fn identity_at_scale_one() {
        let src = image(37, 23, |x, y| [(x * 7) as u8, (y * 11) as u8, ((x * y) % 256) as u8]);
        assert_eq!(run(&src, 37, 23, 37, 23, OFF, 1), src);
    }
    #[test]
    fn constant_stays_constant_including_borders() {
        let src = image(20, 15, |_, _| [90, 140, 200]);
        let d = run(&src, 20, 15, 47, 33, OFF, 3);
        for p in d.chunks(4) { assert_eq!(&p[..3], &[90, 140, 200]); assert_eq!(p[3], 255); }
    }
    #[test]
    fn ramp_stays_close_to_linear_and_monotonic() {
        let src = image(64, 8, |x, _| { let v = (x * 4) as u8; [v, v, v] });
        let d = run(&src, 64, 8, 128, 16, OFF, 2);
        let row: Vec<u8> = (0..128).map(|x| d[(5 * 128 + x) * 4]).collect();
        // longe das bordas segue a rampa linear
        for x in 8..120 { let want = ((x as f32 + 0.5) / 2.0 - 0.5) * 4.0; assert!((row[x] as f32 - want).abs() <= 1.5, "x={x} {} {want}", row[x]); }
        for x in 1..128 { assert!(row[x] >= row[x - 1], "não monotônica em {x}"); }
    }
    #[test]
    fn step_edge_overshoot_is_bounded() {
        let src = image(40, 8, |x, _| if x < 20 { [40, 40, 40] } else { [200, 200, 200] });
        let d = run(&src, 40, 8, 80, 16, OFF, 1);
        let row: Vec<u8> = (0..80).map(|x| d[(4 * 80 + x) * 4]).collect();
        let (mn, mx) = (*row.iter().min().unwrap() as i32, *row.iter().max().unwrap() as i32);
        assert!(mn >= 40 - 20 && mx <= 200 + 20, "overshoot grande: {mn}..{mx}"); // Lanczos-3: ~8-10% do salto de 160
        assert!(mx > 200 && mn < 40, "esperava um pouco de overshoot (nitidez)");
    }
    #[test]
    fn threads_do_not_change_the_result() {
        let src = image(101, 77, |x, y| [(x * 3 + y) as u8, (y * 5) as u8, (x ^ y) as u8]);
        let s = Sharpen { amount: 0.35, radius: 1.0, threshold: 3.0 };
        let a = run(&src, 101, 77, 151, 115, s, 1);
        assert_eq!(a, run(&src, 101, 77, 151, 115, s, 4));
        assert_eq!(a, run(&src, 101, 77, 151, 115, s, 8));
    }
    #[test]
    fn unsharp_boosts_edges_but_not_flat_areas() {
        let src = image(60, 20, |x, _| if x < 30 { [100, 100, 100] } else { [140, 140, 140] });
        let soft = run(&src, 60, 20, 90, 30, OFF, 1);
        let sharp = run(&src, 60, 20, 90, 30, Sharpen { amount: 0.5, radius: 1.0, threshold: 2.0 }, 1);
        let at = |d: &Vec<u8>, x: usize| d[(15 * 90 + x) * 4] as i32;
        assert_eq!(at(&soft, 5), at(&sharp, 5)); assert_eq!(at(&soft, 85), at(&sharp, 85)); // planos intactos
        assert!(at(&sharp, 44) < at(&soft, 44) || at(&sharp, 46) > at(&soft, 46), "borda não ficou mais contrastada");
    }
    #[test]
    fn below_threshold_noise_is_left_alone() {
        let src = image(50, 50, |x, y| { let n = ((x * 31 + y * 17) % 3) as u8; [128 + n, 128 + n, 128 + n] }); // ruído de ±1
        let s = Sharpen { amount: 0.5, radius: 1.0, threshold: 6.0 };
        assert_eq!(run(&src, 50, 50, 75, 75, s, 1), run(&src, 50, 50, 75, 75, OFF, 1));
    }
    #[test]
    fn rejects_bad_sizes() {
        let src = vec![0u8; 16]; let mut d = vec![0u8; 16];
        assert!(!resample(&src, 2, 2, &mut d, 3, 3, OFF, 1));
        assert!(!resample(&src, 0, 2, &mut d, 2, 2, OFF, 1));
    }
    #[test]
    fn downscale_also_works() {
        let src = image(80, 60, |_, _| [10, 20, 30]);
        let d = run(&src, 80, 60, 40, 30, OFF, 2);
        assert!(d.chunks(4).all(|p| p[..3] == [10, 20, 30]));
    }
    #[test]
    #[ignore] // cargo test --release -- --ignored --nocapture
    fn bench_8mp_to_1_5x() {
        let (w, h) = (3264, 2448);
        let src = image(w, h, |x, y| [(x / 13) as u8, (y / 9) as u8, ((x + y) / 21) as u8]);
        let (dw, dh) = (w * 3 / 2, h * 3 / 2);
        for t in [1usize, 2, 4] {
            let mut d = vec![0u8; dw * dh * 4];
            let t0 = std::time::Instant::now();
            resample(&src, w, h, &mut d, dw, dh, Sharpen { amount: 0.35, radius: 1.0, threshold: 3.0 }, t);
            println!("8 MP -> {:.1} MP, {} thread(s): {:?}", (dw * dh) as f32 / 1e6, t, t0.elapsed());
        }
    }
}

use jni::{
    objects::{JByteBuffer, JClass},
    sys::{jboolean, jfloat, jint, JNI_FALSE, JNI_TRUE},
    JNIEnv,
};
use std::panic::{catch_unwind, AssertUnwindSafe};

/// `src`/`dst`: ByteBuffer diretos RGBA (o que Bitmap.copyPixelsToBuffer / copyPixelsFromBuffer usam em ARGB_8888).
#[no_mangle]
pub extern "system" fn Java_com_example_procam_NativeCore_lanczosScale<'l>(
    env: JNIEnv<'l>, _c: JClass<'l>,
    src: JByteBuffer<'l>, sw: jint, sh: jint, dst: JByteBuffer<'l>, dw: jint, dh: jint,
    amount: jfloat, radius: jfloat, threshold: jfloat, threads: jint,
) -> jboolean {
    let r = catch_unwind(AssertUnwindSafe(|| -> Option<()> {
        if sw <= 0 || sh <= 0 || dw <= 0 || dh <= 0 { return None; }
        let (sw, sh, dw, dh) = (sw as usize, sh as usize, dw as usize, dh as usize);
        let sp = env.get_direct_buffer_address(&src).ok()?;
        let dp = env.get_direct_buffer_address(&dst).ok()?;
        if sp.is_null() || dp.is_null() { return None; }
        if env.get_direct_buffer_capacity(&src).ok()? < sw * sh * 4 || env.get_direct_buffer_capacity(&dst).ok()? < dw * dh * 4 { return None; }
        // SAFETY: os buffers diretos têm ao menos esse tamanho (checado acima) e `src` e `dst` são objetos distintos.
        let s = unsafe { std::slice::from_raw_parts(sp as *const u8, sw * sh * 4) };
        let d = unsafe { std::slice::from_raw_parts_mut(dp, dw * dh * 4) };
        if resample(s, sw, sh, d, dw, dh, Sharpen { amount, radius, threshold }, threads.max(1) as usize) { Some(()) } else { None }
    }));
    if matches!(r, Ok(Some(()))) { JNI_TRUE } else { JNI_FALSE }
}
