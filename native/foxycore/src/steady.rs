//! Visual stabilization in upright OpenGL UV space. No persistent JNI pointers.
const W: usize = 90;
const H: usize = 160;
const N: usize = W * H;
const CAP: usize = 48;
// Bandwidth multiplier per axis (x, y, rotation). Walking bob is mostly vertical, so y is smoother.
const AXIS_GAIN: [f32; 3] = [1.0, 0.85, 1.0];

// ---- Live tuning ---------------------------------------------------------------------------------------------
// Set from Kotlin through steadyTune (library v4). Slots: 0 rolling-shutter readout fraction (0 = off), 1 readout
// axis in upright space (0 = along x, 1 = along y), 2 sign of the shear, 3 dead-zone multiplier (0 = off).
// Defaults: rolling shutter off, dead zone on. f32 bit patterns because f32::to_bits is not const on older rustc.
use std::sync::atomic::{AtomicU32, Ordering};
static TUNE: [AtomicU32; 4] = [
    AtomicU32::new(0),
    AtomicU32::new(0),
    AtomicU32::new(0x3F80_0000),
    AtomicU32::new(0x3F80_0000),
];
fn tune_get(i: usize) -> f32 {
    f32::from_bits(TUNE[i].load(Ordering::Relaxed))
}

#[derive(Copy, Clone)]
struct Tune {
    dead: f32,        // dead-zone multiplier, 0 = off
    smooth_conf: bool, // asymmetric low-pass on the confidence, so the weight does not flicker near its threshold
    hold_tau: f32,    // seconds for the correction to relax when tracking is lost
    rho: f32,         // rolling-shutter readout / frame period, 0 = off
    axis: usize,
    sign: f32,
}
impl Tune {
    // The behaviour of Kitsu Steady 2.2 before this change.
    #[cfg(test)]
    const LEGACY: Tune = Tune { dead: 0., smooth_conf: false, hold_tau: 0.15, rho: 0., axis: 0, sign: 1. };
    fn live() -> Tune {
        let ok = |v: f32, lo: f32, hi: f32, d: f32| if v.is_finite() { v.clamp(lo, hi) } else { d };
        Tune {
            dead: ok(tune_get(3), 0., 4., 1.),
            smooth_conf: true,
            hold_tau: 0.45,
            rho: ok(tune_get(0), 0., 1.5, 0.),
            axis: (tune_get(1) >= 0.5) as usize,
            sign: if tune_get(2) < 0. { -1. } else { 1. },
        }
    }
}

// Dead zone per axis (x, y in frame fraction, rotation in rad) before the multiplier. Offsets below it are left
// alone instead of being chased by the follower, which is what made a still camera look like it was drifting.
fn dead_zone(mode: i32) -> [f32; 3] {
    match mode {
        1 => [0.0010, 0.0010, 0.0007],
        3 => [0.0025, 0.0025, 0.0014],
        _ => [0.0018, 0.0018, 0.0010],
    }
}
// c^3 / (c^2 + d^2): zero slope at 0, no step anywhere, and c - d^2/c for |c| >> d.
fn soft_dead(c: f32, d: f32) -> f32 {
    if d <= 0. {
        c
    } else {
        c * c * c / (c * c + d * d)
    }
}

// Per-frame extras applied to the crop matrix.
struct Fx {
    dead: [f32; 3],
    k: f32,        // signed readout fraction, 0 = no shear
    axis: usize,
    v: [f32; 2],   // camera velocity at the middle of the frame, frame fractions per frame
}
impl Fx {
    fn new(t: &Tune, mode: i32, v: [f32; 2]) -> Fx {
        let d = dead_zone(mode);
        let vel = |x: f32| soft_dead(x.clamp(-0.03, 0.03), 0.0010);
        Fx {
            dead: [d[0] * t.dead, d[1] * t.dead, d[2] * t.dead],
            k: t.sign * t.rho,
            axis: t.axis,
            v: [vel(v[0]), vel(v[1])],
        }
    }
    // Rows are read one after the other, so a moving camera shears the picture: the row at readout position r is
    // displaced by rho * v * (r - 0.5). That is affine, so it composes into the 2x3 crop matrix at no GPU cost.
    fn shear(&self, m: [f32; 6]) -> [f32; 6] {
        if self.k == 0. {
            return m;
        }
        let (sx, sy) = (self.k * self.v[0], self.k * self.v[1]);
        let (s00, s01, s10, s11) = if self.axis == 0 { (1. + sx, 0., sy, 1.) } else { (1., sx, 0., 1. + sy) };
        [
            s00 * m[0] + s01 * m[1],
            s10 * m[0] + s11 * m[1],
            s00 * m[2] + s01 * m[3],
            s10 * m[2] + s11 * m[3],
            s00 * m[4] + s01 * m[5],
            s10 * m[4] + s11 * m[5],
        ]
    }
}
#[derive(Default, Copy, Clone, Debug)]
struct Flow {
    x: f32,
    y: f32,
    dx: f32,
    dy: f32,
}
#[derive(Default, Copy, Clone, Debug)]
struct Fit {
    x: f32,
    y: f32,
    a: f32,
    q: f32,
}

fn gray(src: &[u8], dst: &mut [u8; N], half: &mut [u8; N / 4]) {
    for (d, p) in dst.iter_mut().zip(src.chunks_exact(4)) {
        *d = ((54 * p[0] as u32 + 183 * p[1] as u32 + 19 * p[2] as u32 + 128) >> 8) as u8;
    }
    for (j, v) in half.iter_mut().enumerate() {
        let i = 2 * (j % (W / 2)) + 2 * W * (j / (W / 2));
        *v = ((dst[i] as u16 + dst[i + 1] as u16 + dst[i + W] as u16 + dst[i + W + 1] as u16 + 2)
            / 4) as u8;
    }
}

// FAST-9, one high-contrast corner per cell. Four cardinal samples reject flat areas.
// The 7-row window is taken once, so the constant ring offsets need no per-sample bounds checks.
const WIN: usize = 6 * W + 7;
const C: usize = 3 * W + 3;
const RING: [usize; 16] = [
    C - 3 * W,
    C - 3 * W + 1,
    C - 2 * W + 2,
    C - W + 3,
    C + 3,
    C + W + 3,
    C + 2 * W + 2,
    C + 3 * W + 1,
    C + 3 * W,
    C + 3 * W - 1,
    C + 2 * W - 2,
    C + W - 3,
    C - 3,
    C - W - 3,
    C - 2 * W - 2,
    C - 3 * W - 1,
];

fn corner(im: &[u8], i: usize) -> i32 {
    if i < C {
        return 0;
    }
    let win: &[u8; WIN] = match im.get(i - C..i - C + WIN).and_then(|s| s.try_into().ok()) {
        Some(w) => w,
        None => return 0,
    };
    let p = win[C] as i32;
    let mut bright = 0;
    let mut dark = 0;
    for j in [0, 4, 8, 12] {
        let d = win[RING[j]] as i32 - p;
        bright += (d > 11) as i32;
        dark += (d < -11) as i32;
    }
    if bright < 2 && dark < 2 {
        return 0;
    }
    let (mut b, mut d, mut score) = (0u32, 0u32, 0);
    for (j, &k) in RING.iter().enumerate() {
        let v = win[k] as i32 - p;
        if v > 11 {
            b |= 1 << j;
        } else if v < -11 {
            d |= 1 << j;
        }
        score += v.abs();
    }
    for mask in [b, d] {
        let m = mask | (mask << 16);
        let two = m & (m >> 1);
        let four = two & (two >> 2);
        if four & (four >> 4) & (m >> 8) != 0 {
            return score;
        }
    }
    0
}

// Bilinear samples of an n x n grid centred on (x, y), row-major. Every sample shares the same
// fractional offset, so the weights are computed once instead of once per pixel.
fn grid(im: &[u8], w: usize, x: f32, y: f32, n: usize, out: &mut [f32]) {
    let (fx, fy) = (x.floor(), y.floor());
    let (u, v) = (x - fx, y - fy);
    let r = n / 2;
    let (ix, iy) = (fx as usize - r, fy as usize - r);
    for j in 0..n {
        let k = (iy + j) * w + ix;
        let (top, low) = (&im[k..k + n + 1], &im[k + w..k + w + n + 1]);
        for i in 0..n {
            let l0 = top[i] as f32 * (1. - u) + top[i + 1] as f32 * u;
            let l1 = low[i] as f32 * (1. - u) + low[i + 1] as f32 * u;
            out[j * n + i] = l0 * (1. - v) + l1 * v;
        }
    }
}

// Inverse compositional Lucas-Kanade, 7x7, fixed reference gradients.
fn lk(
    a: &[u8],
    b: &[u8],
    w: usize,
    x: f32,
    y: f32,
    mut dx: f32,
    mut dy: f32,
) -> Option<(f32, f32)> {
    let inside =
        |u: f32, v: f32| u >= 4. && v >= 4. && u < (w - 5) as f32 && v < (a.len() / w - 5) as f32;
    if !inside(x, y) {
        return None;
    }
    // 9x9 reference grid: the 7x7 patch plus one ring for central-difference gradients.
    let mut g = [0f32; 81];
    grid(a, w, x, y, 9, &mut g);
    let mut patch = [(0., 0., 0.); 49];
    let (mut xx, mut yy, mut xy) = (0., 0., 0.);
    for (j, t) in patch.iter_mut().enumerate() {
        let k = (j / 7 + 1) * 9 + j % 7 + 1;
        let gx = (g[k + 1] - g[k - 1]) * 0.5;
        let gy = (g[k + 9] - g[k - 9]) * 0.5;
        *t = (g[k], gx, gy);
        xx += gx * gx;
        yy += gy * gy;
        xy += gx * gy;
    }
    let det = xx * yy - xy * xy;
    if det < 200. * (xx + yy) + 1. {
        return None;
    }
    let mut s = [0f32; 49];
    for _ in 0..6 {
        let u = x + dx;
        let v = y + dy;
        if !inside(u, v) {
            return None;
        }
        grid(b, w, u, v, 7, &mut s);
        let (mut bx, mut by, mut err) = (0., 0., 0.);
        for (&(p, gx, gy), &q) in patch.iter().zip(s.iter()) {
            let diff = p - q;
            bx += diff * gx;
            by += diff * gy;
            err += diff.abs();
        }
        let sx = (yy * bx - xy * by) / det;
        let sy = (xx * by - xy * bx) / det;
        dx += sx.clamp(-1.6, 1.6);
        dy += sy.clamp(-1.6, 1.6);
        if sx * sx + sy * sy < 0.0025 {
            if err > 49. * 24. {
                return None;
            }
            break;
        }
    }
    if inside(x + dx, y + dy) {
        Some((dx, dy))
    } else {
        None
    }
}

fn inlier(f: Flow, m: Fit) -> bool {
    (f.dx - m.x + m.a * f.y).powi(2) + (f.dy - m.y - m.a * f.x).powi(2) < 1.15 * 1.15
}
fn robust(points: &[Flow], detected: usize) -> Fit {
    if points.len() < 6 {
        return Fit::default();
    }
    let mut best = Fit::default();
    let mut count = 0;
    let mut seed = 937u32;
    let mut pick = || {
        seed = seed.wrapping_mul(1664525).wrapping_add(1013904223);
        points[(seed >> 8) as usize % points.len()]
    };
    for _ in 0..64 {
        let p = pick();
        let q = pick();
        let x = q.x - p.x;
        let y = q.y - p.y;
        let d = x * x + y * y;
        if d < 400. {
            continue;
        }
        let a = (x * (q.dy - p.dy) - y * (q.dx - p.dx)) / d;
        if a.abs() > 0.10 {
            continue;
        }
        let m = Fit {
            x: p.dx + a * p.y,
            y: p.dy - a * p.x,
            a,
            q: 0.,
        };
        let n = points.iter().filter(|&&f| inlier(f, m)).count();
        if n > count {
            best = m;
            count = n;
        }
    }
    if count < 6 {
        return Fit::default();
    }
    let mut avg = Flow::default();
    let mut zones = 0u8;
    for &f in points.iter().filter(|&&f| inlier(f, best)) {
        avg.x += f.x;
        avg.y += f.y;
        avg.dx += f.dx;
        avg.dy += f.dy;
        zones |= 1 << ((f.x > 0.) as u8 + 2 * (f.y > 0.) as u8);
    }
    let n = count as f32;
    avg.x /= n;
    avg.y /= n;
    avg.dx /= n;
    avg.dy /= n;
    let (mut cross, mut power, mut error) = (0., 0., 0.);
    for &f in points.iter().filter(|&&f| inlier(f, best)) {
        let x = f.x - avg.x;
        let y = f.y - avg.y;
        cross += x * (f.dy - avg.dy) - y * (f.dx - avg.dx);
        power += x * x + y * y;
        error += (f.dx - best.x + best.a * f.y).abs() + (f.dy - best.y - best.a * f.x).abs();
    }
    if power < 150. * n || zones.count_ones() < 2 {
        return Fit::default();
    }
    let a = cross / power;
    let q =
        (n / detected.max(1) as f32) * (n / 14.).min(1.) * (zones.count_ones() as f32 / 3.).min(1.)
            / (1. + 0.35 * error / n);
    Fit {
        x: avg.dx + a * avg.y,
        y: avg.dy - a * avg.x,
        a,
        q,
    }
}

// Below this confidence the frame pair is searched again, starting from a coarse global shift.
const RETRY_Q: f32 = 0.6;
// Search radius on the half-size thumbnail (45 x 80). 10 px there is 20 px of the 90 px thumbnail.
const REACH: isize = 10;

// Stateless on purpose: a shift predicted from the previous frame is wrong exactly on a sudden jerk.
fn estimate(prev: &[u8], cur: &[u8], aspect: f32) -> Fit {
    let first = estimate_with(prev, cur, aspect, true);
    if first.q >= RETRY_Q {
        return first;
    }
    let Some(seed) = coarse_shift(prev, cur) else {
        return first;
    };
    let again = estimate_seeded(prev, cur, aspect, true, seed);
    if again.q > first.q {
        again
    } else {
        first
    }
}

// Integer translation with the lowest absolute difference between the half-size images, in full thumbnail pixels.
// None when no shift is clearly better than standing still.
fn coarse_shift(prev: &[u8], cur: &[u8]) -> Option<(f32, f32)> {
    let (mut a, mut b) = ([0u8; N], [0u8; N]);
    let (mut ah, mut bh) = ([0u8; N / 4], [0u8; N / 4]);
    gray(prev, &mut a, &mut ah);
    gray(cur, &mut b, &mut bh);
    let w = (W / 2) as isize;
    let cost = |sx: isize, sy: isize| -> u32 {
        let mut sum = 0;
        for y in (10..70).step_by(2) {
            for x in (10..35).step_by(2) {
                let p = ah[(y * w + x) as usize];
                let q = bh[((y + sy) * w + x + sx) as usize];
                sum += p.abs_diff(q) as u32;
            }
        }
        sum
    };
    let still = cost(0, 0);
    let (mut best, mut at) = (still, (0, 0));
    for sy in -REACH..=REACH {
        for sx in -REACH..=REACH {
            let c = cost(sx, sy);
            if c < best {
                best = c;
                at = (sx, sy);
            }
        }
    }
    if best * 5 >= still * 4 {
        return None;
    }
    // A large moving object can win in the centre. The camera moved only if the shift also explains the borders,
    // so blocks over the whole picture vote between the shift and standing still.
    let (mut yes, mut no) = (0, 0);
    for by in 0..8 {
        for bx in 0..5 {
            let (mut moved, mut stayed) = (0u32, 0u32);
            for y in (by * 10..by * 10 + 10).step_by(2) {
                for x in (bx * 9..bx * 9 + 9).step_by(2) {
                    let (u, v) = (x + at.0, y + at.1);
                    if u < 0 || u >= w || v < 0 || v >= (H / 2) as isize {
                        continue;
                    }
                    let p = ah[(y * w + x) as usize];
                    moved += p.abs_diff(bh[(v * w + u) as usize]) as u32;
                    stayed += p.abs_diff(bh[(y * w + x) as usize]) as u32;
                }
            }
            yes += (moved < stayed) as u32;
            no += (stayed < moved) as u32;
        }
    }
    (yes >= 3 * no && yes >= 8).then_some((2. * at.0 as f32, 2. * at.1 as f32))
}

// Strongest corner of one 11x17 cell. With `fast`, a pass over every other pixel runs first and
// the remaining pixels are scanned only when it found nothing, so the detection rate is the same.
fn best_corner(im: &[u8], x0: usize, y0: usize, fast: bool) -> (i32, usize) {
    let (mut score, mut pos) = (0, 0);
    let eval = |x: usize, y: usize, score: &mut i32, pos: &mut usize| {
        let i = y * W + x;
        let s = corner(im, i);
        if s > *score {
            *score = s;
            *pos = i;
        }
    };
    if fast {
        for y in (y0..y0 + 17).step_by(2) {
            for x in (x0..x0 + 11).step_by(2) {
                eval(x, y, &mut score, &mut pos);
            }
        }
        if score > 0 {
            return (score, pos);
        }
        for y in y0..y0 + 17 {
            for x in x0..x0 + 11 {
                if (y - y0) % 2 != 0 || (x - x0) % 2 != 0 {
                    eval(x, y, &mut score, &mut pos);
                }
            }
        }
    } else {
        for y in y0..y0 + 17 {
            for x in x0..x0 + 11 {
                eval(x, y, &mut score, &mut pos);
            }
        }
    }
    (score, pos)
}

fn estimate_with(prev: &[u8], cur: &[u8], aspect: f32, fast: bool) -> Fit {
    estimate_seeded(prev, cur, aspect, fast, (0., 0.))
}

// `seed` is the expected motion in thumbnail pixels, where Lucas-Kanade starts looking.
fn estimate_seeded(prev: &[u8], cur: &[u8], aspect: f32, fast: bool, seed: (f32, f32)) -> Fit {
    let (mut a, mut b) = ([0u8; N], [0u8; N]);
    let (mut ah, mut bh) = ([0u8; N / 4], [0u8; N / 4]);
    gray(prev, &mut a, &mut ah);
    gray(cur, &mut b, &mut bh);
    let mut pts = [Flow::default(); CAP];
    let (mut count, mut detected) = (0, 0);
    let scale = aspect * H as f32 / W as f32;
    for cy in 0..8 {
        for cx in 0..6 {
            let (score, pos) = best_corner(&a, 10 + cx * 11, 10 + cy * 17, fast);
            if score == 0 {
                continue;
            }
            detected += 1;
            let x = (pos % W) as f32;
            let y = (pos / W) as f32;
            let Some((u, v)) = lk(&ah, &bh, W / 2, (x - 0.5) * 0.5, (y - 0.5) * 0.5, seed.0 * 0.5, seed.1 * 0.5) else {
                continue;
            };
            let Some((dx, dy)) = lk(&a, &b, W, x, y, u * 2., v * 2.) else {
                continue;
            };
            let Some((rx, ry)) = lk(&b, &a, W, x + dx, y + dy, -dx, -dy) else {
                continue;
            };
            if (dx + rx).powi(2) + (dy + ry).powi(2) > 0.65 {
                continue;
            }
            pts[count] = Flow {
                x: (x - 44.5) * scale,
                y: y - 79.5,
                dx: dx * scale,
                dy,
            };
            count += 1;
        }
    }
    robust(&pts[..count], detected)
}

// Base zoom, maximum zoom, bandwidth (rad/s) and rotation limit (rad) per mode. Mode 4 is mode 2 with look-ahead.
fn mode_params(mode: i32) -> (f32, f32, f32, f32) {
    match mode {
        1 => (1.060, 1.11, 10.0, 0.026),
        3 => (1.16, 1.30, 3.6, 0.073),
        _ => (1.11, 1.21, 5.4, 0.050),
    }
}

// Correction (x, y, rotation) to a crop matrix. `zoom` keeps the slowly released zoom of the stream it belongs to.
fn compose_matrix(
    c: [f32; 3],
    zoom: &mut f32,
    aspect: f32,
    (base, maximum, _, limit): (f32, f32, f32, f32),
    alpha: f32,
    fx: &Fx,
) -> [f32; 6] {
    let c = [soft_dead(c[0], fx.dead[0]), soft_dead(c[1], fx.dead[1]), soft_dead(c[2], fx.dead[2])];
    let a = limit * (c[2] / limit).tanh();
    let (sn, cs) = a.sin_cos();
    let ex = cs.abs() + sn.abs() / aspect;
    let ey = cs.abs() + sn.abs() * aspect;
    let need = (ex / (1. - 2. * c[0].abs())).max(ey / (1. - 2. * c[1].abs()));
    let z = base.max(need.min(maximum)).max(*zoom - (*zoom - base) * alpha * 0.40);
    *zoom = z;
    let clamp = |v: f32, span: f32| {
        let m = (0.4995 - 0.5 * span / z).max(0.);
        if m < 1e-6 {
            0.
        } else {
            {
                // Preserve unit slope in the central 65% of available displacement.
                let knee = 0.65 * m;
                if v.abs() <= knee {
                    v
                } else {
                    v.signum() * (knee + (m - knee) * ((v.abs() - knee) / (m - knee)).tanh())
                }
            }
        }
    };
    fx.shear([cs / z, sn * aspect / z, -sn / (aspect * z), cs / z, clamp(c[0], ex), clamp(c[1], ey)])
}

// State: correction xyz, virtual speed xyz, velocity xy, zoom, confidence, current matrix (6).
fn step(f: Fit, state: &mut [f32; 16], aspect: f32, dt: f32, mode: i32, shake: f32, spin: f32) {
    step_tuned(f, state, aspect, dt, mode, shake, spin, 1.0);
}

// What the follower used this frame: the confidence-weighted motion and how much it let go of the smoothing for a
// pan (0..1; 1 for the whole frame when confidence is too low to trust). The look-ahead stream needs both to decide
// how far it can trust the future. The edge boost is left out on purpose: it fires on large wobble, not on pans,
// and gating on it made the vertical axis and the rotation rougher than the plain causal follower.
struct StepTrace {
    moved: [f32; 3],
    release: [f32; 3],
}

// `pan_scale` widens the pan-detection window: 1.0 is the original behaviour.
fn step_tuned(
    f: Fit,
    state: &mut [f32; 16],
    aspect: f32,
    dt: f32,
    mode: i32,
    shake: f32,
    spin: f32,
    pan_scale: f32,
) -> StepTrace {
    step_core(f, state, aspect, dt, mode, shake, spin, pan_scale, &Tune::live())
}

fn step_core(
    f: Fit,
    state: &mut [f32; 16],
    aspect: f32,
    dt: f32,
    mode: i32,
    shake: f32,
    spin: f32,
    pan_scale: f32,
    tune: &Tune,
) -> StepTrace {
    let dt = dt.clamp(0.008, 0.10);
    // Track the virtual camera with a critically damped second-order follower.
    // State 3..5 stores virtual camera speed. A step changes the displacement
    // immediately, but the output velocity only changes gradually.
    let params = mode_params(mode);
    let (_, maximum, omega, limit) = params;
    let mut confidence = f.q * (1. - 0.022 * shake).clamp(0.78, 1.);
    if tune.smooth_conf {
        // Quick to trust, slow to stop trusting. state[9] is the previous (filtered) confidence.
        let tau = if confidence > state[9] { 0.04 } else { 0.25 };
        confidence = state[9] + (confidence - state[9]) * (1. - (-dt / tau).exp());
    }
    let t = ((confidence - 0.12) / 0.27).clamp(0., 1.);
    let weight = t * t * (3. - 2. * t);
    let delta = [f.x / (H as f32 * aspect), f.y / H as f32, f.a];
    let alpha = 1. - (-dt / 0.18).exp();
    let mut trace = StepTrace { moved: [0.; 3], release: [1.; 3] };
    for i in 0..2 {
        state[6 + i] += alpha * (delta[i] * weight / dt - state[6 + i]);
    }
    for i in 0..3 {
        if confidence <= 0.12 {
            state[i] *= (-dt / tune.hold_tau).exp();
            state[i + 3] *= (-dt / 0.055).exp();
            continue;
        }
        let bound = if i == 2 {
            limit
        } else {
            0.5 * (1. - 1. / maximum)
        };
        let speed = if i == 2 {
            spin * 0.2
        } else {
            state[6 + i].abs()
        };
        let pan = ((speed - 0.14 * pan_scale) / (0.20 * pan_scale)).clamp(0., 1.);
        let error = state[i] + weight * delta[i];
        let edge = ((error.abs() / bound - 0.5) * 2.).clamp(0., 1.);
        let rate = omega * AXIS_GAIN[i] + 24. * pan * pan * (3. - 2. * pan) + 17. * edge * edge;
        // Exact solution of e'' + 2 rate e' + rate^2 e = 0 between samples.
        let h = (-rate * dt).exp();
        let b = rate * error - state[i + 3];
        state[i] = ((error + b * dt) * h).clamp(-bound, bound);
        state[i + 3] = ((state[i + 3] + rate * b * dt) * h).clamp(-2., 2.);
        trace.moved[i] = weight * delta[i];
        trace.release[i] = pan;
    }
    let zoom = state[8];
    let mut zoom = zoom;
    let fx = Fx::new(tune, mode, [trace.moved[0], trace.moved[1]]);
    let m = compose_matrix([state[0], state[1], state[2]], &mut zoom, aspect, params, alpha, &fx);
    state[8] = zoom;
    state[9] = confidence;
    state[10..16].copy_from_slice(&m);
    trace
}

// ---- Look-ahead stream -------------------------------------------------------------------------------------
// The recorder can hold a few frames back, so the follower's output for frame u + F is known when frame u is drawn.
// The correction for frame u is then the virtual camera at u + F brought back by the motion in between:
//     C(u) = E(u + F) - sum of the F frames of motion after u
// which cancels F frames of the follower's lag. While the follower lets go of the smoothing for a pan the virtual
// camera follows the real one and that formula would push the picture ahead of the camera, so
// the result is blended back to the plain causal correction E(u) by how much the window released it for a pan.
const LA_MAX: usize = 8;
const LA_RING: usize = LA_MAX + 1;
const LA_ENTRY: usize = 9; // correction xyz, motion xyz, release xyz
const LA_COUNT: usize = 16;
const LA_HEAD: usize = 17;
const LA_ZOOM: usize = 18;
const LA_BASE: usize = 19;
const LA_LEN: usize = LA_BASE + LA_ENTRY * LA_RING;
// The look-ahead stream tolerates slow pans without releasing the smoothing: the lag is mostly cancelled.
const LA_PAN: f32 = 2.2;
// Default look-ahead, in frames. On real walking footage 2 frames (67 ms) already gave the whole gain; more did
// not help and made the rotation worse (see Kitsu_Steady_2.2_CinemaMais.md).
#[cfg(test)]
const LOOK_FRAMES: usize = 2;

fn look_entry(la: &[f32; LA_LEN], back: usize) -> &[f32] {
    let idx = (la[LA_HEAD] as usize + LA_RING - back) % LA_RING;
    &la[LA_BASE + idx * LA_ENTRY..LA_BASE + (idx + 1) * LA_ENTRY]
}

fn look_push(la: &mut [f32; LA_LEN], e: [f32; 3], moved: [f32; 3], release: [f32; 3]) {
    let count = la[LA_COUNT] as usize;
    let next = if count == 0 { 0 } else { (la[LA_HEAD] as usize + 1) % LA_RING };
    let at = LA_BASE + next * LA_ENTRY;
    la[at..at + 3].copy_from_slice(&e);
    la[at + 3..at + 6].copy_from_slice(&moved);
    la[at + 6..at + 9].copy_from_slice(&release);
    la[LA_HEAD] = next as f32;
    la[LA_COUNT] = (count + 1).min(LA_RING) as f32;
}

// Correction for the frame `frames` back from the newest one, or None until enough frames were seen.
fn look_correction(la: &[f32; LA_LEN], mode: i32, frames: usize) -> Option<[f32; 3]> {
    if frames > LA_MAX || (la[LA_COUNT] as usize) < frames + 1 {
        return None;
    }
    let (_, maximum, _, limit) = mode_params(mode);
    let (newest, target) = (look_entry(la, 0), look_entry(la, frames));
    let mut c = [0f32; 3];
    for i in 0..3 {
        let bound = if i == 2 { limit } else { 0.5 * (1. - 1. / maximum) };
        let mut moved = 0.;
        for back in 0..frames {
            moved += look_entry(la, back)[3 + i];
        }
        let release = (0..=frames).fold(0f32, |m, back| m.max(look_entry(la, back)[6 + i]));
        let trust = (1. - release).clamp(0., 1.);
        let ahead = newest[i] - moved;
        c[i] = (trust * ahead + (1. - trust) * target[i]).clamp(-bound, bound);
    }
    Some(c)
}

// Runs the look-ahead follower on the same measurement the preview used and returns the crop matrix for the frame
// `frames` back from this one (None while the history fills up, i.e. the first `frames` frames of a recording).
fn look_step(
    f: Fit,
    la: &mut [f32; LA_LEN],
    aspect: f32,
    dt: f32,
    mode: i32,
    shake: f32,
    spin: f32,
    frames: usize,
) -> Option<[f32; 6]> {
    let mut st = [0f32; 16];
    st.copy_from_slice(&la[..16]);
    let trace = step_tuned(f, &mut st, aspect, dt, mode, shake, spin, LA_PAN);
    la[..16].copy_from_slice(&st);
    look_push(la, [st[0], st[1], st[2]], trace.moved, trace.release);
    let c = look_correction(la, mode, frames)?;
    let alpha = 1. - (-dt.clamp(0.008, 0.10) / 0.18).exp();
    let mut zoom = la[LA_ZOOM];
    // Velocity at the middle of the target frame u: average of the motion u-1 -> u and u -> u+1.
    let (before, after) = (look_entry(la, frames), look_entry(la, frames - 1));
    let v = [0.5 * (before[3] + after[3]), 0.5 * (before[4] + after[4])];
    let fx = Fx::new(&Tune::live(), mode, v);
    let m = compose_matrix(c, &mut zoom, aspect, mode_params(mode), alpha, &fx);
    la[LA_ZOOM] = zoom;
    Some(m)
}

#[cfg(not(test))]
mod bridge {
    use super::*;
    use jni::sys::{jboolean, JNI_FALSE, JNI_TRUE};
    use jni::{
        objects::{JByteBuffer, JClass, JFloatArray},
        JNIEnv,
    };
    #[no_mangle]
    pub extern "system" fn Java_com_example_procam_NativeCore_steadyVersion(
        _: JNIEnv,
        _: JClass,
    ) -> i32 {
        4
    }

    // Live tuning (library v4): rolling-shutter readout fraction, readout axis (0 x, 1 y), sign, dead-zone multiplier.
    #[no_mangle]
    pub extern "system" fn Java_com_example_procam_NativeCore_steadyTune(
        _: JNIEnv,
        _: JClass,
        rho: f32,
        axis: i32,
        sign: f32,
        dead: f32,
    ) -> jboolean {
        if !rho.is_finite() || !sign.is_finite() || !dead.is_finite() || !(0.0..=1.5).contains(&rho) || !(0.0..=4.0).contains(&dead) {
            return JNI_FALSE;
        }
        TUNE[0].store(rho.to_bits(), Ordering::Relaxed);
        TUNE[1].store(((axis != 0) as u32 as f32).to_bits(), Ordering::Relaxed);
        TUNE[2].store((if sign < 0. { -1.0f32 } else { 1.0 }).to_bits(), Ordering::Relaxed);
        TUNE[3].store(dead.to_bits(), Ordering::Relaxed);
        JNI_TRUE
    }

    #[no_mangle]
    pub extern "system" fn Java_com_example_procam_NativeCore_steadyStep(
        env: JNIEnv,
        _: JClass,
        prev: JByteBuffer,
        cur: JByteBuffer,
        state: JFloatArray,
        aspect: f32,
        dt: f32,
        mode: i32,
        shake: f32,
        spin: f32,
    ) -> jboolean {
        let run = || -> Option<()> {
            if !(0.4..=2.4).contains(&aspect)
                || !dt.is_finite()
                || !shake.is_finite()
                || !spin.is_finite()
                || env.get_array_length(&state).ok()? != 16
                || env.get_direct_buffer_capacity(&prev).ok()? < 4 * N
                || env.get_direct_buffer_capacity(&cur).ok()? < 4 * N
            {
                return None;
            }
            let mut s = [0f32; 16];
            env.get_float_array_region(&state, 0, &mut s).ok()?;
            if !s.iter().all(|x| x.is_finite()) {
                return None;
            }
            // Buffers owned by the GL thread, read only for this call.
            let f = if dt <= 0. || dt > 0.18 {
                s.fill(0.);
                Fit::default()
            } else {
                let a = env.get_direct_buffer_address(&prev).ok()?;
                let b = env.get_direct_buffer_address(&cur).ok()?;
                unsafe {
                    estimate(
                        std::slice::from_raw_parts(a, 4 * N),
                        std::slice::from_raw_parts(b, 4 * N),
                        aspect,
                    )
                }
            };
            step(f, &mut s, aspect, dt, mode, shake, spin);
            env.set_float_array_region(&state, 0, &s).ok()
        };
        if matches!(
            std::panic::catch_unwind(std::panic::AssertUnwindSafe(run)),
            Ok(Some(()))
        ) {
            JNI_TRUE
        } else {
            JNI_FALSE
        }
    }

    // Like steadyStep, plus the look-ahead stream. Returns 0 on failure, 1 when the preview state was updated but no
    // recorder matrix is ready yet, 2 when `matrix` holds the crop for the frame `frames` back from this one.
    #[no_mangle]
    pub extern "system" fn Java_com_example_procam_NativeCore_steadyStepLA(
        env: JNIEnv,
        _: JClass,
        prev: JByteBuffer,
        cur: JByteBuffer,
        state: JFloatArray,
        aspect: f32,
        dt: f32,
        mode: i32,
        shake: f32,
        spin: f32,
        look: JFloatArray,
        frames: i32,
        matrix: JFloatArray,
    ) -> i32 {
        let run = || -> Option<i32> {
            if !(0.4..=2.4).contains(&aspect)
                || !dt.is_finite()
                || !shake.is_finite()
                || !spin.is_finite()
                || !(1..=LA_MAX as i32).contains(&frames)
                || env.get_array_length(&state).ok()? != 16
                || env.get_array_length(&look).ok()? != LA_LEN as i32
                || env.get_array_length(&matrix).ok()? != 6
                || env.get_direct_buffer_capacity(&prev).ok()? < 4 * N
                || env.get_direct_buffer_capacity(&cur).ok()? < 4 * N
            {
                return None;
            }
            let mut s = [0f32; 16];
            let mut la = [0f32; LA_LEN];
            env.get_float_array_region(&state, 0, &mut s).ok()?;
            env.get_float_array_region(&look, 0, &mut la).ok()?;
            if !s.iter().chain(la.iter()).all(|x| x.is_finite()) {
                return None;
            }
            let f = if dt <= 0. || dt > 0.18 {
                s.fill(0.);
                la.fill(0.);
                Fit::default()
            } else {
                let a = env.get_direct_buffer_address(&prev).ok()?;
                let b = env.get_direct_buffer_address(&cur).ok()?;
                unsafe {
                    estimate(
                        std::slice::from_raw_parts(a, 4 * N),
                        std::slice::from_raw_parts(b, 4 * N),
                        aspect,
                    )
                }
            };
            step(f, &mut s, aspect, dt, mode, shake, spin);
            let ready = look_step(f, &mut la, aspect, dt, mode, shake, spin, frames as usize);
            env.set_float_array_region(&state, 0, &s).ok()?;
            env.set_float_array_region(&look, 0, &la).ok()?;
            match ready {
                Some(m) => {
                    env.set_float_array_region(&matrix, 0, &m).ok()?;
                    Some(2)
                }
                None => Some(1),
            }
        };
        match std::panic::catch_unwind(std::panic::AssertUnwindSafe(run)) {
            Ok(Some(v)) => v,
            _ => 0,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

fn step_ref(f: Fit, state: &mut [f32; 16], aspect: f32, dt: f32, mode: i32, shake: f32, spin: f32) {
    let dt = dt.clamp(0.008, 0.10);
    // Track the virtual camera with a critically damped second-order follower.
    // State 3..5 stores virtual camera speed. A step changes the displacement
    // immediately, but the output velocity only changes gradually.
    let (base, maximum, omega, limit) = match mode {
        1 => (1.060f32, 1.11f32, 10.0f32, 0.026f32),
        3 => (1.16, 1.30, 3.6, 0.073),
        _ => (1.11, 1.21, 5.4, 0.050),
    };
    let confidence = f.q * (1. - 0.022 * shake).clamp(0.78, 1.);
    let t = ((confidence - 0.12) / 0.27).clamp(0., 1.);
    let weight = t * t * (3. - 2. * t);
    let delta = [f.x / (H as f32 * aspect), f.y / H as f32, f.a];
    let alpha = 1. - (-dt / 0.18).exp();
    for i in 0..2 {
        state[6 + i] += alpha * (delta[i] * weight / dt - state[6 + i]);
    }
    for i in 0..3 {
        if confidence <= 0.12 {
            state[i] *= (-dt / 0.15).exp();
            state[i + 3] *= (-dt / 0.055).exp();
            continue;
        }
        let bound = if i == 2 {
            limit
        } else {
            0.5 * (1. - 1. / maximum)
        };
        let speed = if i == 2 {
            spin * 0.2
        } else {
            state[6 + i].abs()
        };
        let pan = ((speed - 0.14) / 0.20).clamp(0., 1.);
        let error = state[i] + weight * delta[i];
        let edge = ((error.abs() / bound - 0.5) * 2.).clamp(0., 1.);
        let rate = omega * AXIS_GAIN[i] + 24. * pan * pan * (3. - 2. * pan) + 17. * edge * edge;
        // Exact solution of e'' + 2 rate e' + rate^2 e = 0 between samples.
        let h = (-rate * dt).exp();
        let b = rate * error - state[i + 3];
        state[i] = ((error + b * dt) * h).clamp(-bound, bound);
        state[i + 3] = ((state[i + 3] + rate * b * dt) * h).clamp(-2., 2.);
    }
    let a = limit * (state[2] / limit).tanh();
    let (sn, cs) = a.sin_cos();
    let ex = cs.abs() + sn.abs() / aspect;
    let ey = cs.abs() + sn.abs() * aspect;
    let need = (ex / (1. - 2. * state[0].abs())).max(ey / (1. - 2. * state[1].abs()));
    let z = base
        .max(need.min(maximum))
        .max(state[8] - (state[8] - base) * alpha * 0.40);
    state[8] = z;
    state[9] = confidence;
    let clamp = |v: f32, span: f32| {
        let m = (0.4995 - 0.5 * span / z).max(0.);
        if m < 1e-6 {
            0.
        } else {
            {
                // Preserve unit slope in the central 65% of available displacement.
                let knee = 0.65 * m;
                if v.abs() <= knee {
                    v
                } else {
                    v.signum() * (knee + (m - knee) * ((v.abs() - knee) / (m - knee)).tanh())
                }
            }
        }
    };
    state[10] = cs / z;
    state[11] = sn * aspect / z;
    state[12] = -sn / (aspect * z);
    state[13] = cs / z;
    state[14] = clamp(state[0], ex);
    state[15] = clamp(state[1], ey);
}

    #[test]
    fn step_refactor_is_bit_exact() {
        // With the new tuning switched off (Tune::LEGACY) the follower must stay bit-identical to the original 2.2.
        let mut seed = 99u32;
        let mut rnd = |lo: f32, hi: f32| {
            seed = seed.wrapping_mul(1664525).wrapping_add(1013904223);
            lo + (hi - lo) * ((seed >> 8) as f32 / 16777216.)
        };
        let mut frames = 0;
        for mode in [1, 2, 3, 4] {
            let (mut a, mut b) = ([0f32; 16], [0f32; 16]);
            for i in 0..500 {
                let f = Fit { x: rnd(-9., 9.), y: rnd(-12., 12.), a: rnd(-0.03, 0.03), q: if i % 37 < 4 { rnd(0., 0.15) } else { rnd(0.2, 1.) } };
                let (dt, shake, spin) = (rnd(0.012, 0.09), rnd(0., 6.), rnd(-2., 2.));
                step_core(f, &mut a, 0.5625, dt, mode, shake, spin, 1.0, &Tune::LEGACY);
                step_ref(f, &mut b, 0.5625, dt, mode, shake, spin);
                for k in 0..16 {
                    assert_eq!(a[k].to_bits(), b[k].to_bits(), "mode {mode} frame {i} slot {k}");
                }
                frames += 1;
            }
        }
        println!("step: {frames} frames bit-exact against the original function");
    }

// FAST-9, one high-contrast corner per cell. Four cardinal samples reject flat areas.
fn corner_ref(im: &[u8], i: usize) -> i32 {
    let p = im[i] as i32;
    let ring = [
        i - 3 * W,
        i - 3 * W + 1,
        i - 2 * W + 2,
        i - W + 3,
        i + 3,
        i + W + 3,
        i + 2 * W + 2,
        i + 3 * W + 1,
        i + 3 * W,
        i + 3 * W - 1,
        i + 2 * W - 2,
        i + W - 3,
        i - 3,
        i - W - 3,
        i - 2 * W - 2,
        i - 3 * W - 1,
    ];
    let mut bright = 0;
    let mut dark = 0;
    for j in [0, 4, 8, 12] {
        let d = im[ring[j]] as i32 - p;
        bright += (d > 11) as i32;
        dark += (d < -11) as i32;
    }
    if bright < 2 && dark < 2 {
        return 0;
    }
    let (mut b, mut d, mut score) = (0u32, 0u32, 0);
    for (j, &k) in ring.iter().enumerate() {
        let v = im[k] as i32 - p;
        if v > 11 {
            b |= 1 << j;
        } else if v < -11 {
            d |= 1 << j;
        }
        score += v.abs();
    }
    for mask in [b, d] {
        let m = mask | (mask << 16);
        let two = m & (m >> 1);
        let four = two & (two >> 2);
        if four & (four >> 4) & (m >> 8) != 0 {
            return score;
        }
    }
    0
}

#[inline]
fn pixel_ref(im: &[u8], w: usize, x: f32, y: f32) -> f32 {
    let k = y as usize * w + x as usize;
    let u = x - x.floor();
    let v = y - y.floor();
    let line = |j: usize| im[j] as f32 * (1. - u) + im[j + 1] as f32 * u;
    line(k) * (1. - v) + line(k + w) * v
}

// Inverse compositional Lucas-Kanade, 7x7, fixed reference gradients.
fn lk_ref(
    a: &[u8],
    b: &[u8],
    w: usize,
    x: f32,
    y: f32,
    mut dx: f32,
    mut dy: f32,
) -> Option<(f32, f32)> {
    let inside =
        |u: f32, v: f32| u >= 4. && v >= 4. && u < (w - 5) as f32 && v < (a.len() / w - 5) as f32;
    if !inside(x, y) {
        return None;
    }
    let mut patch = [(0., 0., 0.); 49];
    let (mut xx, mut yy, mut xy) = (0., 0., 0.);
    for (j, t) in patch.iter_mut().enumerate() {
        let u = x + (j % 7) as f32 - 3.;
        let v = y + (j / 7) as f32 - 3.;
        let gx = (pixel_ref(a, w, u + 1., v) - pixel_ref(a, w, u - 1., v)) * 0.5;
        let gy = (pixel_ref(a, w, u, v + 1.) - pixel_ref(a, w, u, v - 1.)) * 0.5;
        *t = (pixel_ref(a, w, u, v), gx, gy);
        xx += gx * gx;
        yy += gy * gy;
        xy += gx * gy;
    }
    let det = xx * yy - xy * xy;
    if det < 200. * (xx + yy) + 1. {
        return None;
    }
    for _ in 0..6 {
        let u = x + dx;
        let v = y + dy;
        if !inside(u, v) {
            return None;
        }
        let (mut bx, mut by, mut err) = (0., 0., 0.);
        for (j, &(p, gx, gy)) in patch.iter().enumerate() {
            let diff = p - pixel_ref(b, w, u + (j % 7) as f32 - 3., v + (j / 7) as f32 - 3.);
            bx += diff * gx;
            by += diff * gy;
            err += diff.abs();
        }
        let sx = (yy * bx - xy * by) / det;
        let sy = (xx * by - xy * bx) / det;
        dx += sx.clamp(-1.6, 1.6);
        dy += sy.clamp(-1.6, 1.6);
        if sx * sx + sy * sy < 0.0025 {
            if err > 49. * 24. {
                return None;
            }
            break;
        }
    }
    if inside(x + dx, y + dy) {
        Some((dx, dy))
    } else {
        None
    }
}


    fn textured(seed: u32) -> Vec<u8> {
        // Blocky random texture with soft gradients: exercises corners, flat areas and failed tracks.
        let mut s = seed;
        let mut cell = vec![0f32; 24 * 40];
        for c in cell.iter_mut() {
            s = s.wrapping_mul(1664525).wrapping_add(1013904223);
            *c = (s >> 24) as f32;
        }
        let mut im = vec![0u8; N * 4];
        for j in 0..N {
            let (x, y) = ((j % W) as f32 / 4., (j / W) as f32 / 4.);
            let (cx, cy) = (x.floor() as usize, y.floor() as usize);
            let (u, v) = (x - x.floor(), y - y.floor());
            let g = |dx: usize, dy: usize| cell[(cy + dy).min(39) * 24 + (cx + dx).min(23)];
            let a = g(0, 0) * (1. - u) + g(1, 0) * u;
            let b = g(0, 1) * (1. - u) + g(1, 1) * u;
            let val = (a * (1. - v) + b * v) as u8;
            im[4 * j..4 * j + 4].fill(val);
        }
        im
    }
    fn luma(im: &[u8]) -> (Vec<u8>, Vec<u8>) {
        let (mut g, mut h) = ([0u8; N], [0u8; N / 4]);
        gray(im, &mut g, &mut h);
        (g.to_vec(), h.to_vec())
    }
    #[test]
    fn corner_matches_reference() {
        let imgs = [scene(0., 0., 0.), scene(2.5, -1.1, 0.03), textured(5), textured(99)];
        let mut checked = 0;
        let mut found = 0;
        for im in &imgs {
            let (g, _) = luma(im);
            for y in 3..H - 3 {
                for x in 3..W - 3 {
                    let i = y * W + x;
                    let (n, o) = (corner(&g, i), corner_ref(&g, i));
                    assert_eq!(n, o, "corner differs at ({x},{y})");
                    checked += 1;
                    found += (o > 0) as usize;
                }
            }
        }
        println!("corner: {checked} positions identical, {found} corners");
        assert!(found > 500);
    }
    #[test]
    fn lk_matches_reference() {
        let pairs = [
            (scene(0., 0., 0.), scene(1.3, -0.9, 0.01)),
            (scene(0., 0., 0.), scene(-2.1, 1.4, -0.02)),
            (textured(5), textured(5)),
            (textured(7), textured(8)),
        ];
        let (mut compared, mut flips, mut worst, mut total, mut over) = (0usize, 0usize, 0f32, 0f32, 0usize);
        for (pa, pb) in &pairs {
            let (a, ah) = luma(pa);
            let (b, bh) = luma(pb);
            for y in (6..H - 6).step_by(7) {
                for x in (6..W - 6).step_by(5) {
                    let (fx, fy) = (x as f32, y as f32);
                    let cases = [
                        (&a[..], &b[..], W, fx, fy, 1.5f32, -1.0f32),
                        (&a[..], &b[..], W, fx, fy, 0., 0.),
                        (&b[..], &a[..], W, fx + 0.6, fy - 0.4, -0.6, 0.4),
                        (&ah[..], &bh[..], W / 2, (fx - 0.5) * 0.5, (fy - 0.5) * 0.5, 0., 0.),
                    ];
                    for (p, q, w, cx, cy, ix, iy) in cases {
                        match (lk(p, q, w, cx, cy, ix, iy), lk_ref(p, q, w, cx, cy, ix, iy)) {
                            (Some(n), Some(o)) => {
                                let d = (n.0 - o.0).abs().max((n.1 - o.1).abs());
                                worst = worst.max(d);
                                total += d;
                                over += (d > 2e-3) as usize;
                                compared += 1;
                            }
                            (None, None) => {}
                            // A borderline reject can flip on float rounding; it must stay rare.
                            _ => flips += 1,
                        }
                    }
                }
            }
        }
        println!(
            "lk: {compared} tracks, mean diff {:.2e} px, worst {worst:.2e} px, >2e-3: {over}, accept/reject flips: {flips}",
            total / compared as f32
        );
        // Both versions stop when the update is below 0.05 px, so one extra iteration can differ by that much.
        assert!(compared > 300 && worst < 0.05 && total / (compared as f32) < 1e-3);
        assert!(flips * 100 < compared);
    }
    fn faded(mut im: Vec<u8>, k: f32) -> Vec<u8> {
        for v in im.iter_mut() {
            *v = (128. + (*v as f32 - 128.) * k) as u8;
        }
        im
    }
    #[test]
    fn fast_detection_keeps_accuracy() {
        // Compare the two-pass scan with the exhaustive scan against known motion, including
        // low-contrast scenes where few cells hold a corner.
        let mut seed = 12345u32;
        let mut rnd = |lo: f32, hi: f32| {
            seed = seed.wrapping_mul(1664525).wrapping_add(1013904223);
            lo + (hi - lo) * ((seed >> 8) as f32 / 16777216.)
        };
        for k in [1.0f32, 0.45, 0.25] {
            let (mut err_fast, mut err_full, mut ok_fast, mut ok_full, mut n) = (0f32, 0f32, 0, 0, 0);
            let (mut det_fast, mut det_full) = (0f32, 0f32);
            for _ in 0..120 {
                let (dx, dy, t) = (rnd(-3., 3.), rnd(-3., 3.), rnd(-0.03, 0.03));
                let a = faded(scene(0., 0., 0.), k);
                let b = faded(scene(dx, dy, t), k);
                for (fast, err, ok, det) in [(true, &mut err_fast, &mut ok_fast, &mut det_fast), (false, &mut err_full, &mut ok_full, &mut det_full)] {
                    let f = estimate_with(&a, &b, 0.5625, fast);
                    if f.q > 0.3 {
                        *ok += 1;
                        *err += (f.x - dx).abs().max((f.y - dy).abs());
                    }
                    *det += f.q;
                }
                n += 1;
            }
            let (mf, ml) = (err_fast / ok_fast.max(1) as f32, err_full / ok_full.max(1) as f32);
            println!(
                "contrast {k:.2}: valid fast {ok_fast}/{n} full {ok_full}/{n}; mean error fast {mf:.3} px full {ml:.3} px; mean q fast {:.3} full {:.3}",
                det_fast / n as f32,
                det_full / n as f32
            );
            assert!(ok_fast + 3 >= ok_full);
            assert!(mf < ml + 0.03 && mf < 0.2);
        }
    }
    // Real hand-held walking and panning, measured from an unstabilized phone video (dx, dy as fractions of the
    // frame, rotation in radians). Includes whip pans of up to ~3 frame widths per second.
    const REAL_PATH: &str = include_str!("../testdata/mao_andando.csv");
    fn real_path() -> Vec<Fit> {
        REAL_PATH
            .lines()
            .map(|l| {
                let v: Vec<f32> = l.split(',').map(|x| x.parse().unwrap()).collect();
                Fit { x: v[0] * 90., y: v[1] * 160., a: v[2], q: 1. }
            })
            .collect()
    }
    fn accel_ratio(out: &[f32], raw: &[f32]) -> f32 {
        let acc = |v: &[f32]| {
            let n = v.len() - 2;
            ((30..n).map(|i| (v[i + 2] - 2. * v[i + 1] + v[i]).powi(2)).sum::<f32>() / (n - 30) as f32).sqrt()
        };
        acc(out) / acc(raw)
    }
    // Runs the preview follower (original pan window) and the look-ahead stream over a path.
    // Returns, per axis, the raw path, the preview correction, and the look-ahead correction for ready frames.
    struct Replay {
        raw: Vec<[f32; 3]>,
        preview: Vec<[f32; 3]>,
        look: Vec<[f32; 3]>,
        first: usize,
    }
    fn replay(path: &[Fit], mode: i32, frames: usize) -> Replay {
        let (mut st, mut la) = ([0f32; 16], [0f32; LA_LEN]);
        let (mut raw, mut preview, mut look) = (vec![], vec![], vec![]);
        let mut acc = [0f32; 3];
        let mut first = 0;
        for (i, f) in path.iter().enumerate() {
            let dt = 1. / 29.94;
            step(*f, &mut st, 0.5625, dt, mode, 0., 0.);
            let mut ls = [0f32; 16];
            ls.copy_from_slice(&la[..16]);
            let tr = step_tuned(*f, &mut ls, 0.5625, dt, mode, 0., 0., LA_PAN);
            la[..16].copy_from_slice(&ls);
            look_push(&mut la, [ls[0], ls[1], ls[2]], tr.moved, tr.release);
            for k in 0..3 {
                acc[k] += tr.moved[k];
            }
            raw.push(acc);
            preview.push([st[0], st[1], st[2]]);
            if let Some(c) = look_correction(&la, mode, frames) {
                if look.is_empty() {
                    first = i - frames;
                }
                look.push(c);
            }
        }
        Replay { raw, preview, look, first }
    }
    fn over_margin(c: &[[f32; 3]], axis: usize, margin: f32) -> f32 {
        100. * c.iter().filter(|v| v[axis].abs() > margin).count() as f32 / c.len() as f32
    }
    #[test]
    fn look_state_size_matches_kotlin() {
        // SteadyGl.LOOK_LEN in Steady.kt and the array length the JNI function checks must agree.
        assert_eq!(LA_LEN, 100);
    }
    #[test]
    fn look_ring_wraps_and_indexes() {
        let mut la = [0f32; LA_LEN];
        for k in 1..=13 {
            look_push(&mut la, [k as f32, 0., 0.], [0.; 3], [0.; 3]);
        }
        for back in 0..=LA_MAX {
            assert_eq!(look_entry(&la, back)[0], (13 - back) as f32, "back {back}");
        }
        assert_eq!(la[LA_COUNT] as usize, LA_RING);
        assert!(look_correction(&la, 2, LA_MAX + 1).is_none());
    }
    #[test]
    fn look_zero_frames_is_the_causal_correction() {
        // With no look-ahead and the original pan window, the stream must reproduce the preview correction.
        let (mut st, mut la) = ([0f32; 16], [0f32; LA_LEN]);
        for f in real_path().iter().take(300) {
            let tr = step_tuned(*f, &mut st, 0.5625, 1. / 29.94, 2, 0., 0., 1.0);
            look_push(&mut la, [st[0], st[1], st[2]], tr.moved, tr.release);
            let c = look_correction(&la, 2, 0).unwrap();
            for k in 0..3 {
                assert!((c[k] - st[k]).abs() < 1e-6, "axis {k}: {} vs {}", c[k], st[k]);
            }
        }
    }
    #[test]
    fn look_waits_for_history() {
        let (mut la, f) = ([0f32; LA_LEN], Fit { x: 0.2, y: 0.1, a: 0., q: 1. });
        let mut ready = vec![];
        for _ in 0..8 {
            ready.push(look_step(f, &mut la, 0.5625, 1. / 30., 2, 0., 0., LOOK_FRAMES).is_some());
        }
        assert_eq!(ready, [false, false, true, true, true, true, true, true]);
    }
    #[test]
    fn look_cancels_lag_on_a_slow_pan() {
        // A pan below the release threshold: the causal correction carries the follower's lag, the look-ahead
        // one has about four frames less of it.
        let f = Fit { x: 0.10 * 90. / 29.94, y: 0., a: 0., q: 1. };
        let r = replay(&vec![f; 240], 2, LOOK_FRAMES);
        let (causal, ahead) = (r.preview[200][0].abs(), r.look[200 - r.first][0].abs());
        println!("slow pan lag: causal {:.4}  look-ahead {:.4}", causal, ahead);
        assert!(causal > 0.01 && ahead < 0.9 * causal);
    }
    #[test]
    fn look_on_real_walk_keeps_jitter_low_and_crop_small() {
        let path = real_path();
        let r = replay(&path, 2, LOOK_FRAMES);
        let (base, bound) = (0.5 * (1. - 1. / 1.11), 0.5 * (1. - 1. / 1.21));
        let n = r.look.len();
        let causal = &r.preview[r.first..r.first + n];
        let raw: Vec<[f32; 3]> = r.raw[r.first..r.first + n].to_vec();
        for (name, axis) in [("x", 0), ("y", 1), ("rot", 2)] {
            let rawv: Vec<f32> = raw.iter().map(|v| v[axis]).collect();
            let outl: Vec<f32> = (0..n).map(|i| raw[i][axis] - r.look[i][axis]).collect();
            let outc: Vec<f32> = (0..n).map(|i| raw[i][axis] - causal[i][axis]).collect();
            println!(
                "{name}: accel ratio causal {:.2} look-ahead {:.2} | time over crop margin causal {:.1}% look-ahead {:.1}% | max |C| causal {:.3} look-ahead {:.3}",
                accel_ratio(&outc, &rawv),
                accel_ratio(&outl, &rawv),
                over_margin(causal, axis, if axis == 2 { 0.03 } else { base }),
                over_margin(&r.look, axis, if axis == 2 { 0.03 } else { base }),
                causal.iter().map(|v| v[axis].abs()).fold(0., f32::max),
                r.look.iter().map(|v| v[axis].abs()).fold(0., f32::max)
            );
        }
        // Compared with the plain causal follower: the vertical axis gets clearly smoother and uses less crop,
        // the horizontal one (dominated by whip pans) and the rotation must not get worse.
        let ratio = |axis: usize, c: &[[f32; 3]]| {
            let rawv: Vec<f32> = raw.iter().map(|v| v[axis]).collect();
            let out: Vec<f32> = (0..n).map(|i| raw[i][axis] - c[i][axis]).collect();
            accel_ratio(&out, &rawv)
        };
        assert!(ratio(1, &r.look) < 0.75 * ratio(1, causal), "vertical not smoother");
        for axis in 0..3 {
            let margin = if axis == 2 { 0.03 } else { base };
            assert!(ratio(axis, &r.look) <= ratio(axis, causal) + 0.03, "axis {axis} rougher");
            assert!(over_margin(&r.look, axis, margin) <= over_margin(causal, axis, margin) + 0.5, "axis {axis} uses more crop");
        }
        // Never beyond the crop limit, and no jump larger than the preview ever makes.
        for axis in 0..2 {
            assert!(r.look.iter().all(|v| v[axis].abs() <= bound + 1e-6));
            let jump = |c: &[[f32; 3]]| c.windows(2).map(|w| (w[1][axis] - w[0][axis]).abs()).fold(0., f32::max);
            assert!(jump(&r.look) <= 1.5 * jump(causal) + 0.01, "axis {axis}: {} vs {}", jump(&r.look), jump(causal));
        }
    }
    #[test]
    fn vertical_axis_is_smoother() {
        // Same jitter on both axes: the vertical path (AXIS_GAIN 0.85) must come out smoother.
        let mut s = [0f32; 16];
        let (mut raw, mut ox, mut oy) = (vec![], vec![], vec![]);
        let mut prev = 0f32;
        for i in 0..600 {
            let t = i as f32 / 30.;
            let r = 0.008 * (6.28 * 1.9 * t + 1.).sin() + 0.006 * (6.28 * 2.7 * t).sin();
            let d = r - prev;
            prev = r;
            step(Fit { x: d * 90., y: d * 160., a: 0., q: 1. }, &mut s, 0.5625, 1. / 30., 2, 0., 0.);
            raw.push(r);
            ox.push(r - s[0]);
            oy.push(r - s[1]);
        }
        let acc = |v: &[f32]| {
            let n = v.len() - 2;
            ((60..n).map(|i| (v[i + 2] - 2. * v[i + 1] + v[i]).powi(2)).sum::<f32>() / (n - 60) as f32).sqrt()
        };
        let (ax, ay) = (acc(&ox) / acc(&raw), acc(&oy) / acc(&raw));
        println!("residual acceleration ratio: x {ax:.3}  y {ay:.3}  (y/x {:.3})", ay / ax);
        assert!(ay < ax * 0.95 && ax < 0.3);
    }
    fn scene(dx: f32, dy: f32, a: f32) -> Vec<u8> {
        let mut im = vec![0; N * 4];
        for j in 0..N {
            let x = (j % W) as f32 - 44.5 - dx;
            let y = (j / W) as f32 - 79.5 - dy;
            let u = x * a.cos() + y * a.sin();
            let v = y * a.cos() - x * a.sin();
            let val = (128.
                + 41. * (u * 0.63 + v * 0.23).sin()
                + 37. * (v * 0.86 - u * 0.33).cos()
                + 27. * (u * 0.15 - v * 0.34).sin()
                + 20. * (u * 1.1 + v * 0.82).cos()) as u8;
            im[4 * j..4 * j + 4].fill(val);
        }
        im
    }
    #[test]
    fn accuracy() {
        let a = scene(0., 0., 0.);
        for (x, y, t) in [
            (0., 0., 0.),
            (1.4, -0.8, 0.),
            (-1., 1.7, 0.018),
            (0.25, -0.5, -0.012),
        ] {
            let f = estimate(&a, &scene(x, y, t), 0.5625);
            println!("{f:?}");
            assert!(
                f.q > 0.4
                    && (f.x - x).abs() < 0.25
                    && (f.y - y).abs() < 0.25
                    && (f.a - t).abs() < 0.004
            );
        }
    }
    #[test]
    fn moving_foreground() {
        let mut pts = [Flow::default(); 48];
        for (i, p) in pts.iter_mut().enumerate() {
            p.x = (i % 6) as f32 * 14. - 35.;
            p.y = (i / 6) as f32 * 19. - 66.;
            p.dx = if i % 3 == 0 { -6. } else { 2. - 0.012 * p.y };
            p.dy = 1. + 0.012 * p.x;
        }
        let f = robust(&pts, 48);
        assert!((f.x - 2.).abs() < 0.01 && (f.y - 1.).abs() < 0.01 && (f.a - 0.012).abs() < 0.001);
    }
    #[test]
    fn corners() {
        for ar in [0.4, 0.5625, 0.75, 1., 1.78, 2.4] {
            for mode in 1..=3 {
                let mut s = [0.; 16];
                for i in 0..1500 {
                    let x = i as f32;
                    step(
                        Fit {
                            x: 8. * (x * 0.27).sin(),
                            y: 9. * (x * 0.43).cos(),
                            a: 0.08 * (x * 0.44).sin(),
                            q: 1.,
                        },
                        &mut s,
                        ar,
                        0.033,
                        mode,
                        0.,
                        0.,
                    );
                    for u in [-0.5, 0.5] {
                        for v in [-0.5, 0.5] {
                            assert!((s[10] * u + s[12] * v + s[14]).abs() <= 0.5);
                            assert!((s[11] * u + s[13] * v + s[15]).abs() <= 0.5);
                        }
                    }
                }
            }
        }
    }
    // ---- Dead zone, confidence filter, hold and rolling-shutter shear ----------------------------------------
    const ASPECT: f32 = 0.5625;
    // Camera path in frame fractions -> the measurement the estimator would give for each frame step.
    fn fit_for(dx: f32, dy: f32, q: f32) -> Fit {
        Fit { x: dx * H as f32 * ASPECT, y: dy * H as f32, a: 0., q }
    }
    // Sum of |change| of the picture offset the stabilizer applies, in frame fractions: the motion it adds itself.
    fn added_motion(path: &[[f32; 2]], q: impl Fn(usize) -> f32, mode: i32, tune: &Tune) -> f32 {
        let mut st = [0f32; 16];
        let (mut prev, mut total) = ([0f32; 2], 0.);
        for (i, d) in path.iter().enumerate() {
            step_core(fit_for(d[0], d[1], q(i)), &mut st, ASPECT, 1. / 30., mode, 0., 0., 1.0, tune);
            total += (st[14] - prev[0]).abs() + (st[15] - prev[1]).abs();
            prev = [st[14], st[15]];
        }
        total
    }
    fn tremor(amp: f32, frames: usize) -> Vec<[f32; 2]> {
        // Hand tremor: a few hertz, frame-to-frame steps of a small oscillation, no net movement.
        let pos = |i: usize, ph: f32| amp * ((i as f32 / 30.) * 2. * std::f32::consts::PI * 2.3 + ph).sin();
        (1..frames).map(|i| [pos(i, 0.) - pos(i - 1, 0.), pos(i, 1.7) - pos(i - 1, 1.7)]).collect()
    }
    #[test]
    fn dead_zone_is_continuous_and_vanishes_near_zero() {
        let d = 0.0018;
        assert_eq!(soft_dead(0., d), 0.);
        assert!(soft_dead(0.1 * d, d).abs() < 0.0011 * d);
        let mut last = 0.;
        for i in 1..4000 {
            let c = i as f32 * 0.00001;
            let o = soft_dead(c, d);
            assert!(o > last && o < c, "monotonic and never above the input at {c}");
            assert!((o - last) < 1.5e-5, "no step at {c}");
            last = o;
        }
        assert!((soft_dead(0.04, d) - 0.04).abs() < 0.0001, "large offsets are barely touched");
        assert_eq!(soft_dead(-0.01, d), -soft_dead(0.01, d));
    }
    #[test]
    fn still_camera_micro_tremor_is_not_chased() {
        let path = tremor(0.0006, 240);
        for mode in [1, 2, 3] {
            let old = added_motion(&path, |_| 0.8, mode, &Tune::LEGACY);
            let new = added_motion(&path, |_| 0.8, mode, &Tune { dead: 1., ..Tune::LEGACY });
            println!("mode {mode}: motion added by the stabilizer, legacy {old:.4} -> dead zone {new:.4}");
            assert!(new < 0.4 * old, "mode {mode}: {new} vs {old}");
        }
    }
    #[test]
    fn dead_zone_leaves_real_shake_corrected() {
        // 1.2% peak-to-peak walking-like shake must still be stabilized almost as before.
        let path = tremor(0.006, 240);
        let (mut a, mut b) = ([0f32; 16], [0f32; 16]);
        let new_t = Tune { dead: 1., ..Tune::LEGACY };
        let (mut ea, mut eb, mut er, mut raw) = (0f32, 0f32, 0f32, [0f32; 2]);
        for d in &path {
            step_core(fit_for(d[0], d[1], 0.8), &mut a, ASPECT, 1. / 30., 2, 0., 0., 1., &Tune::LEGACY);
            step_core(fit_for(d[0], d[1], 0.8), &mut b, ASPECT, 1. / 30., 2, 0., 0., 1., &new_t);
            raw[0] += d[0];
            raw[1] += d[1];
            er += raw[0].abs() + raw[1].abs();
            // What the viewer sees: camera path minus the offset the crop follows it with.
            ea += (raw[0] - a[14]).abs() + (raw[1] - a[15]).abs();
            eb += (raw[0] - b[14]).abs() + (raw[1] - b[15]).abs();
        }
        println!("residual shake, legacy {ea:.3} vs dead zone {eb:.3} (unstabilized {er:.3})");
        assert!(eb < 1.25 * ea && eb < 0.9 * er);
    }
    #[test]
    fn confidence_flicker_does_not_make_the_picture_jump() {
        // Slow steady drift while the tracking quality flips across the weight threshold every frame.
        let path: Vec<[f32; 2]> = (0..180).map(|_| [0.0004, 0.0]).collect();
        let flick = |i: usize| if i % 2 == 0 { 0.17 } else { 0.38 };
        let old = added_motion(&path, flick, 2, &Tune::LEGACY);
        let new = added_motion(&path, flick, 2, &Tune { smooth_conf: true, ..Tune::LEGACY });
        println!("flicker: legacy {old:.4} -> filtered {new:.4}");
        assert!(new < 0.6 * old);
    }
    #[test]
    fn lost_tracking_relaxes_slowly() {
        let lost = Fit::default();
        for (tune, lo, hi) in [(Tune::LEGACY, 0., 0.35), (Tune { hold_tau: 0.45, ..Tune::LEGACY }, 0.6, 1.)] {
            let mut s = [0f32; 16];
            s[0] = 0.03;
            s[9] = 0.0;
            for _ in 0..6 {
                step_core(lost, &mut s, ASPECT, 1. / 30., 2, 0., 0., 1., &tune);
            }
            let kept = s[0] / 0.03;
            assert!(kept >= lo && kept <= hi, "kept {kept}");
        }
    }
    #[test]
    fn shear_is_identity_when_off_and_affine_when_on() {
        let m = [1.02f32, 0.01, -0.01, 1.02, 0.013, -0.007];
        let off = Fx::new(&Tune::LEGACY, 2, [0.02, 0.01]);
        assert_eq!(off.shear(m).map(f32::to_bits), m.map(f32::to_bits));
        // Readout along y: a pan of +1% per frame displaces the row at the bottom by rho * 1% / 2.
        let t = Tune { rho: 0.6, axis: 1, sign: 1., ..Tune::LEGACY };
        let fx = Fx::new(&t, 2, [0.01, 0.0]);
        let r = fx.shear([1., 0., 0., 1., 0., 0.]);
        let k = 0.6 * Fx::new(&t, 2, [0.01, 0.]).v[0] / 0.6; // v after the small dead zone on the velocity
        assert!((r[2] - 0.6 * k).abs() < 1e-6 && r[0] == 1. && r[3] == 1.);
        let src_x = |y: f32| r[0] * 0. + r[2] * (y - 0.5) + 0.5; // x sampled for the output column x = 0.5
        assert!(src_x(1.0) > src_x(0.0), "rows further down are displaced further");
        // Readout along x: vertical camera motion shears y with x, horizontal motion scales x.
        let t = Tune { rho: 0.6, axis: 0, sign: -1., ..Tune::LEGACY };
        let r = Fx::new(&t, 2, [0.01, -0.01]).shear([1., 0., 0., 1., 0., 0.]);
        assert!(r[0] < 1. && r[1] > 0. && r[2] == 0. && r[3] == 1.);
    }
    #[test]
    fn shear_straightens_a_rolling_shutter_pan() {
        // A vertical edge pans right at 1.2% of the frame per frame. Rows are read top to bottom (axis 1), so the edge
        // seen in the image leans: x_seen(y) = x0 + rho * v * (y - 0.5). Sampling with the shear must undo the lean.
        let (rho, v, x0) = (0.7f32, 0.012f32, 0.5f32);
        let seen = |y: f32| x0 + rho * v * (y - 0.5);
        let t = Tune { rho, axis: 1, sign: 1., ..Tune::LEGACY };
        let fx = Fx::new(&t, 2, [v, 0.]);
        let vv = fx.v[0];
        let m = fx.shear([1., 0., 0., 1., 0., 0.]);
        let mut worst_before = 0f32;
        let mut worst_after = 0f32;
        for i in 0..=10 {
            let y = i as f32 / 10.;
            // output column that should show the edge: where sampling lands on the seen edge
            let src = |x: f32| 0.5 + m[0] * (x - 0.5) + m[2] * (y - 0.5);
            let col = x0 + (seen(y) - src(x0));
            worst_before = worst_before.max((seen(y) - x0).abs());
            worst_after = worst_after.max((src(col) - seen(y)).abs());
        }
        println!("lean across the frame: {:.4} before, shear coefficient {:.4}", worst_before, vv * rho);
        assert!(worst_before > 0.004);
        assert!(worst_after < 1e-5);
    }

    #[test]
    fn dark_recovery() {
        let a = vec![4; 4 * N];
        let f = estimate(&a, &a, 0.5625);
        assert_eq!(f.q, 0.);
        let mut s = [0.; 16];
        s[0] = 0.034;
        s[2] = 0.05;
        // Relaxes with tau 0.45 s (was 0.15 s, which snapped the picture back): centred again within 3 s.
        for _ in 0..90 {
            step(f, &mut s, 0.5625, 1. / 30., 2, 0., 0.);
        }
        assert!(s[14].abs() < 0.0001 && s[2].abs() < 0.0001);
    }
    #[test]
    fn jitter_and_pan() {
        let mut s = [0.; 16];
        let (mut sum, mut raw) = (0., 0.);
        for i in 0..180 {
            let x = if i % 2 == 0 { 1. } else { -1. };
            let f = Fit {
                x: 2. * x,
                q: 1.,
                ..Fit::default()
            };
            step(f, &mut s, 0.5625, 1. / 30., 2, 0., 0.);
            if i > 30 {
                sum += (x - 90. * s[14]).powi(2);
                raw += x * x;
            }
        }
        println!("residual RMS ratio {}", (sum / raw).sqrt());
        assert!(sum < raw * 0.15);
        for _ in 0..60 {
            step(
                Fit {
                    x: 1.,
                    q: 1.,
                    ..Fit::default()
                },
                &mut s,
                0.5625,
                1. / 30.,
                2,
                0.,
                0.,
            );
        }
        assert!(s[14].abs() < 0.025);
    }
    #[test]
    fn stride_at_variable_cadence() {
        for mode in [2, 3] {
            let mut s = [0.; 16];
            let (mut t, mut last, mut raw, mut residual) = (0f32, 0f32, 0f32, 0f32);
            for i in 0..240 {
                let dt = if i % 9 == 0 { 2. / 30. } else { 1. / 30. };
                t += dt;
                let pos = 2.8 * (t * 12.).sin();
                step(
                    Fit {
                        y: pos - last,
                        q: 0.62,
                        ..Fit::default()
                    },
                    &mut s,
                    0.5625,
                    dt,
                    mode,
                    2.,
                    0.,
                );
                last = pos;
                if i > 20 {
                    raw += pos * pos;
                    residual += (pos - 160. * s[15]).powi(2);
                }
            }
            assert!(
                residual < raw * 0.65,
                "mode {} residual {}",
                mode,
                residual / raw
            );
        }
    }
    #[test]
    fn pan_then_stop() {
        let mut s = [0.; 16];
        for i in 0..150 {
            let f = Fit {
                x: if i < 60 { 2. } else { 0. },
                q: 0.70,
                ..Fit::default()
            };
            step(f, &mut s, 0.5625, 1. / 30., 3, 0., 0.);
            assert!(s.iter().all(|v| v.is_finite()));
        }
        assert!(s[14].abs() < 0.0001);
    }
    #[test]
    fn benchmark() {
        let a = scene(0., 0., 0.);
        let b = scene(1., -1., 0.01);
        let start = std::time::Instant::now();
        for _ in 0..300 {
            std::hint::black_box(estimate(&a, &b, 0.5625));
        }
        println!("host mean {:?}", start.elapsed() / 300);
        // Other textures: blocky noise, and the same scene at 25% contrast (few strong corners).
        let sets = [
            ("blocos", textured(5), textured(5)),
            ("contraste 25%", faded(scene(0., 0., 0.), 0.25), faded(scene(1., -1., 0.01), 0.25)),
        ];
        for (name, p, q) in &sets {
            for fast in [false, true] {
                let t = std::time::Instant::now();
                for _ in 0..300 {
                    std::hint::black_box(estimate_with(p, q, 0.5625, fast));
                }
                println!("host {name}: varredura {} {:?}", if fast { "em 2 passadas" } else { "completa     " }, t.elapsed() / 300);
            }
        }
    }
}

#[cfg(test)]
mod fast_motion {
    use super::*;
    fn hash(x: i32, y: i32, s: u32) -> f32 {
        let mut n = (x as u32).wrapping_mul(374761393) ^ (y as u32).wrapping_mul(668265263) ^ s.wrapping_mul(2246822519);
        n = (n ^ (n >> 13)).wrapping_mul(1274126177);
        ((n ^ (n >> 16)) & 255) as f32
    }
    fn noise(x: f32, y: f32, c: f32, s: u32) -> f32 {
        let (x, y) = (x / c, y / c);
        let (ix, iy) = (x.floor() as i32, y.floor() as i32);
        let (u, v) = (x - ix as f32, y - iy as f32);
        let a = hash(ix, iy, s) * (1. - u) + hash(ix + 1, iy, s) * u;
        let b = hash(ix, iy + 1, s) * (1. - u) + hash(ix + 1, iy + 1, s) * u;
        a * (1. - v) + b * v
    }
    fn tex(x: f32, y: f32, s: u32) -> f32 {
        0.55 * noise(x, y, 4., s) + 0.45 * noise(x, y, 11., s + 7)
    }
    // `blur` averages samples along the motion, like a long exposure.
    fn img(dx: f32, dy: f32, a: f32, s: u32, blur: f32) -> Vec<u8> {
        let mut im = vec![0; N * 4];
        for j in 0..N {
            let x = (j % W) as f32 - 44.5 - dx;
            let y = (j / W) as f32 - 79.5 - dy;
            let mut v = 0.;
            for k in 0..5 {
                let t = blur * (k as f32 / 4. - 0.5);
                let (px, py) = (x + t * dx, y + t * dy);
                v += tex(px * a.cos() + py * a.sin(), py * a.cos() - px * a.sin(), s);
            }
            im[4 * j..4 * j + 4].fill((v / 5.) as u8);
        }
        im
    }
    const ASP: f32 = 0.5625;
    fn count(dx: f32, dy: f32, a: f32, blur: f32) -> (u32, u32) {
        let (mut old, mut new) = (0, 0);
        for s in 0..40u32 {
            let p = img(0., 0., 0., s * 31 + 1, 0.);
            let c = img(dx, dy, a, s * 31 + 1, blur);
            let ok = |f: Fit| f.q > 0.39 && (f.x - dx).abs() < 0.5 && (f.y - dy).abs() < 0.5;
            old += ok(estimate_with(&p, &c, ASP, true)) as u32;
            new += ok(estimate(&p, &c, ASP)) as u32;
        }
        (old, new)
    }
    #[test]
    fn sudden_jerks() {
        for (name, dx, dy, a, blur) in [
            ("parado->8px x", 8., 0., 0., 0.), ("parado->10px x", 10., 0., 0., 0.),
            ("-10px x", -10., 0., 0., 0.), ("14px x", 14., 0., 0., 0.), ("18px x", 18., 0., 0., 0.),
            ("24px x (alem do raio)", 24., 0., 0., 0.), ("12px y", 0., 12., 0., 0.),
            ("diagonal 10,-12", 10., -12., 0., 0.), ("12px + giro 2 graus", 12., 3., 0.035, 0.),
            ("10px borrado 50%", 10., 0., 0., 0.5), ("14px borrado 50%", 14., 0., 0., 0.5),
        ] {
            let (old, new) = count(dx, dy, a, blur);
            println!("{name}: {old}/40 -> {new}/40");
            assert!(new >= old);
        }
    }
    // Foreground moving over a still background: how often does the estimate follow the foreground?
    #[test]
    fn foreground_capture() {
        for (share, d) in [(35, 10.), (50, 10.), (65, 10.), (65, 3.)] {
            let (mut old, mut new) = (0, 0);
            for s in 0..40u32 {
                let p = img(0., 0., 0., s * 31 + 1, 0.);
                let mut p2 = p.clone();
                let mut c = p.clone();
                let cols = W * share / 100;
                for y in 0..H {
                    for x in 0..cols {
                        let i = 4 * (y * W + x + (W - cols) / 2);
                        let (fx, fy) = (x as f32, y as f32);
                        p2[i..i + 4].fill(tex(fx, fy, s + 900) as u8);
                        c[i..i + 4].fill(tex(fx - d, fy, s + 900) as u8);
                    }
                }
                let follows = |f: Fit| f.q > 0.25 && (f.x - d).abs() < 1.;
                old += follows(estimate_with(&p2, &c, ASP, true)) as u32;
                new += follows(estimate(&p2, &c, ASP)) as u32;
            }
            println!("primeiro plano {share}% a {d}px, seguiu o objeto: {old}/40 -> {new}/40");
            assert!(new <= old + 2);
        }
    }
    #[test]
    fn unrelated_frames_stay_untrusted() {
        for s in 0..40u32 {
            let f = estimate(&img(0., 0., 0., s, 0.), &img(0., 0., 0., s + 5000, 0.), ASP);
            assert!(f.q < 0.25, "{f:?}");
        }
    }
    #[test]
    #[ignore]
    fn cost() {
        for (n, d) in [("caminho normal", 2.), ("com nova busca", 14.)] {
            let (p, c) = (img(0., 0., 0., 3, 0.), img(d, 0., 0., 3, 0.));
            let t = std::time::Instant::now();
            for _ in 0..2000 {
                std::hint::black_box(estimate(std::hint::black_box(&p), &c, ASP));
            }
            println!("{n}: {:.3} ms", t.elapsed().as_secs_f64() / 2.);
        }
    }
}
