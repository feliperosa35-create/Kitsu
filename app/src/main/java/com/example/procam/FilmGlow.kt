package com.example.procam

import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLES30
import android.opengl.GLES31
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Bloom/halação em baixa resolução. Faz as 8 leituras uma vez por texel de 480x270, em coordenadas da
 * textura de entrada; o shader final lê um texel filtrado (RGB = bloom, A = luminância da halação).
 * Variante de clareza: luminância de quatro vizinhos (RG16 empacotado em RGBA8), unidade 4.
 * Requer a imagem de entrada ligada na unidade 0. Vive no contexto de film-gl.
 */
internal class FilmGlow(private val external: Boolean, private val clarity: Boolean = false, private val width:Int=480, private val height:Int=270, private val computeRequested:Boolean=false, private val groupWidth:Int=8, private val binaryDir:File?=null) {
    private var program = 0
    private var texture = 0
    private var fbo = 0
    private var failed = false
    private var compute=false
    private var firstDispatch=true
    private var computeRejected=false
    val route get()=if(compute) "compute${groupWidth}x8" else if(computeRequested) "fragment_fallback" else "fragment"
    private var texLoc=-1; private var dxLoc=-1;private var dyLoc=-1
    private var lastDx0=Float.NaN; private var lastDx1=Float.NaN
    private var lastDy0=Float.NaN; private var lastDy1=Float.NaN
    fun reusable(ext:Boolean, detail:Boolean, w:Int, h:Int, c:Int) =
        !failed && external == ext && clarity == detail && matches(w,h,c)
    fun matches(w:Int,h:Int,c:Int)=width==w && height==h && computeRequested==(c>0) && groupWidth==(if(c==16)16 else 8)
    private val quad = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); position(0)
    }

    /** Desenha o brilho do quadro atual e o deixa na unidade 7. false = usar o caminho antigo. */
    fun render(texMat: FloatArray, aspect: Float, viewport: IntArray, allowCompile:Boolean=true): Boolean {
        if (failed || (program == 0 && (!allowCompile || !create()))) return false
        GLES20.glActiveTexture(if (clarity) GLES20.GL_TEXTURE4 else GLES20.GL_TEXTURE7)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0) // evita realimentação enquanto desenha
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        if(!compute) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
            GLES20.glViewport(0,0,width,height)
        }
        GLES20.glUseProgram(program)
        val radius=if(clarity)0.012f else RADIUS
        val dx0=texMat[0]*(radius/aspect); val dx1=texMat[1]*(radius/aspect)
        val dy0=texMat[4]*radius; val dy1=texMat[5]*radius
        if(dx0!=lastDx0 || dx1!=lastDx1) {
            GLES20.glUniform2f(dxLoc,dx0,dx1);lastDx0=dx0;lastDx1=dx1
        }
        if(dy0!=lastDy0 || dy1!=lastDy1) {
            GLES20.glUniform2f(dyLoc,dy0,dy1);lastDy0=dy0;lastDy1=dy1
        }
        if(compute) {
            GLES31.glBindImageTexture(0,texture,0,false,0,GLES31.GL_WRITE_ONLY,GLES30.GL_RGBA8)
            GLES31.glDispatchCompute((width+groupWidth-1)/groupWidth,(height+7)/8,1)
            GLES31.glMemoryBarrier(GLES31.GL_TEXTURE_FETCH_BARRIER_BIT or GLES31.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT)
            GLES31.glBindImageTexture(0,0,0,false,0,GLES31.GL_WRITE_ONLY,GLES30.GL_RGBA8)
            if(firstDispatch) {
                firstDispatch=false
                if(GLES20.glGetError()!=GLES20.GL_NO_ERROR) {
                    android.util.Log.w(FilmPerf.TAG,"Compute dispatch refused: external=$external clarity=$clarity; fragment fallback")
                    release();computeRejected=true;return if(allowCompile) render(texMat,aspect,viewport,true) else false
                }
            }
        } else {
            GLES20.glEnableVertexAttribArray(0)
            GLES20.glVertexAttribPointer(0,2,GLES20.GL_FLOAT,false,0,quad)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP,0,4)
            GLES20.glDisableVertexAttribArray(0)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0)
            GLES20.glViewport(0,0,viewport[0],viewport[1])
        }
        GLES20.glActiveTexture(if (clarity) GLES20.GL_TEXTURE4 else GLES20.GL_TEXTURE7)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        return true
    }

    private fun create(): Boolean {
        val shaders = ArrayList<Int>()
        fun compile(type: Int, source: String): Int {
            val s = GLES20.glCreateShader(type); shaders.add(s)
            GLES20.glShaderSource(s, source); GLES20.glCompileShader(s)
            val ok = IntArray(1); GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { GLES20.glGetShaderInfoLog(s) }
            return s
        }
        return try {
            val version=GLES20.glGetString(GLES20.GL_VERSION).orEmpty()
            compute=computeRequested && !computeRejected && (version.startsWith("OpenGL ES 3.1")||version.startsWith("OpenGL ES 3.2")) &&
                (!external || GLES20.glGetString(GLES20.GL_EXTENSIONS).orEmpty().split(' ').contains("GL_OES_EGL_image_external_essl3"))
            if(compute) GLES20.glGetError()
            fun rasterProgram() {
                val source=rasterSource(external,clarity)
                // libplacebo-style cached compiled passes, with the same driver/source
                // validation as the final film program; failed binaries compile normally.
                val binary=FilmProgramCache.key(binaryDir,VERTEX,source)
                program=FilmProgramCache.load(binary)
                if(program!=0) return
                program=GLES20.glCreateProgram()
                FilmProgramCache.hint(program,binary)
                GLES20.glAttachShader(program,compile(GLES20.GL_VERTEX_SHADER,VERTEX))
                GLES20.glAttachShader(program,compile(GLES20.GL_FRAGMENT_SHADER,source))
                GLES20.glBindAttribLocation(program,0,"aPos")
                GLES20.glLinkProgram(program)
                val ok=IntArray(1);GLES20.glGetProgramiv(program,GLES20.GL_LINK_STATUS,ok,0)
                check(ok[0]!=0){GLES20.glGetProgramInfoLog(program)}
                FilmProgramCache.store(program,binary)
            }
            if(compute) {
                try {
                    program=GLES20.glCreateProgram()
                    GLES20.glAttachShader(program,compile(GLES31.GL_COMPUTE_SHADER,computeSource(clarity,external,groupWidth)))
                    GLES20.glLinkProgram(program)
                    val ok=IntArray(1);GLES20.glGetProgramiv(program,GLES20.GL_LINK_STATUS,ok,0)
                    check(ok[0]!=0){GLES20.glGetProgramInfoLog(program)}
                } catch(ex:RuntimeException) {
                    android.util.Log.w(FilmPerf.TAG,"Compute link/compile refused: external=$external clarity=$clarity; fragment fallback: ${ex.message}")
                    computeRejected=true
                    if(program!=0)GLES20.glDeleteProgram(program)
                    program=0;compute=false;rasterProgram()
                }
            } else rasterProgram()
            texLoc=GLES20.glGetUniformLocation(program,"uTex")
            dxLoc=GLES20.glGetUniformLocation(program,"uDx")
            dyLoc=GLES20.glGetUniformLocation(program,"uDy")
            GLES20.glUseProgram(program)
            GLES20.glUniform1i(texLoc,0)
            val id = IntArray(1)
            GLES20.glGenTextures(1, id, 0); texture = id[0]
            GLES20.glActiveTexture(if (clarity) GLES20.GL_TEXTURE4 else GLES20.GL_TEXTURE7)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            if(compute) {
                GLES30.glTexStorage2D(GLES20.GL_TEXTURE_2D,1,GLES30.GL_RGBA8,width,height)
                check(GLES20.glGetError()==GLES20.GL_NO_ERROR)
            } else {
                GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D,0,GLES20.GL_RGBA,width,height,0,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,null)
                GLES20.glGenFramebuffers(1,id,0);fbo=id[0]
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,fbo)
                GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER,GLES20.GL_COLOR_ATTACHMENT0,GLES20.GL_TEXTURE_2D,texture,0)
                val status=GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0)
                check(status==GLES20.GL_FRAMEBUFFER_COMPLETE)
            }
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            true
        } catch (ex: RuntimeException) {
            val retry = compute && !computeRejected
            release()
            if(retry) {
                computeRejected=true
                android.util.Log.w(FilmPerf.TAG,"Compute allocation refused; fragment fallback: ${ex.message}")
                return create()
            }
            failed = true
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            false
        } finally {
            shaders.forEach { GLES20.glDeleteShader(it) }
        }
    }

    fun release() {
        if (program != 0) GLES20.glDeleteProgram(program)
        if (texture != 0) GLES20.glDeleteTextures(1, intArrayOf(texture), 0)
        if (fbo != 0) GLES20.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
        program = 0; texture = 0; fbo = 0; failed = false; compute=false; firstDispatch=true
        lastDx0=Float.NaN;lastDx1=Float.NaN;lastDy0=Float.NaN;lastDy1=Float.NaN
    }

    internal companion object {
        fun rasterSource(external: Boolean, clarity: Boolean): String {
            val head = if (external) "#extension GL_OES_EGL_image_external : require\n#define INPUT samplerExternalOES\n"
                else "#define INPUT sampler2D\n"
            return head + (if (clarity) "#define CLARITY 1\n" else "") + FRAGMENT
        }
        fun computeSource(clarity:Boolean,external:Boolean=false,groupWidth:Int=8):String {
            require(groupWidth==8 || groupWidth==16)
            val fixed=FRAGMENT.replace("varying highp vec2 vPos;","")
                .replace("uniform INPUT uTex;","uniform highp ${if(external) "samplerExternalOES" else "sampler2D"} uTex;")
                .replace("texture2D(","TEX(")
                .replace("void main() {","void main() {\n    ivec2 pixel=ivec2(gl_GlobalInvocationID.xy);\n    ivec2 size=imageSize(uOut);\n    if(any(greaterThanEqual(pixel,size))) return;\n    vec2 vPos=(vec2(pixel)+0.5)/vec2(size);")
                .replace(Regex("gl_FragColor = (.*);")) { "imageStore(uOut,pixel,"+it.groupValues[1]+");" }
            return "#version 310 es\n"+(if(external)"#extension GL_OES_EGL_image_external_essl3 : require\n" else "")+(if(clarity)"#define CLARITY 1\n" else "")+
                "precision highp float;\nlayout(local_size_x=$groupWidth,local_size_y=8) in;\nlayout(rgba8,binding=0) writeonly uniform highp image2D uOut;\n"+(if(external)"#define TEX(s,p) texture(s,p)\n" else "#define TEX(s,p) textureLod(s,p,0.0)\n")+fixed
        }

        const val RADIUS = 0.0045f
        const val VERTEX = """
attribute vec2 aPos;
varying highp vec2 vPos;
void main() { vPos = aPos * 0.5 + 0.5; gl_Position = vec4(aPos, 0.0, 1.0); }
"""
        const val FRAGMENT = """
precision highp float;
varying highp vec2 vPos;
uniform INPUT uTex;
uniform vec2 uDx, uDy;
float luminance(vec3 c) { return dot(c, vec3(0.2126, 0.7152, 0.0722)); }
vec3 bright(vec2 p) {
    vec3 v = texture2D(uTex, p).rgb;
    v *= v;
    return v * smoothstep(0.40, 0.92, luminance(v));
}
void main() {
#ifdef CLARITY
    float y = luminance(0.25 * (texture2D(uTex,vPos+uDx).rgb + texture2D(uTex,vPos-uDx).rgb +
                               texture2D(uTex,vPos+uDy).rgb + texture2D(uTex,vPos-uDy).rgb));
    float packValue = floor(clamp(y,0.0,1.0)*65535.0+0.5);
    gl_FragColor = vec4(floor(packValue/256.0)/255.0,mod(packValue,256.0)/255.0,0.0,1.0);
#else
    vec3 n = 0.25 * (bright(vPos + uDx) + bright(vPos - uDx) + bright(vPos + uDy) + bright(vPos - uDy));
    vec3 f = 0.25 * (bright(vPos + 2.8 * uDx + 2.8 * uDy) + bright(vPos + 2.8 * uDx - 2.8 * uDy) +
                     bright(vPos - 2.8 * uDx + 2.8 * uDy) + bright(vPos - 2.8 * uDx - 2.8 * uDy));
    gl_FragColor = vec4(0.70 * n + 0.30 * f, luminance(0.65 * n + 0.35 * f));
#endif
}
"""
    }
}
