// Standalone test. Append this file to a copy of steady.rs and use rustc --test -O.
// Input: arguments via STEADY_INPUT directory, near.txt / far.txt / check.txt (seconds)
// and near0.y ... far0.y ... check0.y ... tightly packed upright 90x160 gray8 frames.
#[cfg(test)]
mod replay {
    use super::*;
    fn median(mut v: Vec<f32>) -> f32 {
        v.sort_by(f32::total_cmp);
        v[v.len() / 2]
    }
    // Independent median block matcher. Measure the rendered output, not the internal estimate.
    fn movement(a: &[u8], b: &[u8]) -> [f32; 2] {
        let mut xx = vec![];
        let mut yy = vec![];
        for y in (17..144).step_by(11) {
            for x in (17..74).step_by(9) {
                let mut lo = 255;
                let mut hi = 0;
                for j in y - 5..=y + 5 {
                    for i in x - 5..=x + 5 {
                        let v = a[j * 90 + i];
                        lo = lo.min(v);
                        hi = hi.max(v);
                    }
                }
                if hi - lo < 25 {
                    continue;
                }
                let cost = |u: i32, v: i32| -> i32 {
                    let mut s = 0;
                    for j in y - 5..=y + 5 {
                        for i in x - 5..=x + 5 {
                            let p = j * 90 + i;
                            s += a[p].abs_diff(b[(p as i32 + u + 90 * v) as usize]) as i32;
                        }
                    }
                    s
                };
                let (mut best, mut dx, mut dy) = (i32::MAX, 0, 0);
                for j in -7..=7 {
                    for i in -7..=7 {
                        let v = cost(i, j);
                        if v < best {
                            best = v;
                            dx = i;
                            dy = j;
                        }
                    }
                }
                if best > 1800 || dx.abs() == 7 || dy.abs() == 7 {
                    continue;
                }
                let sub = |l: i32, r: i32| (l - r) as f32 * 0.5 / (l + r - 2 * best).max(1) as f32;
                xx.push(dx as f32 + sub(cost(dx - 1, dy), cost(dx + 1, dy)));
                yy.push(dy as f32 + sub(cost(dx, dy - 1), cost(dx, dy + 1)));
            }
        }
        assert!(xx.len() >= 6);
        [median(xx), median(yy)]
    }
    fn render(frame: &[u8], s: &[f32; 16]) -> Vec<u8> {
        (0..N)
            .map(|i| {
                let u = (i % W) as f32 / 90. - 44.5 / 90.;
                let v = (i / W) as f32 / 160. - 79.5 / 160.;
                let x = (44.5 + 90. * (u * s[10] + v * s[12] + s[14])).clamp(0., 88.999);
                let y = (79.5 + 160. * (u * s[11] + v * s[13] + s[15])).clamp(0., 158.999);
                let k = x as usize + y as usize * W;
                let line =
                    |j: usize| frame[j] as f32 * (1. - x.fract()) + frame[j + 1] as f32 * x.fract();
                (line(k) * (1. - y.fract()) + line(k + W) * y.fract()).round() as u8
            })
            .collect()
    }
    #[test]
    fn compare() {
        let root = std::path::PathBuf::from(std::env::var("STEADY_INPUT").unwrap());
        for name in ["near", "far", "check"] {
            let ts: Vec<f32> = std::fs::read_to_string(root.join(format!("{name}.txt")))
                .unwrap()
                .split_whitespace()
                .map(|v| v.parse().unwrap())
                .collect();
            let frames: Vec<_> = (0..ts.len())
                .map(|i| std::fs::read(root.join(format!("{name}{i}.y"))).unwrap())
                .collect();
            for mode in 0..=3 {
                let mut s = [0.; 16];
                let mut output = std::env::var("STEADY_DUMP").ok().map(|prefix|
                    std::fs::File::create(root.join(format!("{prefix}_{name}_{mode}.raw"))).unwrap());
                let mut prev = vec![];
                let mut out = vec![];
                let mut last = [0.; 2];
                let mut sum = [0f32; 2];
                let mut weak = 0;
                let mut old=[0f32;16];
                let mut prior=[0f32;16];
                let k:f32=std::env::var("PREDICT").unwrap_or("-1".into()).parse().unwrap();
                let mut conf = 0.;
                let mut z = 0.;
                for (i, y) in frames.iter().enumerate() {
                    let rgba: Vec<u8> = y.iter().flat_map(|&v| [v, v, v, 255]).collect();
                    let dt = if i == 0 { 0. } else { ts[i] - ts[i - 1] };
                    let f = if i == 0 {
                        Fit::default()
                    } else {
                        estimate(&prev, &rgba, 0.5625)
                    };
                    step(f, &mut s, 0.5625, dt, mode, 0., 0.);
                    let mut view=if i==0{s}else{old};
                    if i>=2 {
                        let lead=k*(dt/(ts[i-1]-ts[i-2])).min(1.)*((old[9]-0.12)/0.35).clamp(0.,1.);
                        for j in 0..2{
                            let bound=(0.4995-0.5*(old[10+j].abs()+old[12+j].abs())).max(0.);
                            let dx=(old[14+j]-prior[14+j]).clamp(-0.02,0.02);
                            view[14+j]=(old[14+j]+lead*dx).clamp(-bound,bound);
                        }
                    }
                    prior=old;old=s;
                    let image = if mode == 0 { y.clone() } else if k<0. {render(y,&s)}else{ render(y, &view) };
                    if i > 0 {
                        let vel = movement(&out, &image).map(|d| d / (30. * dt));
                        if i > 1 {
                            for j in 0..2 {
                                sum[j] += (vel[j] - last[j]).powi(2);
                            }
                        }
                        last = vel;
                        conf += s[9];
                        if s[9] <= 0.24 {
                            weak += 1
                        }
                        z += s[8];
                    }
                    if let Some(file) = output.as_mut() {
                        use std::io::Write;
                        file.write_all(&image).unwrap();
                    }
                    out = image;
                    prev = rgba;
                }
                let n = (ts.len() - 1) as f32;
                println!(
                    "{name} {mode} rms {:.3} x {:.3} y {:.3} weak {weak} conf {:.3} zoom {:.3}",
                    ((sum[0] + sum[1]) / (n - 1.)).sqrt(),
                    (sum[0] / (n - 1.)).sqrt(),
                    (sum[1] / (n - 1.)).sqrt(),
                    conf / n,
                    z / n
                );
            }
        }
    }
}
