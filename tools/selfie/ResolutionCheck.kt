package com.example.procam

import kotlin.math.*

/** Teste no computador com android.jar disponível apenas para resolver Bitmap. Requer a biblioteca JNI do host. */
fun main() {
    check(NativeCore.available)
    val w=320
    val h=240
    val count=w*h
    val options=SelfieOptions(w,h,90,110,SelfieRegion(),25,70,true,true,false,multi=true,finalDetail=true)
    val positions=listOf(0.0 to 0.0,0.38 to 0.07,-.06 to .43,.43 to -.37)
    val frames=positions.mapIndexed { index,(dx,dy) ->
        val a=ByteArray(count*3/2) { 128.toByte() }
        for (y in 0 until h) for (x in 0 until w) {
            val u=x-dx;val v=y-dy
            a[y*w+x]=(120+35*sin(.55*u+.14*v)+18*cos(.9*v)+
                12*sin(2.18*u+.06*v)+14*cos(.5*u+2.27*v)+6*cos(.002*u*v)).roundToInt().toByte()
        }
        SelfieFrame(index.toLong(),a)
    }
    val input=frames.map { it.data.copyOf() }
    val fused=SelfieFusion.merge(frames,options)
    check(fused.samples!=null)
    val alpha=SelfiePlan(1.5f,2,true,2)
    fun process(p:SelfiePlan,b:SrSamples?=fused.samples)=
        checkNotNull(SelfieUpscale.nv21(fused.data,options,p,b)).also { result ->
            check(result.w==480 && result.h==360)
            check(result.image.size==480*360*3/2)
            check((480*360 until result.image.size).all{result.image[it]==128.toByte()})
            println(result.info)
        }
    val multi=process(alpha)
    val fallback=process(alpha,null)
    val linear=process(alpha.copy(method=1))
    val nn=process(alpha.copy(method=3))
    check(multi.info.startsWith("Multiquadro"))
    check(fallback.info.startsWith("Lanczos"))
    check(linear.image.contentEquals(fallback.image))
    check(!multi.image.contentEquals(linear.image))
    check(!nn.image.contentEquals(linear.image))
    check(!linear.image.contentEquals(process(alpha.copy(method=1,linear=false)).image))
    check(frames.indices.all{frames[it].data.contentEquals(input[it])})
    val capped=checkNotNull(SelfieUpscale.sizes(4000,3000,alpha,true))
    check(capped.first>4000 && capped.first.toLong()*capped.second<=20_000_000)
    check(SelfieUpscale.sizes(4000,3000,alpha.copy(method=3),true)==null)
    check(SelfieUpscale.sizes(3264,2448,alpha,true)==(4896 to 3672))
    check(NativeCore.selfieRender(ByteArray(1),ByteArray(100),320,240,480,360,32,100,2,emptyArray(),emptyArray(),32)==0)
    val malformed=SrSamples(arrayOf(ByteArray(1),ByteArray(1),ByteArray(1)),arrayOf(FloatArray(1),FloatArray(1)),32)
    check(SelfieUpscale.nv21(fused.data,options,alpha,malformed)==null)
    println("PASS Kotlin + JNI + YUV, 320x240 -> 480x360, protected originals and invalid inputs")
}
