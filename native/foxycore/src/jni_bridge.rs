//! Ponte JNI para com.example.procam.NativeCore. Qualquer falha (inclusive pânico) devolve `false`
//! e o Kotlin refaz a conta no caminho antigo, então nunca derruba o app nem estraga a foto.

use jni::objects::{JByteArray, JClass, JFloatArray, JIntArray, JObjectArray};
use jni::sys::{jboolean, jfloat, jint, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};

fn get_f32(env: &mut JNIEnv, a: &JFloatArray) -> Option<Vec<f32>> {
    let n = env.get_array_length(a).ok()? as usize;
    let mut v = vec![0f32; n];
    env.get_float_array_region(a, 0, &mut v).ok()?;
    Some(v)
}

#[no_mangle]
pub extern "system" fn Java_com_example_procam_NativeCore_bilateralLuma<'l>(
    mut env: JNIEnv<'l>, _c: JClass<'l>,
    y0: JByteArray<'l>, out: JByteArray<'l>, w: jint, h: jint, radius: jint,
    spatial: JFloatArray<'l>, range_lut: JFloatArray<'l>, tau2: jfloat, texture: jfloat, threads: jint,
) -> jboolean {
    let r = catch_unwind(AssertUnwindSafe(|| -> Option<()> {
        if w <= 0 || h <= 0 || radius < 0 { return None; }
        let n = (w as usize) * (h as usize);
        let mut src = vec![0i8; n];
        env.get_byte_array_region(&y0, 0, &mut src).ok()?;
        let src_u8: Vec<u8> = src.iter().map(|&b| b as u8).collect();
        let sp = get_f32(&mut env, &spatial)?;
        let rl = get_f32(&mut env, &range_lut)?;
        let mut dst = vec![0u8; n];
        if !crate::bilateral_luma(&src_u8, &mut dst, w as usize, h as usize, radius as usize,
                                  &sp, &rl, tau2, texture, threads.max(1) as usize) { return None; }
        let dst_i8: Vec<i8> = dst.iter().map(|&b| b as i8).collect();
        env.set_byte_array_region(&out, 0, &dst_i8).ok()?;
        Some(())
    }));
    if matches!(r, Ok(Some(()))) { JNI_TRUE } else { JNI_FALSE }
}

#[no_mangle]
pub extern "system" fn Java_com_example_procam_NativeCore_bilateralChroma<'l>(
    mut env: JNIEnv<'l>, _c: JClass<'l>,
    sum_y: JFloatArray<'l>, sum_cb: JFloatArray<'l>, sum_cr: JFloatArray<'l>,
    out_cb: JFloatArray<'l>, out_cr: JFloatArray<'l>, cw: jint, ch: jint, rc: jint,
    sp_c: JFloatArray<'l>, y_lut: JFloatArray<'l>, c_lut: JFloatArray<'l>, threads: jint,
) -> jboolean {
    let r = catch_unwind(AssertUnwindSafe(|| -> Option<()> {
        if cw <= 0 || ch <= 0 || rc < 0 { return None; }
        let n = (cw as usize) * (ch as usize);
        let sy = get_f32(&mut env, &sum_y)?;
        let scb = get_f32(&mut env, &sum_cb)?;
        let scr = get_f32(&mut env, &sum_cr)?;
        let sp = get_f32(&mut env, &sp_c)?;
        let yl = get_f32(&mut env, &y_lut)?;
        let cl = get_f32(&mut env, &c_lut)?;
        let mut ocb = vec![0f32; n];
        let mut ocr = vec![0f32; n];
        if !crate::bilateral_chroma(&sy, &scb, &scr, &mut ocb, &mut ocr, cw as usize, ch as usize,
                                    rc as usize, &sp, &yl, &cl, threads.max(1) as usize) { return None; }
        env.set_float_array_region(&out_cb, 0, &ocb).ok()?;
        env.set_float_array_region(&out_cr, 0, &ocr).ok()?;
        Some(())
    }));
    if matches!(r, Ok(Some(()))) { JNI_TRUE } else { JNI_FALSE }
}

fn get_i32(env: &mut JNIEnv, a: &JIntArray) -> Option<Vec<i32>> {
    let n = env.get_array_length(a).ok()? as usize;
    let mut v = vec![0i32; n];
    env.get_int_array_region(a, 0, &mut v).ok()?;
    Some(v)
}

fn get_i32_list(env: &mut JNIEnv, arr: &JObjectArray) -> Option<Vec<Vec<i32>>> {
    let n = env.get_array_length(arr).ok()? as usize;
    let mut out = Vec::with_capacity(n);
    for i in 0..n {
        let o = env.get_object_array_element(arr, i as i32).ok()?;
        let ia = JIntArray::from(o);
        out.push(get_i32(env, &ia)?);
        let _ = env.delete_local_ref(ia);
    }
    Some(out)
}

#[no_mangle]
pub extern "system" fn Java_com_example_procam_NativeCore_mergeStrip<'l>(
    mut env: JNIEnv<'l>, _c: JClass<'l>,
    ref_buf: JIntArray<'l>, out: JIntArray<'l>, w: jint, rows: jint, ys: jint,
    tiles_x: jint, tiles_y: jint, tile: jint, t0: jfloat, t1: jfloat,
    others: JObjectArray<'l>, other_top: JIntArray<'l>, other_rows: JIntArray<'l>,
    tox: JObjectArray<'l>, toy: JObjectArray<'l>, threads: jint,
) -> jboolean {
    let r = catch_unwind(AssertUnwindSafe(|| -> Option<()> {
        if w <= 0 || rows <= 0 || ys < 0 || tile <= 0 || tiles_x <= 0 || tiles_y <= 0 { return None; }
        let rb: Vec<u32> = get_i32(&mut env, &ref_buf)?.into_iter().map(|v| v as u32).collect();
        let bufs: Vec<Vec<u32>> = get_i32_list(&mut env, &others)?
            .into_iter().map(|v| v.into_iter().map(|x| x as u32).collect()).collect();
        let tops = get_i32(&mut env, &other_top)?;
        let rws = get_i32(&mut env, &other_rows)?;
        let txs = get_i32_list(&mut env, &tox)?;
        let tys = get_i32_list(&mut env, &toy)?;
        let n = bufs.len();
        if tops.len() < n || rws.len() < n || txs.len() < n || tys.len() < n { return None; }
        let oth: Vec<crate::Other> = (0..n).map(|i| crate::Other {
            buf: &bufs[i], top: tops[i], rows: rws[i], tox: &txs[i], toy: &tys[i] }).collect();
        let mut dst = vec![0u32; w as usize * rows as usize];
        if !crate::merge_strip(&rb, &mut dst, w as usize, rows as usize, ys as usize, tiles_x as usize,
                               tiles_y as usize, tile as usize, t0, t1, &oth, threads.max(1) as usize) { return None; }
        let di: Vec<i32> = dst.iter().map(|&v| v as i32).collect();
        env.set_int_array_region(&out, 0, &di).ok()?;
        Some(())
    }));
    if matches!(r, Ok(Some(()))) { JNI_TRUE } else { JNI_FALSE }
}
