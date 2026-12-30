package com.example.procam

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.GLES20
import java.io.File
import kotlin.math.abs

/** Only immutable feature switches cross threads. No LUT, frame, SurfaceTexture or program
 * handle is transferred. A failed or unavailable binary cache leaves normal GL setup intact. */
internal data class WarmRecipe(val quality: Boolean, val lens: Boolean, val frame: Int,
    val optical: Boolean, val detail: Boolean, val wide: Boolean, val grain: Boolean) {
    val edge get() = if (quality) 49 else 33
    fun fragment(volume: Boolean, specialized: Boolean, kind: Int = frame): String {
        val mask = if (specialized) FilmSpecialization.mask(optical,true,detail,wide,true,
            grain || lens,true,false) else 0
        return DirectLut.fragment(true,lens,quality,edge,!quality,kind!=0,optical,detail,grain,
            mixed=true,volume=volume,specialMask=mask,frameKind=if (specialized) kind else 0)
    }
    companion object {
        fun of(p: FilmParams, quality: Boolean): WarmRecipe {
            val clarity = p.clarity + p.apply.clarityBoost
            val fine = 1.15f*p.texture + 1.6f*p.sharp
            val detail = quality && abs((fine + .8f*clarity)*p.intensity) >= .0001f
            return WarmRecipe(quality,p.dist!=0f || p.vig>0f || p.stampKind>0,
                FilmSpecialization.frameKind(p.frameType),quality && (p.glow>0f || p.hal>0f),
                detail,detail && abs(clarity)>abs(fine),p.grain>0f)
        }
    }
}

internal class FilmWarmup(private val display: EGLDisplay, private val config: EGLConfig,
    private val parent: EGLContext, private val cache: File, private val recipe: WarmRecipe) {
    @Volatile private var stopped = false
    @Volatile var finished = false
        private set
    fun cancel() { stopped = true }
    fun start() {
        Thread({
            try {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
                if (!stopped) compileInContext()
            } catch (_: RuntimeException) {
                // Driver rejected the optional shared context. Live compilation remains available.
            } finally {
                finished = true
            }
        }, "film-prewarm").start()
    }

    private fun compileInContext() {
        val ctx = EGL14.eglCreateContext(display,config,parent,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION,3,EGL14.EGL_NONE),0)
        if (ctx == EGL14.EGL_NO_CONTEXT) return
        var surface = EGL14.EGL_NO_SURFACE
        try {
            if (stopped) return
            surface = EGL14.eglCreatePbufferSurface(display,config,
                intArrayOf(EGL14.EGL_WIDTH,1,EGL14.EGL_HEIGHT,1,EGL14.EGL_NONE),0)
            if (surface == EGL14.EGL_NO_SURFACE || !EGL14.eglMakeCurrent(display,surface,surface,ctx)) return
            if (FilmProgramCache.key(cache,FilmShader.VERTEX,FilmShader.COPY_EXTERNAL)==null) return
            val volume = GLES20.glGetString(GLES20.GL_EXTENSIONS).orEmpty().split(' ')
                .contains("GL_OES_EGL_image_external_essl3")
            fun warm(fs: String, vs: String = FilmShader.VERTEX) {
                if (stopped) return
                val file = FilmProgramCache.key(cache,vs,fs) ?: return
                if (file.isFile) return
                try {
                    FilmProgram(true,0,customFragment=fs,customVertex=vs,binaryDir=cache).release()
                } catch (_: RuntimeException) {
                    // The requesting context retries the original source and has its own fallback.
                }
            }
            // Selected film first. Never block the renderer waiting for a binary.
            warm(recipe.fragment(false,false),DirectLut.VERTEX)
            if (stopped) return
            warm(FilmShader.bakeFragment(recipe.edge))
            if (recipe.quality) {
                warm(recipe.fragment(false,true),DirectLut.VERTEX)
                if (volume) {
                    warm(recipe.fragment(true,false),DirectLut.vertex3d())
                    warm(recipe.fragment(true,true),DirectLut.vertex3d())
                }
                if (stopped) return
                val other = if (recipe.frame==0) 1 else 0
                warm(recipe.fragment(false,true,other),DirectLut.VERTEX)
                if (volume) warm(recipe.fragment(true,true,other),DirectLut.vertex3d())
                for (clarity in listOf(false,true))
                    warm(FilmGlow.rasterSource(true,clarity),FilmGlow.VERTEX)
            }
            if (!stopped) warm(FilmShader.fragment(true,DeviceProfile.previewTaps,lite=true))
        } finally {
            EGL14.eglMakeCurrent(display,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_CONTEXT)
            if (surface!=EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display,surface)
            EGL14.eglDestroyContext(display,ctx)
            EGL14.eglReleaseThread()
        }
    }
}
