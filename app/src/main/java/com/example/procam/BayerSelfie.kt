package com.example.procam

import kotlin.math.*

internal class BayerCamera(val format:Int,val black:IntArray,val white:Int,val wb:FloatArray,
    val matrix:FloatArray,val shot:Float,val read:Float)

/** Full size Bayer input. All offsets preserve CFA phase. */
internal object BayerSelfie {
    private fun ByteArray.raw(i:Int)=(this[2*i].toInt() and 255) or ((this[2*i+1].toInt() and 255) shl 8)
    private fun ByteArray.put(i:Int,v:Int) {
        this[2*i]=v.toByte();this[2*i+1]=(v shr 8).toByte()
    }
    private fun delta(ref:ByteArray,b:ByteArray,x:Int,y:Int,w:Int,h:Int,limit:Int):Int? {
        var dx=0;var dy=0
        fun cost(u:Int,v:Int):Int {
            if(x+u<16 || y+v<16 || x+u>w-16 || y+v>h-16) return Int.MAX_VALUE
            var value=0
            for(j in -14..13 step 5) for(i in -14..13 step 5) {
                val p=(y+j)*w+x+i
                val q=p+v*w+u
                val a0=ref.raw(p)+ref.raw(p+1)+ref.raw(p+w)+ref.raw(p+w+1)
                val a1=b.raw(q)+b.raw(q+1)+b.raw(q+w)+b.raw(q+w+1)
                value+=min(limit*8,abs(a0-a1))
            }
            return value
        }
        var score=cost(0,0)
        for(step in intArrayOf(8,4,2)) {
            val bx=dx;val by=dy
            for(j in -1..1) for(i in -1..1) {
                if(i==0 && j==0) continue
                val u=bx+i*step;val v=by+j*step
                val c=cost(u,v)
                if(c+max(20,score/18)<score) {score=c;dx=u;dy=v}
            }
        }
        return if(score<limit*4*36) dy*w+dx else null
    }

    fun merge(frames:List<SelfieFrame>,o:SelfieOptions,c:BayerCamera,compare:Boolean,total:Int):SelfieResult {
        val w=o.w;val h=o.h
        require(c.format in 0..3 && c.white>c.black.maxOrNull()!! && frames.isNotEmpty())
        require(frames.all { it.data.size==w*h*2 })
        val ref=frames.first()
        val src=ref.data
        val range=c.white-c.black.average().roundToInt()
        val shot=c.shot.takeIf { it.isFinite() }?.coerceIn(.00001f,.05f) ?: .002f
        val read=c.read.takeIf { it.isFinite() }?.coerceIn(0f,.005f) ?: .00002f
        val tolerance=IntArray(c.white.coerceAtMost(65535)+1) {
            max(3,(2.8f*range*sqrt(read+shot*max(0,it-c.black[0])/range)).roundToInt())
        }
        val gains=FloatArray(4) { pos ->
            val rgb=when(pos xor c.format) {0->0;3->3;else->if(pos<2) 1 else 2}
            val wb=c.wb[rgb].takeIf { it.isFinite() && it>0f } ?: 1f
            wb.coerceIn(.4f,5f)/(c.white-c.black[pos])
        }
        var average=0.0;var samples=0
        for(y in 0 until h-1 step 16) for(x in 0 until w-1 step 16) {
            val p=y*w+x
            val g=c.format xor 1
            average+=(src.raw(p+(g shr 1)*w+(g and 1))-c.black[g])*gains[g]
            samples++
        }
        val gain=(.16/max(.002,average/max(1,samples))).coerceIn(.8,12.0).toFloat()
        val baseline=if(compare) develop(src,o,c,gains,gain,0f) else null
        val count=IntArray(frames.size)
        var weight=0.0;var area=0
        // Per-tile fusion writes into a separate plane to keep the reference immutable for alignment.
        val fused=if(frames.size>1) src.copyOf() else src
        if(frames.size>1) for(top in 0 until h step 32) for(left in 0 until w step 32) {
            val x=min(left+16,w-16);val y=min(top+16,h-16)
            val u=(x.toFloat()/w-o.face.x)/o.face.w;val v=(y.toFloat()/h-o.face.y)/o.face.h
            val face=u*u+v*v<.25f
            val tol=tolerance[min(src.raw(y*w+x),tolerance.lastIndex)]
            val offsets=IntArray(frames.size) { k ->
                if(k==0) 0 else delta(src,frames[k].data,x,y,w,h,tol) ?: Int.MIN_VALUE
            }
            for(j in top until min(top+32,h)) for(i in left until min(left+32,w)) {
                val p=j*w+i
                val a=src.raw(p)
                val t=tolerance[min(a,tolerance.lastIndex)]
                var sum=a*100;var den=100
                for(k in 1 until frames.size) {
                    if(offsets[k]==Int.MIN_VALUE) continue
                    val b=frames[k].data.raw(p+offsets[k])
                    val d=abs(b-a)
                    if(d>=t) continue
                    val z=(t-d)*o.noise/t
                    if(z<1) continue
                    count[k]++
                    sum+=b*z;den+=z
                }
                fused.put(p,(sum+den/2)/den)
                if(face) {weight+=(den-100).toDouble()/den;area++}
            }
        }
        val data=develop(fused,o,c,gains,gain,o.noise/100f)
        val original=SelfieFrame(ref.ts,baseline ?: data)
        SelfieFinish.apply(data,if(gain>=6f) o.copy(texture=o.texture/3, liftLimit=14f,bayer=true) else o.copy(bayer=true))
        return SelfieResult(original,data,1+count.count {it>=w*h/10},total,false,(100*weight/max(1,area)).roundToInt())
    }

    private fun develop(raw:ByteArray,o:SelfieOptions,c:BayerCamera,g:FloatArray,exposure:Float,noise:Float):ByteArray {
        val w=o.w;val h=o.h
        val out=ByteArray(w*h*3/2)
        val m=c.matrix
        val dim=exposure>=6f && noise>0f
        val lut=IntArray(16385) {
            val v=it/4096.0
            val linear=if(v<.7) v else .7+.3*(1-exp(-((v-.7)/.3)))
            val encoded=if(linear<.0031308) linear*12.92 else 1.055*linear.pow(1/2.4)-.055
            // Limit the slope close to black so lifting the face doesn't amplify tiny offsets.
            val toe=if(dim && linear<.045) linear*(7.9-60*linear) else encoded
            (255*toe).roundToInt().coerceIn(0,255)
        }
        fun code(v:Float)=lut[(v*exposure*4096).toInt().coerceIn(0,16384)]
        // Three rows of normalized samples. Average only like-color neighbours for noise reduction.
        val lines=Array(3){ FloatArray(w) }
        // When the scene is close to black, average before gamma and clipping.
        // Rolling columns keep the 9x9 same-colour neighbourhood bounded in memory.
        val columns=Array(2){IntArray(w)}
        val sums=IntArray(2)
        fun addRow(columns:IntArray,y:Int,sign:Int) {
            val i=y*w
            for(x in 0 until w) columns[x]+=sign*raw.raw(i+x)
        }
        fun row(y:Int) {
            val line=lines[y%3]
            val col=columns[y and 1]
            if(dim) {
                if(y<2) for(dy in -8..8 step 2) addRow(col,(y+dy).coerceIn(y,h-2+y),1)
                else {
                    addRow(col,max(y and 1,y-10),-1)
                    addRow(col,min(h-2+(y and 1),y+8),1)
                }
                for(k in 0..1) {
                    sums[k]=0
                    for(dx in -8..8 step 2) sums[k]+=col[max(k,k+dx)]
                }
            }
            for(x in 0 until w) {
                val p=y*w+x
                val k=(y and 1)*2+(x and 1)
                val black=c.black[k]
                val value=raw.raw(p)-black
                var a=value.toFloat()
                if(dim) {
                    val phase=x and 1
                    if(x>=2) sums[phase]+=col[min(w-2+phase,x+8)]-col[max(phase,x-10)]
                    val broad=sums[phase]/81f-black
                    val short=if(x>=2 && x<w-2 && y>=2 && y<h-2)
                        (raw.raw(p-2)+raw.raw(p+2)+raw.raw(p-2*w)+raw.raw(p+2*w)+value+black)*.2f-black
                    else broad
                    val delta=short-broad
                    val amount=(noise*1.5f).coerceAtMost(1f)
                    val edge=(abs(delta)-max(3f,(c.white-black)*.006f)).coerceAtLeast(0f)
                    val filtered=broad+delta*edge/(edge+10f)
                    a+=(filtered-a)*amount
                } else if(x>=2 && x<w-2 && y>=2 && y<h-2 && noise>0f) {
                    val low=(raw.raw(p-2)+raw.raw(p+2)+raw.raw(p-2*w)+raw.raw(p+2*w))*.25f-black
                    val range=(c.white-black).toFloat()
                    val variance=(c.shot.coerceIn(.00001f,.05f)*max(0f,low)*range+c.read.coerceIn(0f,.005f)*range*range+1f)
                    val d=a-low
                    a-=d*noise*variance/(variance+.32f*d*d)
                }
                line[x]=a*g[k]
            }
        }
        row(0)
        val cr=IntArray(w);val cb=IntArray(w)
        for(y in 0 until h) {
            if(y+1<h) row(y+1)
            val prev=lines[(if(y==0) 1 else y-1)%3]
            val cur=lines[y%3]
            val next=lines[(if(y==h-1) h-2 else y+1)%3]
            var vs=0;var us=0
            for(x in 0 until w) {
                val l=if(x==0) 1 else x-1;val r=if(x==w-1) w-2 else x+1
                val k=((y and 1)*2+(x and 1)) xor c.format
                val red:Float;val green:Float;val blue:Float
                val a=(cur[l]+cur[r])*.5f;val b=(prev[x]+next[x])*.5f
                if(k==0 || k==3) {
                    val dh=abs(cur[l]-cur[r])+.001f;val dv=abs(prev[x]-next[x])+.001f
                    green=(a*dv+b*dh)/(dh+dv)
                    val diag=(prev[l]+prev[r]+next[l]+next[r])*.25f
                    red=if(k==0) cur[x] else diag
                    blue=if(k==3) cur[x] else diag
                } else {
                    green=cur[x]
                    red=if(k==1) a else b
                    blue=if(k==1) b else a
                }
                val rr=code(m[0]*red+m[1]*green+m[2]*blue)
                val gg=code(m[3]*red+m[4]*green+m[5]*blue)
                val bb=code(m[6]*red+m[7]*green+m[8]*blue)
                out[y*w+x]=(16+((66*rr+129*gg+25*bb+128) shr 8)).toByte()
                val v=112*rr-94*gg-18*bb
                val u=112*bb-38*rr-74*gg
                if(y%2==0) { cr[x]=v;cb[x]=u }
                else {
                    vs+=v+cr[x];us+=u+cb[x]
                    if(x%2==1) {
                        val i=w*h+y/2*w+x-1
                        out[i]=(128+vs/1024).coerceIn(16,240).toByte()
                        out[i+1]=(128+us/1024).coerceIn(16,240).toByte()
                        vs=0;us=0
                    }
                }
            }
        }
        // Chroma filtering is shared with YUV in SelfieFinish. Retain only the dark floor guard.
        if(noise>0f && exposure>4f) {
            for(y in 0 until h/2) for(x in 0 until w step 2) {
                val l=out[2*y*w+x].toInt() and 255
                if(l>=81) continue
                val trust=((l-16)/65f).coerceIn(.42f,1f)
                val p=w*h+y*w+x
                for(k in p..p+1) out[k]=(128+trust*((out[k].toInt() and 255)-128)).roundToInt().toByte()
            }
        }
        return out
    }
}
