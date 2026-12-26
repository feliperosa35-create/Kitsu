use crate::{
    burst::Burst,
    sr::{render, Options, MULTI, NV},
};
use jni::{
    objects::{JByteArray, JClass, JFloatArray, JObject, JObjectArray},
    sys::jint,
    JNIEnv,
};
use std::panic::{catch_unwind, AssertUnwindSafe};

fn bytes(env: &JNIEnv, a: &JByteArray, len: usize) -> Option<Vec<u8>> {
    if (env.get_array_length(a).ok()? as usize) < len {
        return None;
    }
    let mut v = Vec::<u8>::new();
    v.try_reserve_exact(len).ok()?;
    v.resize(len, 0);
    // JNI jbyte é i8, com o mesmo tamanho e alinhamento de u8.
    env.get_byte_array_region(a, 0, unsafe {
        std::slice::from_raw_parts_mut(v.as_mut_ptr().cast(), len)
    })
    .ok()?;
    Some(v)
}

#[cfg(target_os = "android")]
mod bitmap {
    use super::*;
    use jni::sys::{jobject, JNIEnv as RawEnv};
    use std::ffi::c_void;
    #[repr(C)]
    #[derive(Default)]
    struct Info {
        width: u32,
        height: u32,
        stride: u32,
        format: i32,
        flags: u32,
    }
    #[link(name = "jnigraphics")]
    extern "C" {
        fn AndroidBitmap_getInfo(env: *mut RawEnv, obj: jobject, info: *mut Info) -> i32;
        fn AndroidBitmap_lockPixels(env: *mut RawEnv, obj: jobject, p: *mut *mut c_void) -> i32;
        fn AndroidBitmap_unlockPixels(env: *mut RawEnv, obj: jobject) -> i32;
    }
    struct Lock(*mut RawEnv, jobject, *mut u8);
    impl Drop for Lock {
        fn drop(&mut self) {
            unsafe {
                AndroidBitmap_unlockPixels(self.0, self.1);
            }
        }
    }
    fn lock(env: &mut JNIEnv, obj: &JObject, w: usize, h: usize) -> Option<Lock> {
        if !env.is_instance_of(obj, "android/graphics/Bitmap").ok()? {
            return None;
        }
        let e = env.get_raw();
        let raw = obj.as_raw();
        let mut info = Info::default();
        let mut addr = std::ptr::null_mut();
        unsafe {
            if AndroidBitmap_getInfo(e, raw, &mut info) != 0
                || info.width != w as u32
                || info.height != h as u32
                || info.stride != w as u32 * 4
                || info.format != 1
            {
                return None;
            }
            if AndroidBitmap_lockPixels(e, raw, &mut addr) != 0 {
                return None;
            }
        }
        let guard = Lock(e, raw, addr.cast());
        if addr.is_null() {
            None
        } else {
            Some(guard)
        }
    }
    pub(super) fn process(
        env: &mut JNIEnv,
        src: &JObject,
        dst: &JObject,
        opt: &Options,
        burst: Burst,
    ) -> Option<u32> {
        let a = lock(env, src, opt.w, opt.h)?;
        let b = lock(env, dst, opt.dw, opt.dh)?;
        let na = opt.w * opt.h * 4;
        let nb = opt.dw * opt.dh * 4;
        let pa = a.2 as usize;
        let pb = b.2 as usize;
        if pa < pb.checked_add(nb)? && pb < pa.checked_add(na)? {
            return None;
        }
        // O chamador é o executor de fotos. Os dois bitmaps ficam bloqueados até o join das threads.
        unsafe {
            Some(render(
                std::slice::from_raw_parts(a.2, na),
                std::slice::from_raw_parts_mut(b.2, nb),
                opt,
                burst,
            ))
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_example_procam_NativeCore_selfieRender<'l>(
    mut env: JNIEnv<'l>,
    _class: JClass<'l>,
    src: JObject<'l>,
    dst: JObject<'l>,
    w: jint,
    h: jint,
    dw: jint,
    dh: jint,
    flags: jint,
    iso: jint,
    threads: jint,
    planes: JObjectArray<'l>,
    seeds: JObjectArray<'l>,
    tile: jint,
) -> jint {
    catch_unwind(AssertUnwindSafe(|| -> Option<u32> {
        if src.is_null()
            || dst.is_null()
            || env.is_same_object(&src, &dst).ok()?
            || flags < 0
            || flags > 63
        {
            return None;
        }
        let o = Options {
            w: w as usize,
            h: h as usize,
            dw: dw as usize,
            dh: dh as usize,
            flags: flags as u32,
            iso,
            threads: threads.max(1) as usize,
        };
        if !o.valid() {
            return None;
        }
        let mut burst = Burst::default();
        let np = env.get_array_length(&planes).ok()?;
        if o.flags & MULTI != 0
            && (3..=4).contains(&np)
            && env.get_array_length(&seeds).ok()? == np - 1
            && matches!(tile, 32 | 64)
        {
            burst.tile = tile as usize;
            let size = o.w.div_ceil(burst.tile) * o.h.div_ceil(burst.tile) * 2;
            for i in 0..np {
                let plane = env.get_object_array_element(&planes, i).ok()?;
                if !env.is_instance_of(&plane, "[B").ok()? {
                    return None;
                }
                burst
                    .planes
                    .push(bytes(&env, &JByteArray::from(plane), o.w * o.h)?);
                if i > 0 {
                    let obj = env.get_object_array_element(&seeds, i - 1).ok()?;
                    if !env.is_instance_of(&obj, "[F").ok()? {
                        return None;
                    }
                    let seed = JFloatArray::from(obj);
                    if env.get_array_length(&seed).ok()? as usize != size {
                        return None;
                    }
                    let mut grid = vec![0.; size];
                    env.get_float_array_region(&seed, 0, &mut grid).ok()?;
                    burst.seeds.push(grid);
                }
            }
        }
        if o.flags & NV != 0 {
            if !env.is_instance_of(&src, "[B").ok()? || !env.is_instance_of(&dst, "[B").ok()? {
                return None;
            }
            let a = JByteArray::from(src);
            let b = JByteArray::from(dst);
            let n = o.bytes(o.dw * o.dh);
            if env.get_array_length(&b).ok()? as usize != n
                || env.get_array_length(&a).ok()? as usize != o.bytes(o.w * o.h)
            {
                return None;
            }
            let data = bytes(&env, &a, o.bytes(o.w * o.h))?;
            let mut out = Vec::new();
            out.try_reserve_exact(n).ok()?;
            out.resize(n, 0u8);
            let status = render(&data, &mut out, &o, burst);
            if status == 0 {
                return None;
            }
            env.set_byte_array_region(&b, 0, unsafe {
                std::slice::from_raw_parts(out.as_ptr().cast(), n)
            })
            .ok()?;
            return Some(status);
        }
        #[cfg(target_os = "android")]
        {
            bitmap::process(&mut env, &src, &dst, &o, burst)
        }
        #[cfg(not(target_os = "android"))]
        {
            None
        }
    }))
    .ok()
    .flatten()
    .unwrap_or(0) as jint
}
