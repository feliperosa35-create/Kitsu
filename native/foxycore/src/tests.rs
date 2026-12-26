use super::*;

// ---- cópias literais dos laços do Kotlin (SelfieDenoise.denoise), com clamp por amostra ----
fn naive_luma(y0: &[u8], w: usize, h: usize, r: usize, sp: &[f32], rl: &[f32], tau2: f32, tex: f32) -> Vec<u8> {
    let side = 2 * r + 1;
    let mut out = y0.to_vec();
    for y in 0..h { for x in 0..w {
        let c = y0[y * w + x] as i32;
        let (mut acc, mut wsum) = (0f32, 0f32);
        for dy in -(r as i32)..=r as i32 {
            let yy = (y as i32 + dy).clamp(0, h as i32 - 1) as usize;
            for dx in -(r as i32)..=r as i32 {
                let xx = (x as i32 + dx).clamp(0, w as i32 - 1) as usize;
                let v = y0[yy * w + xx] as i32;
                let d = (v - c).abs() as usize;
                let wt = sp[((dy + r as i32) as usize) * side + (dx + r as i32) as usize] * rl[d];
                acc += wt * v as f32; wsum += wt;
            }
        }
        let low = acc / wsum; let high = c as f32 - low;
        let keep = high * high / (high * high + tau2);
        out[y * w + x] = (((low + high * (keep + tex * (1.0 - keep))) + 0.5) as i32).clamp(0, 255) as u8;
    }}
    out
}

fn naive_chroma(sy: &[f32], scb: &[f32], scr: &[f32], cw: usize, ch: usize, rc: usize,
                sp: &[f32], yl: &[f32], cl: &[f32]) -> (Vec<f32>, Vec<f32>) {
    let side = 2 * rc + 1;
    let (mut ocb, mut ocr) = (scb.to_vec(), scr.to_vec());
    for y in 0..ch { for x in 0..cw {
        let i0 = y * cw + x;
        let (mut a, mut b, mut ws) = (0f32, 0f32, 0f32);
        for dy in -(rc as i32)..=rc as i32 {
            let yy = (y as i32 + dy).clamp(0, ch as i32 - 1) as usize;
            for dx in -(rc as i32)..=rc as i32 {
                let xx = (x as i32 + dx).clamp(0, cw as i32 - 1) as usize;
                let j = yy * cw + xx;
                let d_y = ((sy[j] - sy[i0]).abs() as i32).min(255) as usize;
                let (dcb, dcr) = (scb[j] - scb[i0], scr[j] - scr[i0]);
                let d2 = (((dcb * dcb + dcr * dcr) / 64.0) as i32).min(2047) as usize;
                let wt = sp[((dy + rc as i32) as usize) * side + (dx + rc as i32) as usize] * yl[d_y] * cl[d2];
                a += wt * scb[j]; b += wt * scr[j]; ws += wt;
            }
        }
        ocb[i0] = a / ws; ocr[i0] = b / ws;
    }}
    (ocb, ocr)
}

struct Rng(u64);
impl Rng { fn next(&mut self) -> u32 { self.0 ^= self.0 << 13; self.0 ^= self.0 >> 7; self.0 ^= self.0 << 17; (self.0 >> 32) as u32 } }

fn luma_params(r: usize, sn: f32) -> (Vec<f32>, Vec<f32>, f32) {
    let side = 2 * r + 1;
    let sig_s = r as f32 / 1.6;
    let mut sp = vec![0f32; side * side];
    for dy in -(r as i32)..=r as i32 { for dx in -(r as i32)..=r as i32 {
        sp[((dy + r as i32) as usize) * side + (dx + r as i32) as usize] = (-((dx * dx + dy * dy) as f32) / (2.0 * sig_s * sig_s)).exp();
    }}
    let sig_r = 2.5 * sn;
    let rl: Vec<f32> = (0..256).map(|d| (-((d * d) as f32) / (2.0 * sig_r * sig_r)).exp()).collect();
    (sp, rl, (1.2 * sn) * (1.2 * sn))
}

fn noisy_plane(w: usize, h: usize, seed: u64) -> Vec<u8> {
    let mut rng = Rng(seed);
    (0..w * h).map(|i| {
        let (x, y) = (i % w, i / w);
        let base = if (x / 40 + y / 40) % 2 == 0 { 70 } else { 170 } as i32; // bordas fortes
        (base + (rng.next() % 17) as i32 - 8).clamp(0, 255) as u8
    }).collect()
}

#[test]
fn luma_matches_kotlin_algorithm() {
    for &(w, h, r, th) in &[(97usize, 61usize, 3usize, 1usize), (130, 90, 4, 4), (33, 20, 5, 3), (7, 5, 2, 2)] {
        let y0 = noisy_plane(w, h, 7 + w as u64);
        let (sp, rl, tau2) = luma_params(r, 4.0);
        let want = naive_luma(&y0, w, h, r, &sp, &rl, tau2, 0.3);
        let mut got = vec![0u8; w * h];
        assert!(bilateral_luma(&y0, &mut got, w, h, r, &sp, &rl, tau2, 0.3, th));
        assert_eq!(want, got, "luma {}x{} r{} th{}", w, h, r, th);
    }
}

#[test]
fn chroma_matches_kotlin_algorithm() {
    for &(cw, ch, rc, th) in &[(60usize, 41usize, 3usize, 3usize), (25, 17, 2, 1), (31, 33, 4, 4)] {
        let mut rng = Rng(99 + cw as u64);
        let n = cw * ch;
        let sy: Vec<f32> = (0..n).map(|_| (rng.next() % 256) as f32).collect();
        let scb: Vec<f32> = (0..n).map(|_| 100.0 + (rng.next() % 56) as f32).collect();
        let scr: Vec<f32> = (0..n).map(|_| 100.0 + (rng.next() % 56) as f32).collect();
        let side = 2 * rc + 1;
        let sig = rc as f32 / 1.5;
        let mut sp = vec![0f32; side * side];
        for dy in -(rc as i32)..=rc as i32 { for dx in -(rc as i32)..=rc as i32 {
            sp[((dy + rc as i32) as usize) * side + (dx + rc as i32) as usize] = (-((dx * dx + dy * dy) as f32) / (2.0 * sig * sig)).exp();
        }}
        let yl: Vec<f32> = (0..256).map(|d| (-((d * d) as f32) / (2.0 * 20.0 * 20.0)).exp()).collect();
        let cl: Vec<f32> = (0..2048).map(|i| (-(i as f32 * 64.0) / (2.0 * 30.0 * 30.0)).exp()).collect();
        let (wcb, wcr) = naive_chroma(&sy, &scb, &scr, cw, ch, rc, &sp, &yl, &cl);
        let (mut gcb, mut gcr) = (vec![0f32; n], vec![0f32; n]);
        assert!(bilateral_chroma(&sy, &scb, &scr, &mut gcb, &mut gcr, cw, ch, rc, &sp, &yl, &cl, th));
        assert_eq!(wcb, gcb); assert_eq!(wcr, gcr);
    }
}

#[test]
fn rejects_bad_sizes() {
    let mut out = vec![0u8; 4];
    assert!(!bilateral_luma(&[0; 5], &mut out, 2, 2, 1, &[0.0; 9], &[0.0; 256], 1.0, 0.0, 1));
}

/// cargo test --release -- --ignored --nocapture
#[test]
#[ignore]
fn bench_8mp_selfie() {
    use std::time::Instant;
    let (w, h, r) = (3264usize, 2448usize, 4usize); // ~8 MP
    let y0 = noisy_plane(w, h, 1);
    let (sp, rl, tau2) = luma_params(r, 4.0);
    let t = Instant::now();
    let a = naive_luma(&y0, w, h, r, &sp, &rl, tau2, 0.0);
    let t_naive = t.elapsed();
    let mut o = vec![0u8; w * h];
    let t = Instant::now(); bilateral_luma(&y0, &mut o, w, h, r, &sp, &rl, tau2, 0.0, 1); let t1 = t.elapsed();
    assert_eq!(a, o);
    let t = Instant::now(); bilateral_luma(&y0, &mut o, w, h, r, &sp, &rl, tau2, 0.0, 2); let t2 = t.elapsed();
    println!("luma 8MP r{}: laço do Kotlin portado (1 thread) {:?} | Rust 1 thread {:?} | Rust 2 threads {:?}", r, t_naive, t1, t2);
}


// ---- empilhamento: porta literal do laço do Kotlin x versão otimizada ----
fn naive_lum3(buf: &[u32], rb: usize, x: usize, w: usize) -> i32 {
    let xl = if x > 0 { x - 1 } else { x };
    let xr = if x < w - 1 { x + 1 } else { x };
    let mut s = [0i32; 3];
    for &p in &[buf[rb + xl], buf[rb + x], buf[rb + xr]] {
        s[0] += ((p >> 16) & 255) as i32; s[1] += ((p >> 8) & 255) as i32; s[2] += (p & 255) as i32;
    }
    ((s[0] * 77 + s[1] * 150 + s[2] * 29) >> 8) / 3
}

fn rand_img(n: usize, seed: u64) -> Vec<u32> {
    let mut r = Rng(seed);
    (0..n).map(|_| 0xFF00_0000 | (r.next() & 0x00FF_FFFF)).collect()
}

#[test]
fn merge_matches_kotlin_loop() {
    let (w, rows, ys) = (70usize, 40usize, 20usize);
    let (tile, tiles_x, tiles_y) = (32usize, 2usize, 2usize);
    let refb = rand_img(w * rows, 1);
    // outros quadros = referência + ruído pequeno em parte dos pixels (pixels "em movimento" ficam bem diferentes)
    let mk = |seed: u64, top: i32, nrows: i32| -> Vec<u32> {
        let mut r = Rng(seed);
        (0..w * nrows as usize).map(|i| {
            let base = refb[i % (w * rows)];
            if r.next() % 5 == 0 { 0xFF00_0000 | (r.next() & 0xFF_FFFF) } else {
                let d = (r.next() % 9) as i32 - 4;
                let c = |sh: u32| (((base >> sh) & 255) as i32 + d).clamp(0, 255) as u32;
                0xFF00_0000 | (c(16) << 16) | (c(8) << 8) | c(0)
            }
        }).collect::<Vec<_>>().into_iter().map(|v| { let _ = top; v }).collect()
    };
    let b1 = mk(11, 16, 52);
    let b2 = mk(12, 18, 50);
    let tox1 = vec![0, 1, -1, 2]; let toy1 = vec![0, -1, 1, 0];
    let tox2 = vec![-2, 0, 0, 1]; let toy2 = vec![1, 1, -2, 0];
    let others = [
        Other { buf: &b1, top: 16, rows: 52, tox: &tox1, toy: &toy1 },
        Other { buf: &b2, top: 18, rows: 50, tox: &tox2, toy: &toy2 },
    ];
    let (t0, t1) = (10.0f32, 20.0f32);
    // porta literal
    let mut want = vec![0u32; w * rows];
    for r in 0..rows { for x in 0..w {
        let y = ys + r;
        let p0 = refb[r * w + x];
        let l0 = naive_lum3(&refb, r * w, x, w);
        let t_idx = ((y >> 1) / tile).min(tiles_y - 1) * tiles_x + ((x >> 1) / tile).min(tiles_x - 1);
        let (mut sr, mut sg, mut sb, mut sw) = (((p0 >> 16) & 255) as f32, ((p0 >> 8) & 255) as f32, (p0 & 255) as f32, 1f32);
        for o in &others {
            let yy = y as i32 + o.toy[t_idx] * 2; let xx = x as i32 + o.tox[t_idx] * 2;
            let ri = yy - o.top;
            if xx < 0 || xx >= w as i32 || ri < 0 || ri >= o.rows { continue; }
            let pk = o.buf[ri as usize * w + xx as usize];
            let lk = naive_lum3(o.buf, ri as usize * w, xx as usize, w);
            let d = (lk - l0).abs() as f32;
            let wt = if d <= t0 { 1.0 } else if d >= t1 { 0.0 } else { (t1 - d) / (t1 - t0) };
            if wt > 0.0 { sr += wt * ((pk >> 16) & 255) as f32; sg += wt * ((pk >> 8) & 255) as f32; sb += wt * (pk & 255) as f32; sw += wt; }
        }
        let c = |v: f32| ((v / sw + 0.5) as i32).clamp(0, 255) as u32;
        want[r * w + x] = 0xFF00_0000 | (c(sr) << 16) | (c(sg) << 8) | c(sb);
    }}
    for th in [1usize, 3] {
        let mut got = vec![0u32; w * rows];
        assert!(merge_strip(&refb, &mut got, w, rows, ys, tiles_x, tiles_y, tile, t0, t1, &others, th));
        assert_eq!(want, got, "threads {}", th);
    }
    // entrada inválida
    let mut small = vec![0u32; 3];
    assert!(!merge_strip(&refb, &mut small, w, rows, ys, tiles_x, tiles_y, tile, t0, t1, &others, 1));
}

// Kitsu Motion: alinhamento conhecido, limites ímpares e composição após a compactação.
#[test]
fn motion_translation_and_flat_reference() {
    let (w, h) = (180usize, 240usize);
    let src: Vec<u8> = (0..w*h).map(|i| {
        let (x, y) = ((i % w) as f32, (i / w) as f32);
        (110.0 + 46.0 * (0.16*x).sin() + 35.0 * (0.091*y).cos()
            + 28.0 * (0.23*(x+y)).sin()) as u8
    }).collect();
    let mut target = vec![0; w*h];
    for y in 0..h-4 {
        for x in 7..w {
            target[y*w+x] = src[(y+4)*w+x-7];
        }
    }
    let pose = motion::estimate(&src, &target, w, h);
    assert_eq!((pose.dx, pose.dy), (7., -4.));
    assert!(pose.error < 1.);
    let flat = motion::estimate(&vec![80; w*h], &vec![255; w*h], w, h);
    assert!(!flat.error.is_finite());
}

#[test]
fn motion_packed_edges_and_trails() {
    let (w, h) = (67usize, 65usize);
    let base = vec![-0x1000000; w*h];
    let mut frame = base.clone();
    frame[w*h-1] = -1;
    let mut mask = vec![0; w*h];
    let mut packed = vec![0; w.div_ceil(2)*h.div_ceil(2)*7];
    let field = motion::Field::parse(&[0.,0.,0.,0.,40.],w,h).unwrap();
    motion::warp(&frame, &base, w, h, &field, 0, &mut packed, &mut mask);
    assert_eq!(mask[w*h-1] as u8, 255);
    assert_eq!(packed.last(), Some(&1));
    let mut out = base;
    motion::compose(&[packed], w, &mask, &mut out, motion::Style::Trails);
    assert_eq!(out, frame);
}

#[test]
fn motion_evidence_unsigned_with_tail() {
    use crate::motion;
    for len in [0, 1, 15, 16, 17, 31, 33, 273] {
        let mut a = vec![0; len];
        let mut b = vec![0; len];
        let frame = |k:usize| (0..len).map(|i| ((i*47+k*137)%256) as i8).collect::<Vec<_>>();
        let data = [frame(0),frame(1),frame(2),frame(3)];
        for f in &data { motion::accumulate(&mut a,&mut b,f); }
        for i in 0..len {
            let mut values = data.each_ref().map(|f| f[i] as u8);
            values.sort_unstable();
            assert_eq!([a[i] as u8, b[i] as u8], [values[3],values[2]]);
        }
    }
}

#[test]
fn motion_mesh_interpolates_and_validates() {
    use crate::motion::Field;
    let mut values = vec![0.,0.,0.,0.,40.];
    assert!(Field::parse(&values,80,80).is_some());
    values.push(1.);
    assert!(Field::parse(&values,80,80).is_none());
    values.resize(5+2*3*3,0.);
    values[5] = 4.;
    values[6] = -4.;
    let field = Field::parse(&values,80,80).unwrap();
    assert_eq!(field.shift(20,20),(1.,-1.));
    assert_eq!(field.shift(79,79),(0.,0.));
    values[7] = f32::NAN;
    assert!(Field::parse(&values,80,80).is_none());
}

