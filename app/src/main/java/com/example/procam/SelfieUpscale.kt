package com.example.procam

import android.graphics.Bitmap
import java.util.Locale
import kotlin.math.roundToInt

/** Snapshot imutável da resolução no instante do disparo. */
internal data class SelfiePlan(
    val factor:Float=1f, val method:Int=0, val linear:Boolean=true, val sharp:Int=0,
    val reason:String=""
) {
    val active get()=factor>1.01f && NativeCore.available
    val multi get()=active && method==2
    val finalDetail get()=active && (sharp!=0 || method==3)
    fun label(code:Int,scale:Float):String {
        if(code==0) return "Original" + when {
            reason.isNotBlank() -> " · $reason"
            factor>1.01f -> " · ampliação indisponível"
            else -> ""
        }
        val kind=when(code) {
            2 -> "Multiquadro"
            3 -> "Neural experimental"
            else -> if(method==2) "Lanczos · sem deslocamentos úteis" else "Lanczos"
        }
        val finish=when { code==3 -> ""; sharp==2 -> " · RL"; sharp==1 -> " · Unsharp"; else -> "" }
        return String.format(Locale.US,"%s %.2fx",kind,scale)+(if(linear) " · linear" else " · sRGB")+finish
    }
}

internal object SelfieUpscale {
    const val MAX_PIXELS=20_000_000L
    private const val MIB=1048576L
    fun factorFor(progress:Int):Float=if(progress<=4) 1f else 1f+progress.coerceIn(0,100)/200f
    fun freeHeap():Long=Runtime.getRuntime().let { it.maxMemory()-it.totalMemory()+it.freeMemory() }
    fun sizes(w:Int,h:Int,p:SelfiePlan,nv:Boolean):Pair<Int,Int>? {
        if(!p.active || w !in 4..8192 || h !in 4..8192 || w.toLong()*h>16_000_000L) return null
        var dw=(w*p.factor).roundToInt()
        var dh=(h*p.factor).roundToInt()
        if(p.method==3) { dw=w*3/2;dh=h*3/2 }
        if(dw.toLong()*dh>MAX_PIXELS && p.method!=3) {
            val limit=kotlin.math.sqrt(MAX_PIXELS.toDouble()/(w.toLong()*h))
            dw=(w*limit).toInt()
            dh=(h*limit).toInt()
        }
        if(nv) { dw=dw and -2;dh=dh and -2 }
        if(dw.toLong()*dh>MAX_PIXELS || dw<=w || dh<=h || dw>10000 || dh>10000) return null
        // O modelo tem nove fases fixas. Uma dimensão NV21 ímpar não é representável.
        if(p.method==3 && (dw!=w*3/2 || dh!=h*3/2)) return null
        val need=if(nv) dw.toLong()*dh*2+36*MIB else dw.toLong()*dh*4+32*MIB
        if(freeHeap()<need) return null
        return dw to dh
    }
    private fun render(src:Any,dst:Any,w:Int,h:Int,dw:Int,dh:Int,plan:SelfiePlan,iso:Int,
                       samples:SrSamples?,nv:Boolean):Int {
        val burst=samples?.takeIf { plan.multi }
        val flags=(if(plan.linear) 1 else 0) or (if(burst!=null) 2 else 0) or
            (if(plan.method==3) 4 else if(plan.sharp==2) 8 else if(plan.sharp==1) 16 else 0) or
            (if(nv) 32 else 0)
        return NativeCore.selfieRender(src,dst,w,h,dw,dh,flags,if(iso>0) iso else 400,
            NativeCore.threads().coerceAtMost(4),burst?.planes ?: emptyArray(),
            burst?.shifts ?: emptyArray(),burst?.tile ?: 32)
    }
    class Result<T>(val image:T,val w:Int,val h:Int,val info:String)
    fun nv21(src:ByteArray,o:SelfieOptions,p:SelfiePlan,samples:SrSamples?):Result<ByteArray>? {
        val (dw,dh)=sizes(o.w,o.h,p,true) ?: return null
        return try {
            val out=ByteArray(dw*dh*3/2)
            val code=render(src,out,o.w,o.h,dw,dh,p,o.iso,samples,true)
            if(code==0) null else Result(out,dw,dh,p.label(code,dw.toFloat()/o.w))
        } catch(e:OutOfMemoryError){null} catch(e:LinkageError){null} catch(e:Exception){null}
    }
    fun bitmap(src:Bitmap,p:SelfiePlan,iso:Int,samples:SrSamples?):Result<Bitmap>? {
        if(src.config!=Bitmap.Config.ARGB_8888) return null
        val (dw,dh)=sizes(src.width,src.height,p,false) ?: return null
        var pending:Bitmap?=null
        return try {
            val out=Bitmap.createBitmap(dw,dh,Bitmap.Config.ARGB_8888)
            pending=out
            val code=render(src,out,src.width,src.height,dw,dh,p,iso,samples,false)
            if(code==0) null else Result(out,dw,dh,p.label(code,dw.toFloat()/src.width)).also { pending=null }
        } catch(e:OutOfMemoryError){null} catch(e:LinkageError){null} catch(e:Exception){null}
        finally { pending?.recycle() }
    }
}
