//! Ampliação em faixas. NV21 e RGBA compartilham a grade, o modelo de detalhe e os limites.
use crate::{
    burst::Burst,
    lanczos::{taps, Taps, Transfer},
};
use std::sync::atomic::{AtomicUsize, Ordering};
pub const LINEAR: u32 = 1;
pub const MULTI: u32 = 2;
pub const NEURAL: u32 = 4;
pub const RL: u32 = 8;
pub const USM: u32 = 16;
pub const NV: u32 = 32;
const BAND: usize = 48;
const H: usize = 24;
const B: usize = H * 17;
const N: usize = B + 9 * (H + 1);
const MODEL: &[u8; N * 4] = include_bytes!("sr32.bin");

pub struct Options {
    pub w: usize,
    pub h: usize,
    pub dw: usize,
    pub dh: usize,
    pub flags: u32,
    pub iso: i32,
    pub threads: usize,
}
impl Options {
    pub fn valid(&self) -> bool {
        let Self {
            w,
            h,
            dw,
            dh,
            flags,
            ..
        } = *self;
        w >= 4
            && h >= 4
            && dw >= w
            && dh >= h
            && dw <= 10000
            && dh <= 10000
            && dw * dh <= 20_000_000
            && w <= 8192
            && h <= 8192
            && w * h <= 16_000_000
            && dw <= w * 2
            && dh <= h * 2
            && (flags & NV == 0 || (w | h | dw | dh) & 1 == 0)
    }
    pub fn bytes(&self, pixels: usize) -> usize {
        if self.flags & NV != 0 {
            pixels * 3 / 2
        } else {
            pixels * 4
        }
    }
}
struct Engine<'a> {
    opt: &'a Options,
    src: &'a [u8],
    flow: Option<&'a Burst>,
    tx: Taps,
    ty: Taps,
    lut: Transfer,
    network: [f32; N],
    noise: f32,
}
#[inline]
fn byte(v: f32) -> u8 {
    (v + 0.5).clamp(0., 255.) as u8
}
#[inline]
fn y_of(p: [f32; 3]) -> f32 {
    0.299 * p[0] + 0.587 * p[1] + 0.114 * p[2]
}
impl Engine<'_> {
    #[inline]
    fn rgb(&self, x: usize, y: usize) -> [u8; 3] {
        let Options { w, h, flags, .. } = *self.opt;
        let i = y * w + x;
        if flags & NV == 0 {
            return [self.src[i * 4], self.src[i * 4 + 1], self.src[i * 4 + 2]];
        }
        // O mesmo domínio de exibição que o JPEG NV21. A crominância é interpolada à parte na saída.
        let q = w * h + (y / 2) * w + (x & !1);
        let v = self.src[q] as f32 - 128.;
        let u = self.src[q + 1] as f32 - 128.;
        let l = self.src[i] as f32;
        [
            byte(l + 1.402 * v),
            byte(l - 0.344136 * u - 0.714136 * v),
            byte(l + 1.772 * u),
        ]
    }
    #[inline]
    fn luma(&self, x: usize, y: usize) -> f32 {
        if self.opt.flags & NV != 0 {
            self.src[y * self.opt.w + x] as f32
        } else {
            y_of(self.rgb(x, y).map(|v| v as f32))
        }
    }
    fn horizontal(&self, y: usize, line: &mut [[f32; 3]], row: &mut [[f32; 3]]) {
        let lin = self.opt.flags & LINEAR != 0;
        for (x, p) in line.iter_mut().enumerate() {
            let c = self.rgb(x, y);
            *p = if lin {
                c.map(|v| self.lut.decode[v as usize])
            } else {
                c.map(|v| v as f32)
            };
        }
        let tx = &self.tx;
        for (x, d) in row.iter_mut().enumerate() {
            let start = tx.start[x];
            let mut v = [0.; 3];
            for (j, &weight) in tx.w[x * tx.n..(x + 1) * tx.n].iter().enumerate() {
                let a = line[(start + j as i32).clamp(0, line.len() as i32 - 1) as usize];
                for k in 0..3 {
                    v[k] += a[k] * weight;
                }
            }
            *d = v;
        }
    }
    fn scale(&self, ya: usize, yb: usize) -> Vec<[f32; 3]> {
        let Options {
            w,
            h,
            dw,
            dh,
            flags,
            ..
        } = *self.opt;
        let mut rgb = vec![[0.; 3]; (yb - ya) * dw];
        let ty = &self.ty;
        let lo = ty.start[ya].max(0) as usize;
        let hi = (ty.start[yb - 1] + ty.n as i32).min(h as i32) as usize;
        let mut buf = vec![[0.; 3]; (hi - lo) * dw];
        let mut row = vec![[0.; 3]; w];
        for (r, line) in buf.chunks_exact_mut(dw).enumerate() {
            self.horizontal(lo + r, &mut row, line);
        }
        for (j, line) in rgb.chunks_exact_mut(dw).enumerate() {
            let y = ya + j;
            for (k, &weight) in ty.w[y * ty.n..(y + 1) * ty.n].iter().enumerate() {
                let sy = (ty.start[y] + k as i32).clamp(0, h as i32 - 1) as usize;
                let offset = (sy - lo) * dw;
                for (v, p) in line.iter_mut().zip(&buf[offset..offset + dw]) {
                    for c in 0..3 {
                        v[c] += weight * p[c]
                    }
                }
            }
            // Os lobos negativos podem escurecer uma borda mesmo em luz linear.
            // Limita cada canal ao intervalo das quatro amostras vizinhas.
            let yi = ((y as f32 + 0.5) * h as f32 / dh as f32 - 0.5).floor() as i32;
            let a = yi.max(0) as usize;
            let b = ((yi + 1) as usize).min(h - 1);
            for (x, p) in line.iter_mut().enumerate() {
                let xi = ((x as f32 + 0.5) * w as f32 / dw as f32 - 0.5).floor() as i32;
                let l = xi.max(0) as usize;
                let r = ((xi + 1) as usize).min(w - 1);
                let tl = self.rgb(l, a);
                let tr = self.rgb(r, a);
                let bl = self.rgb(l, b);
                let br = self.rgb(r, b);
                for c in 0..3 {
                    let v = if flags & LINEAR != 0 {
                        self.lut.encode(p[c])
                    } else {
                        p[c]
                    };
                    let min = tl[c].min(tr[c]).min(bl[c]).min(br[c]) as f32;
                    let max = tl[c].max(tr[c]).max(bl[c]).max(br[c]) as f32;
                    p[c] = v.clamp(min, max);
                }
            }
        }
        rgb
    }
    // Preditor residual treinado para 3:2. Uma janela 4x4 alimenta nove fases de saída.
    fn neural(&self, ya: usize, yb: usize, luma: &mut [f32]) {
        let Options { w, h, dw, dh, .. } = *self.opt;
        let weights = &self.network;
        for by in ya / 3..yb.div_ceil(3) {
            for bx in 0..dw.div_ceil(3) {
                let mut patch = [0f32; 16];
                let mut sum = 0.;
                let (mut lo, mut hi) = (255f32, 0f32);
                for j in 0..4 {
                    for i in 0..4 {
                        let u = (2 * bx + i).saturating_sub(1).min(w - 1);
                        let v = (2 * by + j).saturating_sub(1).min(h - 1);
                        let value = self.luma(u, v);
                        patch[4 * j + i] = value;
                        sum += value;
                        lo = lo.min(value);
                        hi = hi.max(value);
                    }
                }
                let trust = ((hi - lo - 2.5 * self.noise - 3.) / 24.).clamp(0., 1.)
                    * (0.82 - 0.034 * self.noise).max(0.35);
                if trust == 0. {
                    continue;
                }
                for v in &mut patch {
                    *v = (*v - sum / 16.) * (4. / 255.);
                }
                let mut hidden = [0.; H];
                for (i, h) in hidden.iter_mut().enumerate() {
                    let off = i * 17;
                    let mut z = weights[off + 16];
                    for j in 0..16 {
                        z += patch[j] * weights[off + j];
                    }
                    *h = z.max(0.);
                }
                for j in 0..3 {
                    let y = 3 * by + j;
                    if y < ya || y >= yb || y >= dh {
                        continue;
                    }
                    for i in 0..3 {
                        let x = 3 * bx + i;
                        if x >= dw {
                            continue;
                        }
                        let off = B + (j * 3 + i) * (H + 1);
                        let mut v = weights[off + H];
                        for u in 0..H {
                            v += hidden[u] * weights[off + u];
                        }
                        let p = &mut luma[(y - ya) * dw + x];
                        *p = (*p + (v * 63.75).clamp(-11., 11.) * trust)
                            .clamp((lo - 1.).max(0.), (hi + 1.).min(255.));
                    }
                }
            }
        }
    }
    fn band(&self, y0: usize, y1: usize, dst: &mut [u8], uv: &mut [u8]) -> usize {
        let Options {
            w,
            h,
            dw,
            dh,
            flags,
            ..
        } = *self.opt;
        let margin = if flags & RL != 0 {
            5
        } else if flags & USM != 0 {
            1
        } else {
            0
        };
        let ya = y0.saturating_sub(margin);
        let yb = (y1 + margin).min(dh);
        let rgb = self.scale(ya, yb);
        let mut luma: Vec<f32> = rgb.iter().copied().map(y_of).collect();
        let count = if let Some(b) = self.flow {
            b.project(w, h, dw, dh, ya, yb, self.noise, &mut luma)
        } else {
            0
        };
        if flags & NEURAL != 0 {
            self.neural(ya, yb, &mut luma);
        }
        if flags & (RL | USM) != 0 {
            deblur(&mut luma, dw, self.noise, flags & RL != 0, &self.lut);
        }
        let start = (y0 - ya) * dw;
        if flags & NV != 0 {
            for (d, &p) in dst.iter_mut().zip(&luma[start..]) {
                *d = byte(p);
            }
            // Cromas NV21 são centrados em grupos de 2x2. Não aguçar as bordas de cor.
            let src = &self.src[w * h..];
            for (row, out) in uv.chunks_exact_mut(dw).enumerate() {
                let y = ((y0 / 2 + row) as f32 + 0.5) * h as f32 / dh as f32 - 0.5;
                let y = y.clamp(0., (h / 2 - 1) as f32);
                let top = y as usize;
                let bot = (top + 1).min(h / 2 - 1);
                let fy = y - top as f32;
                for x in 0..dw / 2 {
                    let u = ((x as f32 + 0.5) * w as f32 / dw as f32 - 0.5)
                        .clamp(0., (w / 2 - 1) as f32);
                    let i = u as usize;
                    let j = (i + 1).min(w / 2 - 1);
                    let fx = u - i as f32;
                    for c in 0..2 {
                        let sample = |r: usize| {
                            (1. - fx) * src[r * w + i * 2 + c] as f32
                                + fx * src[r * w + j * 2 + c] as f32
                        };
                        out[2 * x + c] = byte(sample(top) * (1. - fy) + sample(bot) * fy);
                    }
                }
            }
        } else {
            for (i, p) in dst.chunks_exact_mut(4).enumerate() {
                let c = rgb[i + start];
                let offset = luma[i + start] - y_of(c);
                for k in 0..3 {
                    p[k] = byte(c[k] + offset);
                }
                p[3] = 255;
            }
        }
        count
    }
}

// H e H^T coincidem para esta PSF simétrica separável, com borda replicada.
fn blur(src: &[f32], dst: &mut [f32], tmp: &mut [f32], w: usize) {
    for (line, t) in src.chunks_exact(w).zip(tmp.chunks_exact_mut(w)) {
        for x in 0..w {
            t[x] = 0.68 * line[x] + 0.16 * (line[x.saturating_sub(1)] + line[(x + 1).min(w - 1)]);
        }
    }
    for (i, d) in dst.iter_mut().enumerate() {
        let a = if i < w { i } else { i - w };
        let b = if i + w >= tmp.len() { i } else { i + w };
        *d = 0.68 * tmp[i] + 0.16 * (tmp[a] + tmp[b]);
    }
}
fn deblur(y: &mut [f32], w: usize, noise: f32, rl: bool, lut: &Transfer) {
    let n = y.len();
    let mut tmp = vec![0.; n];
    let mut work = vec![0.; n];
    if !rl {
        blur(y, &mut work, &mut tmp, w);
        for (v, m) in y.iter_mut().zip(work) {
            let delta = *v - m;
            *v += ((delta.abs() - noise).max(0.).copysign(delta) * 0.35).clamp(-6., 6.);
        }
        return;
    }
    let mut obs = Vec::with_capacity(n);
    for v in y.iter() {
        obs.push(lut.decode[byte(*v) as usize] + 0.0005);
    }
    let mut estimate = obs.clone();
    let mut ratio = vec![1.; n];
    for _ in 0..2 {
        blur(&estimate, &mut work, &mut tmp, w);
        for i in 0..n {
            ratio[i] = (obs[i] / work[i].max(0.0005)).clamp(0.55, 1.65);
        }
        blur(&ratio, &mut work, &mut tmp, w);
        for i in 0..n {
            estimate[i] *= work[i];
        }
    }
    // Não amplificar grão em áreas lisas e não criar novos extremos locais.
    for j in 1..n / w - 1 {
        for x in 1..w - 1 {
            let i = j * w + x;
            let c = y[i];
            let mut lo = c;
            let mut hi = c;
            for k in [i - 1, i + 1, i - w, i + w] {
                let before = lut.encode(obs[k] - 0.0005);
                lo = lo.min(before);
                hi = hi.max(before);
            }
            let span = hi - lo;
            let confidence = ((span - 2.2 * noise - 2.) / (span + noise + 4.)).clamp(0., 1.);
            let delta = (lut.encode(estimate[i] - 0.0005) - c) * 0.64 * confidence;
            y[i] = (c + delta.clamp(-6., 6.)).clamp(lo, hi);
        }
    }
}

/// 0 = erro, 1 = Lanczos, 2 = fusão com suporte subpixel, 3 = rede residual.
pub fn render(src: &[u8], dst: &mut [u8], o: &Options, mut burst: Burst) -> u32 {
    if !o.valid() || src.len() != o.bytes(o.w * o.h) || dst.len() != o.bytes(o.dw * o.dh) {
        return 0;
    }
    if o.flags & NEURAL != 0 && (o.dw != o.w * 3 / 2 || o.dh != o.h * 3 / 2) {
        return 0;
    }
    let noise = (1.5 * (o.iso.clamp(50, 6400) as f32 / 100.).sqrt() + 0.5).clamp(1., 10.);
    let multi = o.flags & MULTI != 0 && o.flags & NEURAL == 0 && burst.prepare(o.w, o.h, noise);
    let engine = Engine {
        opt: o,
        src,
        flow: multi.then_some(&burst),
        tx: taps(o.w, o.dw),
        ty: taps(o.h, o.dh),
        lut: Transfer::srgb(),
        noise,
        network: std::array::from_fn(|i| {
            f32::from_le_bytes(MODEL[4 * i..4 * i + 4].try_into().unwrap())
        }),
    };
    let stride = if o.flags & NV == 0 { o.dw * 4 } else { o.dw };
    let uv_stride = if o.flags & NV == 0 { 0 } else { o.dw / 2 };
    let (mut rgb, mut uv) = dst.split_at_mut(o.dh * stride);
    let n = o.threads.clamp(1, 4).min(o.dh.div_ceil(BAND));
    let rows = o.dh.div_ceil(n).div_ceil(BAND) * BAND;
    let active = AtomicUsize::new(0);
    std::thread::scope(|scope| {
        for start in (0..o.dh).step_by(rows) {
            let h = rows.min(o.dh - start);
            let (pixels, tail) = rgb.split_at_mut(h * stride);
            rgb = tail;
            let (chroma, tail) = uv.split_at_mut(h * uv_stride);
            uv = tail;
            let engine = &engine;
            let active = &active;
            scope.spawn(move || {
                let mut used = 0;
                for off in (0..h).step_by(BAND) {
                    let end = (off + BAND).min(h);
                    used += engine.band(
                        start + off,
                        start + end,
                        &mut pixels[off * stride..end * stride],
                        &mut chroma[off * uv_stride..end * uv_stride],
                    );
                }
                active.fetch_add(used, Ordering::Relaxed);
            });
        }
    });
    if o.flags & NEURAL != 0 {
        3
    } else if active.load(Ordering::Relaxed) > 0 {
        2
    } else {
        1
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    fn opts(w: usize, h: usize, flags: u32) -> Options {
        Options {
            w,
            h,
            dw: w * 3 / 2,
            dh: h * 3 / 2,
            flags: flags | NV,
            iso: 150,
            threads: 3,
        }
    }
    fn run(o: &Options, a: &[u8], burst: Burst) -> (u32, Vec<u8>) {
        let mut d = vec![0; o.bytes(o.dw * o.dh)];
        let code = render(a, &mut d, o, burst);
        (code, d)
    }
    fn frame(w: usize, h: usize, f: impl Fn(f32, f32) -> f32) -> Vec<u8> {
        let mut z = vec![128; w * h * 3 / 2];
        for j in 0..h {
            for i in 0..w {
                z[j * w + i] = byte(f(i as f32, j as f32));
            }
        }
        z
    }
    fn scene(x: f32, y: f32) -> f32 {
        120. + 37. * (0.65 * x + 0.27 * y).sin()
            + 21. * (1.25 * y - 0.2 * x).cos()
            + 19. * (2.6 * x + 0.21 * y).sin()
            + 12. * (0.3 * x + 2.89 * y).cos()
    }
    fn shifted(o: &Options, shifts: &[(f32, f32)]) -> Burst {
        let mut b = Burst::default();
        b.tile = 32;
        for (k, &(dx, dy)) in shifts.iter().enumerate() {
            b.planes.push(frame(o.w, o.h, |x, y| scene(x - dx, y - dy)));
            if k > 0 {
                b.seeds
                    .push(vec![0.; o.w.div_ceil(32) * o.h.div_ceil(32) * 2]);
            }
        }
        b
    }
    #[test]
    fn flat_edges_and_sizes() {
        let mut o = opts(100, 76, LINEAR | RL);
        let mut a = frame(o.w, o.h, |_, _| 87.);
        for f in [
            0,
            LINEAR,
            LINEAR | NEURAL,
            LINEAR | RL,
            LINEAR | MULTI | RL,
            USM,
        ] {
            o.flags = NV | f;
            let (code, d) = run(&o, &a, Burst::default());
            assert!(code > 0);
            assert!(d[..o.dw * o.dh].iter().all(|v| *v == 87));
            assert!(d[o.dw * o.dh..].iter().all(|v| *v == 128));
        }
        a.pop();
        assert_eq!(run(&o, &a, Burst::default()).0, 0);
        o.dw = 5;
        assert!(!o.valid());
        o.dw = 10001;
        assert!(!o.valid());
        assert!(!opts(4000, 3000, 0).valid());
    }
    #[test]
    fn luminance_linear_half_and_anti_ringing() {
        let mut o = opts(100, 80, 0);
        let a = frame(o.w, o.h, |x, _| if x < 50. { 16. } else { 235. });
        o.dw = 151;
        o.flags = 0;
        let rgba: Vec<u8> = a[..o.w * o.h]
            .iter()
            .flat_map(|&v| [v, v, v, 255])
            .collect();
        let (_, s) = run(&o, &rgba, Burst::default());
        o.flags = LINEAR;
        let (_, l) = run(&o, &rgba, Burst::default());
        assert!((s[75 * 4] as i32 - 126).abs() <= 1);
        assert!((l[75 * 4] as i32 - 173).abs() <= 2);
        assert!(l
            .chunks_exact(4)
            .all(|v| v[0] >= 16 && v[0] <= 235 && v[3] == 255));
    }
    #[test]
    fn stable_threads_and_tile_seams() {
        for flag in [
            LINEAR | RL,
            LINEAR | USM,
            LINEAR | NEURAL,
            LINEAR | MULTI | RL,
        ] {
            let mut o = opts(188, 196, flag);
            let shifts = [(0., 0.), (0.4, 0.), (-0.12, 0.4), (0.48, -0.35)];
            let a = frame(o.w, o.h, scene);
            let (status, d) = run(&o, &a, shifted(&o, &shifts));
            o.threads = 1;
            assert_eq!((status, d), run(&o, &a, shifted(&o, &shifts)));
        }
    }
    #[test]
    fn static_burst_or_duplicates_fall_back() {
        let o = opts(160, 128, LINEAR | MULTI);
        let a = frame(o.w, o.h, scene);
        let fallback = run(&o, &a, Burst::default());
        assert_eq!(fallback.0, 1);
        for shifts in [
            [(0., 0.), (0., 0.), (0., 0.)],
            [(0., 0.), (0.37, 0.4), (0.37, 0.4)],
            [(0., 0.), (1., 0.), (-1., 0.)],
        ] {
            assert_eq!(run(&o, &a, shifted(&o, &shifts)), fallback);
        }
    }
    #[test]
    fn independent_samples_change_the_reconstruction() {
        let o = opts(192, 128, MULTI | LINEAR);
        let a = frame(o.w, o.h, scene);
        let shifts = [(0., 0.), (0.39, 0.03), (-0.12, 0.43), (0.48, -0.35)];
        let (code, d) = run(&o, &a, shifted(&o, &shifts));
        let (_, base) = run(&o, &a, Burst::default());
        assert_eq!(code, 2);
        assert!(d != base);
        let mse = |data: &[u8]| {
            let mut e = 0.;
            let mut n = 0;
            for y in 5..o.dh - 5 {
                for x in 5..o.dw - 5 {
                    let truth = scene((x as f32 + 0.5) / 1.5 - 0.5, (y as f32 + 0.5) / 1.5 - 0.5);
                    e += (data[y * o.dw + x] as f32 - truth).powi(2);
                    n += 1;
                }
            }
            e / n as f32
        };
        println!(
            "synthetic phase MSE: Lanczos {:.4}, multi {:.4}",
            mse(&base),
            mse(&d)
        );
        assert!(mse(&d) < mse(&base));
        let mut bad = shifted(&o, &shifts);
        for frame in &mut bad.planes[1..] {
            for y in 31..85 {
                for x in 69..126 {
                    frame[y * o.w + x] = 255;
                }
            }
        }
        let (_, guard) = run(&o, &a, bad);
        for y in 56..117 {
            for x in 112..180 {
                assert_eq!(guard[y * o.dw + x], base[y * o.dw + x]);
            }
        }
    }
    #[test]
    fn rl_and_neural_are_optional_and_bounded() {
        let mut o = opts(96, 80, LINEAR);
        let a = frame(o.w, o.h, |x, y| {
            128. + 72. * ((x + 0.42 * y - 50.) / 1.2).tanh()
        });
        let (_, base) = run(&o, &a, Burst::default());
        for (flag, max_delta, code) in [(RL, 6, 1), (NEURAL, 10, 3)] {
            o.flags = NV | LINEAR | flag;
            let (actual, result) = run(&o, &a, Burst::default());
            assert_eq!(code, actual);
            assert!(result != base);
            assert!(result
                .iter()
                .zip(&base)
                .all(|(&a, &b)| a.abs_diff(b) <= max_delta));
        }
    }
    /// Synthetic end-to-end output for comparing two builds that differ only
    /// in the embedded weights. No personal photo or external dataset.
    #[test]
    fn sr_model_replay() {
        use std::io::Write;
        let mut bytes = Vec::new();
        for iso in [100, 800, 3200] {
            for pattern in 0..5 {
                let mut o = opts(160, 128, LINEAR | NEURAL);
                o.iso = iso;
                let a = frame(o.w, o.h, |x, y| match pattern {
                    0 => 87.,
                    1 => scene(x, y),
                    2 => 128. + 72. * ((x + 0.42 * y - 80.) / 1.2).tanh(),
                    3 => 25. + 0.8*x + 0.55*y,
                    _ => 118. + 51. * (0.23*x + 0.78*y).sin()
                        + 25. * (2.0*x - 1.9*y).cos(),
                });
                let (status, out) = run(&o, &a, Burst::default());
                assert_eq!(status, 3);
                assert_eq!(out.len(), o.bytes(o.dw * o.dh));
                bytes.extend_from_slice(&out);
                // RGBA path, with a deterministic non-neutral color variation.
                let rgba: Vec<u8> = a[..o.w*o.h].iter().flat_map(|&v| {
                    [v, v.saturating_sub(12), v.saturating_add(9), 255]
                }).collect();
                o.flags &= !NV;
                let (status, out) = run(&o, &rgba, Burst::default());
                assert_eq!(status, 3);
                assert_eq!(out.len(), o.bytes(o.dw * o.dh));
                assert!(out.chunks_exact(4).all(|v| v[3] == 255));
                bytes.extend_from_slice(&out);
            }
        }
        if let Some(path) = std::env::var_os("KITSU_SR_REPLAY_OUTPUT") {
            let mut file = std::fs::File::create(path).unwrap();
            file.write_all(&bytes).unwrap();
        }
    }
    #[test]
    #[ignore]
    fn bench_8mp() {
        let mut o = opts(3264, 2448, LINEAR);
        let a = frame(o.w, o.h, scene);
        o.threads = 4;
        for flags in [LINEAR | RL, LINEAR | MULTI | RL, LINEAR | NEURAL] {
            o.flags = NV | flags;
            let burst = if flags & MULTI != 0 {
                shifted(&o, &[(0., 0.), (0.39, 0.03), (-0.12, 0.43), (0.48, -0.35)])
            } else {
                Burst::default()
            };
            let start = std::time::Instant::now();
            let (code, d) = run(&o, &a, burst);
            println!(
                "mode {code}, {}x{} -> {}x{}, NV21 host {:?}, bytes {}",
                o.w,
                o.h,
                o.dw,
                o.dh,
                start.elapsed(),
                d.len()
            );
            assert_eq!(d.len(), 4896 * 3672 * 3 / 2);
            assert_eq!(
                code,
                if flags & MULTI != 0 {
                    2
                } else if flags & NEURAL != 0 {
                    3
                } else {
                    1
                }
            );
        }
    }
}
