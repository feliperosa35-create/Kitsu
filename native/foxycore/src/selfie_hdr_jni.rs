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

// The Kotlin owner explicitly releases each allocation. A slot stays alive while a
// fusion call holds an Arc, even if the registry entry is removed. No full-frame JNI copy.
use jni::objects::JByteBuffer;
use std::collections::HashMap;
use std::sync::{Arc,Mutex,OnceLock};
const MAX_BYTES:usize=256*1024*1024;
const MAX_SLOTS:usize=16;
struct Slot { data:Vec<u8>, proxy:Mutex<Option<(usize,usize,Vec<u8>)>> }
type Arena=HashMap<usize,Arc<Slot>>;
fn arena()->&'static Mutex<Arena>{static A:OnceLock<Mutex<Arena>>=OnceLock::new();A.get_or_init(||Mutex::new(HashMap::new()))}
fn allocate(size:usize)->Option<(*mut u8,Arc<Slot>)>{
    if size==0||size>18_750_000{return None}
    let mut a=arena().lock().ok()?;
    if a.len()>=MAX_SLOTS||a.values().map(|v|v.data.len()).sum::<usize>().checked_add(size)?>MAX_BYTES{return None}
    let mut data=Vec::new();data.try_reserve_exact(size).ok()?;data.resize(size,0);
    let ptr=data.as_mut_ptr();
    let slot=Arc::new(Slot{data,proxy:Mutex::new(None)});
    a.insert(ptr as usize,slot.clone());Some((ptr,slot))
}
fn slot(env:&JNIEnv,b:&JByteBuffer)->Option<Arc<Slot>>{
    let ptr=env.get_direct_buffer_address(b).ok()? as usize;
    let len=env.get_direct_buffer_capacity(b).ok()?;
    let v=arena().lock().ok()?.get(&ptr)?.clone();
    if v.data.len()!=len{return None}Some(v)
}
#[no_mangle]
pub extern "system" fn Java_com_example_procam_NativeCore_selfieAllocBuffer(mut env:JNIEnv,_:JClass,size:jint)->jni::sys::jobject{
    catch_unwind(AssertUnwindSafe(||{
        if size<=0{return None}
        let (ptr,_lease)=allocate(size as usize)?;
        match unsafe{env.new_direct_byte_buffer(ptr,size as usize)}{
            Ok(b)=>Some(b.into_raw()),Err(_)=>{arena().lock().ok()?.remove(&(ptr as usize));None}
        }
    })).ok().flatten().unwrap_or(std::ptr::null_mut())
}
#[no_mangle]
pub extern "system" fn Java_com_example_procam_NativeCore_selfieReleaseBuffer(env:JNIEnv,_:JClass,b:JByteBuffer)->jboolean{
    let ok=catch_unwind(AssertUnwindSafe(||->Option<()>{
        let ptr=env.get_direct_buffer_address(&b).ok()? as usize;
        let len=env.get_direct_buffer_capacity(&b).ok()?;
        let mut a=arena().lock().ok()?;
        if a.get(&ptr)?.data.len()!=len{return None}
        a.remove(&ptr);Some(())
    }));
    if matches!(ok,Ok(Some(()))){JNI_TRUE}else{JNI_FALSE}
}
#[no_mangle]
pub extern "system" fn Java_com_example_procam_NativeCore_selfiePrepareBuffer(env:JNIEnv,_:JClass,b:JByteBuffer,w:jint,h:jint)->jboolean{
    let ok=catch_unwind(AssertUnwindSafe(||->Option<()>{
        let v=slot(&env,&b)?;
        let mut p=v.proxy.lock().ok()?;*p=None;
        if w<64||h<64{return None}
        *p=Some((w as usize,h as usize,crate::selfie_hdr::prepare_proxy(&v.data,w as usize,h as usize)?));
        Some(())
    }));
    if matches!(ok,Ok(Some(()))){JNI_TRUE}else{JNI_FALSE}
}
#[no_mangle]
pub extern "system" fn Java_com_example_procam_NativeCore_selfieHdrDirect(
    mut env:JNIEnv,_:JClass,images:JObjectArray,out:JByteArray,w:jint,h:jint,iso:jint,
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
        let mut slots=Vec::with_capacity(n as usize);
        for i in 0..n{
            let b=JByteBuffer::from(env.get_object_array_element(&images,i).ok()?);
            let v=slot(&env,&b)?;
            if v.data.len()!=size||slots.iter().any(|x|Arc::ptr_eq(x,&v)){return None}
            slots.push(v);env.delete_local_ref(b).ok()?;
        }
        let frames:Vec<&[u8]>=slots.iter().map(|v|v.data.as_slice()).collect();
        let guards=slots.iter().map(|v|v.proxy.lock().ok()).collect::<Option<Vec<_>>>()?;
        let proxies=guards.iter().map(|p|p.as_ref().filter(|(pw,ph,_)|*pw==w as usize&&*ph==h as usize).map(|(_,_,a)|a.as_slice())).collect::<Option<Vec<_>>>();
        let mut dst=Vec::<u8>::new();dst.try_reserve_exact(size).ok()?;dst.resize(size,0);
        let r=crate::selfie_hdr::process_slices(&frames,&mut dst,w as usize,h as usize,iso,f,flags&1!=0,threads.clamp(1,4) as usize,proxies.as_deref())?;
        let signed=unsafe{std::slice::from_raw_parts(dst.as_ptr() as *const i8,dst.len())};
        env.set_byte_array_region(&out,0,signed).ok()?;
        env.set_int_array_region(&stats,0,&[r.reference as i32,r.used as i32,r.coverage as i32]).ok()
    }));
    if matches!(result,Ok(Some(()))){JNI_TRUE}else{JNI_FALSE}
}
