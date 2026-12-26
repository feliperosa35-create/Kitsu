//! JNI sem estado persistente. Faixas pares limitam as cópias entre a JVM e o Rust.
use crate::motion::{self, Field, Style};
use jni::objects::{JByteArray, JClass, JFloatArray, JIntArray, JObjectArray};
use jni::sys::{jboolean, jint, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};

const ROWS: usize = 32;

fn checked(action: impl FnOnce() -> Option<()>) -> jboolean {
    if matches!(catch_unwind(AssertUnwindSafe(action)), Ok(Some(()))) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

fn dimensions(w: i32, h: i32) -> Option<(usize, usize)> {
    if !(32..=2048).contains(&w) || !(32..=2048).contains(&h) {
        return None;
    }
    Some((w as usize, h as usize))
}

#[no_mangle]
pub extern "system" fn Java_com_example_procam_NativeCore_motionEstimate(
    env: JNIEnv,
    _class: JClass,
    reference: JByteArray,
    target: JByteArray,
    w: jint,
    h: jint,
    result: JFloatArray,
) -> jboolean {
    checked(|| {
        let (w, h) = dimensions(w, h)?;
        if env.get_array_length(&reference).ok()? as usize != w * h
            || env.get_array_length(&target).ok()? as usize != w * h
            || env.get_array_length(&result).ok()? != 4
        {
            return None;
        }
        let a = env.convert_byte_array(&reference).ok()?;
        let b = env.convert_byte_array(&target).ok()?;
        let p = motion::estimate(&a, &b, w, h);
        env.set_float_array_region(&result, 0, &[p.dx, p.dy, p.angle, p.error])
            .ok()
    })
}

#[no_mangle]
pub extern "system" fn Java_com_example_procam_NativeCore_motionWarpV2(
    env: JNIEnv,
    _class: JClass,
    reference: JIntArray,
    target: JIntArray,
    w: jint,
    h: jint,
    transform: JFloatArray,
    output: JByteArray,
    mask: JByteArray,
    support: JByteArray,
) -> jboolean {
    checked(|| {
        let (w, h) = dimensions(w, h)?;
        let stride = w.div_ceil(2) * 7;
        if env.get_array_length(&reference).ok()? as usize != w * h
            || env.get_array_length(&target).ok()? as usize != w * h
            || env.get_array_length(&support).ok()? as usize != w * h
            || env.get_array_length(&output).ok()? as usize != stride * h.div_ceil(2)
            || env.get_array_length(&mask).ok()? as usize != w * h
        {
            return None;
        }
        let n = env.get_array_length(&transform).ok()? as usize;
        if !(5..=36000).contains(&n) {
            return None;
        }
        let mut t = vec![0f32; n];
        env.get_float_array_region(&transform, 0, &mut t).ok()?;
        let field = &Field::parse(&t, w, h)?;
        let mut frame = vec![0; w * h];
        env.get_int_array_region(&target, 0, &mut frame).ok()?;
        let workers = if w * h >= 600_000 {
            std::thread::available_parallelism()
                .map_or(1, |n| n.get().saturating_sub(1).clamp(1, 3))
        } else {
            1
        };
        let batch = if workers > 1 { 96 * workers } else { ROWS };
        let mut base = vec![0; w * batch];
        let mut delta = vec![0; w * batch];
        let mut peaks = vec![0; w * batch];
        let mut repeated = vec![0; w * batch];
        let mut blocks = vec![0; stride * (batch / 2)];
        for y in (0..h).step_by(batch) {
            let rows = batch.min(h - y);
            let start = (y * w) as jint;
            let region = &mut delta[..rows * w];
            let packed = &mut blocks[..rows.div_ceil(2) * stride];
            packed.fill(0);
            env.get_int_array_region(&reference, start, &mut base[..rows * w])
                .ok()?;
            region.fill(0);
            let peak = &mut peaks[..rows * w];
            let runner = &mut repeated[..rows * w];
            env.get_byte_array_region(&mask, start, peak).ok()?;
            env.get_byte_array_region(&support, start, runner).ok()?;
            // Cada trabalhador recebe linhas disjuntas. Só a thread chamadora acessa a JVM.
            let band = 2 * rows.div_ceil(2 * workers);
            let source = &frame;
            std::thread::scope(|scope| {
                let bands = base
                    .chunks(band * w)
                    .zip(packed.chunks_mut(band / 2 * stride))
                    .zip(region.chunks_mut(band * w));
                for (i, ((reference, output), delta)) in bands.enumerate() {
                    let mut job = move || {
                        motion::warp(source, reference, w, h, field, y + i * band, output, delta)
                    };
                    if (i + 1) * band >= rows {
                        job()
                    } else {
                        scope.spawn(job);
                    }
                }
            });
            env.set_byte_array_region(&output, (y / 2 * stride) as jint, packed)
                .ok()?;
            motion::accumulate(peak, runner, region);
            env.set_byte_array_region(&mask, start, peak).ok()?;
            env.set_byte_array_region(&support, start, runner).ok()?;
        }
        Some(())
    })
}

#[no_mangle]
pub extern "system" fn Java_com_example_procam_NativeCore_motionCompose<'a>(
    mut env: JNIEnv<'a>,
    _class: JClass<'a>,
    reference: JIntArray<'a>,
    frames: JObjectArray<'a>,
    mask: JByteArray<'a>,
    w: jint,
    h: jint,
    mode: jint,
    output: JIntArray<'a>,
) -> jboolean {
    checked(|| {
        let (w, h) = dimensions(w, h)?;
        let style = Style::from_id(mode)?;
        let stride = w.div_ceil(2) * 7;
        let count = env.get_array_length(&frames).ok()?;
        if !(0..=11).contains(&count)
            || env.get_array_length(&reference).ok()? as usize != w * h
            || env.get_array_length(&mask).ok()? as usize != w * h
            || env.get_array_length(&output).ok()? as usize != w * h
        {
            return None;
        }
        let mut inputs = Vec::new();
        for k in 0..count {
            let a = JByteArray::from(env.get_object_array_element(&frames, k).ok()?);
            if a.is_null() || env.get_array_length(&a).ok()? as usize != stride * h.div_ceil(2) {
                return None;
            }
            inputs.push(a);
        }
        let mut strips = vec![vec![0; stride * (ROWS / 2)]; inputs.len()];
        let mut pixels = vec![0; ROWS * w];
        let mut alpha = vec![0; ROWS * w];
        for y in (0..h).step_by(ROWS) {
            let rows = ROWS.min(h - y);
            let start = (y * w) as jint;
            let out = &mut pixels[..rows * w];
            env.get_int_array_region(&reference, start, out).ok()?;
            env.get_byte_array_region(&mask, start, &mut alpha[..rows * w])
                .ok()?;
            if alpha[..rows * w].iter().any(|&v| v != 0) {
                for (src, dst) in inputs.iter().zip(&mut strips) {
                    env.get_byte_array_region(
                        src,
                        (y / 2 * stride) as jint,
                        &mut dst[..rows.div_ceil(2) * stride],
                    )
                    .ok()?;
                }
                motion::compose(&strips, w, &alpha, out, style);
            }
            env.set_int_array_region(&output, start, out).ok()?;
        }
        Some(())
    })
}
