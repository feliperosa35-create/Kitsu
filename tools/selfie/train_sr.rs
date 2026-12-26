//! Treino local e reprodutível de um preditor residual 3:2. Nenhuma foto pessoal.
//! rustc -O --edition=2021 tools/selfie/train_sr.rs -o train_sr
//! train_sr native/foxycore/src/sr32.bin
use std::f32::consts::PI;
const H: usize = 24;
const B: usize = H * 17;
const N: usize = B + 9 * (H + 1);
struct Rng(u64);
impl Rng {
    fn u(&mut self) -> f32 {
        self.0 ^= self.0 << 13;
        self.0 ^= self.0 >> 7;
        self.0 ^= self.0 << 17;
        ((self.0 >> 40) as u32) as f32 / 16777216.
    }
    fn s(&mut self) -> f32 {
        self.u() * 2. - 1.
    }
}
fn weights() -> [[f32; 8]; 3] {
    let mut a = [[0.; 8]; 3];
    for (j, row) in a.iter_mut().enumerate() {
        for (k, q) in row.iter_mut().enumerate() {
            let x = (k as f32 - 3. - ((j as f32 + 0.5) / 1.5 - 0.5)).abs();
            let p = PI * x;
            *q = if x < 3. {
                3. * p.sin() * (p / 3.).sin() / (p * p)
            } else {
                0.
            };
        }
        let sum = row.iter().sum::<f32>();
        for q in row {
            *q /= sum
        }
    }
    a
}
fn sample(r: &mut Rng, t: &[[f32; 8]; 3]) -> ([f32; 16], [f32; 9]) {
    let (sy, sx) = (r.u() * PI * 2.).sin_cos();
    let center = r.s() * 1.6;
    let amp = (0.12 + r.u() * 0.84) * if r.u() < 0.5 { 1. } else { -1. };
    let gray = 0.20 + 0.6 * r.u();
    let kind = (r.u() * 6.) as usize;
    let thick = 0.27 + r.u() * 1.35;
    let freq = 0.5 + 2.85 * r.u();
    let arc = r.s() * 0.21;
    let grain = r.u().powi(3) * 0.024;
    let blur = 0.35 + 0.47 * r.u();
    let sharp = blur * (0.53 + r.u() * 0.33);
    let scene = |x: f32, y: f32, b: f32| {
        let u = x * sx + y * sy - center;
        let v = y * sx - x * sy;
        let z = match kind {
            0 | 1 => ((u + arc * v * v) / b).tanh(),
            2 => ((thick - (u + arc * v * v).abs()) / b).tanh(),
            3 => (freq * u).sin() * (-0.24 * b * b * freq * freq).exp(),
            4 => (u / b).tanh() * (v / b).tanh(),
            _ => ((u / b).tanh() + ((v + u * 0.34) / b).tanh()) * 0.5,
        };
        (gray + 0.5 * amp * z).clamp(0., 1.)
    };
    let mut patch = [0.; 64];
    for y in 0..8 {
        for x in 0..8 {
            patch[y * 8 + x] =
                (scene(x as f32 - 3.5, y as f32 - 3.5, blur) + r.s() * grain).clamp(0., 1.);
        }
    }
    let mut input = [0.; 16];
    for y in 0..4 {
        for x in 0..4 {
            input[y * 4 + x] = patch[(y + 2) * 8 + x + 2];
        }
    }
    let mean = input.iter().sum::<f32>() / 16.;
    for x in &mut input {
        *x = (*x - mean) * 4.;
    }
    let mut target = [0.; 9];
    for j in 0..3 {
        for i in 0..3 {
            let mut base = 0.;
            for y in 0..8 {
                for x in 0..8 {
                    base += patch[y * 8 + x] * t[i][x] * t[j][y];
                }
            }
            let actual = scene((i as f32 - 1.) / 1.5, (j as f32 - 1.) / 1.5, sharp);
            target[3 * j + i] = (actual - base.clamp(0., 1.)).clamp(-0.065, 0.065) * 4.;
        }
    }
    (input, target)
}
fn main() {
    let path = std::env::args().nth(1).unwrap();
    let mut rng = Rng(0x14ed390607abcd);
    let t = weights();
    let mut m = [0f32; N];
    let mut v = m;
    let mut w = m;
    for x in &mut w {
        *x = rng.s() * 0.09;
    }
    for step in 1..=12001 {
        let test = step == 12001;
        let mut g = [0f32; N];
        let mut se = 0.;
        let mut orig = 0.;
        for _ in 0..if test { 8000 } else { 48 } {
            let (x, y) = sample(&mut rng, &t);
            let mut h = [0.; H];
            for j in 0..H {
                let b = j * 17;
                let mut a = w[b + 16];
                for k in 0..16 {
                    a += x[k] * w[b + k];
                }
                h[j] = a.max(0.);
            }
            let mut dh = [0f32; H];
            for k in 0..9 {
                let b = B + k * (H + 1);
                let mut a = w[b + H];
                for j in 0..H {
                    a += h[j] * w[b + j];
                }
                let d = a - y[k];
                orig += y[k] * y[k];
                se += d * d;
                for j in 0..H {
                    g[b + j] += d * h[j];
                    dh[j] += d * w[b + j];
                }
                g[b + H] += d;
            }
            for j in 0..H {
                if h[j] > 0. {
                    let b = j * 17;
                    for k in 0..16 {
                        g[b + k] += dh[j] * x[k];
                    }
                    g[b + 16] += dh[j];
                }
            }
        }
        if test {
            println!(
                "held-out synthetic, relative residual MSE: {:.4}",
                se / orig
            );
            assert!(se < orig * 0.96);
            break;
        }
        let rate = if step < 7500 {
            0.0016
        } else if step < 10500 {
            0.0006
        } else {
            0.0002
        };
        for i in 0..N {
            let d = g[i] / 48.;
            m[i] = 0.9 * m[i] + 0.1 * d;
            v[i] = 0.999 * v[i] + 0.001 * d * d;
            w[i] -= rate * m[i] / (v[i].sqrt() + 1e-7);
        }
    }
    std::fs::write(
        path,
        w.iter().flat_map(|a| a.to_le_bytes()).collect::<Vec<_>>(),
    )
    .unwrap();
}
