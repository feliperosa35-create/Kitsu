package com.example.procam

import kotlin.math.*

internal data class SelfieRegion(val x:Float=.5f,val y:Float=.5f,val w:Float=.48f,val h:Float=.55f,val detected:Boolean=false)
internal data class SelfieOptions(val w:Int,val h:Int,val ori:Int,val iso:Int,val face:SelfieRegion,
    val texture:Int,val noise:Int,val detail:Boolean,val skin:Boolean,val hdr:Boolean,val tone:Boolean=false,
    val liftLimit:Float=34f,val mode:Int=1,val bayer:Boolean=false,val colorNoise:Int=70,
    val multi:Boolean=false,val finalDetail:Boolean=false,val backlight:Boolean=false)
internal class SelfieFrame(val ts:Long,val data:ByteArray)
/** Observações de luminância originais, não interpoladas. A entrada 0 é a referência. */
internal class SrSamples(val planes:Array<ByteArray>,val shifts:Array<FloatArray>,val tile:Int)
internal class SelfieResult(val ref:SelfieFrame,val data:ByteArray,val used:Int,val total:Int,val bracket:Boolean,val coverage:Int=0,val samples:SrSamples?=null,val hdrApplied:Boolean=false)

internal object SelfieFusion {
    fun count(mode:Int,iso:Int,exp:Long,moving:Boolean,hdr:Boolean,single:Boolean):Int {
        if(single || mode==0) return 1
        if(moving) return if(mode==2) 1 else 2
        if(mode==2) return if(iso<300) 2 else 3
        val base=when {
            iso>=1200 || exp>60000000 -> 8
            iso>=600 || exp>35000000 -> 6
            hdr -> 5
            iso>=220 || exp>15000000 -> 4
            else -> 3
        }
        return if(mode==3) base+if(base>=6) 2 else 1 else base
    }
    private fun ByteArray.u(i:Int)=this[i].toInt() and 255
    private class Sample(val frame:SelfieFrame,val thumb:ByteArray,val mean:Float)
    private class Layer(val pix:ByteArray,val dx:Float,val dy:Float,val rot:Float,val lut:IntArray,val dark:Boolean) {
        var hits=0
        var seeds:FloatArray?=null
    }
    private class Shift(val layer:Layer,val delta:Int,val fx:Int,val fy:Int,val chroma:Int,val ux:Int)
    // Same Oklab hue axis as Retinal. Only modulates luma processing, never tints the skin.
    private val linear=DoubleArray(256) {
        val c=it/255.0
        if(c<.04045) c/12.92 else ((c+.055)/1.055).pow(2.4)
    }
    internal fun skinWeight(a:ByteArray,w:Int,h:Int,x:Int,y:Int):Float {
        var sy=0;var su=0;var sv=0
        for(j in y-6..y+6 step 4) for(i in x-6..x+6 step 4) {
            sy+=a.u(j*w+i)
            val uv=w*h+(j/2)*w+(i and -2)
            sv+=a.u(uv);su+=a.u(uv+1)
        }
        val lum=1.164*(sy/16.0-16)
        val u=su/16.0-128;val v=sv/16.0-128
        fun channel(x:Double)=linear[x.roundToInt().coerceIn(0,255)]
        val r=channel(lum+1.596*v)
        val g=channel(lum-.392*u-.813*v)
        val b=channel(lum+2.017*u)
        val l=Math.cbrt(.412221*r+.536333*g+.051446*b)
        val m=Math.cbrt(.211903*r+.680700*g+.107397*b)
        val s=Math.cbrt(.088302*r+.281719*g+.629979*b)
        val ca=1.977998*l-2.428592*m+.450594*s
        val cb=.025904*l+.782772*m-.808676*s
        val c=sqrt(ca*ca+cb*cb)
        val hue=(.78801*ca+.61566*cb)/max(.00001,c)
        return (((hue-.82)/.155).coerceIn(0.0,1.0)*((c-.012)/.033).coerceIn(0.0,1.0)*
            ((.25-c)/.095).coerceIn(0.0,1.0)).toFloat()
    }

    private fun sample(frame:SelfieFrame,w:Int,tw:Int,th:Int,scale:Int):Sample {
        val t=ByteArray(tw*th)
        var sum=0L
        for(y in 0 until th) for(x in 0 until tw) {
            val i=(y*scale+scale/2)*w+x*scale+scale/2
            val a=frame.data
            val l=(a.u(i)+a.u(i-1)+a.u(i-w)+a.u(i-w-1)+2)/4
            t[y*tw+x]=l.toByte()
            sum+=l
        }
        return Sample(frame,t,sum.toFloat()/t.size)
    }
    // Bands are geometric estimates in sensor coordinates. No landmark inference.
    private fun score(s:Sample,anchor:Sample,w:Int,h:Int,opt:SelfieOptions):Float {
        val f=opt.face
        val sharp=FloatArray(4)
        val counts=IntArray(4)
        var movement=0f
        val a=s.thumb
        for(y in 1 until h-1) for(x in 1 until w-1) {
            val i=y*w+x
            val l=a.u(i)
            val dx=(x.toFloat()/w-f.x)/f.w
            val dy=(y.toFloat()/h-f.y)/f.h
            val v=when(opt.ori){90->dx;180->-dy;270->-dx;else->dy}
            val u=abs(if(opt.ori%180==0) dx else dy)
            val band=when {
                u>.52f -> 3
                v in -.24f..-.015f -> 0
                v in -.015f.. .43f -> 1
                v in -.74f..-.28f -> 2
                else -> 3
            }
            val grad=abs(a.u(i+1)-a.u(i-1))+abs(a.u(i+w)-a.u(i-w))
            sharp[band]+=min(80,grad).toFloat() - if(l<23 || l>230) 25 else 0
            counts[band]++
            movement+=min(60,abs(l-anchor.thumb.u(i)))
        }
        for(k in 0..3) sharp[k]/=max(1,counts[k]).toFloat()
        return .35f*sharp[0]+.25f*sharp[1]+.15f*sharp[2]+.10f*sharp[3]-.15f*movement/a.size
    }

    // Refine the global estimate on each tile, then fit the local minimum to 1/8 px.
    private fun fit(ref:ByteArray,l:Layer,x:Int,y:Int,w:Int,h:Int,threshold:Int):Shift? {
        val dx=l.dx-(y-h*.5f)*l.rot
        val dy=l.dy+(x-w*.5f)*l.rot
        var bx=dx.roundToInt()
        var by=dy.roundToInt()
        fun cost(u:Int,v:Int):Int {
            if(x+u !in 16..w-16 || y+v !in 16..h-16) return 100000
            var c=0
            for(j in -14..14 step 4) {
                var p=(y+j)*w+x-14
                val d=v*w+u
                repeat(8) {
                    c+=min(46,abs(ref.u(p)-l.lut[l.pix.u(p+d)]))
                    p+=4
                }
            }
            return c
        }
        var best=cost(bx,by)
        for(step in intArrayOf(4,2,1)) {
            val cx=bx;val cy=by
            for(u in -1..1) for(v in -1..1) {
                if(u==0 && v==0) continue
                val c=cost(cx+u*step,cy+v*step)
                if(c<best) {best=c;bx=cx+u*step;by=cy+v*step}
            }
        }
        if(best>64*threshold) return null
        fun sub(a:Int,b:Int)=if(a>=100000 || b>=100000) 0 else
            (4*(a-b)/max(1,a+b-2*best)).coerceIn(-4,4)
        val sx=8*bx+sub(cost(bx-1,by),cost(bx+1,by))
        val sy=8*by+sub(cost(bx,by-1),cost(bx,by+1))
        val u=sx shr 3;val v=sy shr 3
        if(x+u !in 16..w-16 || y+v !in 16..h-16) return null
        return Shift(l,v*w+u,sx and 7,sy and 7,((sy+8) shr 4)*w+2*((sx+8) shr 4),u)
    }
    fun mergeHdrDirect(frames:List<HdrFrame>,o:SelfieOptions,total:Int):SelfieResult {
        val first=frames.first()
        val out=ByteArray(first.buffer.data.capacity())
        val stats=IntArray(3)
        val f=o.face
        val ok=NativeCore.available && try {
            NativeCore.selfieHdrDirect(frames.map { it.buffer.data }.toTypedArray(),out,o.w,o.h,o.iso,
                floatArrayOf(f.x,f.y,f.w,f.h),if(o.backlight) 1 else 0,
                NativeCore.threads().coerceAtMost(if(DeviceProfile.modestGpu) 3 else 4),stats)
        } catch(_:LinkageError) { false } catch(_:Exception) { false } catch(_:OutOfMemoryError) { false }
        if(!ok || stats[0] !in frames.indices) {
            val ref=SelfieFrame(first.ts,first.buffer.copyToArray())
            return SelfieResult(ref,ref.data,1,total,false)
        }
        val selected=frames[stats[0]]
        val ref=SelfieFrame(selected.ts,selected.buffer.copyToArray())
        if(o.texture>0 || o.noise>0 || o.colorNoise>0 || o.tone)
            SelfieFinish.apply(out,o.copy(liftLimit=min(o.liftLimit,8f)))
        return SelfieResult(ref,out,stats[1],total,false,stats[2],hdrApplied=true)
    }
    fun mergeHdr(frames:List<SelfieFrame>,o:SelfieOptions,total:Int):SelfieResult {
        val first=frames.first()
        val out=ByteArray(first.data.size)
        val stats=IntArray(3)
        val f=o.face
        val ok=NativeCore.available && try {
            NativeCore.selfieHdr(frames.map { it.data }.toTypedArray(),out,o.w,o.h,o.iso,
                floatArrayOf(f.x,f.y,f.w,f.h),if(o.backlight) 1 else 0,
                NativeCore.threads().coerceAtMost(if(DeviceProfile.modestGpu) 3 else 4),stats)
        } catch(_:LinkageError) { false } catch(_:Exception) { false } catch(_:OutOfMemoryError) { false }
        if(!ok || stats[0] !in frames.indices)
            return SelfieResult(first,first.data,1,total,false)
        // Optional existing user controls remain available; no unnecessary full-frame pass by default.
        if(o.texture>0 || o.noise>0 || o.colorNoise>0 || o.tone)
            SelfieFinish.apply(out,o.copy(liftLimit=min(o.liftLimit,8f)))
        return SelfieResult(frames[stats[0]],out,stats[1],total,false,stats[2],hdrApplied=true)
    }

    fun merge(frames:List<SelfieFrame>,o:SelfieOptions):SelfieResult {
        val w=o.w;val h=o.h;val pixels=w*h
        require(w>=32 && h>=32 && w%2==0 && h%2==0 && frames.all {it.data.size==pixels*3/2})
        val scale=max(2,max(w,h)/360)
        val tw=w/scale;val th=h/scale
        val samples=frames.map { sample(it,w,tw,th,scale) }
        val anchor=samples.first()
        val candidates=samples.filter { abs(it.mean-anchor.mean)<max(6f,anchor.mean*.12f) }
        val ref=candidates.maxByOrNull { score(it,anchor,tw,th,o) } ?: anchor
        val a=ref.frame.data
        val out=a.copyOf()
        val layers=samples.mapNotNull { t ->
            if(t===ref) return@mapNotNull null
            val gain=(ref.mean-16).coerceAtLeast(8f)/(t.mean-16).coerceAtLeast(8f)
            val dark=gain>1.14f
            if(gain !in .82f..2.5f || (dark && !o.hdr)) return@mapNotNull null
            val lut=IntArray(256) { ((it-16)*gain+16).roundToInt().coerceIn(0,255) }
            val pose=FloatArray(4)
            val normalized=ByteArray(t.thumb.size) { lut[t.thumb.u(it)].toByte() }
            val ok=NativeCore.tryMotion { NativeCore.motionEstimate(ref.thumb,normalized,tw,th,pose) }
            if(!ok || pose.any { !it.isFinite() }) pose.fill(0f)
            if(abs(pose[0])>tw*.1 || abs(pose[1])>th*.1 || abs(pose[2])>.1) return@mapNotNull null
            Layer(t.frame.data,pose[0]*scale,pose[1]*scale,pose[2],lut,dark)
        }
        // Não usar exposições de HDR para reconstruir textura. Até três planos extras.
        val tilesWide=(w+31)/32
        val candidatesSR=if(o.multi) layers.filter { !it.dark && abs(it.lut[160]-160)<=9 }.take(3) else emptyList()
        if(candidatesSR.size>=2) for(layer in candidatesSR) layer.seeds=FloatArray(tilesWide*((h+31)/32)*2){Float.NaN}
        val threshold=(10+sqrt(o.iso.toFloat())*.52f).toInt().coerceIn(12,36)
        val f=o.face
        val noise=o.noise.coerceIn(0,100)
        var weighted=0.0
        var area=0
        for(top in 0 until h step 32) for(left in 0 until w step 32) {
            val x=min(left+16,w-16);val y=min(top+16,h-16)
            val shifts=layers.mapNotNull { fit(a,it,x,y,w,h,threshold) }
            for (d in shifts) d.layer.seeds?.let { grid ->
                val t=((top/32)*tilesWide + left/32)*2
                grid[t]=d.ux+d.fx/8f
                grid[t+1]=(d.delta-d.ux)/w+d.fy/8f
            }
            val dx=(x.toFloat()/w-f.x)/f.w;val dy=(y.toFloat()/h-f.y)/f.h
            val onFace=dx*dx+dy*dy<=.25f
            for(j in top until min(top+32,h)) for(i in left until min(left+32,w)) {
                if(i<2 || j<2 || i>=w-2 || j>=h-2) continue
                val p=j*w+i
                val l=a.u(p)
                val uv=pixels+(j shr 1)*w+(i and -2)
                val chroma=(i or j) and 1==0
                var sum=l*100;var weight=100
                var v=0;var u=0;var cw=0
                for(k in shifts.indices) {
                    val d=shifts[k];val layer=d.layer;val b=layer.pix
                    val q=p+d.delta
                    if(q<0 || q+w+1>=pixels || (i+d.ux) !in 0 until w-1) continue
                    val fx=d.fx;val fy=d.fy
                    val raw=((b.u(q)*(8-fx)+b.u(q+1)*fx)*(8-fy)+(b.u(q+w)*(8-fx)+b.u(q+w+1)*fx)*fy+32) shr 6
                    val aligned=layer.lut[raw]
                    val diff=abs(l-aligned)
                    if(diff>=threshold*2) continue
                    var z=noise*(2*threshold-diff)/(2*threshold)
                    var value=aligned
                    if(layer.dark) {
                        if(l<185 || raw>232) continue
                        val t=(l-185).coerceIn(0,50)
                        value=(aligned*(50-t)+(185+(raw-130).coerceIn(0,100)/2)*t)/50
                        z=t*3
                    } else if(o.detail && !o.multi && diff<threshold && (fx!=0 || fy!=0)) {
                        // Back-project the nearest sample at its measured fractional position.
                        val nx=fx shr 2;val ny=fy shr 2
                        val near=b.u(q+nx+ny*w)
                        val rx=abs(nx*8-fx);val ry=abs(ny*8-fy)
                        val ix=2*nx-1;val iy=(2*ny-1)*w
                        val prediction=((l*(8-rx)+a.u(p+ix)*rx)*(8-ry)+
                            (a.u(p+iy)*(8-rx)+a.u(p+iy+ix)*rx)*ry+32) shr 6
                        value+=((layer.lut[near]-prediction)/3).coerceIn(-4,4)
                    }
                    if(z==0) continue
                    sum+=value*z;weight+=z
                    layer.hits++
                    if(chroma && !layer.dark) {
                        val c=uv+d.chroma
                        if((i+d.ux) in 2 until w-2 && c>=pixels && c+1<b.size && abs(a.u(uv)-b.u(c))+abs(a.u(uv+1)-b.u(c+1))<38) {
                            v+=b.u(c)*z;u+=b.u(c+1)*z;cw+=z
                        }
                    }
                }
                if(cw>0) {
                    out[uv]=((v+a.u(uv)*100+(100+cw)/2)/(100+cw)).toByte()
                    out[uv+1]=((u+a.u(uv+1)*100+(100+cw)/2)/(100+cw)).toByte()
                }
                val base=(sum+weight/2)/weight
                if(onFace) { area++;weighted+=(weight-100).toDouble()/weight }
                out[p]=base.coerceIn(0,255).toByte()
            }
        }
        val useful=layers.filter { it.hits>=pixels/10 }
        SelfieFinish.apply(out,o)
        val extra=candidatesSR.filter { it.seeds!=null && (it.hits>=pixels/10 || noise==0) }
        val srData=if(extra.size<2) null else SrSamples(
            (listOf(a)+extra.map { it.pix }).toTypedArray(),extra.map { it.seeds!! }.toTypedArray(),32)
        return SelfieResult(ref.frame,out,1+useful.size,frames.size,layers.any {it.dark && it.hits>=pixels/200},(100*weighted/max(1,area)).roundToInt(),srData)
    }
}
