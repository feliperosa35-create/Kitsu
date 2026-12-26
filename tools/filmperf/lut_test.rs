

fn pair(b: &[u8], i: usize, t: i32) -> i32 {
    b[i] as i32 * (128 - t) + b[i + 4] as i32 * t
}

/// `rgba`: n*n*n*4 bytes, pixel (g*(n*n) + b*n + r). `pixels`/`out`: ARGB (alfa descartado, sai opaco).
pub fn map_range(rgba: &[u8], n: usize, pixels: &[i32], out: &mut [i32]) {
    let q: Vec<i32> = (0..256).map(|v| (v * (n as i32 - 1) * 128 + 127) / 255).collect();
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
    if n < 2 || n > 33 || rgba.len() != n * n * n * 4 || pixels.len() != out.len() {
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


use std::fs;
fn rd(p:&str)->Vec<i32>{ fs::read(p).unwrap().chunks(4).map(|c| i32::from_le_bytes([c[0],c[1],c[2],c[3]])).collect() }
fn main(){
    let px=rd("px.bin"); let want=rd("kt_out.bin"); let lut=fs::read("lut.bin").unwrap();
    for t in [1usize,2,4,8] {
        let mut out=vec![0i32;px.len()];
        assert!(map(&lut,33,&px,&mut out,t));
        let bad=out.iter().zip(&want).filter(|(a,b)|a!=b).count();
        println!("threads={} pixels={} diferentes_do_kotlin={}",t,px.len(),bad);
        assert_eq!(bad,0);
    }
    let mut o=vec![0i32;3]; assert!(!map(&lut[..100],33,&px[..3],&mut o,1)); println!("tamanho invalido recusado");
    // desempenho (relativo)
    let big:Vec<i32>=(0..300_000).map(|i| px[i%px.len()]).collect(); let mut ob=vec![0i32;big.len()];
    let t0=std::time::Instant::now(); for _ in 0..10 { map(&lut,33,&big,&mut ob,1); } println!("1 thread: {:.1} ms por 300k px",t0.elapsed().as_secs_f64()*100.0);
    let t0=std::time::Instant::now(); for _ in 0..10 { map(&lut,33,&big,&mut ob,4); } println!("4 threads: {:.1} ms por 300k px",t0.elapsed().as_secs_f64()*100.0);
}
