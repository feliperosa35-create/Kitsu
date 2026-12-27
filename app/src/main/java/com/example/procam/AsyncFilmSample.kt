package com.example.procam

import android.graphics.Bitmap
import android.opengl.GLES30 as G
import android.os.SystemClock
import java.nio.ByteBuffer

/**
 * One bounded readback slot, owned by film-gl. A fence is polled with zero
 * timeout on later frames: no waiting for the GPU on the rendering thread.
 * The temporary FBO has only the resolution needed for the measurement.
 */
internal class AsyncFilmSample {
    private var fbo = 0
    private var texture = 0
    private var buffer = 0
    private var width = 0
    private var height = 0
    private var fence = 0L
    private var submitted = 0L
    private var callback: ((Bitmap?) -> Unit)? = null
    private var disabled = false
    val busy get() = callback != null

    private fun allocate(w: Int, h: Int) {
        if (width == w && height == h && buffer != 0) return
        val id = IntArray(1)
        if (texture == 0) {
            G.glGenTextures(1, id, 0); texture = id[0]
            G.glGenFramebuffers(1, id, 0); fbo = id[0]
            G.glGenBuffers(1, id, 0); buffer = id[0]
        }
        check(texture != 0 && fbo != 0 && buffer != 0)
        G.glActiveTexture(G.GL_TEXTURE6)
        G.glBindTexture(G.GL_TEXTURE_2D, texture)
        G.glTexParameteri(G.GL_TEXTURE_2D, G.GL_TEXTURE_MIN_FILTER, G.GL_LINEAR)
        G.glTexParameteri(G.GL_TEXTURE_2D, G.GL_TEXTURE_MAG_FILTER, G.GL_LINEAR)
        G.glTexImage2D(G.GL_TEXTURE_2D, 0, G.GL_RGBA8, w, h, 0, G.GL_RGBA, G.GL_UNSIGNED_BYTE, null)
        G.glBindFramebuffer(G.GL_FRAMEBUFFER, fbo)
        G.glFramebufferTexture2D(G.GL_FRAMEBUFFER, G.GL_COLOR_ATTACHMENT0, G.GL_TEXTURE_2D, texture, 0)
        check(G.glCheckFramebufferStatus(G.GL_FRAMEBUFFER) == G.GL_FRAMEBUFFER_COMPLETE)
        G.glBindBuffer(G.GL_PIXEL_PACK_BUFFER, buffer)
        G.glBufferData(G.GL_PIXEL_PACK_BUFFER, w * h * 4, null, G.GL_STREAM_READ)
        G.glBindBuffer(G.GL_PIXEL_PACK_BUFFER, 0)
        G.glActiveTexture(G.GL_TEXTURE0)
        width = w; height = h
    }

    fun submit(w: Int, h: Int, displayW: Int, displayH: Int,
               draw: (() -> Unit)?, done: (Bitmap?) -> Unit): Boolean {
        if (disabled || busy) return false
        try {
            // Clear leftover errors only when making an occasional auxiliary read.
            for (i in 0 until 8) if (G.glGetError() == G.GL_NO_ERROR) break
            allocate(w, h)
            if (draw != null) {
                G.glBindFramebuffer(G.GL_FRAMEBUFFER, fbo)
                G.glViewport(0, 0, w, h)
                draw()
            } else {
                // Copy the actual displayed image, in top-down Bitmap order.
                G.glBindFramebuffer(G.GL_READ_FRAMEBUFFER, 0)
                G.glBindFramebuffer(G.GL_DRAW_FRAMEBUFFER, fbo)
                G.glBlitFramebuffer(0, displayH, displayW, 0, 0, 0, w, h,
                    G.GL_COLOR_BUFFER_BIT, G.GL_LINEAR)
                G.glBindFramebuffer(G.GL_FRAMEBUFFER, fbo)
            }
            G.glBindBuffer(G.GL_PIXEL_PACK_BUFFER, buffer)
            G.glReadPixels(0, 0, w, h, G.GL_RGBA, G.GL_UNSIGNED_BYTE, 0)
            fence = G.glFenceSync(G.GL_SYNC_GPU_COMMANDS_COMPLETE, 0)
            check(fence != 0L && G.glGetError() == G.GL_NO_ERROR)
            submitted = SystemClock.uptimeMillis()
            callback = done
            return true
        } catch (_: RuntimeException) {
            disabled = true
            release()
            return false
        } finally {
            G.glBindBuffer(G.GL_PIXEL_PACK_BUFFER, 0)
            G.glBindFramebuffer(G.GL_FRAMEBUFFER, 0)
            G.glViewport(0, 0, displayW, displayH)
            G.glActiveTexture(G.GL_TEXTURE0)
        }
    }

    fun poll() {
        val done = callback ?: return
        val status = G.glClientWaitSync(fence, 0, 0L)
        if (status == G.GL_TIMEOUT_EXPIRED && SystemClock.uptimeMillis() - submitted < 800L) return
        var bitmap: Bitmap? = null
        try {
            if (status == G.GL_ALREADY_SIGNALED || status == G.GL_CONDITION_SATISFIED) {
                G.glBindBuffer(G.GL_PIXEL_PACK_BUFFER, buffer)
                val mapped = G.glMapBufferRange(G.GL_PIXEL_PACK_BUFFER, 0, width * height * 4,
                    G.GL_MAP_READ_BIT) as? ByteBuffer
                if (mapped != null) {
                    try {
                        bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                        mapped.rewind()
                        bitmap.copyPixelsFromBuffer(mapped)
                    } finally {
                        if (!G.glUnmapBuffer(G.GL_PIXEL_PACK_BUFFER)) { bitmap?.recycle(); bitmap = null }
                    }
                }
            }
        } catch (_: RuntimeException) {
            bitmap?.recycle(); bitmap = null
        } finally {
            G.glBindBuffer(G.GL_PIXEL_PACK_BUFFER, 0)
            G.glDeleteSync(fence); fence = 0L
            callback = null
        }
        // A timed-out buffer must not be reused while the GPU may be writing.
        if (bitmap == null) { disabled = true; release() }
        done(bitmap)
    }

    fun release() {
        val done = callback; callback = null
        if (fence != 0L) G.glDeleteSync(fence)
        if (buffer != 0) G.glDeleteBuffers(1, intArrayOf(buffer), 0)
        if (fbo != 0) G.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
        if (texture != 0) G.glDeleteTextures(1, intArrayOf(texture), 0)
        fence = 0; buffer = 0; fbo = 0; texture = 0; width = 0; height = 0
        done?.invoke(null)
    }
}
