//! Movimento: registro rígido, reamostragem e composição sem manter ponteiros da JVM.

#[derive(Clone, Copy, Debug)]
pub(crate) struct Pose {
    pub dx: f32,
    pub dy: f32,
    pub angle: f32,
    pub error: f32,
}

struct Point {
    x: f32,
    y: f32,
    value: i32,
    gx: i32,
    gy: i32,
}

struct Gray<'a> {
    pixels: &'a [u8],
    width: usize,
    height: usize,
}

impl Gray<'_> {
    fn features(&self, step: usize) -> Vec<Point> {
        let short = self.width.min(self.height);
        let margin = short / 7;
        let stride = (short / 44).max(2);
        let mut points = Vec::new();
        for y in (margin..self.height - margin).step_by(stride) {
            for x in (margin..self.width - margin).step_by(stride) {
                let i = y * self.width + x;
                let value = self.pixels[i] as i32;
                let gx = self.pixels[i + step] as i32 - value;
                let gy = self.pixels[i + step * self.width] as i32 - value;
                if gx.abs() + gy.abs() >= 9 {
                    points.push(Point {
                        x: x as f32,
                        y: y as f32,
                        value,
                        gx,
                        gy,
                    });
                }
            }
        }
        points
    }

    // O custo truncado evita que uma pessoa atravessando a cena arraste o fundo.
    fn score(&self, points: &[Point], step: usize, p: Pose) -> f32 {
        let cx = (self.width - 1) as f32 * 0.5;
        let cy = (self.height - 1) as f32 * 0.5;
        let (s, c) = p.angle.sin_cos();
        let ox = cx + p.dx - cx * c + cy * s;
        let oy = cy + p.dy - cx * s - cy * c;
        let mut total = 0;
        for q in points {
            let x = ox + q.x * c - q.y * s + 0.5;
            let y = oy + q.x * s + q.y * c + 0.5;
            if x < 0.
                || y < 0.
                || x >= (self.width - step) as f32
                || y >= (self.height - step) as f32
            {
                total += 65;
                continue;
            }
            let i = y as usize * self.width + x as usize;
            let b = self.pixels[i] as i32;
            let ex = self.pixels[i + step] as i32 - b - q.gx;
            let ey = self.pixels[i + step * self.width] as i32 - b - q.gy;
            total += 65.min((q.value - b).abs() + (ex.abs() + ey.abs()) / 2);
        }
        total as f32 / points.len() as f32
    }
}

pub(crate) fn estimate(reference: &[u8], frame: &[u8], width: usize, height: usize) -> Pose {
    let base = Gray {
        pixels: reference,
        width,
        height,
    };
    let other = Gray {
        pixels: frame,
        width,
        height,
    };
    let mut best = Pose {
        dx: 0.,
        dy: 0.,
        angle: 0.,
        error: f32::INFINITY,
    };
    let mut step = (width.min(height) / 90).max(1);
    let mut radius = 6;
    loop {
        let points = base.features(step);
        if points.len() >= 24 {
            best.error = other.score(&points, step, best);
            let seed = best;
            let angle_step = step as f32 * 1.6 / width.max(height) as f32;
            for da in -2..=2 {
                for dy in -radius..=radius {
                    for dx in -radius..=radius {
                        let mut p = Pose {
                            dx: seed.dx + (dx * step as i32) as f32,
                            dy: seed.dy + (dy * step as i32) as f32,
                            angle: seed.angle + da as f32 * angle_step,
                            error: 0.,
                        };
                        p.error = other.score(&points, step, p);
                        if p.error < best.error {
                            best = p;
                        }
                    }
                }
            }
            radius = 2;
        }
        if step == 1 {
            break;
        }
        step = step.div_ceil(2);
    }
    best
}

fn color(r: i32, g: i32, b: i32) -> i32 {
    -0x1000000 | (r.clamp(0, 255) << 16) | (g.clamp(0, 255) << 8) | b.clamp(0, 255)
}

fn channels(p: i32) -> [i32; 3] {
    [(p >> 16) & 255, (p >> 8) & 255, p & 255]
}
fn luma(p: i32) -> i32 {
    let [r, g, b] = channels(p);
    (77 * r + 150 * g + 29 * b) >> 8
}

fn mix(a: i32, b: i32, t: i32) -> i32 {
    // Dois canais em paralelo, com arredondamento exato de divisão por 255.
    let rb = (a as u32 & 0xff00ff) * (255 - t) as u32 + (b as u32 & 0xff00ff) * t as u32 + 0x800080;
    let rb = ((rb + ((rb >> 8) & 0xff00ff)) >> 8) & 0xff00ff;
    let g = (((a >> 8) & 255) * (255 - t) + ((b >> 8) & 255) * t + 127) / 255;
    -0x1000000 | rb as i32 | (g << 8)
}

fn sample(src: &[i32], width: usize, height: usize, u: f32, v: f32) -> Option<i32> {
    if u < 0. || v < 0. || u > (width - 1) as f32 || v > (height - 1) as f32 {
        return None;
    }
    let x = u as usize;
    let y = v as usize;
    let i = y * width + x;
    let j = i + usize::from(x + 1 < width);
    let row = if y + 1 < height { width } else { 0 };
    let fx = ((u - x as f32) * 255. + 0.5) as i32;
    let fy = ((v - y as f32) * 255. + 0.5) as i32;
    Some(mix(
        mix(src[i], src[j], fx),
        mix(src[i + row], src[j + row], fx),
        fy,
    ))
}

pub(crate) struct Field<'a> {
    pub pose: Pose,
    light: i32,
    step: usize,
    cols: usize,
    offsets: &'a [f32],
}

impl<'a> Field<'a> {
    pub fn parse(values: &'a [f32], w: usize, h: usize) -> Option<Self> {
        if values.len() < 5
            || !values.iter().all(|n| n.is_finite())
            || !(16.0..=512.0).contains(&values[4])
            || values[3].abs() > 24.0
        {
            return None;
        }
        let step = values[4] as usize;
        let cols = (w - 1) / step + 2;
        let rows = (h - 1) / step + 2;
        let offsets = &values[5..];
        if !offsets.is_empty()
            && (offsets.len() != 2 * cols * rows || offsets.iter().any(|x| x.abs() > 6.0))
        {
            return None;
        }
        Some(Self {
            pose: Pose {
                dx: values[0],
                dy: values[1],
                angle: values[2],
                error: 0.0,
            },
            light: values[3] as i32,
            step,
            cols,
            offsets,
        })
    }
    #[inline]
    pub fn shift(&self, x: usize, y: usize) -> (f32, f32) {
        let p = self.pose;
        let d = self.offsets;
        if d.is_empty() {
            return (p.dx, p.dy);
        }
        let u = (x % self.step) as f32 / self.step as f32;
        let v = (y % self.step) as f32 / self.step as f32;
        let start = 2 * (y / self.step * self.cols + x / self.step);
        let component = |i: usize| {
            let j = i + 2 * self.cols;
            (d[i] + u * (d[i + 2] - d[i])) * (1. - v) + (d[j] + u * (d[j + 2] - d[j])) * v
        };
        (p.dx + component(start), p.dy + component(start + 1))
    }
}

// Guarda os dois maiores valores por pixel, sem reler os quadros já compactados.
pub(crate) fn accumulate(peak: &mut [i8], support: &mut [i8], delta: &[i8]) {
    assert_eq!(peak.len(), support.len());
    assert_eq!(peak.len(), delta.len());
    let mut i = 0;
    #[cfg(target_arch = "aarch64")]
    {
        use core::arch::aarch64::*;
        // Android ARM64 possui NEON. As três fatias são disjuntas, com 16 bytes válidos por vetor.
        while i + 16 <= peak.len() {
            unsafe {
                let p = peak.as_mut_ptr().add(i).cast::<u8>();
                let s = support.as_mut_ptr().add(i).cast::<u8>();
                let old = vld1q_u8(p);
                let new = vld1q_u8(delta.as_ptr().add(i).cast::<u8>());
                vst1q_u8(s, vmaxq_u8(vld1q_u8(s), vminq_u8(old, new)));
                vst1q_u8(p, vmaxq_u8(old, new));
            }
            i += 16;
        }
    }
    while i < peak.len() {
        let old = peak[i] as u8;
        let new = delta[i] as u8;
        support[i] = (support[i] as u8).max(old.min(new)) as i8;
        peak[i] = old.max(new) as i8;
        i += 1;
    }
}

// Cada bloco 2x2 contém 4 luminâncias, Cb, Cr e os bits de validade das bordas.
// A máscara usa a diferença RGB antes da subamostragem de cor.
pub(crate) fn warp(
    src: &[i32],
    reference: &[i32],
    width: usize,
    height: usize,
    field: &Field<'_>,
    start_y: usize,
    packed: &mut [i8],
    mask: &mut [i8],
) {
    let (s, c) = field.pose.angle.sin_cos();
    let cx = (width - 1) as f32 * 0.5;
    let cy = (height - 1) as f32 * 0.5;
    let cols = width.div_ceil(2);
    for (index, block) in packed.chunks_exact_mut(7).enumerate() {
        let x = index % cols * 2;
        let y = start_y + index / cols * 2;
        let (dx, dy) = field.shift(x, y);
        let mut cb = 0;
        let mut cr = 0;
        let mut n = 0;
        for bit in 0..4 {
            let xx = x + bit % 2;
            let yy = y + bit / 2;
            if xx >= width || yy >= height {
                continue;
            }
            let u = cx + dx - (yy as f32 - cy) * s + (xx as f32 - cx) * c;
            let v = cy + dy + (yy as f32 - cy) * c + (xx as f32 - cx) * s;
            let Some(pixel) = sample(src, width, height, u, v) else {
                continue;
            };
            let i = (yy - start_y) * width + xx;
            let [r, g, b] = channels(pixel).map(|v| (v - field.light).clamp(0, 255));
            let [r0, g0, b0] = channels(reference[i]);
            let delta = ((r - r0).abs() + 2 * (g - g0).abs() + (b - b0).abs()) / 4;
            let amount = ((delta - 12) * 9).clamp(0, 255) as u8;
            mask[i] = amount as i8;
            block[bit] = ((77 * r + 150 * g + 29 * b) >> 8) as i8;
            cb += -43 * r - 85 * g + 128 * b;
            cr += 128 * r - 107 * g - 21 * b;
            block[6] |= 1 << bit;
            n += 1;
        }
        if n > 0 {
            block[4] = ((cb / n + 128) >> 8).clamp(-128, 127) as i8;
            block[5] = ((cr / n + 128) >> 8).clamp(-128, 127) as i8;
        }
    }
}

fn unpack(block: &[i8], bit: usize) -> Option<i32> {
    if block[6] & (1 << bit) == 0 {
        return None;
    }
    let y = block[bit] as u8 as i32;
    let cb = block[4] as i32;
    let cr = block[5] as i32;
    Some(color(
        y + ((359 * cr + 128) >> 8),
        y - ((88 * cb + 183 * cr + 128) >> 8),
        y + ((454 * cb + 128) >> 8),
    ))
}

#[derive(PartialEq, Clone, Copy)]
pub(crate) enum Style {
    Blur,
    Trails,
    Ghost,
    Crowd,
    Water,
}

impl Style {
    pub fn from_id(id: i32) -> Option<Self> {
        [
            Self::Blur,
            Self::Trails,
            Self::Ghost,
            Self::Crowd,
            Self::Water,
        ]
        .get(id as usize)
        .copied()
    }
}

// As faixas começam sempre em uma linha par. O primeiro quadro é também o destino.
pub(crate) fn compose(
    frames: &[Vec<i8>],
    width: usize,
    mask: &[i8],
    out: &mut [i32],
    style: Style,
) {
    let cols = width.div_ceil(2);
    for (i, value) in out.iter_mut().enumerate() {
        if mask[i] == 0 {
            continue;
        }
        let x = i % width;
        let y = i / width;
        let offset = (y / 2 * cols + x / 2) * 7;
        let bit = y % 2 * 2 + x % 2;
        let mut sorted = [0i32; 12];
        sorted[0] = *value;
        let mut n = 1;
        let mut hi = *value;
        let mut lo = *value;
        let mut sum = channels(*value);
        for (k, frame) in frames.iter().enumerate() {
            if style == Style::Ghost && k + 1 != (frames.len() + 1) / 2 && k + 1 != frames.len() {
                continue;
            }
            let Some(p) = unpack(&frame[offset..offset + 7], bit) else {
                continue;
            };
            match style {
                Style::Crowd => {
                    let level = luma(p);
                    let mut j = n;
                    while j > 0 && luma(sorted[j - 1]) > level {
                        sorted[j] = sorted[j - 1];
                        j -= 1;
                    }
                    sorted[j] = p;
                }
                Style::Trails => {
                    if luma(p) > luma(hi) {
                        hi = p
                    }
                }
                _ => {
                    if style == Style::Water {
                        if luma(p) > luma(hi) {
                            hi = p
                        }
                        if luma(p) < luma(lo) {
                            lo = p
                        }
                    }
                    for (total, v) in sum.iter_mut().zip(channels(p)) {
                        *total += v
                    }
                }
            }
            n += 1;
        }
        *value = match style {
            Style::Trails => hi,
            Style::Crowd => {
                if n >= 3 {
                    sorted[n / 2]
                } else {
                    *value
                }
            }
            _ => {
                if style == Style::Water && n >= 5 && luma(hi) > luma(lo) {
                    for p in [hi, lo] {
                        for (total, v) in sum.iter_mut().zip(channels(p)) {
                            *total -= v
                        }
                    }
                    n -= 2;
                }
                color(sum[0] / n as i32, sum[1] / n as i32, sum[2] / n as i32)
            }
        }
    }
}
