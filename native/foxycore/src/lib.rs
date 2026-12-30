//! FoxyCam — núcleos do filtro de ruído da selfie (SelfieDenoise.kt).
//! Mesmas contas do Kotlin, mas: borda replicada por preenchimento (sem `if` por amostra),
//! laços sem checagem de limite e linhas distribuídas dinamicamente entre as threads
//! (num SoC com núcleos grandes e pequenos, a divisão fixa em 4 fatias esperava o núcleo mais lento).

use std::sync::atomic::{AtomicUsize, Ordering};

mod jni_bridge;
mod film_bridge;
mod steady;
mod motion;
mod motion_jni;
mod color_lut;
mod lut_map;
mod klog;
mod lanczos;
mod burst;
mod sr;
mod sr_jni;
mod selfie_hdr;
mod selfie_hdr_jni;

const BAND: usize = 8; // linhas por pedido de trabalho

/// Copia `src` (w x h) para um plano com `r` pixels replicados em cada borda.
fn pad_plane<T: Copy>(src: &[T], w: usize, h: usize, r: usize) -> Vec<T> {
    let pw = w + 2 * r;
    let ph = h + 2 * r;
    let mut out = Vec::with_capacity(pw * ph);
    for py in 0..ph {
        let sy = py.saturating_sub(r).min(h - 1);
        let row = &src[sy * w..sy * w + w];
        for _ in 0..r { out.push(row[0]); }
        out.extend_from_slice(row);
        for _ in 0..r { out.push(row[w - 1]); }
    }
    out
}

/// Reparte as linhas [0,h) em faixas e chama `f(y0, y1, faixa_de_saida)` em `threads` threads.
fn run_rows<T: Send, F>(out: &mut [T], row_len: usize, h: usize, threads: usize, f: F)
where
    F: Fn(usize, usize, &mut [T]) + Sync,
{
    let threads = threads.clamp(1, 16);
    if threads == 1 || h <= BAND {
        f(0, h, out);
        return;
    }
    let next = AtomicUsize::new(0);
    // cada faixa é entregue uma única vez; usamos ponteiro bruto só para fatiar `out` sem sobreposição
    let base = out.as_mut_ptr() as usize;
    std::thread::scope(|s| {
        for _ in 0..threads {
            s.spawn(|| loop {
                let y0 = next.fetch_add(BAND, Ordering::Relaxed);
                if y0 >= h { break; }
                let y1 = (y0 + BAND).min(h);
                // SAFETY: faixas [y0,y1) são disjuntas (contador atômico) e estão dentro de `out`.
                let slice = unsafe {
                    std::slice::from_raw_parts_mut((base as *mut T).add(y0 * row_len), (y1 - y0) * row_len)
                };
                f(y0, y1, slice);
            });
        }
    });
}

/// Bilateral de luminância + devolução de alta frequência (idêntico ao laço do Kotlin).
/// `spatial` tem (2r+1)^2 pesos; `range_lut` tem 256.
#[allow(clippy::too_many_arguments)]
pub fn bilateral_luma(
    y0: &[u8], out: &mut [u8], w: usize, h: usize, radius: usize,
    spatial: &[f32], range_lut: &[f32], tau2: f32, texture: f32, threads: usize,
) -> bool {
    let side = 2 * radius + 1;
    if w == 0 || h == 0 || y0.len() != w * h || out.len() != w * h
        || spatial.len() != side * side || range_lut.len() != 256 { return false; }
    let pw = w + 2 * radius;
    let pad = pad_plane(y0, w, h, radius);
    run_rows(out, w, h, threads, |ya, yb, dst| {
        for y in ya..yb {
            let orow = &mut dst[(y - ya) * w..(y - ya + 1) * w];
            for x in 0..w {
                let c = y0[y * w + x] as i32;
                let mut acc = 0f32;
                let mut wsum = 0f32;
                for dy in 0..side {
                    let base = (y + dy) * pw + x; // (y+dy-r)+r : linha preenchida
                    let prow = &pad[base..base + side];
                    let srow = &spatial[dy * side..dy * side + side];
                    for (v, sw) in prow.iter().zip(srow) {
                        let v = *v as i32;
                        let d = (v - c).unsigned_abs() as usize;
                        let wt = sw * range_lut[d];
                        acc += wt * v as f32;
                        wsum += wt;
                    }
                }
                let low = acc / wsum;
                let high = c as f32 - low;
                let keep = (high * high) / (high * high + tau2);
                let res = low + high * (keep + texture * (1.0 - keep));
                orow[x] = ((res + 0.5) as i32).clamp(0, 255) as u8;
            }
        }
    });
    true
}

/// Bilateral de crominância em meia resolução, guiado pela luminância.
#[allow(clippy::too_many_arguments)]
pub fn bilateral_chroma(
    sum_y: &[f32], sum_cb: &[f32], sum_cr: &[f32], out_cb: &mut [f32], out_cr: &mut [f32],
    cw: usize, ch: usize, rc: usize, sp_c: &[f32], y_lut: &[f32], c_lut: &[f32], threads: usize,
) -> bool {
    let side = 2 * rc + 1;
    let n = cw * ch;
    if cw == 0 || ch == 0 || sum_y.len() != n || sum_cb.len() != n || sum_cr.len() != n
        || out_cb.len() != n || out_cr.len() != n || sp_c.len() != side * side
        || y_lut.len() != 256 || c_lut.len() != 2048 { return false; }
    let pw = cw + 2 * rc;
    let py = pad_plane(sum_y, cw, ch, rc);
    let pcb = pad_plane(sum_cb, cw, ch, rc);
    let pcr = pad_plane(sum_cr, cw, ch, rc);
    // saída intercalada (cb,cr) por faixa; separada no fim
    let mut inter = vec![0f32; n * 2];
    run_rows(&mut inter, cw * 2, ch, threads, |ya, yb, dst| {
        for y in ya..yb {
            for x in 0..cw {
                let i0 = y * cw + x;
                let yc = sum_y[i0];
                let cb0 = sum_cb[i0];
                let cr0 = sum_cr[i0];
                let (mut a_cb, mut a_cr, mut ws) = (0f32, 0f32, 0f32);
                for dy in 0..side {
                    let base = (y + dy) * pw + x;
                    let srow = &sp_c[dy * side..dy * side + side];
                    for dx in 0..side {
                        let j = base + dx;
                        let (yj, cbj, crj) = (py[j], pcb[j], pcr[j]);
                        let d_y = ((yj - yc).abs() as i32).min(255) as usize;
                        let d_cb = cbj - cb0;
                        let d_cr = crj - cr0;
                        let d2 = (((d_cb * d_cb + d_cr * d_cr) / 64.0) as i32).min(2047) as usize;
                        let wt = srow[dx] * y_lut[d_y] * c_lut[d2];
                        a_cb += wt * cbj;
                        a_cr += wt * crj;
                        ws += wt;
                    }
                }
                let o = ((y - ya) * cw + x) * 2;
                dst[o] = a_cb / ws;
                dst[o + 1] = a_cr / ws;
            }
        }
    });
    for i in 0..n {
        out_cb[i] = inter[i * 2];
        out_cr[i] = inter[i * 2 + 1];
    }
    true
}

/// Um quadro (além da referência) já recortado para a faixa atual, com o deslocamento por bloco.
pub struct Other<'a> {
    pub buf: &'a [u32],  // linhas [top, top+rows) do quadro, largura w, pixels ARGB
    pub top: i32,
    pub rows: i32,
    pub tox: &'a [i32],  // deslocamento por bloco, em pixels de meia resolução
    pub toy: &'a [i32],
}

#[inline(always)]
fn lum3(buf: &[u32], row_base: usize, x: usize, w: usize) -> i32 {
    let xl = if x > 0 { x - 1 } else { x };
    let xr = if x < w - 1 { x + 1 } else { x };
    let (p1, p2, p3) = (buf[row_base + xl], buf[row_base + x], buf[row_base + xr]);
    let r = ((p1 >> 16) & 255) + ((p2 >> 16) & 255) + ((p3 >> 16) & 255);
    let g = ((p1 >> 8) & 255) + ((p2 >> 8) & 255) + ((p3 >> 8) & 255);
    let b = (p1 & 255) + (p2 & 255) + (p3 & 255);
    (((r * 77 + g * 150 + b * 29) >> 8) as i32) / 3
}

/// Empilhamento de uma faixa (idêntico ao laço de SelfieDenoise.stackMerge): média ponderada dos quadros alinhados,
/// ignorando o pixel quando a luminância difere demais da referência (movimento).
#[allow(clippy::too_many_arguments)]
pub fn merge_strip(
    ref_buf: &[u32], out: &mut [u32], w: usize, rows: usize, ys: usize,
    tiles_x: usize, tiles_y: usize, tile: usize, t0: f32, t1: f32, others: &[Other], threads: usize,
) -> bool {
    if w == 0 || rows == 0 || tile == 0 || tiles_x == 0 || tiles_y == 0
        || ref_buf.len() < w * rows || out.len() < w * rows { return false; }
    for o in others {
        if o.top < 0 || o.rows < 0 || o.buf.len() < o.rows as usize * w
            || o.tox.len() < tiles_x * tiles_y || o.toy.len() < tiles_x * tiles_y { return false; }
    }
    let out = &mut out[..w * rows];
    run_rows(out, w, rows, threads, |ra, rb, dst| {
        for r in ra..rb {
            let y = ys + r;
            let t_row = ((y >> 1) / tile).min(tiles_y - 1) * tiles_x;
            let drow = &mut dst[(r - ra) * w..(r - ra + 1) * w];
            for x in 0..w {
                let p0 = ref_buf[r * w + x];
                let l0 = lum3(ref_buf, r * w, x, w);
                let t_idx = t_row + ((x >> 1) / tile).min(tiles_x - 1);
                let mut sr = ((p0 >> 16) & 255) as f32;
                let mut sg = ((p0 >> 8) & 255) as f32;
                let mut sb = (p0 & 255) as f32;
                let mut sw = 1f32;
                for o in others {
                    let yy = y as i32 + o.toy[t_idx] * 2;
                    let xx = x as i32 + o.tox[t_idx] * 2;
                    let row_in = yy - o.top;
                    if xx < 0 || xx >= w as i32 || row_in < 0 || row_in >= o.rows { continue; }
                    let (xx, row_in) = (xx as usize, row_in as usize);
                    let pk = o.buf[row_in * w + xx];
                    let lk = lum3(o.buf, row_in * w, xx, w);
                    let d = (lk - l0).abs() as f32;
                    let wt = if d <= t0 { 1.0 } else if d >= t1 { 0.0 } else { (t1 - d) / (t1 - t0) };
                    if wt > 0.0 {
                        sr += wt * ((pk >> 16) & 255) as f32;
                        sg += wt * ((pk >> 8) & 255) as f32;
                        sb += wt * (pk & 255) as f32;
                        sw += wt;
                    }
                }
                let rr = ((sr / sw + 0.5) as i32).clamp(0, 255) as u32;
                let gg = ((sg / sw + 0.5) as i32).clamp(0, 255) as u32;
                let bb = ((sb / sw + 0.5) as i32).clamp(0, 255) as u32;
                drow[x] = (0xFFu32 << 24) | (rr << 16) | (gg << 8) | bb;
            }
        }
    });
    true
}

#[cfg(test)]
mod tests;
