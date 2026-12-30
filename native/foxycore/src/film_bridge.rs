//! Film render plan and command submission. All GLES calls execute on the caller's existing EGL thread.
//! No frame pixels, Surface, or GPU context are owned by Rust.
use jni::{JNIEnv, objects::{JClass, JByteBuffer}, sys::{jint, jfloat, jlong, jboolean, JNI_FALSE, JNI_TRUE}};

const BASE_MASK: u32 = 1 | 2 | 4 | 8 | 128;
const OPTICAL: u32 = 16;
const DETAIL: u32 = 32;
const GRAIN: u32 = 64;
const WIDE: u32 = 256;

fn plan(flags: u32, width: i32, height: i32, glow:f32, halo:f32, clarity:f32, fine:f32, intensity:f32, grain:f32) -> Option<u64> {
    if width <= 0 || height <= 0 || width > 8192 || height > 8192 ||
        ![glow,halo,clarity,fine,intensity,grain].iter().all(|v|v.is_finite()) { return None; }
    let mut mask = flags & BASE_MASK;
    let quality = mask & 4 == 0;
    if quality && (glow > 0.0 || halo > 0.0) { mask |= OPTICAL; }
    if quality && ((fine+0.8*clarity)*intensity).abs() >= 0.0001 {
        mask |= DETAIL;
        if clarity.abs() > fine.abs() { mask |= WIDE; }
    }
    if grain > 0.0 { mask |= GRAIN; }
    // Keep one quarter of input dimensions: 1920x1080 -> 480x270;
    // cap longest side at 640, min short side 180 (within 640).
    let long = width.max(height) as f64; let short=width.min(height) as f64;
    let scale=(0.25_f64.max(180.0/short)).min(640.0/long);
    let dim=|v:i32| -> u64 { ((v as f64 * scale / 2.0).round() as u64 * 2).clamp(2,640) };
    Some(mask as u64 | (dim(width)<<10) | (dim(height)<<20))
}

#[no_mangle]
pub extern "system" fn Java_com_example_procam_NativeCore_filmPlan(
    _:JNIEnv, _:JClass, flags:jint, width:jint, height:jint, glow:jfloat, halo:jfloat,
    clarity:jfloat, fine:jfloat, intensity:jfloat, grain:jfloat
) -> jlong { plan(flags as u32,width,height,glow,halo,clarity,fine,intensity,grain).map_or(-1,|v|v as jlong) }

#[cfg(target_os="android")]
#[link(name="GLESv3")]
extern "C" {
    fn glCopyTexSubImage3D(target:u32, level:i32, xoffset:i32, yoffset:i32, zoffset:i32, x:i32, y:i32, width:i32, height:i32);
    fn glGetError()->u32;
    fn glUniform1f(location:i32,x:f32);
    fn glUniform2f(location:i32,x:f32,y:f32);
    fn glUniform3f(location:i32,x:f32,y:f32,z:f32);
    fn glUniform4f(location:i32,x:f32,y:f32,z:f32,w:f32);
}

#[no_mangle]
pub extern "system" fn Java_com_example_procam_NativeCore_filmCopySlices(_:JNIEnv, _:JClass, edge:jint) -> jboolean {
    if !(2..=65).contains(&edge) { return JNI_FALSE; }
    #[cfg(target_os="android")]
    unsafe {
        // The caller owns the bound atlas read-FBO and complete GL_TEXTURE_3D storage.
        for z in 0..edge { glCopyTexSubImage3D(0x806F,0,0,0,z,z*edge,0,edge,edge); }
        return if glGetError()==0 { JNI_TRUE } else { JNI_FALSE };
    }
    #[cfg(not(target_os="android"))] { JNI_FALSE }
}

fn commands_valid(bytes:&[u8], count:usize)->bool {
    count<=64 && bytes.len()>=count*24 && bytes[..count*24].chunks_exact(24).all(|c| {
        let loc=i32::from_ne_bytes(c[0..4].try_into().unwrap());
        let n=i32::from_ne_bytes(c[4..8].try_into().unwrap());
        loc>=0 && (1..=4).contains(&n) && (0..n as usize).all(|i|f32::from_ne_bytes(c[8+i*4..12+i*4].try_into().unwrap()).is_finite())
    })
}

#[no_mangle]
pub extern "system" fn Java_com_example_procam_NativeCore_filmUniforms(env:JNIEnv, _:JClass, buf:JByteBuffer, count:jint)->jboolean {
    if !(0..=64).contains(&count) {return JNI_FALSE;}
    let count=count as usize;
    let Ok(cap)=env.get_direct_buffer_capacity(&buf) else {return JNI_FALSE;};
    if cap<count*24 {return JNI_FALSE;}
    let Ok(ptr)=env.get_direct_buffer_address(&buf) else {return JNI_FALSE;};
    if ptr.is_null() { return JNI_FALSE; }
    // Caller is synchronous and exclusively owns the buffer on the EGL thread.
    let bytes=unsafe{std::slice::from_raw_parts(ptr,count*24)};
    if !commands_valid(bytes,count) {return JNI_FALSE;}
    #[cfg(target_os="android")]
    unsafe {
        for c in bytes.chunks_exact(24) {
            let loc=i32::from_ne_bytes(c[0..4].try_into().unwrap());
            let n=i32::from_ne_bytes(c[4..8].try_into().unwrap());
            let f=|i:usize| f32::from_ne_bytes(c[8+i*4..12+i*4].try_into().unwrap());
            match n {1=>glUniform1f(loc,f(0)),2=>glUniform2f(loc,f(0),f(1)),
                3=>glUniform3f(loc,f(0),f(1),f(2)),4=>glUniform4f(loc,f(0),f(1),f(2),f(3)),_=>unreachable!()}
        }
        JNI_TRUE
    }
    #[cfg(not(target_os="android"))] { JNI_FALSE }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test] fn selects_optics_and_preserves_quality() {
        let p=plan(128,1920,1080,0.1,0.1,-0.2,0.0,1.0,0.13).unwrap();
        assert_eq!(p&1023,128|OPTICAL as u64|DETAIL as u64|GRAIN as u64|WIDE as u64);
        assert_eq!((p>>10)&1023,480);assert_eq!((p>>20)&1023,270);
        assert_eq!(plan(4,1280,720,0.1,0.1,-0.2,0.0,1.0,0.0).unwrap()&1023,4);
    }
    #[test] fn scale_caps_and_rejects_invalid() {
        let p=plan(0,3840,2160,0.0,0.0,0.0,0.0,1.0,0.0).unwrap();
        assert_eq!((p>>10)&1023,640);assert_eq!((p>>20)&1023,360);
        assert!(plan(0,0,1080,0.0,0.0,0.0,0.0,1.0,0.0).is_none());
        assert!(plan(0,1920,1080,f32::NAN,0.0,0.0,0.0,1.0,0.0).is_none());
    }
    #[test] fn validates_command_packet() {
        let mut buf=[0u8;24];buf[4..8].copy_from_slice(&1i32.to_ne_bytes());
        assert!(commands_valid(&buf,1));
        assert!(!commands_valid(&buf,2));
        buf[4..8].copy_from_slice(&5i32.to_ne_bytes());assert!(!commands_valid(&buf,1));
        buf[4..8].copy_from_slice(&1i32.to_ne_bytes());buf[8..12].copy_from_slice(&f32::NAN.to_ne_bytes());
        assert!(!commands_valid(&buf,1));
    }
}
