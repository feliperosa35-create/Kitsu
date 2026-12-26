package com.example.procam

import kotlin.math.*

/** Two separable passes over NV21. Guide with block luma and joint V/U distance.
 * The Y plane is never written. A single half-frame scratch buffer serves both axes.
 */
internal object SelfieChroma {
    private fun ByteArray.u(i:Int)=this[i].toInt() and 255
    fun apply(data:ByteArray,o:SelfieOptions) {
        val w=o.w;val h=o.h;val base=w*h
        if(o.colorNoise<=0 || w<12 || h<12) return
        var noise=0;var samples=0
        for(y in 2 until h/2-1 step 5) for(x in 2 until w-4 step 10) {
            val l=2*y*w+x
            if(abs(data.u(l)-data.u(l+2))>16) continue
            val p=base+y*w+x
            noise+=min(18,abs(data.u(p)-data.u(p+2))+abs(data.u(p+1)-data.u(p+3)))
            samples++
        }
        val level=noise.toFloat()/max(1,samples)
        if(level<.12f) return
        val amount=(o.colorNoise*.01f*(.78f+min(.64f,level*.24f))).coerceIn(0f,.98f)
        val radius=if(o.mode==2 || level<1.6f) 2 else 4
        val temp=ByteArray(base/2)
        val guide=ByteArray(base/4)
        for(y in 0 until h/2) for(x in 0 until w step 2) {
            val p=2*y*w+x
            guide[(y*w+x)/2]=((data.u(p)+data.u(p+1)+data.u(p+w)+data.u(p+w+1)+2)/4).toByte()
        }
        val cLimit=(9+level*3).toInt().coerceIn(10,32)
        val color=IntArray(511){ (cLimit-it).coerceAtLeast(0) }
        val light=IntArray(256){ (34-it).coerceAtLeast(0) }
        val blend=(amount*256).roundToInt()
        for(axis in 0..1) {
            val src=if(axis==0) data else temp
            val offset=if(axis==0) base else 0
            val step=if(axis==0) 2 else w
            for(y in 0 until h/2) for(x in 0 until w step 2) {
                val p=y*w+x
                val v=src.u(offset+p);val u=src.u(offset+p+1)
                val l=guide.u(p/2)
                var sv=0;var su=0;var total=0
                val pos=if(axis==0) x/2 else y
                val end=(if(axis==0) w else h)/2-1
                for(k in -min(pos,radius)..min(end-pos,radius)) {
                    val q=p+k*step
                    val a=src.u(offset+q);val b=src.u(offset+q+1)
                    val weight=color[abs(a-v)+abs(b-u)]*light[abs(guide.u(q/2)-l)]*(radius+1-abs(k))
                    sv+=a*weight;su+=b*weight;total+=weight
                }
                val av=(sv+total/2)/total;val au=(su+total/2)/total
                if(axis==0) {temp[p]=av.toByte();temp[p+1]=au.toByte()}
                else {
                    val first=data.u(base+p);val second=data.u(base+p+1)
                    data[base+p]=(first+(((av-first)*blend+128) shr 8)).toByte()
                    data[base+p+1]=(second+(((au-second)*blend+128) shr 8)).toByte()
                }
            }
        }
    }
}
