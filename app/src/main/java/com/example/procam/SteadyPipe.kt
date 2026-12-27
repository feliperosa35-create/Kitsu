package com.example.procam

import android.opengl.GLES30 as G
import android.opengl.Matrix
import java.nio.ByteBuffer

// All access is on film-gl, with its EGL context current. Each slot owns the
// original (sensor-space) image, transform, timestamp and matching readback.
// `count` texturas em anel: 2 no caminho normal; em Cinema+ o gravador volta `frames` quadros atrás e precisa de mais.
internal class SteadyPipe(val width:Int,val height:Int,count:Int=2) {
    class Slot {
        val transform=FloatArray(16)
        var timestamp=0L
        var fence=0L
        var texture=0
        var pbo=0
        var framebuffer=0
        var index=0
        var seq=0L
    }
    private val slots=Array(count){ i -> Slot().also { it.index=i } }
    private val textures=IntArray(count)
    private val buffers=IntArray(count)
    private val fbos=IntArray(count)
    private var counter=0L
    private val identity=FloatArray(16).also { Matrix.setIdentityM(it,0) }
    private var late=0
    private var next=0
    private var saved:Slot?=null
    private var blit:FilmProgram?=null
    private var film:FilmProgram?=null
    private var lite:FilmProgram?=null
    private var liteFailed=false
    fun liteLook(allowCompile:Boolean=true):FilmProgram? {
        if (!allowCompile) return lite
        if(liteFailed) return null
        return try { lite ?: FilmProgram(false,DeviceProfile.previewTaps,lite=true).also { lite=it } }
        catch(ex:RuntimeException) {
            liteFailed=true

            null
        }
    }
    val copy get()=checkNotNull(blit)
    fun look():FilmProgram = film ?: FilmProgram(false, DeviceProfile.previewTaps).also { film=it }

    fun init(withFilm:Boolean) {
        try {
            blit=FilmProgram(false,0,customFragment=FilmShader.COPY_EXTERNAL
                .replace("#extension GL_OES_EGL_image_external : require","")
                .replace("samplerExternalOES","sampler2D").replace("mediump","highp"))
            if(withFilm) look()
            G.glGenTextures(slots.size,textures,0)
            G.glGenFramebuffers(slots.size,fbos,0)
            G.glGenBuffers(slots.size,buffers,0)
            G.glActiveTexture(G.GL_TEXTURE0)
            for(i in slots.indices) {
                val slot=slots[i]
                slot.texture=textures[i];slot.pbo=buffers[i];slot.framebuffer=fbos[i]
                check(slot.texture!=0 && slot.pbo!=0 && slot.framebuffer!=0)
                G.glBindTexture(G.GL_TEXTURE_2D,slot.texture)
                G.glTexParameteri(G.GL_TEXTURE_2D,G.GL_TEXTURE_MIN_FILTER,G.GL_LINEAR)
                G.glTexParameteri(G.GL_TEXTURE_2D,G.GL_TEXTURE_MAG_FILTER,G.GL_LINEAR)
                G.glTexParameteri(G.GL_TEXTURE_2D,G.GL_TEXTURE_WRAP_S,G.GL_CLAMP_TO_EDGE)
                G.glTexParameteri(G.GL_TEXTURE_2D,G.GL_TEXTURE_WRAP_T,G.GL_CLAMP_TO_EDGE)
                G.glTexStorage2D(G.GL_TEXTURE_2D,1,G.GL_RGBA8,width,height)
                G.glBindFramebuffer(G.GL_FRAMEBUFFER,slot.framebuffer)
                G.glFramebufferTexture2D(G.GL_FRAMEBUFFER,G.GL_COLOR_ATTACHMENT0,G.GL_TEXTURE_2D,slot.texture,0)
                check(G.glCheckFramebufferStatus(G.GL_FRAMEBUFFER)==G.GL_FRAMEBUFFER_COMPLETE)
                G.glBindBuffer(G.GL_PIXEL_PACK_BUFFER,slot.pbo)
                G.glBufferData(G.GL_PIXEL_PACK_BUFFER,BYTES,null,G.GL_STREAM_READ)
                check(G.glGetError()==G.GL_NO_ERROR)
            }
        } finally {
            G.glBindBuffer(G.GL_PIXEL_PACK_BUFFER,0)
            G.glBindFramebuffer(G.GL_FRAMEBUFFER,0)
            G.glBindTexture(G.GL_TEXTURE_2D,0)
        }
    }

    // Called with the 90x160 sample framebuffer bound. No direct CPU read here.
    fun submit(source:FilmProgram,matrix:FloatArray,time:Long) {
        val slot=slots[next]
        check(slot!==saved)
        if(slot.fence!=0L) {
            // The driver still owned this slot two frames ago. Retire its storage.
            G.glDeleteSync(slot.fence)
            slot.fence=0L
            G.glBindBuffer(G.GL_PIXEL_PACK_BUFFER,slot.pbo)
            G.glBufferData(G.GL_PIXEL_PACK_BUFFER,BYTES,null,G.GL_STREAM_READ)
        }
        try {
            G.glBindBuffer(G.GL_PIXEL_PACK_BUFFER,slot.pbo)
            G.glReadPixels(0,0,90,160,G.GL_RGBA,G.GL_UNSIGNED_BYTE,0)
            slot.fence=G.glFenceSync(G.GL_SYNC_GPU_COMMANDS_COMPLETE,0)
            check(slot.fence!=0L && G.glGetError()==G.GL_NO_ERROR)
            G.glBindBuffer(G.GL_PIXEL_PACK_BUFFER,0)
            G.glBindFramebuffer(G.GL_FRAMEBUFFER,slot.framebuffer)
            G.glViewport(0,0,width,height)
            source.drawCopy(identity)
            check(G.glGetError()==G.GL_NO_ERROR)
            matrix.copyInto(slot.transform)
            slot.timestamp=time
            slot.seq=++counter
            G.glFlush()
        } finally {
            G.glBindBuffer(G.GL_PIXEL_PACK_BUFFER,0)
            G.glBindFramebuffer(G.GL_FRAMEBUFFER,0)
        }
    }
    fun advance():Slot? {
        val prior=saved
        saved=slots[next]
        next=(next+1)%slots.size
        return prior
    }
    // O quadro enviado `back` posições antes de `slot`, ou null se já foi reaproveitado.
    fun older(slot:Slot,back:Int):Slot? {
        if(back<=0 || back>=slots.size-1) return null
        val candidate=slots[((slot.index-back)%slots.size+slots.size)%slots.size]
        return if(candidate.seq==slot.seq-back && candidate.timestamp!=0L) candidate else null
    }
    fun drain():Slot? = saved.also {saved=null}
    fun read(slot:Slot,pixels:ByteBuffer):ByteBuffer? {
        when(G.glClientWaitSync(slot.fence,0,0L)) {
            G.GL_TIMEOUT_EXPIRED -> {
                // Avoid silently running without stabilization on a broken fence implementation.
                check(++late<6) { "Seis leituras consecutivas atrasadas" }
                return null
            }
            G.GL_WAIT_FAILED -> error("Falha na sincronização da GPU")
        }
        late=0
        G.glDeleteSync(slot.fence)
        slot.fence=0
        G.glBindBuffer(G.GL_PIXEL_PACK_BUFFER,slot.pbo)
        try {
            val mapped=G.glMapBufferRange(G.GL_PIXEL_PACK_BUFFER,0,BYTES,G.GL_MAP_READ_BIT) as? ByteBuffer
                ?: error("Falha ao mapear a miniatura")
            try {
                pixels.clear()
                pixels.put(mapped)
                pixels.flip()
            } finally {check(G.glUnmapBuffer(G.GL_PIXEL_PACK_BUFFER))}
            return pixels
        } finally {G.glBindBuffer(G.GL_PIXEL_PACK_BUFFER,0)}
    }
    fun release() {
        for(slot in slots) if(slot.fence!=0L) G.glDeleteSync(slot.fence)
        G.glDeleteBuffers(slots.size,buffers,0)
        G.glDeleteFramebuffers(slots.size,fbos,0)
        G.glDeleteTextures(slots.size,textures,0)
        blit?.release();film?.release();lite?.release()
        saved=null
    }
    companion object { const val BYTES=90*160*4 }
}

