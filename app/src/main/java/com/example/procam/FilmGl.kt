package com.example.procam

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLES30
import android.opengl.GLUtils
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.AttributeSet
import android.view.Surface
import android.view.TextureView
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** EGL mínimo: janela (preview) ou pbuffer (revelação fora da tela). Nunca chama eglTerminate (o display é do processo). */
internal class EglCore(window: Any?, pw: Int = 1, ph: Int = 1, preferEs3:Boolean=false) {
    val dpy: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private var ctx: EGLContext = EGL14.EGL_NO_CONTEXT
    private var cfg: EGLConfig? = null
    var surf: EGLSurface = EGL14.EGL_NO_SURFACE
        private set

    init {
        val v = IntArray(2)
        if (!EGL14.eglInitialize(dpy, v, 0, v, 1)) throw RuntimeException("eglInitialize falhou")
        val attr = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, if (window != null) EGL14.EGL_WINDOW_BIT else EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_NONE
        )
        val cfgs = arrayOfNulls<EGLConfig>(1)
        val n = IntArray(1)
        if (window != null) {
            // com EGL_RECORDABLE_ANDROID a mesma configuração serve também para a superfície do codificador de vídeo
            val rec = attr.copyOf(attr.size + 2)
            rec[attr.size - 1] = 0x3142; rec[attr.size] = 1; rec[attr.size + 1] = EGL14.EGL_NONE
            EGL14.eglChooseConfig(dpy, rec, 0, cfgs, 0, 1, n, 0)
        }
        if (cfgs[0] == null) EGL14.eglChooseConfig(dpy, attr, 0, cfgs, 0, 1, n, 0)
        val cfg = cfgs[0] ?: throw RuntimeException("nenhuma EGLConfig compatível")
        this.cfg = cfg
        if(preferEs3) {
            ctx = EGL14.eglCreateContext(dpy,cfg,EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION,3,EGL14.EGL_NONE),0)
            if(ctx==EGL14.EGL_NO_CONTEXT) EGL14.eglGetError()
        }
        if(ctx==EGL14.EGL_NO_CONTEXT) ctx = EGL14.eglCreateContext(dpy, cfg, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        if (ctx == EGL14.EGL_NO_CONTEXT) throw RuntimeException("eglCreateContext falhou")
        surf = if (window != null) {
            EGL14.eglCreateWindowSurface(dpy, cfg, window, intArrayOf(EGL14.EGL_NONE), 0)
        } else {
            EGL14.eglCreatePbufferSurface(dpy, cfg, intArrayOf(EGL14.EGL_WIDTH, pw, EGL14.EGL_HEIGHT, ph, EGL14.EGL_NONE), 0)
        }
        if (surf == EGL14.EGL_NO_SURFACE) { release(); throw RuntimeException("superfície EGL falhou") }
        if (!EGL14.eglMakeCurrent(dpy, surf, surf, ctx)) { release(); throw RuntimeException("eglMakeCurrent falhou") }
    }

    fun prewarm(dir: File, recipe: WarmRecipe): FilmWarmup? {
        val config = cfg ?: return null
        val types = IntArray(1)
        if (!EGL14.eglGetConfigAttrib(dpy,config,EGL14.EGL_SURFACE_TYPE,types,0) ||
            types[0] and EGL14.EGL_PBUFFER_BIT == 0) return null
        return FilmWarmup(dpy,config,ctx,dir,recipe).also { it.start() }
    }

    fun swap(): Boolean = EGL14.eglSwapBuffers(dpy, surf)

    /** Superfície extra (entrada do codificador de vídeo), no mesmo contexto. */
    fun createWindowSurface(win: Any): EGLSurface {
        val c = cfg ?: throw RuntimeException("sem config")
        val s = EGL14.eglCreateWindowSurface(dpy, c, win, intArrayOf(EGL14.EGL_NONE), 0)
        if (s == EGL14.EGL_NO_SURFACE) throw RuntimeException("superfície do codificador falhou")
        return s
    }

    fun swap2(s: EGLSurface): Boolean = EGL14.eglSwapBuffers(dpy, s)
    fun makeCurrent(s: EGLSurface): Boolean = EGL14.eglMakeCurrent(dpy, s, s, ctx)
    fun destroySurface(s: EGLSurface) { try { EGL14.eglDestroySurface(dpy, s) } catch (_: Exception) {} }
    fun setPresentationTime(s: EGLSurface, ns: Long) { EGLExt.eglPresentationTimeANDROID(dpy, s, ns) }

    fun size(out: IntArray) {
        EGL14.eglQuerySurface(dpy, surf, EGL14.EGL_WIDTH, out, 0)
        EGL14.eglQuerySurface(dpy, surf, EGL14.EGL_HEIGHT, out, 1)
    }

    fun release() {
        try {
            EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (surf != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(dpy, surf)
            if (ctx != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(dpy, ctx)
            EGL14.eglReleaseThread()
        } catch (_: Exception) {}
        surf = EGL14.EGL_NO_SURFACE
        ctx = EGL14.EGL_NO_CONTEXT
    }
}

/** Programa do filme + desenho do quadrado de tela cheia. */
internal class FilmProgram(external: Boolean, taps: Int, copyOnly: Boolean = false, customFragment: String? = null, lite: Boolean = false, liveLut: Boolean = false,
                           customVertex: String? = null, private val direct: Boolean = false,
                           private val quality: Boolean = false, private val finish: Boolean = false, binaryDir: File? = null,
                           val nativeBatch: Boolean = false, val volumeLut:Boolean=false) {
    private val id: Int
    private val inputEdgeLimit = FilmLutGl.maxEdge()
    private val parameterBlock:FilmParameterBlock?
    /** Definido por DirectLut quando há brilho pronto na unidade 7. */
    var glowReady = false
    var clarityReady = false
    var finishReady = false
    var sharedBlueTexture = 0
    private var directSamplersSet=false
    private val lastTexMatrix=FloatArray(16){Float.NaN}
    private val lastVertexMatrix=FloatArray(4){Float.NaN}
    private fun matrix4(name:String, values:FloatArray) {
        val loc=u(name)
        if(loc<0) return
        if(!direct || !nativeBatch || !lastTexMatrix.contentEquals(values)) {
            GLES20.glUniformMatrix4fv(loc,1,false,values,0)
            if(direct && nativeBatch) values.copyInto(lastTexMatrix, endIndex=16)
        }
    }
    private fun matrix2(name:String, values:FloatArray) {
        val loc=u(name)
        if(loc<0) return
        if(!direct || !nativeBatch || !lastVertexMatrix.contentEquals(values)) {
            GLES20.glUniformMatrix2fv(loc,1,false,values,0)
            if(direct && nativeBatch) values.copyInto(lastVertexMatrix,endIndex=4)
        }
    }
    private var blueSamplerSet=false
    private val loc = HashMap<String, Int>()
    private val batch = if(nativeBatch) FilmUniformBatch() else null
    private val quad: FloatBuffer = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); position(0)
    }

    init {
        val vertex = customVertex ?: FilmShader.VERTEX
        val fragment = customFragment ?: if (copyOnly) FilmShader.COPY_EXTERNAL
            else FilmShader.fragment(external, taps, lite, liveLut)
        val binary = FilmProgramCache.key(binaryDir, vertex, fragment)
        val loaded = FilmProgramCache.load(binary)
        id = if (loaded != 0) loaded else {
            val vs = compile(GLES20.GL_VERTEX_SHADER, vertex)
            val fs = try { compile(GLES20.GL_FRAGMENT_SHADER, fragment) }
                catch (ex: RuntimeException) { GLES20.glDeleteShader(vs); throw ex }
            val program = GLES20.glCreateProgram()
            FilmProgramCache.hint(program, binary)
            GLES20.glAttachShader(program, vs)
            GLES20.glAttachShader(program, fs)
            GLES20.glBindAttribLocation(program, 0, "aPos")
            GLES20.glLinkProgram(program)
            val ok = IntArray(1)
            GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, ok, 0)
            GLES20.glDeleteShader(vs)
            GLES20.glDeleteShader(fs)
            if (ok[0] == 0) {
                val error = GLES20.glGetProgramInfoLog(program)
                GLES20.glDeleteProgram(program)
                throw RuntimeException("link do shader: " + error)
            }
            FilmProgramCache.store(program, binary)
            program
        }
        parameterBlock=try {if(volumeLut)FilmParameterBlock(id) else null}
            catch(ex:RuntimeException){GLES20.glDeleteProgram(id);throw ex}
        if (customFragment == null && !copyOnly) setSpiral(taps)
    }

    /** Direções das amostras em espiral (cos, sin, raio p/ NTAPS, raio p/ STAPS): o shader só gira por um ângulo por pixel. */
    private fun setSpiral(taps: Int) {
        val sp = FloatArray(32)
        val n = maxOf(taps, 1).toFloat()
        val st = maxOf(minOf(taps, 6), 1).toFloat()
        for (i in 0 until 8) {
            val fi = i + 0.5f
            val a = (fi * 2.3999632f).toDouble()
            sp[i * 4] = kotlin.math.cos(a).toFloat(); sp[i * 4 + 1] = kotlin.math.sin(a).toFloat()
            sp[i * 4 + 2] = kotlin.math.sqrt(fi / n); sp[i * 4 + 3] = kotlin.math.sqrt(fi / st)
        }
        GLES20.glUseProgram(id)
        GLES20.glUniform4fv(u("uSp"), 8, sp, 0)
    }

    private fun compile(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src)
        GLES20.glCompileShader(s)
        val ok = IntArray(1)
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) {
            val error = GLES20.glGetShaderInfoLog(s)
            GLES20.glDeleteShader(s)
            throw RuntimeException("shader: " + error)
        }
        return s
    }

    private fun u(n: String): Int = loc.getOrPut(n) { GLES20.glGetUniformLocation(id, n) }
    private fun f1(n:String,v:Float) {val l=u(n); if(batch!=null) batch.set(l,1,v) else GLES20.glUniform1f(l,v)}
    private fun f2(n:String,x:Float,y:Float) {val l=u(n); if(batch!=null) batch.set(l,2,x,y) else GLES20.glUniform2f(l,x,y)}
    private fun f3(n:String,a:FloatArray,o:Int=0) {val l=u(n); if(batch!=null) batch.set(l,3,a[o],a[o+1],a[o+2]) else GLES20.glUniform3f(l,a[o],a[o+1],a[o+2])}
    private fun f4(n:String,x:Float,y:Float,z:Float,w:Float) {val l=u(n); if(batch!=null) batch.set(l,4,x,y,z,w) else GLES20.glUniform4f(l,x,y,z,w)}

    /** Textura da imagem na unidade 0 e a do carimbo na unidade 1 já devem estar ligadas. */
    private var naturalTex=0
    private var blueTex=0
    private var blueAttempted=false
    /** 64² limiares de blue noise do próprio Kitsu, em unidade distinta da LUT/K-Log. */
    private fun bindBlue() {
        val loc = u("uBlueNoise")
        if (loc < 0) return
        if(!blueSamplerSet) {GLES20.glUniform1i(loc,5);blueSamplerSet=true}
        GLES20.glActiveTexture(GLES20.GL_TEXTURE5)
        if(sharedBlueTexture!=0) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,sharedBlueTexture)
            f1("uBlueReady",1f)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            return
        }
        if (!blueAttempted) {
            blueAttempted = true
            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0)
            blueTex = ids[0]
            if (blueTex != 0) {
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, blueTex)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_REPEAT)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_REPEAT)
                val tile = ByteBuffer.allocateDirect(64 * 64 * 4)
                for (v in KBlue.bytes) { tile.put(v); tile.put(v); tile.put(v); tile.put(255.toByte()) }
                tile.rewind()
                GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, 64, 64, 0,
                    GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, tile)
                if (GLES20.glGetError() != GLES20.GL_NO_ERROR) {
                    GLES20.glDeleteTextures(1, ids, 0)
                    blueTex = 0
                }
            }
        }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, blueTex)
        f1("uBlueReady", if (blueTex != 0) 1f else 0f)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
    }
    private fun bindKncs(k:Kncs, imported:Boolean, split:Boolean) {
        val slot=u("uNaturalTable")
        if(slot>=0) {
            // Assign a distinct sampler even during bypass to avoid aliasing the OES unit.
            GLES20.glUniform1i(slot,4)
            if(k.enabled && k.curve==0 && !(k.faithful && imported)) {
                naturalTex=KncsNatural.bind(naturalTex)
                f1("uNaturalLight",k.light)
            }
        }
        f1("uKncsSplit",if(split && k.enabled) 1f else 0f)
        val loc=u("uKncs")
        if (loc>=0) GLES20.glUniform4f(loc,k.shaderCurve,
            if(imported && k.enabled) k.input.toFloat() else 0f,k.shaderLog,
            if(imported && k.enabled && k.faithful) 1f else 0f)
    }

    fun draw(
        p: FilmParams, aspect: Float, seed: Float, texMat: FloatArray, flipY: Float, stampRect: FloatArray,
        dustSeed: Float = p.frameSeed, vertexA: FloatArray = IDENT2,
        srcAspect: Float = aspect, pad: Float = 0f, motion: Float = 0f, readInput: Boolean = false, preview:Boolean=false,
        lod: Float = 0f, grainRes: Float = 1f, kncs:Kncs=Kncs.OFF, turn: Int = FrameTurn.quarter, split:Boolean=false
    ) {
        GLES20.glUseProgram(id)
        bindBlue()
        matrix2("uA",vertexA)
        if (!direct) bindKncs(kncs,p.importedCube,split && preview)
        if (direct) {
            parameterBlock?.bind(aspect,p.intensity,seed,p.grain,p.grainSize,grainRes)
            if(!directSamplersSet) {
                for((n,unit) in listOf("uTex" to 0,"uBaked" to 3,"uFinishTable" to 6,"uGlow" to 7,"uClarityTable" to 4,"uStamp" to 1)) {
                    val l=u(n)
                    if(l>=0) GLES20.glUniform1i(l,unit)
                }
                directSamplersSet=true
            }
            f1("uFinishReady", if (finishReady) 1f else 0f)
            matrix4("uTexMat",texMat)
            f1("uFlipY", flipY)
            f1("uCrop", p.crop)
            if (p.frameType != 0) {
                val (cardK, win) = orientedCard(p.frameType, p.cardK, p.win, turn % 2 == 1 || srcAspect > 1f)
                f1("uFrameType", p.frameType.toFloat()); f1("uTurn", turn.toFloat()); f1("uCardK", cardK)
                f4("uWin", win[0], win[1], win[2], win[3])
                f1("uSrcAspect", srcAspect); f1("uAspect", aspect)
            }
            if (quality || finish) {
                f1("uAspect", aspect)
                f1("uIntensity", p.intensity)
                f1("uSeed", seed)
                f1("uGrain", p.grain)
                f1("uGrainSize", p.grainSize)
                f1("uGrainRes", grainRes)
            }
            if (quality) {
                val clarity = p.clarity + p.apply.clarityBoost
                val fine = 1.15f * p.texture + 1.6f * p.sharp
                val amount = ((fine + 0.8f * clarity) * p.intensity).coerceIn(-1f, 1.6f)
                val radius = if (kotlin.math.abs(clarity) > kotlin.math.abs(fine)) 0.012f else 0.0026f
                f2("uLocal", if (lod >= 3f) 0f else amount, radius)
                f2("uOptics", if (lod >= 2f) 0f else p.glow,
                    if (lod >= 2f) 0f else p.hal)
                f3("uHalColor", p.halColor)
                f1("uGlowReady", if (glowReady) 1f else 0f)
                f1("uClarityReady", if (clarityReady) 1f else 0f)
            }
            if (p.dist != 0f || p.vig > 0f || p.stampKind > 0) {
                f1("uAspect", aspect)
                f1("uDist", p.dist)
                f1("uVig", p.vig)
                f1("uIntensity", p.intensity)
                f1("uStampOn", if (p.stampKind > 0) 1f else 0f)
                f4("uStampRect", stampRect[0], stampRect[1], stampRect[2], stampRect[3])
            }
            drawQuad()
            return
        }
        f1("uRetinalPreview",if(preview) p.retinalPreview.toFloat() else 0f)
        f1("uDustSeed", dustSeed)
        f1("uSrcAspect", srcAspect); f1("uPad", pad); f1("uFx", p.fx.toFloat())
        // 8 mm vintage: tremida e cintilação só existem no vídeo (movimento); a janela arredondada vale nos dois
        f1("uWeave", p.weave * motion); f1("uFlicker", p.flicker * motion); f1("uGate", p.gate); f1("uMotion", motion)
        GLES20.glUniform1i(u("uLut"), 2)
        f1("uLutOn", if (p.lut != null) 1f else 0f); f1("uLutSize", minOf(inputEdgeLimit, p.lut?.size ?: 2).toFloat())
        f1("uFrameType", p.frameType.toFloat()); f1("uTurn", turn.toFloat())
        val (cardK, win) = orientedCard(p.frameType, p.cardK, p.win, turn % 2 == 1 || srcAspect > 1f)
        f1("uCardK", cardK)
        GLES20.glUniform4f(u("uWin"), win[0], win[1], win[2], win[3])
        GLES20.glUniform1i(u("uTex"), 0)
        GLES20.glUniform1i(u("uStamp"), 1)
        matrix4("uTexMat",texMat)
        f1("uFlipY", flipY); f1("uAspect", aspect); f1("uSeed", seed); f1("uFrame", p.frameSeed)
        f1("uCrop", p.crop); f1("uDist", p.dist); f1("uCA", p.ca); f1("uSoft", p.soft); f1("uGlow", p.glow)
        f1("uStreak", p.streak); f1("uVig", p.vig); f1("uSharp", p.sharp)
        GLES20.glUniform2f(u("uDetail"),p.texture,p.clarity+p.apply.clarityBoost)
        f1("uLod", lod); f1("uKnee", p.knee); f1("uLutLinear", if (p.lut?.linear == true) 1f else 0f); f1("uGrainRes", grainRes)
        val ap = p.apply
        GLES20.glUniform3f(u("uZone"), ap.shadows, ap.mids, ap.highs); f1("uSkinKeep", ap.skin); f1("uLutSat", ap.saturation)
        f1("uReadInput",if(readInput) 1f else 0f)
        f1("uExp", p.exp); f1("uContrast", p.contrast); f3("uContrastRGB", p.contrastRgb)
        f1("uSat", p.sat); f1("uFade", p.fade); f1("uWhite", p.white)
        f3("uMixR", p.mix, 0); f3("uMixG", p.mix, 3); f3("uMixB", p.mix, 6)
        f3("uShadowTint", p.shadowTint); f3("uHiTint", p.hiTint)
        f1("uBW", if (p.bw) 1f else 0f); f3("uBWW", p.bwWeights)
        f1("uGrain", p.grain); f1("uGrainSize", p.grainSize); f1("uChroma", p.chroma)
        f1("uHal", p.hal); f3("uHalColor", p.halColor)
        f1("uLeak", p.leak); f1("uDust", p.dust); f1("uIntensity", p.intensity)
        f1("uStampOn", if (p.stampKind > 0) 1f else 0f)
        GLES20.glUniform4f(u("uStampRect"), stampRect[0], stampRect[1], stampRect[2], stampRect[3])
        drawQuad()
    }

    internal fun tuneRetinal(t:RetinalTuning,view:Boolean) {
        GLES20.glUseProgram(id)
        GLES20.glUniform4f(u("uStyle"),t.start,t.strength,t.dark,t.color/100f)
        GLES20.glUniform4f(u("uTune"),t.intensity/100f,t.contrast/100f,t.skin/100f,t.diagnostic(view))
    }

    fun drawCopy(texMat: FloatArray, vertexA: FloatArray = IDENT2, row: Float? = null,
                 packed:Boolean=false, dither:Boolean=false, kncs:Kncs=Kncs.OFF, split:Boolean=false) {
        GLES20.glUseProgram(id)
        bindKncs(kncs,false,split)
        if (row != null) {
            GLES20.glUniform1i(u("uCurve"),1)
            GLES20.glUniform1i(u("uNoise"),2)
            f1("uPacked",if (packed) 1f else 0f)
            f1("uDither",if (dither) 1f else 0f)
            f1("uRow",row)
        }
        GLES20.glUniform1i(u("uTex"), 0)
        GLES20.glUniformMatrix4fv(u("uTexMat"), 1, false, texMat, 0)
        GLES20.glUniformMatrix2fv(u("uA"), 1, false, vertexA, 0)
        f1("uFlipY", 1f)
        drawQuad()
    }

    private fun drawQuad() {
        batch?.flush()
        GLES20.glEnableVertexAttribArray(0)
        GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 0, quad)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(0)
    }

    fun release() {
        parameterBlock?.release()
        if(naturalTex!=0) GLES20.glDeleteTextures(1,intArrayOf(naturalTex),0)
        if(blueTex!=0) GLES20.glDeleteTextures(1,intArrayOf(blueTex),0)
        GLES20.glDeleteProgram(id)
    }

    companion object {
        val IDENT2 = floatArrayOf(1f, 0f, 0f, 1f)
    }
}

/** Envia a faixa 2D da LUT para a unidade de textura 2. */
internal object FilmLutGl {
    fun maxEdge(): Int {
        val limit = IntArray(1)
        GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE,limit,0)
        return when {
            limit[0] >= 49*49 -> 49
            limit[0] >= 33*33 -> 33
            else -> kotlin.math.sqrt(limit[0].toDouble()).toInt().coerceAtLeast(2)
        }
    }

    /**
     * [half]: sobe a tabela em RGBA16F (OpenGL ES 3 e [Lut.half] disponível), sem quantizar sombras e ombros em 8 bits.
     * [sameFormat]: a textura que já existe tem este mesmo formato e tamanho (só então vale o glTexSubImage2D).
     */
    fun upload(original: Lut, tex: Int = 0, reuse: ByteBuffer? = null, sameSize: Boolean = false, half: Boolean = false): Int {
        val lut = original.reduced(maxEdge())
        var id = tex
        if (id == 0) {
            val t = IntArray(1)
            GLES20.glGenTextures(1, t, 0)
            id = t[0]
        }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id)
        // sem filtro: o shader faz a interpolação tetraédrica nos centros dos texels (ver FilmShader.applyLut)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        val hs = lut.half
        if (half && hs != null) {
            val hb = halfUploadBuffer(reuse,hs.size * 2)
            hb.asShortBuffer().put(hs)
            hb.rewind()
            GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 4)
            if (tex != 0 && sameSize)
                GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, lut.size * lut.size, lut.size, GLES20.GL_RGBA, GLES30.GL_HALF_FLOAT, hb)
            else GLES30.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES30.GL_RGBA16F, lut.size * lut.size, lut.size, 0, GLES20.GL_RGBA, GLES30.GL_HALF_FLOAT, hb)
            return id
        }
        val buf = reuse?.takeIf { it.capacity()>=lut.rgba.size }
            ?: ByteBuffer.allocateDirect(lut.rgba.size).order(ByteOrder.nativeOrder())
        buf.clear()
        buf.put(lut.rgba).flip()
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 4)
        if (tex!=0 && sameSize)
            GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D,0,0,0,lut.size*lut.size,lut.size,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,buf)
        else GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, lut.size * lut.size, lut.size, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
        return id
    }
}

/** Carimbos: 1 = data laranja de compacta dos anos 90 (canto inferior direito), 2 = "PLAY" de videocassete (inferior esquerdo). */
internal object FilmStamp {
    const val W = 512
    const val H = 96

    fun bitmap(kind: Int): Bitmap {
        val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textSize = 74f
        }
        if (kind == 2) {
            p.color = Color.WHITE
            p.setShadowLayer(6f, 3f, 3f, Color.argb(230, 0, 0, 0))
            p.textSize = 60f
            val d = SimpleDateFormat("MMM dd yyyy", Locale.US).format(Date()).uppercase(Locale.US)
            c.drawText("PLAY >  $d", 10f, 70f, p)
        } else {
            p.color = Color.rgb(255, 140, 30)
            p.setShadowLayer(14f, 0f, 0f, Color.argb(220, 255, 80, 0))
            val txt = SimpleDateFormat("''yy  MM  dd", Locale.US).format(Date())
            c.drawText(txt, 14f, 72f, p)
        }
        return bmp
    }

    /** (x, y, largura, altura-por-unidade-de-aspecto) em coordenadas da foto; o shader multiplica a altura pelo aspecto. */
    fun rect(kind: Int): FloatArray {
        val sw = if (kind == 2) 0.50f else 0.22f
        val x = if (kind == 2) 0.04f else 0.96f - sw
        return floatArrayOf(x, if (kind == 2) 0.06f else 0.045f, sw, sw / (W.toFloat() / H))
    }

    /** Envia o carimbo para a unidade de textura 1 (cria a textura se [tex] for 0). */
    fun upload(kind: Int, tex: Int = 0): Int {
        var id = tex
        if (id == 0) {
            val t = IntArray(1)
            GLES20.glGenTextures(1, t, 0)
            id = t[0]
        }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        val b = bitmap(kind)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0)
        b.recycle()
        return id
    }
}

/**
 * Preview ao vivo do modo Analógico. É um TextureView que recebe o desenho do shader; a câmera escreve numa
 * SurfaceTexture interna (OES) e cada quadro novo é revelado na hora. O layout/transform é o mesmo do TextureView normal.
 */
class FilmView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) :
    TextureView(ctx, attrs), TextureView.SurfaceTextureListener {

    @Volatile var params: FilmParams? = null
    init {
        FilmPerf.debugBuild = ctx.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0
    }
    internal val steady = SteadyGl(ctx)
    @Volatile var showLook = true
    /** Chamado na thread principal quando a superfície do vídeo fica disponível. */
    var onAvailable: (() -> Unit)? = null

    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var egl: EglCore? = null
    private var prog: FilmProgram? = null
    /** Versão mais leve (menos amostras de brilho/halação) para o codificador em 4K, onde cada amostra custa muito. */
    private var progEnc: FilmProgram? = null
    private var copyProgram: FilmProgram? = null
    @Volatile internal var compareKncs=false
    @Volatile internal var kncs = Kncs.OFF
    internal val naturalLight=KncsLight()
    @Volatile private var frameColor=Kncs.OFF
    internal fun naturalSnapshot(base:Kncs):Kncs {
        if(!base.enabled || base.curve!=0 || logLook!=null) return base
        val amount=naturalLight.amount
        if(amount==0f) return base
        val last=frameColor
        return if(last.light==amount && last.enabled && last.curve==0 && last.input==base.input &&
            last.log2==base.log2 && last.faithful==base.faithful) last else base.copy(light=amount)
    }
    @Volatile internal var logLook: KLogLook? = null
    @Volatile internal var logTimestamp = 0L
    @Volatile internal var logWriter: KLogWriter? = null
    internal val logHandler get() = handler
    private var logProgram: KLogGl? = null
    @Volatile internal var logFailed = false
        private set
    private var camTex = 0
    private var stampTex = 0
    private var stampKindLoaded = 0
    private var lutTex = 0
    private var lutLoaded: Lut? = null
    private var lutLoadedHalf = false
    private val livePrograms = LiveLutPrograms()
    private val directLut = DirectLut(binaryDir = File(context.cacheDir, "film-binaries-b9"))
    private val qualityLut = DirectLut(quality = true, binaryDir = File(context.cacheDir, "film-binaries-b9"))
    private val perfTimer = GlTimer()
    private val sharedFrame = FilmSharedFrame()
    private var sharedSlow = false
    private var sharedOverload = 0
    private var encoderSwapConfigured=false
    private var perfStartNs=0L
    private var perfLastNs=0L
    private var perfLastInputs=0L
    private var perfLastSent=0L
    private var perfLastPreview=0L
    private var perfSharedFrames=0
    internal val rates = VideoRates()
    internal fun clipMeasurements(now: Long, encoded: Long?) =
        rates.summary(now,encoded,showLook,fpsLimit,governor.worstLevel)
    private var lastPreviewNs = 0L
    private var lastInputNs = 0L
    private val isBetaApp=context.packageName.endsWith(".beta")
    internal val videoLutModes = if(isBetaApp) VideoLutMode.betaModes else listOf(VideoLutMode.LIGHT,VideoLutMode.QUALITY)
    private val lutPrefs=context.getSharedPreferences("lut_live",0)
    private var warmup: FilmWarmup? = null
    private var lastWarm: WarmRecipe? = null
    private var lastParams: FilmParams? = null
    private var lastQuality = false
    private val binaries = File(context.cacheDir,"film-binaries-b9")

    // Only GL thread mutates the launch state. At most one active worker per view.
    private fun precompile(e: EglCore) {
        if (!allowPipe || encoderAttached || warmup?.finished == false) return
        val p = params ?: return
        val quality = videoLutMode.highQuality
        if (p === lastParams && quality == lastQuality) return
        lastParams = p
        lastQuality = quality
        val recipe = WarmRecipe.of(p, quality)
        if (lastWarm == recipe) return
        lastWarm = recipe
        warmup = runCatching { e.prewarm(binaries,recipe) }.getOrNull()
    }

    private fun initialVideoLutMode():VideoLutMode {
        if(!isBetaApp) return if(lutPrefs.getBoolean("fast",true)) VideoLutMode.LIGHT else VideoLutMode.QUALITY
        val migrated=lutPrefs.getBoolean("specialized_default_beta4",false)
        val mode=VideoLutMode.initialBeta(lutPrefs.getString("mode_beta",null),migrated)
        if(!migrated || lutPrefs.getString("mode_beta",null)!=mode.name) {
            // Applies to an update from Beta 1–3 as well as a fresh install, once only.
            lutPrefs.edit().putString("mode_beta",mode.name).putBoolean("fast",!mode.highQuality)
                .putBoolean("specialized_default_beta4",true).apply()
        }
        return mode
    }
    @Volatile internal var videoLutMode=initialVideoLutMode()
        private set

    internal val lutEdge: Int get() = if(videoLutMode.specialized) 49 else 33
    init {
        if (isBetaApp) {
            val assets = context.applicationContext.assets
            FilmGrades.openNative = { path -> assets.open(path) }
        }
    }

    internal fun selectVideoLut(mode: VideoLutMode) {
        if (encoderAttached || mode == videoLutMode || mode !in videoLutModes) return
        videoLutMode = mode
        lutPrefs.edit().putBoolean("fast",!mode.highQuality).putString("mode_beta",mode.name).apply()
    }
    private var lutFiltered = false
    private fun filterLiveTable(linear: Boolean) {
        if (lutTex == 0 || linear == lutFiltered) return
        val filter = if (linear) GLES20.GL_LINEAR else GLES20.GL_NEAREST
        GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lutTex)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, filter)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, filter)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        lutFiltered = linear
    }
    private var uploadBuffer: ByteBuffer? = null
    /** OpenGL ES 3: a LUT pode subir em half-float. */
    private var halfLut = false
    // Governador limitado ao visor: nunca retira os efeitos do arquivo.
    private var governor = FilmGovernor(FilmGovernor.startFor(DeviceProfile.tier, DeviceProfile.modestGpu), maxLevel = 2)
    private var progLite: FilmProgram? = null
    private var liteFailed = false
    private var lastCamNs = 0L
    private var fileDegradedToasted = false
    private var overloadFrames = 0
    /** Quadros por segundo do ARQUIVO (o que o governador usa como orçamento). Quem grava ajusta junto de [fpsLimit]. */
    @Volatile var nominalFps = 30
    /** Resumo do governador para o painel de diagnóstico. */
    fun perfStatus(): String = if (rates.mode.startsWith("LUT Leve") || rates.mode.startsWith("LUT Qualidade"))
        rates.mode + " • visor nível " + governor.level
        else governor.describe()
    @Volatile internal var compareOriginal = false
    @Volatile internal var editorFps = 0
    private val mainSamples = android.os.Handler(android.os.Looper.getMainLooper())
    private data class Probe(val input:Boolean,val limit:Int,val epoch:Long,val background:Boolean,val done:(Bitmap)->Unit)
    private data class Monitor(val w:Int,val h:Int,val done:(Bitmap?)->Unit)
    private val requested = java.util.concurrent.atomic.AtomicReference<Probe?>()
    private val monitor = java.util.concurrent.atomic.AtomicReference<Monitor?>()
    private val sampleEpoch = java.util.concurrent.atomic.AtomicLong()
    private var sampleReader: AsyncFilmSample? = null
    private var monitorReader: AsyncFilmSample? = null
    private var pixels: ByteBuffer? = null // compatibility fallback, outside REC only
    internal fun sampleFrame(input:Boolean,limit:Int,background:Boolean=false,done:(Bitmap)->Unit) {
        if (encoderAttached) return
        val probe = Probe(input,limit.coerceIn(64,384),sampleEpoch.get(),background,done)
        if (background) requested.compareAndSet(null,probe) else requested.set(probe)
    }
    internal fun cancelSample() { sampleEpoch.incrementAndGet(); requested.set(null) }
    internal val sampleRevision get() = sampleEpoch.get()
    internal fun requestMonitor(w:Int,h:Int,done:(Bitmap?)->Unit):Boolean =
        cameraAttached && isReady && monitor.compareAndSet(null,Monitor(w,h,done))
    private fun deliver(probe:Probe, bitmap:Bitmap?) {
        if (bitmap == null) return
        mainSamples.post {
            if (probe.epoch == sampleEpoch.get() && !encoderAttached && cameraAttached) probe.done(bitmap)
            else bitmap.recycle()
        }
    }
    private var camST: SurfaceTexture? = null
    private var camSurface: Surface? = null
    private val texMat = FloatArray(16)
    private val sz = IntArray(2)

    // saída para o codificador de vídeo (gravação com o look aplicado)
    private var encSurf: EGLSurface? = null
    private var encW = 0
    private var encH = 0
    private val encA = FloatArray(4)
    private val cropMat = FloatArray(16)
    private val encTexMat = FloatArray(16)
    private var pipe:SteadyPipe?=null
    private var allowPipe=false
    private var pipeSupported=false
    private var pipeRetryAt=0L
    private var pipeRetries=0
    private var pipeMode=0
    // Cinema+: o gravador desenha um quadro mais antigo do anel, com a matriz antecipada calculada para ele.
    private var lookPipe:SteadyPipe?=null
    private var lookSlot:SteadyPipe.Slot?=null
    private val lookSaved=FloatArray(16)
    private val incoming=FloatArray(16)
    private fun clearPipe() {
        pipe?.release();pipe=null
        lookPipe=null;lookSlot=null
        pipeMode=0
    }
    private fun disablePipe(ex:RuntimeException) {

        clearPipe()
        allowPipe=false
        // Atraso de GPU costuma ser térmico e passageiro: tenta o caminho assíncrono de novo, com espera crescente.
        if(pipeSupported && pipeRetries<3) {
            pipeRetryAt=SystemClock.elapsedRealtime()+(10_000L shl pipeRetries)
            pipeRetries++
        }
        repeat(12) { if(GLES20.glGetError()==GLES20.GL_NO_ERROR) return }
    }
    private var lastSteadyTimestamp = 0L
    private var displayTarget: SurfaceTexture? = null
    @Volatile private var viewW = 0
    @Volatile private var viewH = 0
    private var appliedW = 0
    private var appliedH = 0
    private var clipDisplayLocked = false

    // Reduce only the display buffer. Never alter the camera or encoder dimensions.
    private fun sizeDisplay() {
        if (encoderAttached && clipDisplayLocked) return
        val surface = displayTarget ?: return
        val w=viewW
        val h=viewH
        if (w<=0 || h<=0 || surface.isReleased) return
        val steadyBudget = if (steady.enabled) steady.displayBudget else 0
        // Gravando com filme: o visor é uma 2ª passada do shader; um visor menor (o compositor amplia) libera a GPU para o arquivo
        val recBudget = when {
            showLook && params?.lut != null && (animateDust || !videoLutMode.highQuality) -> when {
                encoderAttached && governor.fileDegraded -> 360*640
                videoLutMode.highQuality && (!encoderAttached || !governor.displayLite) -> 540*960
                else -> 432*768
            }
            encoderAttached && params != null && showLook -> governor.displayPixels
            else -> 0
        }
        val budget = PreviewFlowPolicy.budget(showLook && (params?.fx ?: 0) != 0,
            DeviceProfile.modestGpu || DeviceProfile.tier == DeviceProfile.Tier.BASIC, recBudget, steadyBudget)
        val (a,b) = PreviewFlowPolicy.size(w,h,budget)
        if (appliedW==a && appliedH==b) return
        if (runCatching { surface.setDefaultBufferSize(a,b) }.isSuccess) {
            appliedW=a; appliedH=b
        }
    }
    private var inputW = 0
    private var inputH = 0
    @Volatile var encoderAttached = false
        private set
    /** Vídeo (movimento): poeira que pisca, vazamento que pulsa, tremida e cintilação do 8 mm vintage. Na foto fica tudo fixo (o que se vê é o que sai). */
    @Volatile var animateDust = false
    /** Quadros por segundo do filme (0 = todos os da câmera). Vale para o visor e para o arquivo gravado. */
    @Volatile var fpsLimit = 0
    private val gate = FrameGate()

    init {
        surfaceTextureListener = this
        isOpaque = true
    }

    @Volatile var isReady=false
        private set
    @Volatile var initFailed=false
        private set
    /** Verdadeiro enquanto a câmera está ligada ao filme (para soltar ao sair do modo). */
    @Volatile var cameraAttached = false
        private set

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
        isReady=false
        initFailed=false
        cameraAttached=false
        val t = HandlerThread("film-gl").also { it.start() }
        thread = t
        val hd = Handler(t.looper)
        handler = hd
        hd.post {
            try {
                displayTarget=st
                viewW=w; viewH=h
                appliedW=w; appliedH=h
                val e = EglCore(st,preferEs3=true)
                allowPipe=GLES20.glGetString(GLES20.GL_VERSION)?.startsWith("OpenGL ES 3")==true
                sampleReader = if (allowPipe) AsyncFilmSample() else null
                monitorReader = if (allowPipe) AsyncFilmSample() else null
                halfLut=allowPipe
                pipeSupported=allowPipe
                egl = e
                precompile(e)
                prog = FilmProgram(true, DeviceProfile.previewTaps)   // prévia: 4 amostras no perfil FULL (eram 8); a gravação usa 5 (progEnc)
                progEnc = FilmProgram(true, DeviceProfile.encoderTaps)
                copyProgram = if(allowPipe) FilmProgram(true,0,customFragment=
                    FilmShader.COPY_EXTERNAL.replace("mediump","highp"))
                    else FilmProgram(true, 0, copyOnly = true)
                logFailed = false
                val ids = IntArray(1)
                GLES20.glGenTextures(1, ids, 0)
                camTex = ids[0]
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, camTex)
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                stampTex = FilmStamp.upload(1)
                stampKindLoaded = 1
            } catch (e: Exception) {

                teardownGl()
            }
            // Signal only after GL initialization. A destroyed or replaced TextureView
            // must never cause another session switch.
            val ready=egl!=null && prog!=null && copyProgram!=null
            post {
                if (handler===hd && surfaceTexture===st) {
                    isReady=ready
                    initFailed=!ready
                    onAvailable?.invoke()
                }
            }
        }
    }

    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
        viewW=w; viewH=h
        handler?.post { if(displayTarget===st) { appliedW=0;sizeDisplay() } }
    }

    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        shutdown()
        return true
    }

    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {
        if (encoderAttached) rates.previewUpdated(true, SystemClock.elapsedRealtimeNanos())
    }

    /** Superfície para a sessão da câmera (bloqueia por até ~2 s na primeira vez). Null se ainda não estiver pronta. */
    fun cameraSurface(bw: Int, bh: Int): Surface? {
        val hd = handler ?: return null
        val latch = CountDownLatch(1)
        var result: Surface? = null
        hd.post {
            try {
                if (egl != null) {
                    if (camST == null) {
                        val s = SurfaceTexture(camTex)
                        s.setOnFrameAvailableListener({ drawFrame() }, hd)
                        camST = s
                        camSurface = Surface(s)
                    }
                    cancelSample()
                    monitor.getAndSet(null)?.let { r -> mainSamples.post { r.done(null) } }
                    camST?.setDefaultBufferSize(bw, bh)
                    clearPipe()
                    steady.reset()
                    pipeRetries = 0
                    inputW = bw
                    inputH = bh
                    lastSteadyTimestamp=0L
                    egl?.let {
                        val live = showLook && animateDust && params?.lut != null
                        EGL14.eglSwapInterval(it.dpy, if (steady.enabled || live) 0 else 1)
                    }
                    sizeDisplay()
                    gate.reset()
                    result = camSurface
                    cameraAttached = result != null
                }
            } catch (e: Exception) {

            }
            latch.countDown()
        }
        return if (latch.await(2, TimeUnit.SECONDS)) result else null
    }

    /** Solta a superfície da câmera (câmera fechada ou saída do modo). */
    fun releaseCamera() {
        val hd = handler ?: return
        val latch = CountDownLatch(1)
        hd.post {
            try {
                camST?.setOnFrameAvailableListener(null)
                camSurface?.release()
                camST?.release()
            } catch (_: Exception) {}
            cancelSample()
            monitor.getAndSet(null)?.let { r -> mainSamples.post { r.done(null) } }
            clearPipe()
            gate.reset()
            camSurface = null
            camST = null
            cameraAttached = false
            latch.countDown()
        }
        latch.await(1, TimeUnit.SECONDS)
    }

    private fun drawFrame() {
        val e = egl ?: return
        val st = camST ?: return
        val pr = prog ?: return
        if (!encoderAttached) precompile(e)
        sampleReader?.poll()
        monitorReader?.poll()
        try {
            st.updateTexImage()
        } catch (_: Exception) { return }
        val stamp = st.timestamp
        if (encoderAttached) {
            val repeated = stamp > 0L && stamp == lastInputNs
            // Preserve the original film gate. Measuring a copy-only route must not drop a frame.
            if (repeated && showLook) return
            if (!repeated) rates.inputs++
            lastInputNs = stamp
        }
        // Several callbacks can point to the same newest frame after a GPU stall.
        // Processing it twice would clear the tracker because delta time is zero.
        if (steady.enabled) {
            if (st.timestamp>0 && st.timestamp==lastSteadyTimestamp) return
            lastSteadyTimestamp=st.timestamp
        } else {
            lastSteadyTimestamp=0L
        }
        sizeDisplay()
        st.getTransformMatrix(incoming)
        e.size(sz)
        if(sz[0]<=0 || sz[1]<=0) return
        val time=st.timestamp
        val copy=copyProgram ?: return
        // Só fora da gravação: trocar de caminho no meio do arquivo custaria um quadro gravado.
        if(!allowPipe && pipeSupported && pipeRetryAt!=0L && !encoderAttached && SystemClock.elapsedRealtime()>=pipeRetryAt) {
            allowPipe=true
            pipeRetryAt=0L
        }
        // Keep RAW/log and oversized textures on the compatibility path.
        val usePipe=allowPipe && steady.enabled && !steady.failed && logLook==null && logWriter==null &&
            inputW>0 && inputH>0 && inputW.toLong()*inputH<=4_194_304L &&
            sz[0]>=90 && sz[1]>=160 && time>0L
        if(pipe!=null && (!usePipe || pipeMode!=steady.level)) clearPipe()
        if(usePipe) {
            try {
                val q=pipe ?: SteadyPipe(inputW,inputH,steady.pipeSlots).also {
                    pipe=it;pipeMode=steady.level
                    it.init(showLook)
                }
                if(showLook) q.look()
                bindInput()
                steady.enqueue(q,copy,incoming,time,sz[0],sz[1])
                val ready=q.advance() ?: return
                renderBuffered(e,q,ready)
                return
            } catch(ex:RuntimeException) {
                disablePipe(ex)
            }
        }
        incoming.copyInto(texMat)
        renderFrame(e,pr,copy,time,null,null,0f)
    }

    // Cinema+: desenha no gravador o quadro `lookFrames` posições atrás, com a sua própria matriz e o seu carimbo.
    // A matriz e a textura do visor são restauradas depois, porque o visor já foi desenhado.
    private fun drawLookEncoder(e:EglCore,copy:FilmProgram,current:SteadyPipe.Slot) {
        val old=lookSlot ?: return
        lookSlot=null
        texMat.copyInto(lookSaved)
        try {
            old.transform.copyInto(texMat)
            steady.composeLook(texMat)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,old.texture)
            drawEncoder(e,copy,null,0f,0f,old.timestamp)
        } finally {
            lookSaved.copyInto(texMat)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,current.texture)
        }
    }


    private fun swapDisplay(e:EglCore) {
        monitor.getAndSet(null)?.let { request ->
            val done: (Bitmap?) -> Unit = { bmp -> mainSamples.post { request.done(bmp) } }
            if (monitorReader?.submit(request.w,request.h,sz[0],sz[1],null,done) != true) done(null)
        }
        if (e.swap() && encoderAttached) rates.previews++
    }

    private fun bindInput() {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, camTex)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, stampTex)
    }

    private fun renderBuffered(e:EglCore,q:SteadyPipe,slot:SteadyPipe.Slot) {
        val start=SystemClock.elapsedRealtimeNanos()
        val bytes=q.read(slot,steady.readTarget())
        val mapMs=(SystemClock.elapsedRealtimeNanos()-start)*1e-6f
        slot.transform.copyInto(texMat)
        val program=if(showLook) q.look() else q.copy
        lookPipe=q
        renderFrame(e,program,q.copy,slot.timestamp,slot,bytes,mapMs)
    }

    private fun renderFrame(e:EglCore,pr:FilmProgram,copy:FilmProgram,time:Long,
                            slot:SteadyPipe.Slot?,pixelsReady:ByteBuffer?,mapMs:Float) {
        val p=if(showLook) params else null
        // The divider is a display-only overlay. Never bake a screen coordinate into a cube.
        frameColor=naturalSnapshot(kncs)
        val split=compareKncs && kncs.enabled && !encoderAttached && logWriter==null
        GLES20.glViewport(0,0,sz[0],sz[1])
        bindInput()
        if(slot!=null) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,slot.texture)
        }
        val hadFailure = steady.failed
        // Cinema+ só no caminho simples de gravação: sem look de filme nem K-log, que têm sua própria cadência.
        steady.lookActive = slot!=null && encoderAttached && steady.lookFrames>0 && p==null && logLook==null && logWriter==null
        steady.apply(copy,texMat,time,sz[0],sz[1],inputW,inputH,slot!=null,pixelsReady,mapMs)
        lookSlot = if (slot!=null && steady.lookActive && steady.lookReady) lookPipe?.older(slot,steady.lookFrames) else null
        if (!hadFailure && steady.failed) post {
            localizedToast(context,"Kitsu Steady pausado por falha de processamento. Imagem sem estabilização.",android.widget.Toast.LENGTH_LONG).show()
        }
        if (p == null) {
            val look = logLook
            if (look != null && !logFailed) {
                try {
                    val gl = logProgram ?: KLogGl().also { logProgram = it }
                    gl.draw(look,true,texMat,split=split)
                } catch (ex: Exception) {
                    logFailed = true
                    if (look.retinal!=0) post {
                        localizedToast(context,"Falha na GPU do Retinal. Visor sem efeito e gravação bloqueada.",android.widget.Toast.LENGTH_LONG).show()
                    }

                    copy.drawCopy(texMat)
                }
            } else {
                copy.drawCopy(texMat,kncs=frameColor,split=split)
            }
            if (slot!=null) {
                // Em Cinema+ o gravador só recebe quadros quando já existe a matriz antecipada do quadro antigo.
                if (steady.lookActive) drawLookEncoder(e,copy,slot) else drawEncoder(e,copy,null,0f,0f,time)
                swapDisplay(e)
                return
            }
            swapDisplay(e)
            if (look != null && !logFailed) logTimestamp = time
            val writer = logWriter
            if (writer == null || (writer.armed && !writer.raw && !logFailed && look != null && time > writer.lastPts))
                drawEncoder(e, copy, null, 0f, 0f, time, look)
            return
        }
        val aspect = sz[0].toFloat() / sz[1]
        // taxa de quadros do filme: a câmera segue no fps do app e aqui só passam os quadros da grade (ex.: 18 por segundo)
        val limit = editorFps
        val normal = fpsLimit
        val lim = if(!encoderAttached && limit>0 && (normal<=0 || normal>limit)) limit else normal
        val camTs = time
        // intervalo da câmera (todos os quadros, inclusive os que o gate descarta) e início da medição de custo deste quadro
        val gapMs = if (lastCamNs > 0L && camTs > lastCamNs) (camTs - lastCamNs) / 1_000_000f else 0f
        lastCamNs = camTs
        val frameStart = SystemClock.elapsedRealtimeNanos()
        val pts = gate.accept(camTs, lim)
        if (pts < 0L) return
        perfTimer.beginFrame()
        val stepMs = if (lim > 0) (1000L / lim).coerceAtLeast(1L) else 56L
        val clockMs = if (lim > 0 && pts > 0L) pts / 1_000_000L else SystemClock.uptimeMillis()
        val seed = ((clockMs / stepMs) % 4999L).toFloat() + 1f
        val dust = if (animateDust) p.frameSeed + seed * 0.37f else p.frameSeed
        if (p.stampKind > 0 && p.stampKind != stampKindLoaded) {
            stampTex = FilmStamp.upload(p.stampKind, stampTex)
            stampKindLoaded = p.stampKind
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, camTex)
        }
        if (p.lut !== lutLoaded) {
            val l = p.lut
            if (l != null) {
                var useHalf = halfLut && l.half != null
                val needed = if (useHalf) l.rgba.size * 2 else l.rgba.size
                if ((uploadBuffer?.capacity() ?: 0) < needed) uploadBuffer=ByteBuffer.allocateDirect(needed)
                GLES20.glGetError()
                lutTex=FilmLutGl.upload(l,lutTex,uploadBuffer,l.size==lutLoaded?.size && useHalf==lutLoadedHalf,useHalf)
                if (useHalf && GLES20.glGetError() != GLES20.GL_NO_ERROR) {
                    // o driver recusou RGBA16F: volta para 8 bits e não tenta de novo
                    halfLut = false; useHalf = false
                    lutTex=FilmLutGl.upload(l,lutTex,uploadBuffer,false,false)
                }
                lutLoadedHalf = useHalf
                lutFiltered = false // upload configures GL_NEAREST
            }
            lutLoaded = l
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, camTex)
        }
        val motion = if (animateDust) 1f else 0f
        // A sonda e o cálculo do cubo usam o interpolador tetraédrico da LUT original.
        if (requested.get() != null) filterLiveTable(false)
        // Amostra pequena sob demanda, antes de redesenhar o visor inteiro. Não entra no codificador.
        if (sampleReader?.busy != true) requested.getAndSet(null)?.let { probe ->
            if (!encoderAttached) {
                val scale=minOf(1f, probe.limit.toFloat()/maxOf(sz[0],sz[1]))
                val w=maxOf(1,(sz[0]*scale).toInt())
                val h=maxOf(1,(sz[1]*scale).toInt())
                val draw = {
                    pr.draw(p,aspect,seed,texMat,-1f,FilmStamp.rect(p.stampKind),dust,FilmProgram.IDENT2,aspect,0.05f,motion,probe.input,kncs=frameColor)
                }
                if (sampleReader?.submit(w,h,sz[0],sz[1],draw) { deliver(probe,it) } != true) {
                    // Keep ADAPT and the editor functional on ES2 / failed PBO drivers.
                    // Never perform this compatibility read during recording.
                    try {
                        GLES20.glViewport(0,0,w,h)
                        draw()
                        val buffer=pixels?.takeIf { it.capacity()>=w*h*4 }
                            ?: ByteBuffer.allocateDirect(w*h*4).also { pixels=it }
                        buffer.clear()
                        GLES20.glReadPixels(0,0,w,h,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,buffer)
                        buffer.rewind()
                        val bitmap=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
                        bitmap.copyPixelsFromBuffer(buffer)
                        deliver(probe,bitmap)
                    } finally { GLES20.glViewport(0,0,sz[0],sz[1]) }
                }
            }
        }
        if(compareOriginal && !encoderAttached && copyProgram!=null) {
            copy.drawCopy(texMat)
            swapDisplay(e)
            return
        }
        val recording = encoderAttached
        val quality = videoLutMode.highQuality
        val video = recording || animateDust
        val quick = p.lut != null && (video || !quality)
        // Mesma tabela para o visor e o arquivo. Se a GPU rejeitar a grade
        // maior, tenta o modo Leve antes do programa completo de filme.
        val eligible = !split && video && quick && directLut.supports(p)
        if (eligible) filterLiveTable(false)
        val high = if (eligible && quality) qualityLut.prepare(p, slot == null, sz, texMat,frameColor,allowCompile=!recording,
            aspect=aspect,timer=perfTimer,beta=videoLutMode.beta,inputW=inputW,inputH=inputH,computeGroup=videoLutMode.computeGroup,specialized=videoLutMode.specialized,fp16=videoLutMode.fp16,sourceHalf=lutLoadedHalf) else null
        val direct = high ?: if (eligible) directLut.prepare(p, slot == null, sz, texMat,frameColor,allowCompile=!recording,aspect=aspect,timer=perfTimer,beta=videoLutMode.beta,inputW=inputW,inputH=inputH,computeGroup=videoLutMode.computeGroup,specialized=videoLutMode.specialized,fp16=videoLutMode.fp16,sourceHalf=lutLoadedHalf) else null
        val fast = if (quick && direct == null && !quality) livePrograms.get(slot == null,allowCompile=!recording) else null
        filterLiveTable(fast != null)
        val encoderProgram = direct ?: fast?.encoder ?:
            if (slot==null && recording && encW.toLong() * encH > 2_100_000L) progEnc ?: pr else pr
        val fullPreview = if (p.lut != null) encoderProgram else pr
        // Warm only the currently relevant variant before REC. If the user
        // switches camera/format during REC, fall back to a compiled full shader.
        if (!recording && video && p.fx == 0 && direct == null && fast == null) {
            if (slot == null) liteProgram() else pipe?.liteLook()
        }
        val displayProgram = if (p.fx != 0) fullPreview else direct ?: fast?.preview ?:
            if (recording && governor.displayLite) {
                (if (slot==null) progLite else pipe?.liteLook(allowCompile=false)) ?: fullPreview
            } else fullPreview
        val due = !recording || !governor.displayLite ||
            VideoRates.previewDue(time, lastPreviewNs, if (lim > 0) lim else nominalFps)
        sharedFrame.invalidate()
        val rotated = kotlin.math.abs(texMat[0]) < 0.5f && kotlin.math.abs(texMat[5]) < 0.5f
        val share = recording && due && high != null && slot == null && !steady.enabled && !governor.displayLite &&
            !sharedSlow && sharedFrame.ready && p.frameType == 0 && p.stampKind == 0 && p.dist == 0f && mirrorFile == 0 &&
            !turnOutput && (p.glow>0f || p.hal>0f || kotlin.math.abs(p.clarity+p.apply.clarityBoost)>0.001f ||
                p.sharp>0f || p.texture>0f) &&
            FilmSharePolicy.eligible(sz[0],sz[1],encW,encH,inputW,inputH,rotated)
        if (recording) {
            rates.mode = when {
                direct?.volumeLut==true -> if (videoLutMode.specialized && (if(high!=null)qualityLut else directLut).specialRoute.startsWith("mask=")) "LUT Beta 3D · Especializada" else if(high!=null) "LUT Qualidade · Beta 3D" else "LUT Leve · Beta 3D"
                direct?.nativeBatch==true -> if (videoLutMode.specialized && (if(high!=null)qualityLut else directLut).specialRoute.startsWith("mask=")) "LUT Beta atlas · Especializada" else if(high!=null) "LUT Qualidade · Beta atlas" else "LUT Leve · Beta atlas"
                high != null -> qualityLut.description
                direct != null -> if (quality) "LUT Leve · compat." else directLut.description
                fast != null -> "LUT compat."
                p.lut != null -> "LUT compat. · filme"
                else -> "Filme"
            }
            // Enfileire antes de aguardar a janela. A matriz do slot permanece
            // válida nas duas superfícies. O relógio do arquivo nunca é limitado pelo visor.
            val t0 = SystemClock.elapsedRealtimeNanos()
            drawEncoder(e,encoderProgram,p,seed,dust,pts,shared=share)
            if (FilmPerf.enabled) FilmPerf.add("cpu_arquivo", (SystemClock.elapsedRealtimeNanos() - t0) / 1_000_000f)
            GLES20.glViewport(0,0,sz[0],sz[1])
        }
        if (due) {
            val lod = if (recording) maxOf(governor.fileLod, if (high != null && governor.displayLite) 3f else 0f) else 0f
            val grainRes = grainDensity(if (recording) minOf(encW, encH) else 1080)
            val t0 = SystemClock.elapsedRealtimeNanos()
            val reused = share && sharedFrame.valid && perfTimer.measureResult("visor_copia") {
                sharedFrame.present(sz[0],sz[1],encA)
            }
            if (!reused) perfTimer.measure("visor") {
                displayProgram.draw(p, aspect, seed, texMat, 1f, FilmStamp.rect(p.stampKind),
                    dust, FilmProgram.IDENT2, aspect, 0.05f, motion, preview=true, lod=lod, grainRes=grainRes,kncs=frameColor,split=split)
            }
            swapDisplay(e)
            if (FilmPerf.enabled) FilmPerf.add("cpu_visor", (SystemClock.elapsedRealtimeNanos() - t0) / 1_000_000f)
            lastPreviewNs = time
        }
        if (recording) {
            feedGovernor(frameStart, gapMs, lim)
            if (share && sharedFrame.valid) perfSharedFrames++
            if (share) {
                val budget = 1000f / (if (lim>0) lim else nominalFps.coerceAtLeast(1))
                val elapsed = (SystemClock.elapsedRealtimeNanos()-frameStart)/1_000_000f
                sharedOverload = if (elapsed > budget*0.95f) sharedOverload+1 else 0
                if (sharedOverload>=12 || governor.displayLite) sharedSlow=true
            }
        }
        if (FilmPerf.enabled) {
            perfTimer.poll()
            FilmPerf.add("cpu_quadro", (SystemClock.elapsedRealtimeNanos() - frameStart) / 1_000_000f)
            if (gapMs > 0f) FilmPerf.add("intervalo", gapMs)
            FilmPerf.frame {
                val now=SystemClock.elapsedRealtimeNanos()
                val dt=(now-perfLastNs).coerceAtLeast(1L)/1e9
                val ratesText=if(recording) {
                    val r=java.lang.String.format(java.util.Locale.US,"gl_fps=%.1f envio_fps=%.1f visor_fps=%.1f frames_unicos=%d",
                        (rates.inputs-perfLastInputs)/dt,(rates.sent-perfLastSent)/dt,(rates.previews-perfLastPreview)/dt,perfSharedFrames)
                    perfLastNs=now;perfLastInputs=rates.inputs;perfLastSent=rates.sent;perfLastPreview=rates.previews;perfSharedFrames=0
                    r
                } else ""
                val selected=if(high!=null)qualityLut else if(direct!=null)directLut else null
                "rec=$recording selecionado=${videoLutMode.name} modo=${if (share && sharedFrame.valid) "compartilhado" else if(direct?.volumeLut==true) "beta_3d" else if(direct?.nativeBatch==true) "beta_atlas" else if (high != null) "qualidade" else if (direct != null) "leve" else if(fast!=null) "compat" else "completo"} " +
                    "brilho=${selected?.opticalRoute ?: "off"} clareza=${selected?.clarityRoute ?: "off"} especial=${selected?.specialRoute ?: "off"} " +
                    "bake=${selected?.bakeRoute ?: "off"} lut=${selected?.description ?: "compat"} qual_rejeicao=${if(quality && eligible && high==null)qualityLut.rejectReason else "none"} " +
                    "leve_rejeicao=${if(eligible && direct==null)directLut.rejectReason else "none"} elegivel=$eligible " +
                    "shared_ready=${sharedFrame.ready} shared_recuo=$sharedSlow nivel=${governor.level} arquivo=${encW}x$encH visor=${sz[0]}x${sz[1]} $ratesText"
            }
        }
    }

    /** Programa LITE do visor, criado na primeira vez que o governador pede (compilar custa alguns ms; não pesa fora da gravação). */
    private fun liteProgram(): FilmProgram? {
        progLite?.let { return it }
        if (liteFailed) return null
        return try { FilmProgram(true, DeviceProfile.previewTaps, lite = true, binaryDir = binaries).also { progLite = it } }
        catch (ex: RuntimeException) { liteFailed = true; null }
    }

    /**
     * Densidade do grão por resolução de saída (1 = 1080p). O grão fica depois da LUT; aqui só se evita o grão sub-pixel em 720p
     * (vira ruído branco) e o "bloco" em 4K: a célula cresce com a raiz da altura, entre 1,0 e 2,2 pixels.
     */
    private fun grainDensity(minSide: Int): Float {
        val cell = (1.2 * kotlin.math.sqrt(minSide / 1080.0)).coerceIn(1.0, 2.2)
        return ((minSide / cell) / 900.0).toFloat().coerceIn(0.6f, 1.6f)
    }

    // Mede o custo do quadro (CPU na thread de GL, incluindo o bloqueio das trocas de buffer, que reflete a GPU quando ela é o gargalo).
    private fun feedGovernor(startNs: Long, gapMs: Float, limFps: Int) {
        val costMs = (SystemClock.elapsedRealtimeNanos() - startNs) / 1_000_000f
        val fps = if (limFps > 0) limFps else nominalFps.coerceIn(1, 120)
        governor.onFrame(SystemClock.uptimeMillis(), costMs, 1000f / fps, gapMs)
        overloadFrames = if (governor.level >= 2 && costMs > 1000f / fps * 0.85f) overloadFrames + 1 else 0
        if (overloadFrames >= fps * 2 && !fileDegradedToasted) {
            fileDegradedToasted = true
            post { localizedToast(context, "GPU sobrecarregada. Reduza FPS ou resolução no próximo vídeo.", android.widget.Toast.LENGTH_LONG).show() }
        }
    }

    /**
     * Segunda passada, para o codificador. O quadro gravado fica na orientação do sensor (o mesmo que o app já grava,
     * com o setOrientationHint de sempre): a matriz da SurfaceTexture diz como o sensor foi girado/espelhado para o
     * visor, e usamos só a parte de orientação dela para posicionar o desenho. Os efeitos são calculados na imagem
     * "em pé", então vinheta, vazamento de luz e data ficam nos cantos certos depois que o player gira o vídeo.
     */
    /** Selfie espelhada no arquivo: 0 não, 1 inverte u, 2 inverte v. Definido ao iniciar a gravação. */
    @Volatile var mirrorFile = 0
    @Volatile var turnOutput = false

    private fun drawEncoder(e: EglCore, pr: FilmProgram, p: FilmParams?, seed: Float, dust: Float, ptsNs: Long, look: KLogLook? = null, shared:Boolean=false) {
        val es = encSurf ?: return
        try {
            fun sg(x: Float) = if (kotlin.math.abs(x) < 0.5f) 0f else if (x > 0f) 1f else -1f
            val a = sg(texMat[0]); val c = sg(texMat[1]); val b = sg(texMat[4]); val d = sg(texMat[5])
            // posição = (1, -1) * (A * aPos): mat2 em ordem de colunas
            encA[0] = a; encA[1] = -c; encA[2] = b; encA[3] = -d
            // A outra câmera é montada ao contrário: gira 180° para bater com a orientação já escrita no arquivo.
            if (turnOutput) for (i in 0..3) encA[i] = -encA[i]
            val swap = a == 0f && d == 0f
            val aspect = if (swap) encH.toFloat() / encW else encW.toFloat() / encH
            check(e.makeCurrent(es)) { "EGL do codificador indisponível" }
            if (!isBetaApp || !encoderSwapConfigured) {
                encoderSwapConfigured=EGL14.eglSwapInterval(e.dpy, 0)
            }
            GLES20.glViewport(0, 0, encW, encH)
            val sourceAspect = if (swap) inputH.toFloat() / inputW else inputW.toFloat() / inputH
            val sx = minOf(1f, aspect / sourceAspect)
            val sy = minOf(1f, sourceAspect / aspect)
            android.opengl.Matrix.setIdentityM(cropMat, 0)
            cropMat[0] = sx
            cropMat[5] = sy
            cropMat[12] = (1f - sx) / 2f
            cropMat[13] = (1f - sy) / 2f
            if (mirrorFile == 1) { cropMat[0] = -sx; cropMat[12] = (1f + sx) / 2f }
            if (mirrorFile == 2) { cropMat[5] = -sy; cropMat[13] = (1f + sy) / 2f }
            android.opengl.Matrix.multiplyMM(encTexMat, 0, texMat, 0, cropMat, 0)
            if (look != null) {
                checkNotNull(logProgram).draw(look,false,encTexMat,encA)
            } else if (p == null) {
                pr.drawCopy(encTexMat, encA,kncs=frameColor)
            } else {
                val draw = {
                    pr.draw(p, aspect, seed, encTexMat, 1f, FilmStamp.rect(p.stampKind), dust, encA, aspect, 0.05f, if (animateDust) 1f else 0f,
                        lod = governor.fileLod, grainRes = grainDensity(minOf(encW, encH)),kncs=frameColor)
                }
                val built = shared && perfTimer.measureResult("filme_unico") { sharedFrame.render(draw) }
                val copied = built && perfTimer.measureResult("arquivo_copia") { sharedFrame.present(encW,encH) }
                if (!copied) {
                    sharedFrame.invalidate()
                    if (shared) sharedSlow=true
                    perfTimer.measure("arquivo", draw)
                }
            }
            e.setPresentationTime(es, encoderPts(ptsNs))
            val delivered = e.swap2(es)
            if (!delivered) sharedFrame.invalidate()
            if (delivered) {
                rates.sent++
                if(steady.enabled) steady.sent(ptsNs)
                if(look!=null) logWriter?.accepted(ptsNs)
            }
        } catch (ex: Exception) {
            sharedFrame.invalidate()
            detachEncoderLocked()
        } finally {
            e.makeCurrent(e.surf)
        }
    }

    // Chamado apenas em film-gl. O quadro Bayer já está na orientação do sensor.
    internal fun drawLogRaw(owner: KLogWriter, pixels: ByteBuffer, ts: Long, publish: Boolean) {
        val e = checkNotNull(egl)
        val es = checkNotNull(encSurf)
        check(owner === logWriter && owner.raw)
        if (ts <= owner.lastPts) return
        if (!publish) {
            // Validar textura e shader antes do REC, sem alimentar o arquivo.
            GLES20.glViewport(0,0,1,1)
            checkNotNull(logProgram).drawRaw(pixels,encW,encH)
            return
        }
        check(e.makeCurrent(es))
        try {
            GLES20.glViewport(0,0,encW,encH)
            checkNotNull(logProgram).drawRaw(pixels,encW,encH)
            e.setPresentationTime(es,encoderPts(ts))
            check(e.swap2(es))
            rates.sent++
            owner.accepted(ts)
        } finally { e.makeCurrent(e.surf) }
    }

    // ---- Relógio do arquivo -------------------------------------------------------------------------------
    // O áudio (AudioRecord / MediaRecorder) usa CLOCK_BOOTTIME (SystemClock.elapsedRealtimeNanos). Já o carimbo do
    // quadro da câmera pode vir em BOOTTIME ou em MONOTONIC, dependendo do aparelho / HAL (e há HALs que declaram
    // REALTIME sem cumprir). Se o vídeo sair em outro relógio, a diferença (o tempo que o celular ficou suspenso,
    // horas ou dias) vira um "buraco" gigante no MP4: duração absurda, só o primeiro quadro e o vídeo não toca.
    // Aqui o carimbo é medido UMA vez por gravação e levado sempre para BOOTTIME; o resto do app continua usando o
    // carimbo original da câmera (estabilização, log), só o que vai para o codificador é convertido.
    private var ptsOffsetNs = 0L
    private var ptsOffsetSet = false
    private var lastEncPtsNs = Long.MIN_VALUE

    private fun resetEncoderClock() {
        ptsOffsetNs = 0L; ptsOffsetSet = false; lastEncPtsNs = Long.MIN_VALUE
    }

    /** Carimbo (ns) do quadro da câmera → BOOTTIME, estritamente crescente. */
    private fun encoderPts(camNs: Long): Long {
        val boot = SystemClock.elapsedRealtimeNanos()
        var t = if (camNs > 0L) camNs else boot
        if (camNs > 0L) {
            if (!ptsOffsetSet) {
                val mono = System.nanoTime()
                val lim = 2_000_000_000L // um quadro recém-capturado chega em bem menos de 2 s
                ptsOffsetNs = when {
                    kotlin.math.abs(boot - camNs) <= lim -> 0L          // já em BOOTTIME
                    kotlin.math.abs(mono - camNs) <= lim -> boot - mono // MONOTONIC → BOOTTIME
                    else -> boot - camNs                                // relógio desconhecido: ancora no 1º quadro
                }
                ptsOffsetSet = true
            }
            t = camNs + ptsOffsetNs
        }
        if (t <= lastEncPtsNs) t = lastEncPtsNs + 1_000_000L // nunca repete nem volta no tempo
        lastEncPtsNs = t
        return t
    }

    private fun detachEncoderLocked() {
        val e = egl
        val es = encSurf
        encSurf = null
        if (encoderAttached && showLook && FilmPerf.enabled && perfStartNs>0L) {
            val seconds=(SystemClock.elapsedRealtimeNanos()-perfStartNs).coerceAtLeast(1L)/1e9
            android.util.Log.i(FilmPerf.TAG,java.lang.String.format(java.util.Locale.US,
                "fim modo=%s duracao=%.2fs gl_fps=%.1f envio_fps=%.1f visor_fps=%.1f %s",videoLutMode.name,seconds,
                rates.inputs/seconds,rates.sent/seconds,rates.previews/seconds,rates.totals()))
        }
        encoderSwapConfigured=false
        encoderAttached = false
        clipDisplayLocked = false
        if (e != null && es != null) {
            e.makeCurrent(e.surf)
            sharedFrame.release()
            e.destroySurface(es)
        }
    }

    /** Liga a entrada do codificador (MediaRecorder/MediaCodec): a partir daqui cada quadro revelado também vai para o arquivo. */
    fun attachEncoder(surface: Surface, w: Int, h: Int): Boolean {
        val hd = handler ?: return false
        val latch = CountDownLatch(1)
        var ok = false
        hd.post {
            try {
                val e = egl
                if (e != null) {
                    detachEncoderLocked()
                    if (logWriter != null) {
                        check(!logFailed && logLook != null)
                        if (logProgram == null) logProgram = KLogGl()
                    }
                    warmup?.cancel()
                    encSurf = e.createWindowSurface(surface)
                    encW = w; encH = h
                    resetEncoderClock()
                    lastInputNs = 0L
                    lastPreviewNs = 0L
                    rates.resetGl()
                    perfTimer.release()
                    FilmPerf.reset()
                    perfStartNs=SystemClock.elapsedRealtimeNanos();perfLastNs=perfStartNs
                    perfLastInputs=0;perfLastSent=0;perfLastPreview=0;perfSharedFrames=0
                    encoderSwapConfigured=false
                    if (showLook && params?.lut != null) EGL14.eglSwapInterval(e.dpy, 0)
                    pipe?.drain() // preview samples must never be sent to a new encoder
                    steady.resetOutput()
                    governor.reset(SystemClock.uptimeMillis())
                    lastCamNs = 0L; fileDegradedToasted = false; overloadFrames = 0
                    cancelSample()
                    sharedSlow=false; sharedOverload=0
                    if ((FilmPerf.sharedOn || videoLutMode.shared) && showLook && params?.lut!=null && videoLutMode.highQuality) {
                        sharedFrame.prepare(w,h)
                    }
                    encoderAttached = true
                    perfStartNs=SystemClock.elapsedRealtimeNanos();perfLastNs=perfStartNs
                    sizeDisplay()
                    clipDisplayLocked = true
                    ok = true
                }
            } catch (ex: Exception) {

            }
            latch.countDown()
        }
        return latch.await(2, TimeUnit.SECONDS) && ok
    }

    /** Desliga o codificador (chame antes de parar o MediaRecorder/MediaCodec). */
    fun detachEncoder() {
        val hd = handler ?: return
        if (!encoderAttached) return
        val latch = CountDownLatch(1)
        hd.post {
            try {
                val q=pipe
                val e=egl
                if(q!=null && e!=null) q.drain()?.let { renderBuffered(e,q,it) }
            } catch(ex:RuntimeException) {
                disablePipe(ex)
            } finally {

                detachEncoderLocked()
                latch.countDown()
            }
        }
        latch.await(2, TimeUnit.SECONDS)
    }

    private fun teardownGl() {
        warmup?.cancel()
        lastWarm = null
        lastParams = null
        try { detachEncoderLocked() } catch (_: Exception) {}
        try {
            camST?.setOnFrameAvailableListener(null)
            camSurface?.release()
            camST?.release()
            prog?.release()
            progEnc?.release()
            sharedFrame.release()
            perfTimer.release()
            FilmPerf.reset()
            qualityLut.release()
            directLut.release()
            livePrograms.release()
            lutFiltered = false
            progLite?.release()
            clearPipe()
            steady.releaseGl()
            copyProgram?.release()
        } catch (_: Exception) {}
        cameraAttached=false
        camSurface = null; camST = null; prog = null; progEnc = null; copyProgram = null; progLite = null; liteFailed = false
        logProgram = null
        lutLoaded=null; lutTex=0; pixels=null; uploadBuffer=null
        cancelSample()
        monitor.getAndSet(null)?.let { r -> mainSamples.post { r.done(null) } }
        sampleReader?.release(); sampleReader = null
        monitorReader?.release(); monitorReader = null
        compareOriginal=false
        egl?.release()
        egl = null
    }

    private fun shutdown() {
        isReady=false
        initFailed=false
        cameraAttached=false
        val hd = handler
        val t = thread
        if (hd != null) {
            val latch = CountDownLatch(1)
            hd.post { teardownGl(); latch.countDown() }
            latch.await(1, TimeUnit.SECONDS)
        }
        t?.quitSafely()
        thread = null
        handler = null
    }
}

/** Revela a foto tirada: roda o mesmo shader em resolução cheia (fora da tela) e devolve um JPEG novo. */
object FilmProcessor {
    private val MAX_PIXELS: Long get() = DeviceProfile.filmMaxPixels

    private val COPY_TAGS = arrayOf(
        ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL,
        ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
        ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF,
        ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF, ExifInterface.TAG_GPS_ALTITUDE,
        ExifInterface.TAG_GPS_ALTITUDE_REF, ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP
    )

    /** Devolve o JPEG revelado (orientação já aplicada nos pixels, EXIF = normal) ou null se algo falhar. */
    internal fun develop(jpeg: ByteArray, p: FilmParams, cacheDir: File, quality: Int = 95, kncs:Kncs=Kncs.OFF): ByteArray? {
        var bmp: Bitmap? = null
        var egl: EglCore? = null
        val texIds = IntArray(2)
        val fboId = IntArray(1)
        var stamp = 0
        var lutTex = 0
        var prog: FilmProgram? = null
        var mark = SystemClock.elapsedRealtimeNanos()
        val stages = StringBuilder()
        fun stage(name: String) {
            val now = SystemClock.elapsedRealtimeNanos()
            stages.append(name).append('=').append((now - mark) / 1_000_000).append("ms ")
            mark = now
        }
        try {
            // foto disparada antes de a LUT do filme ficar pronta: gera aqui (esta função roda fora da tela)
            p.pendingRetinal?.let { p.lut = RetinalFilm.bake(it.first,it.second,p.lutEdge) }
            p.pendingRecipe?.let { p.lut=LutCompiler().build(it,p.lutEdge) }
            if (p.lut == null) p.grade?.let { p.lut = FilmGrades.lut(it,p.lutEdge) }
            // 1) decodifica (reduz só se passar de ~20 MP) e aplica a orientação do EXIF nos pixels
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
            var sample = 1
            while ((bounds.outWidth / sample).toLong() * (bounds.outHeight / sample) > MAX_PIXELS) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            var src = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, opts) ?: return null
            val ori = try {
                ExifInterface(ByteArrayInputStream(jpeg)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } catch (_: Exception) { ExifInterface.ORIENTATION_NORMAL }
            val m = Matrix()
            when (ori) {
                ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
                ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
                ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
                ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
            }
            if (!m.isIdentity) {
                val r = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
                if (r !== src) src.recycle()
                src = r
            }
            bmp = src
            stage("decodificar_girar")

            // 2) contexto fora da tela + limite de textura da GPU
            egl = EglCore(null, 1, 1, preferEs3=true)
            prog = FilmProgram(false, 20)
            stage("contexto_shader")
            val mt = IntArray(1)
            GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, mt, 0)
            val maxT = if (mt[0] > 0) mt[0] else 4096
            val longest = maxOf(bmp.width, bmp.height)
            if (longest > maxT) {
                val k = maxT.toFloat() / longest
                val s = Bitmap.createScaledBitmap(bmp, (bmp.width * k).toInt().coerceAtLeast(1), (bmp.height * k).toInt().coerceAtLeast(1), true)
                if (s !== bmp) bmp.recycle()
                bmp = s
            }
            val srcW = bmp.width
            val srcH = bmp.height
            // tamanho da imagem final: sem moldura = a foto; com moldura = o cartão, grande o bastante para a janela ter a resolução da foto
            var w = srcW
            var h = srcH
            if (p.frameType >= 7) {
                // barras de cinema: a foto sai recortada na proporção do cinema (sem faixas pretas)
                val ar = FilmCatalog.scopeAspect(p.frameType)
                if (ar > srcW.toFloat() / srcH) h = (srcW / ar).toInt().coerceAtLeast(2)
            } else if (p.frameType > 0) {
                val srcA = srcW.toFloat() / srcH
                val (cardK, win) = orientedCard(p.frameType, p.cardK, p.win, srcA > 1f)
                val k = if (cardK > 0f) cardK else srcA
                val wf = if (cardK > 0f) win else floatArrayOf(0.03f, 0.03f * k, 0.94f, 1f - 0.06f * k)
                val winA = wf[2] * k / wf[3]
                val cropW = if (winA <= srcA) srcH * winA else srcW.toFloat()
                w = (cropW / wf[2]).toInt().coerceAtLeast(2)
                h = (w / k).toInt().coerceAtLeast(2)
                val lim = minOf(maxT.toFloat() / maxOf(w, h), Math.sqrt(MAX_PIXELS.toDouble() / (w.toLong() * h)).toFloat())
                if (lim < 1f) {
                    w = (w * lim).toInt().coerceAtLeast(2)
                    h = (h * lim).toInt().coerceAtLeast(2)
                }
            }

            // 3) texturas: foto (unid. 0), carimbo (unid. 1) e destino
            GLES20.glGenTextures(2, texIds, 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texIds[0])
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
            bmp.recycle()
            bmp = null
            stamp = FilmStamp.upload(if (p.stampKind > 0) p.stampKind else 1)
            p.lut?.let {
                val fp = it.half != null && GLES20.glGetString(GLES20.GL_VERSION)?.startsWith("OpenGL ES 3") == true
                GLES20.glGetError()
                lutTex = FilmLutGl.upload(it,half=fp)
                if(fp && GLES20.glGetError()!=GLES20.GL_NO_ERROR) lutTex = FilmLutGl.upload(it,tex=lutTex)
            }
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texIds[1])
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
            GLES20.glGenFramebuffers(1, fboId, 0)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboId[0])
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, texIds[1], 0)
            if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) != GLES20.GL_FRAMEBUFFER_COMPLETE) return null

            stage("texturas")
            // 4) revela
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texIds[0])
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, stamp)
            GLES20.glViewport(0, 0, w, h)
            val flip = floatArrayOf(1f, 0f, 0f, 0f, 0f, -1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 1f)
            val aspect = w.toFloat() / h
            prog.draw(p, aspect, p.frameSeed * 3.7f + 1f, flip, -1f, FilmStamp.rect(p.stampKind), p.frameSeed, FilmProgram.IDENT2, srcW.toFloat() / srcH, 0f,kncs=kncs, turn=0)

            if (FilmPerf.enabled) { GLES20.glFinish(); stage("desenho_gpu") }

            // 5) lê os pixels (linha 0 = topo, graças ao flipY = -1) e comprime
            val buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
            GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
            if (GLES20.glGetError() != GLES20.GL_NO_ERROR) return null
            stage("ler_pixels")
            buf.rewind()
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            out.copyPixelsFromBuffer(buf)
            val bos = ByteArrayOutputStream(w * h / 3)
            out.compress(Bitmap.CompressFormat.JPEG, quality, bos)
            out.recycle()
            val result = copyExif(jpeg, bos.toByteArray(), cacheDir)
            stage("jpeg_exif")
            if (FilmPerf.enabled) android.util.Log.i(FilmPerf.TAG, "foto ${w}x$h $stages")
            return result
        } catch (e: Throwable) {

            return null
        } finally {
            try {
                bmp?.recycle()
                if (fboId[0] != 0) GLES20.glDeleteFramebuffers(1, fboId, 0)
                if (texIds[0] != 0) GLES20.glDeleteTextures(2, texIds, 0)
                if (stamp != 0) GLES20.glDeleteTextures(1, intArrayOf(stamp), 0)
                if (lutTex != 0) GLES20.glDeleteTextures(1, intArrayOf(lutTex), 0)
                prog?.release()
            } catch (_: Throwable) {}
            egl?.release()
        }
    }

    /** Leva data, câmera, exposição e GPS do JPEG original para o revelado. */
    internal fun copyExif(orig: ByteArray, out: ByteArray, dir: File, preserveOrientation: Boolean = false): ByteArray {
        val f = File(dir, "film_${System.nanoTime()}.jpg")
        return try {
            f.writeBytes(out)
            val src = ExifInterface(ByteArrayInputStream(orig))
            val dst = ExifInterface(f.absolutePath)
            for (t in COPY_TAGS) src.getAttribute(t)?.let { dst.setAttribute(t, it) }
            val orientation = if (preserveOrientation) src.getAttributeInt(
                ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
            ) else ExifInterface.ORIENTATION_NORMAL
            dst.setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
            if (preserveOrientation) {
                for (tag in listOf(ExifInterface.TAG_IMAGE_DESCRIPTION, ExifInterface.TAG_SOFTWARE,
                    ExifInterface.TAG_WHITE_BALANCE, ExifInterface.TAG_FLASH, ExifInterface.TAG_EXPOSURE_BIAS_VALUE)) {
                    src.getAttribute(tag)?.let { dst.setAttribute(tag, it) }
                }
            }
            dst.saveAttributes()
            f.readBytes()
        } catch (_: Exception) { out } finally { f.delete() }
    }
}
