//! Registro residual em resolução cheia, seguido de projeção das observações na grade de saída.
//! Os deslocamentos de entrada seguem a convenção alvo(x + dx, y + dy) = referência(x, y).
#[derive(Default, Clone, Copy, Debug)]
struct Delta {
    x: f32,
    y: f32,
    quality: f32,
    bias: f32,
}
#[derive(Default, Clone, Copy)]
struct Block {
    shifts: [Delta; 3],
    good: bool,
}
#[derive(Default)]
pub struct Burst {
    pub planes: Vec<Vec<u8>>,
    pub seeds: Vec<Vec<f32>>,
    pub tile: usize,
    blocks: Vec<Block>,
    pub accepted: usize,
}
fn bilinear(a: &[u8], w: usize, p: usize, fx: f32, fy: f32) -> f32 {
    let top = a[p] as f32 * (1. - fx) + a[p + 1] as f32 * fx;
    let bot = a[p + w] as f32 * (1. - fx) + a[p + w + 1] as f32 * fx;
    top * (1. - fy) + bot * fy
}
#[allow(clippy::too_many_arguments)]
fn fit(
    a: &[u8],
    b: &[u8],
    w: usize,
    h: usize,
    x: usize,
    y: usize,
    sx: f32,
    sy: f32,
    noise: f32,
) -> Option<Delta> {
    if !sx.is_finite()
        || !sy.is_finite()
        || sx.abs() > w as f32 * 0.12
        || sy.abs() > h as f32 * 0.12
    {
        return None;
    }
    let x = x as i32;
    let y = y as i32;
    let inside = |dx: i32, dy: i32| {
        x + dx >= 16 && y + dy >= 16 && x + dx < w as i32 - 16 && y + dy < h as i32 - 16
    };
    let mut bx = sx.round() as i32;
    let mut by = sy.round() as i32;
    let mut best = f32::INFINITY;
    let mut bias = 0.;
    // Minimiza a diferença média removendo um pequeno desvio de exposição.
    for oy in [0, -1, 1, -2, 2] {
        for ox in [0, -1, 1, -2, 2] {
            let dx = sx.round() as i32 + ox;
            let dy = sy.round() as i32 + oy;
            if !inside(dx, dy) {
                continue;
            }
            let mut sum = 0.;
            let mut square = 0.;
            for j in (-12..=12).step_by(4) {
                let mut p = (y + j) as usize * w + (x - 12) as usize;
                let mut q = (y + j + dy) as usize * w + (x - 12 + dx) as usize;
                for _ in 0..7 {
                    let d = (b[q] as f32 - a[p] as f32).clamp(-48., 48.);
                    sum += d;
                    square += d * d;
                    p += 4;
                    q += 4;
                }
            }
            let mean = (sum / 49.).clamp(-6., 6.);
            let error =
                square - 2. * sum * mean + 49. * mean * mean + 0.5 * (ox * ox + oy * oy) as f32;
            if error < best {
                best = error;
                bx = dx;
                by = dy;
                bias = mean;
            }
        }
    }
    if !best.is_finite() || best > 49. * (16. + noise).powi(2) {
        return None;
    }
    let mut dx = bx as f32;
    let mut dy = by as f32;
    let mut err = 0.;
    for _ in 0..2 {
        let ix = dx.floor() as i32;
        let iy = dy.floor() as i32;
        let fx = dx - ix as f32;
        let fy = dy - iy as f32;
        let (mut xx, mut xy, mut yy, mut xt, mut yt, mut residual) = (0., 0., 0., 0., 0., 0.);
        for j in (-12..=12).step_by(3) {
            let mut p = (y + j) as usize * w + (x - 12) as usize;
            let mut q = (y + j + iy) as usize * w + (x - 12 + ix) as usize;
            for _ in 0..9 {
                let gx = (a[p + 1] as f32 - a[p - 1] as f32) * 0.5;
                let gy = (a[p + w] as f32 - a[p - w] as f32) * 0.5;
                let d = bilinear(b, w, q, fx, fy) - bias - a[p] as f32;
                let wt = 1. / (1. + d * d / 196.);
                xx += gx * gx * wt;
                xy += gx * gy * wt;
                yy += gy * gy * wt;
                xt += gx * d * wt;
                yt += gy * d * wt;
                residual += d.abs().min(48.);
                p += 3;
                q += 3;
            }
        }
        let trace = xx + yy;
        if trace < 81. * (5. + noise * 0.55).powi(2) {
            return None;
        }
        let ridge = trace * 0.015;
        xx += ridge;
        yy += ridge;
        let det = xx * yy - xy * xy;
        dx = (dx - ((yy * xt - xy * yt) / det).clamp(-0.55, 0.55))
            .clamp(bx as f32 - 0.8, bx as f32 + 0.8);
        dy = (dy - ((xx * yt - xy * xt) / det).clamp(-0.55, 0.55))
            .clamp(by as f32 - 0.8, by as f32 + 0.8);
        err = residual / 81.;
    }
    let quality = ((13. + noise - err) / (8. + noise * 0.35)).clamp(0., 1.);
    if quality < 0.22 {
        return None;
    }
    Some(Delta {
        x: dx,
        y: dy,
        quality,
        bias,
    })
}
impl Burst {
    pub fn prepare(&mut self, w: usize, h: usize, noise: f32) -> bool {
        self.blocks.clear();
        self.accepted = 0;
        if !(3..=4).contains(&self.planes.len())
            || self.seeds.len() != self.planes.len() - 1
            || !matches!(self.tile, 32 | 64)
            || w < 40
            || h < 40
            || self.planes.iter().any(|p| p.len() < w * h)
        {
            return false;
        }
        let nx = w.div_ceil(self.tile);
        let ny = h.div_ceil(self.tile);
        if self.seeds.iter().any(|s| s.len() != nx * ny * 2) {
            return false;
        }
        for j in 0..ny {
            for i in 0..nx {
                let mut b = Block::default();
                let (x, y) = (
                    (i * self.tile + self.tile / 2).min(w - 17),
                    (j * self.tile + self.tile / 2).min(h - 17),
                );
                let mut useful = 0;
                for (t, seed) in self.seeds.iter().enumerate() {
                    let m = (j * nx + i) * 2;
                    if let Some(d) = fit(
                        &self.planes[0],
                        &self.planes[t + 1],
                        w,
                        h,
                        x,
                        y,
                        seed[m],
                        seed[m + 1],
                        noise,
                    ) {
                        b.shifts[t] = d;
                        useful += 1;
                        // Pelo menos duas fases extras distintas, ambas afastadas da grade da referência.
                        let phase = |v: f32| (v - v.round()).abs();
                        if phase(d.x).max(phase(d.y)) >= 0.14 {
                            for prev in &b.shifts[..t] {
                                if prev.quality > 0.
                                    && phase(prev.x).max(phase(prev.y)) >= 0.14
                                    && phase(prev.x - d.x).max(phase(prev.y - d.y)) >= 0.17
                                {
                                    b.good = true
                                }
                            }
                        }
                    }
                }
                b.good &= useful >= 2;
                if b.good {
                    self.accepted += 1;
                }
                self.blocks.push(b);
            }
        }
        self.accepted >= 1 && self.accepted * 100 >= nx * ny
    }

    /// Projeta amostras originais, sem interpolar o alvo na grade LR.
    /// Acumula o resíduo em relação à previsão da referência. O termo de base já contém a
    /// cor, redução de ruído e mapeamento de tons da fusão, que devem ser preservados.
    #[allow(clippy::too_many_arguments)]
    pub fn project(
        &self,
        w: usize,
        h: usize,
        dw: usize,
        dh: usize,
        ya: usize,
        yb: usize,
        noise: f32,
        ys: &mut [f32],
    ) -> usize {
        let mut accum = vec![[0f32; 2]; ys.len()];
        let a = &self.planes[0];
        let nx = w.div_ceil(self.tile);
        let sx = dw as f32 / w as f32;
        let sy = dh as f32 / h as f32;
        let lo = ((ya as f32 / sy) as usize).saturating_sub(3).max(2);
        let hi = (((yb as f32 / sy) as usize) + 4).min(h - 2);
        for y in lo..hi {
            for bx in 0..nx {
                let block = &self.blocks[y / self.tile * nx + bx];
                if !block.good {
                    continue;
                }
                for (k, d) in block.shifts.iter().enumerate() {
                    if d.quality <= 0. {
                        continue;
                    }
                    let b = &self.planes[k + 1];
                    let dx = d.x.round() as i32;
                    let dy = d.y.round() as i32;
                    let rx = dx as f32 - d.x;
                    let ry = dy as f32 - d.y;
                    let qy = y as i32 + dy;
                    if qy < 1 || qy >= h as i32 - 1 {
                        continue;
                    }
                    let py = (y as f32 + ry + 0.5) * sy - 0.5;
                    let yy = py.floor() as usize;
                    let fy = py - yy as f32;
                    if yy + 1 < ya || yy >= yb {
                        continue;
                    }
                    let step_x = if rx < 0. { -1isize } else { 1 };
                    let step_y = if ry < 0. { -(w as isize) } else { w as isize };
                    let fx0 = rx.abs();
                    let fy0 = ry.abs();
                    let x0 = (bx * self.tile).max(2).max((1 - dx).max(0) as usize);
                    let x1 = ((bx + 1) * self.tile)
                        .min(w - 2)
                        .min((w as i32 - 1 - dx).max(0) as usize);
                    for x in x0..x1 {
                        let p = y * w + x;
                        let q = qy as usize * w + (x as i32 + dx) as usize;
                        let c = a[p] as f32;
                        let near_x = a[p.wrapping_add_signed(step_x)] as f32;
                        let near_y = a[p.wrapping_add_signed(step_y)] as f32;
                        let corner = a[p.wrapping_add_signed(step_x + step_y)] as f32;
                        let prediction = (c * (1. - fx0) + near_x * fx0) * (1. - fy0)
                            + (near_y * (1. - fx0) + corner * fx0) * fy0;
                        let obs = b[q] as f32 - d.bias;
                        let err = obs - prediction;
                        let grad = (near_x - c).abs() + (near_y - c).abs();
                        if err.abs() > 12. + noise * 1.5 + 0.26 * grad || grad < noise * 0.8 {
                            continue;
                        }
                        // Validação inversa local. Um olho piscando ou uma oclusão não devem deixar eco.
                        let inv = (obs * (1. - fx0)
                            + (b[q.wrapping_add_signed(-step_x)] as f32 - d.bias) * fx0)
                            * (1. - fy0)
                            + ((b[q.wrapping_add_signed(-step_y)] as f32 - d.bias) * (1. - fx0)
                                + (b[q.wrapping_add_signed(-step_x - step_y)] as f32 - d.bias)
                                    * fx0)
                                * fy0;
                        let trust = (1. - (inv - c).abs() / (10. + noise * 1.5 + 0.24 * grad))
                            .clamp(0., 1.);
                        let edge = (grad / (grad + 4. + noise * 2.)).min(1.);
                        let seam = x % self.tile;
                        let seam_y = y % self.tile;
                        let border = seam
                            .min(self.tile - 1 - seam)
                            .min(seam_y.min(self.tile - 1 - seam_y));
                        let fade = (0.35 + border as f32 * 0.22).min(1.);
                        let quality = d.quality * trust * edge * fade;
                        if quality < 0.03 {
                            continue;
                        }
                        let px = (x as f32 + rx + 0.5) * sx - 0.5;
                        let xx = px.floor() as usize;
                        let fx = px - xx as f32;
                        let residual = err.clamp(-18., 18.);
                        for (row, wy) in [(yy, 1. - fy), (yy + 1, fy)] {
                            if row < ya || row >= yb {
                                continue;
                            }
                            let dst = (row - ya) * dw + xx;
                            for (address, wx) in [(dst, 1. - fx), (dst + 1, fx)] {
                                let wt = quality * wx * wy;
                                accum[address][0] += wt * residual;
                                accum[address][1] += wt;
                            }
                        }
                    }
                }
            }
        }
        let mut used = 0;
        for (v, [sum, wt]) in ys.iter_mut().zip(accum) {
            if wt > 0.035 {
                *v += (sum / (0.28 + wt)).clamp(-11., 11.);
                used += 1;
            }
        }
        used
    }
}
