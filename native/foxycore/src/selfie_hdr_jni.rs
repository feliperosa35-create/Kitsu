use jni::objects::{JByteArray,JClass,JFloatArray,JIntArray,JObjectArray};
use jni::sys::{jboolean,jint,JNI_FALSE,JNI_TRUE};
use jni::JNIEnv;
use std::panic::{catch_unwind,AssertUnwindSafe};

#[no_mangle]
pub extern "system" fn Java_com_example_procam_NativeCore_selfieHdr(
    mut env:JNIEnv,_class:JClass,images:JObjectArray,out:JByteArray,w:jint,h:jint,iso:jint,
    face:JFloatArray,flags:jint,threads:jint,stats:JIntArray
)->jboolean{
    let result=catch_unwind(AssertUnwindSafe(||->Option<()>{
        if w<64||h<64||w%2!=0||h%2!=0||w as i64*h as i64>12_500_000{return None}
        let n=env.get_array_length(&images).ok()?;
        let size=w as usize*h as usize*3/2;
        if !(1..=crate::selfie_hdr::MAX_FRAMES as i32).contains(&n)||env.get_array_length(&out).ok()? as usize!=size||
            env.get_array_length(&face).ok()?!=4||env.get_array_length(&stats).ok()?<3{return None}
        let mut f=[0f32;4];env.get_float_array_region(&face,0,&mut f).ok()?;
        if f.iter().any(|v|!v.is_finite()){return None}
        let mut frames=Vec::with_capacity(n as usize);
        for i in 0..n{
            let a=JByteArray::from(env.get_object_array_element(&images,i).ok()?);
            if env.get_array_length(&a).ok()? as usize!=size{return None}
            let mut frame=Vec::<u8>::new();frame.try_reserve_exact(size).ok()?;frame.resize(size,0);
            let signed=unsafe{std::slice::from_raw_parts_mut(frame.as_mut_ptr() as *mut i8,size)};
            env.get_byte_array_region(&a,0,signed).ok()?;
            frames.push(frame);
            env.delete_local_ref(a).ok()?;
        }
        let mut dst=Vec::<u8>::new();dst.try_reserve_exact(size).ok()?;dst.resize(size,0);
        let r=crate::selfie_hdr::process(&frames,&mut dst,w as usize,h as usize,iso,f,flags&1!=0,threads.clamp(1,4) as usize)?;
        let signed=unsafe{std::slice::from_raw_parts(dst.as_ptr() as *const i8,dst.len())};
        env.set_byte_array_region(&out,0,signed).ok()?;
        env.set_int_array_region(&stats,0,&[r.reference as i32,r.used as i32,r.coverage as i32]).ok()
    }));
    if matches!(result,Ok(Some(()))){JNI_TRUE}else{JNI_FALSE}
}
