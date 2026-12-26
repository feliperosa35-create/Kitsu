package com.example.procam

import android.opengl.GLES20.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** A textura OES faz a conversão YUV → RGB. A curva é aplicada separadamente em R, G e B. */
internal class KLogGl {
    private val log = FilmProgram(true,0,customFragment=OES)
    private val retinal by lazy { FilmProgram(true,0,customFragment=RETINAL_FRAGMENT) }
    private val raw by lazy { FilmProgram(false,0,customFragment=RAW) }
    private val textures = IntArray(3)
    private var fp16 = glGetString(GL_EXTENSIONS).orEmpty().split(' ').let {
        "GL_OES_texture_half_float" in it && "GL_OES_texture_half_float_linear" in it
    }
    private var current: KLogLook? = null
    private var rawWidth = 0
    private var rawHeight = 0

    init {
        glGenTextures(3,textures,0)
        glActiveTexture(GL_TEXTURE2)
        glBindTexture(GL_TEXTURE_2D,textures[2])
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST)
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_NEAREST)
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_REPEAT)
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_REPEAT)
        val tile=ByteBuffer.allocateDirect(4096).apply { put(KBlue.bytes); rewind() }
        glTexImage2D(GL_TEXTURE_2D,0,GL_LUMINANCE,64,64,0,GL_LUMINANCE,GL_UNSIGNED_BYTE,tile)
        glActiveTexture(GL_TEXTURE0)
    }

    private fun setup() {
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE)
    }

    fun draw(look: KLogLook, view: Boolean, transform: FloatArray, orientation: FloatArray = FilmProgram.IDENT2, split:Boolean=false) {
        glActiveTexture(GL_TEXTURE2)
        glBindTexture(GL_TEXTURE_2D,textures[2])
        if (look.retinal!=0) {
            glActiveTexture(GL_TEXTURE0)
            withoutDriverDither {
                retinal.tuneRetinal(look.tuning,view)
                retinal.drawCopy(transform,orientation,if (look.retinal==2) 1f else 0f,false,true)
            }
            return
        }
        glActiveTexture(GL_TEXTURE1)
        glBindTexture(GL_TEXTURE_2D,textures[0])
        if (current != look) {
            val buf = ByteBuffer.allocateDirect(4096).order(ByteOrder.nativeOrder())
            val data=look.table()
            setup()
            if (fp16) {
                for (v in data) buf.putShort(android.util.Half.toHalf(v))
                buf.rewind()
                glTexImage2D(GL_TEXTURE_2D,0,GL_LUMINANCE,1024,2,0,GL_LUMINANCE,0x8D61,buf)
                if (glGetError()!=GL_NO_ERROR) fp16=false
            }
            if (!fp16) {
                buf.clear()
                for (v in data) {
                    val q=(65535*v).roundToInt()
                    buf.put((q ushr 8).toByte()).put(q.toByte())
                }
                buf.rewind()
                glTexImage2D(GL_TEXTURE_2D,0,GL_LUMINANCE_ALPHA,1024,2,0,GL_LUMINANCE_ALPHA,GL_UNSIGNED_BYTE,buf)
                check(glGetError()==GL_NO_ERROR) { "LUT incompatível com esta GPU" }
            }
            current = look
        }
        glActiveTexture(GL_TEXTURE0)
        withoutDriverDither {
            log.drawCopy(transform,orientation,if (view && look.monitor) .75f else .25f,!fp16,!view,look.color,split && view)
        }
    }

    private inline fun withoutDriverDither(draw:()->Unit) {
        val enabled=glIsEnabled(GL_DITHER)
        if (enabled) glDisable(GL_DITHER)
        try { draw() } finally { if (enabled) glEnable(GL_DITHER) }
    }

    fun drawRaw(buffer: ByteBuffer, w: Int, h: Int) {
        glActiveTexture(GL_TEXTURE0)
        glBindTexture(GL_TEXTURE_2D,textures[1])
        buffer.rewind()
        if (rawWidth!=w || rawHeight!=h) {
            setup()
            glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA,w,h,0,GL_RGBA,GL_UNSIGNED_BYTE,buffer)
            rawWidth=w
            rawHeight=h
        } else glTexSubImage2D(GL_TEXTURE_2D,0,0,0,w,h,GL_RGBA,GL_UNSIGNED_BYTE,buffer)
        withoutDriverDither { raw.drawCopy(FLIP) }
        check(glGetError()==GL_NO_ERROR) { "Erro na textura RAW" }
    }

    companion object {
        private val FLIP = FloatArray(16).apply {
            this[0]=1f; this[5]=-1f; this[10]=1f; this[13]=1f; this[15]=1f
        }
        private const val OES = """
#extension GL_OES_EGL_image_external : require
precision highp float;
varying vec2 vUv;
uniform highp samplerExternalOES uTex;
uniform highp sampler2D uCurve;
uniform sampler2D uNoise;
uniform float uPacked;
uniform float uDither;
uniform float uRow;
${KncsShader.BASE}
uniform mat4 uTexMat;
float channel(float x) {
    vec4 t=texture2D(uCurve,vec2((clamp(x,0.0,1.0)*1023.0+0.5)/1024.0,uRow));
    return mix(t.r,(256.0*t.r+t.a)/257.0,uPacked);
}
void main() {
    vec3 c = texture2D(uTex,(uTexMat*vec4(vUv,0.0,1.0)).xy).rgb;
    float n=(texture2D(uNoise,gl_FragCoord.xy/64.0).r-0.5)*uDither/256.0;
    vec3 v=vec3(channel(c.r),channel(c.g),channel(c.b));
    if (uKncs.z>0.5) {
        if(!knBefore(vUv.x)) v=clamp(knMatrix(v),0.0,1.0);
        if (uRow>0.5) {
            vec3 x=v*2.0;
            vec3 h=max(x-0.90,0.0);
            v=kn709(min(x,0.90)+h/(1.0+(100.0/11.0)*h));
        } else v=knLog(v,uKncs.z);
    }
    gl_FragColor=vec4(knDivider(clamp(v+n,0.0,1.0),vUv.x),1.0);
}
"""
        private const val RAW = """
precision highp float;
varying vec2 vUv;
uniform sampler2D uTex;
uniform mat4 uTexMat;
void main() {
    gl_FragColor=texture2D(uTex,(uTexMat*vec4(vUv,0.0,1.0)).xy);
}
"""
    }
}

/** Um identificador por gravação. Um arquivo sempre tem um único caminho de cor. */
internal class KLogWriter {
    @Volatile var armed = false
    @Volatile var raw = false
    @Volatile var frames = 0
    @Volatile var lastFrame = 0L
    var lastPts = Long.MIN_VALUE
    fun accepted(pts:Long) {
        lastPts = pts
        frames++
        lastFrame = android.os.SystemClock.elapsedRealtime()
    }
}
