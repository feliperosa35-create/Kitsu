package com.example.procam

import java.nio.ByteBuffer

/** Explicit ownership; never access a buffer after returning it to the pool. */
internal class HdrBuffer(val data:ByteBuffer) {
    private var closed=false
    fun copyToArray()=ByteArray(data.capacity()).also { data.duplicate().apply { clear() }.get(it) }
    fun close() {
        if(!closed) { closed=true; NativeCore.selfieReleaseBuffer(data) }
    }
}
internal data class HdrFrame(val ts:Long,val buffer:HdrBuffer)

internal class HdrBufferPool {
    private val cached=ArrayList<HdrBuffer>(2)
    @Synchronized fun cachedBytes()=cached.sumOf { it.data.capacity().toLong() }
    @Synchronized fun obtain(size:Int):HdrBuffer? {
        val i=cached.indexOfFirst { it.data.capacity()==size }
        if(i>=0) return cached.removeAt(i)
        clear()
        return try { NativeCore.selfieAllocBuffer(size)?.let(::HdrBuffer) }
            catch(_:LinkageError) { null } catch(_:Exception) { null } catch(_:OutOfMemoryError) { null }
    }
    @Synchronized fun release(buffer:HdrBuffer,keep:Boolean=false) {
        if(keep && cached.size<2 && buffer.data.capacity()<=8*1024*1024) cached.add(buffer)
        else buffer.close()
    }
    @Synchronized fun clear() { cached.forEach { it.close() }; cached.clear() }
}

/** Copies the camera planes into one NV21 buffer, honoring arbitrary row/pixel strides and offsets.
 * Reuses row scratch; no full-frame Java allocation. */
internal class HdrNv21Packer(private val w:Int,private val h:Int) {
    private val yRow=ByteArray(w)
    private val uRow=ByteArray(w/2)
    private val vRow=ByteArray(w/2)
    private val vu=ByteArray(w)
    private var scratch=ByteArray(0)
    private fun row(src:ByteBuffer,base:Int,rowStride:Int,pixelStride:Int,y:Int,out:ByteArray) {
        require(rowStride>0 && pixelStride>0)
        val from=base.toLong()+y.toLong()*rowStride
        require(from>=0 && from+(out.size-1L)*pixelStride<src.limit())
        if(pixelStride==1) {
            src.position(from.toInt());src.get(out)
        } else {
            val n=(out.size-1)*pixelStride+1
            if(scratch.size<n) scratch=ByteArray(n)
            src.position(from.toInt());src.get(scratch,0,n)
            for(x in out.indices) out[x]=scratch[x*pixelStride]
        }
    }
    fun pack(dst:ByteBuffer,y:ByteBuffer,yr:Int,yp:Int,u:ByteBuffer,ur:Int,up:Int,v:ByteBuffer,vr:Int,vp:Int) {
        require(w>0 && h>0 && w%2==0 && h%2==0 && dst.capacity()==w*h*3/2)
        val ys=y.duplicate(); val us=u.duplicate();val vs=v.duplicate()
        val yb=ys.position();val ub=us.position();val vb=vs.position()
        dst.clear()
        for(j in 0 until h) { row(ys,yb,yr,yp,j,yRow);dst.put(yRow) }
        for(j in 0 until h/2) {
            row(us,ub,ur,up,j,uRow);row(vs,vb,vr,vp,j,vRow)
            for(i in uRow.indices) {vu[2*i]=vRow[i];vu[2*i+1]=uRow[i]}
            dst.put(vu)
        }
        dst.clear()
    }
}
