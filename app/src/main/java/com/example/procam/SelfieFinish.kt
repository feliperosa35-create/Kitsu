package com.example.procam

import kotlin.math.*

/** After independent chroma cleanup, estimate noise from local differences rather than using an ISO edge cutoff. */
internal object SelfieFinish {
    private fun ByteArray.u(p:Int)=this[p].toInt() and 255
    fun apply(data:ByteArray,o:SelfieOptions) {
        val w=o.w;val h=o.h
        SelfieChroma.apply(data,o)
        val src=data.copyOf(w*h)
        val f=o.face
        var sum=0L;var count=0
        val hist=IntArray(64)
        val levels=IntArray(256)
        for(y in 2 until h-2 step 7) for(x in 2 until w-2 step 7) {
            val i=y*w+x
            levels[src.u(i)]++
            val dx=(x.toFloat()/w-f.x)/f.w;val dy=(y.toFloat()/h-f.y)/f.h
            if(dx*dx+dy*dy<.18f) {sum+=src.u(i);count++}
            hist[min(63,abs(src.u(i)+src.u(i+w+1)-src.u(i+w)-src.u(i+1)))]++
        }
        var n=hist.sum()/2
        var median=0
        while(median<63 && n>hist[median]) { n-=hist[median];median++ }
        val sigma=(median*.74f).coerceIn(.7f,9f)
        val mean=if(count>0) sum.toFloat()/count else 110f
        // A lifted black floor must not be lifted again. Only anchor frames with real contrast.
        fun percentile(fraction:Float):Int {
            var remaining=(levels.sum()*fraction).roundToInt().coerceAtLeast(1)
            for(i in levels.indices) {remaining-=levels[i];if(remaining<=0) return i}
            return 255
        }
        val low=percentile(.015f)
        val range=percentile(.96f)-low
        val raw=o.bayer
        val fast=o.mode==2
        val anchor=if(o.tone && raw) ((low-29)*.48f).coerceIn(0f,11f)*((range-28)/66f).coerceIn(0f,1f) else 0f
        val lift=if(o.tone) ((110-mean)*(if(raw) .53f else .39f)).coerceIn(-2f,min(o.liftLimit,if(raw) 20f else 28f)) else 0f
        val curve=FloatArray(256)
        val faceCurve=FloatArray(256)
        fun ramp(v:Float):Float { val t=v.coerceIn(0f,1f);return t*t*(3f-2f*t) }
        if(o.tone) for(i in 0..255) {
            val toe=ramp((i-16)/max(20f,low-10f))*(1-ramp((i-low)/85f))
            val window=ramp((i-18)/(if(raw) 73f else 64f))*(1-ramp((i-125)/104f))
            val contrast=if(raw) 5f else 2.7f
            curve[i]=-anchor*toe+contrast*((i-109)/78f).coerceIn(-1f,1f)*ramp((i-16)/44f)*(1-ramp((i-168)/67f))
            faceCurve[i]=lift*window
        }
        val detail=o.texture.coerceIn(0,100)*.01f*(if(o.finalDetail) .55f else 1f)
        if(o.detail && !o.finalDetail && detail>0f && !fast) refine(src,w,h,sigma,detail*(if(raw) .48f else .65f))
        val denoise=o.noise.coerceIn(0,100)*.01f
        val radius=(min(w,h)/130).coerceIn(4,18)
        for(top in 0 until h step 16) for(left in 0 until w step 16) {
            val cx=min(w-8,left+8);val cy=min(h-8,top+8)
            val skin=if(o.skin) SelfieFusion.skinWeight(data,w,h,cx,cy) else 0f
            for(y in top until min(top+16,h)) {
                val v=(y.toFloat()/h-f.y)/f.h
                val row=y*w
                val r=min(radius,min(y,h-1-y))
                for(x in left until min(left+16,w)) {
                    if(x<2 || x>=w-2 || r<2) continue
                    val i=row+x
                    val u=(x.toFloat()/w-f.x)/f.w
                    val region=(1.25f-2.1f*(u*u+v*v)).coerceIn(0f,1f)
                    val c=src.u(i)
                    val near=(src.u(i-1)+src.u(i+1)+src.u(i-w)+src.u(i+w))*.25f
                    val mid=(src.u(i-2)+src.u(i+2)+src.u(i-2*w)+src.u(i+2*w))*.25f
                    val d=min(r,min(x,w-1-x))
                    val far=(src.u(i-d)+src.u(i+d)+src.u(i-d*w)+src.u(i+d*w))*.25f
                    val high=c-near
                    val band=(near+c)*.5f-mid
                    val coherence=min(abs(src.u(i+2)-src.u(i-2))+abs(src.u(i+2*w)-src.u(i-2*w)),64)
                    val edge=abs(band)+abs(mid-far)*.35f
                    val confidence=edge/(edge+sigma*2.1f)*coherence/(coherence+sigma*3f)
                    val fine=if(high*band>0) high.coerceIn(-14f,14f)*.48f else 0f
                    val texture=(band*.66f+fine*.6f+(mid-far).coerceIn(-19f,19f)*.70f)*
                        detail*confidence*(1f+region*.55f)*(1f-skin*.28f)
                    val smooth=high.coerceIn(-sigma*2,sigma*2)*(1-confidence)*denoise*(if(raw) .98f else .73f)
                    val tone=curve[c]+faceCurve[c]*(.12f+.88f*region)
                    val limit=min(14f,edge*.65f+2f)
                    data[i]=(c+tone+texture.coerceIn(-limit,limit)-smooth).roundToInt().coerceIn(0,255).toByte()
                }
            }
        }
    }

    // Regularized iterations with a small symmetric blur model. The residual is bounded
    // against the original samples so edges cannot accumulate unrestricted overshoot.
    private fun refine(src:ByteArray,w:Int,h:Int,sigma:Float,strength:Float) {
        val original=src.copyOf()
        val loop=if(w*h>5000000) 1 else 2
        val rows=Array(2){ByteArray(w)}
        repeat(loop) {
            src.copyInto(rows[0],0,0,w)
            for(y in 1 until h-1) {
                val row=y*w
                val old=rows[(y-1) and 1]
                val cur=rows[y and 1]
                src.copyInto(cur,0,row,row+w)
                for(x in 1 until w-1) {
                    val i=row+x
                    val l=cur.u(x-1);val r=cur.u(x+1)
                    val t=old.u(x);val b=src.u(i+w)
                    val ref=original.u(i)
                    val grad=abs(l-r)+abs(t-b)
                    val confidence=grad/(grad+sigma*5f)
                    val predicted=(cur.u(x)*4+l+r+t+b)/8f
                    val delta=(ref-predicted)*strength*confidence
                    val corrected=(cur.u(x)+delta).roundToInt()
                    src[i]=corrected.coerceIn(max(0,ref-7),min(255,ref+7)).toByte()
                }
            }
        }
    }
}
