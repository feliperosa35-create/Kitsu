package com.example.procam

import android.opengl.GLES20.*
import android.opengl.GLES30

internal enum class VideoLutMode(val label: String) {
    LIGHT("Leve"), QUALITY("Qualidade")
}

/**
 * Cache local ao contexto EGL de film-gl. A textura 2 contém o cubo original e
 * a 3 recebe o resultado da curva, da LUT e da intensidade perceptual.
 * Sem cópia da câmera, leitura de pixels ou alocação por quadro.
 */
internal class DirectLut(private val quality: Boolean = false) {
    private val edge = if (quality) 49 else 33
    private val width = edge * edge
    private var half = false
    val description get() = when {
        !quality -> "LUT Leve"
        half -> "LUT Qualidade · FP16"
        else -> "LUT Qualidade · 8 bits"
    }
    private var table = 0
    private var fbo = 0
    private var baker: FilmProgram? = null
    private var cached: FilmParams? = null
    private var source: Lut? = null
    private var recipe: ApplyRecipe? = null
    private var color = Kncs.OFF
    private var knee = 0f
    private val programs = arrayOfNulls<FilmProgram>(16)
    private var unavailable = false

    fun supports(p: FilmParams) = p.fx == 0 &&
        p.gate == 0f && p.weave == 0f && p.flicker == 0f && p.retinalPreview == 0

    fun prepare(p: FilmParams, external: Boolean, viewport: IntArray, matrix: FloatArray, kncs:Kncs, allowCompile:Boolean=true): FilmProgram? {
        val lut = p.lut ?: return null
        if (unavailable) return null
        val lens = p.dist != 0f || p.vig > 0f || p.stampKind > 0
        // Leve + acabamento: grão sintético barato (só ALU, sem leitura extra de textura). Qualidade já tem o seu.
        val finish = !quality && p.grain > 0.001f
        val frame = p.frameType != 0
        val index = (if (external) 1 else 0) + (if (lens) 2 else 0) + (if (finish) 4 else 0) + (if (frame) 8 else 0)
        if (!allowCompile && (programs[index] == null || baker == null)) return null
        return try {
            val program = programs[index] ?: FilmProgram(external, 0,
                customFragment = fragment(external, lens, quality, edge, finish, frame), customVertex = VERTEX,
                direct = true, quality = quality, finish = finish).also { programs[index] = it }
            if (p !== cached || lut !== source || p.apply != recipe || p.knee != knee || kncs != color) {
                bake(p, viewport, matrix,kncs)
                color=kncs
                cached = p
                source = lut
                recipe = p.apply
                knee = p.knee
            }
            glActiveTexture(GL_TEXTURE3)
            glBindTexture(GL_TEXTURE_2D, table)
            glActiveTexture(GL_TEXTURE0)
            program
        } catch (ex: RuntimeException) {
            release()
            unavailable = true

            null
        }
    }

    private fun bake(p: FilmParams, viewport: IntArray, matrix: FloatArray, kncs:Kncs) {
        glGetError() // Isolar erros de operações anteriores, somente quando muda o look.
        val program = baker ?: FilmProgram(false, 0, customFragment = FilmShader.bakeFragment(edge))
            .also { baker = it }
        // Chamado apenas na troca de receita, com a janela de prévia ativa.
        try {
            if (table == 0) {
                val ids = IntArray(2)
                if (quality) {
                    glGetIntegerv(GL_MAX_TEXTURE_SIZE, ids, 0)
                    check(ids[0] >= width)
                    glGetIntegerv(GL_MAX_VIEWPORT_DIMS, ids, 0)
                    check(ids[0] >= width && ids[1] >= edge)
                    ids[0] = 0
                }
                glGenTextures(1, ids, 0)
                table = ids[0]
                glGenFramebuffers(1, ids, 0)
                fbo = ids[0]
                check(table != 0 && fbo != 0)
                glActiveTexture(GL_TEXTURE3)
                glBindTexture(GL_TEXTURE_2D, table)
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
                glBindFramebuffer(GL_FRAMEBUFFER, fbo)
                // O suporte a upload em FP16 não garante que o FBO aceite gravar em FP16.
                // A validação acontece uma vez por contexto, antes da primeira gravação.
                half = quality && glGetString(GL_VERSION)?.startsWith("OpenGL ES 3") == true &&
                    allocate(GLES30.GL_RGBA16F, GLES30.GL_HALF_FLOAT)
                if (!half) check(allocate(GL_RGBA, GL_UNSIGNED_BYTE))
            } else glBindFramebuffer(GL_FRAMEBUFFER, fbo)
            glViewport(0, 0, width, edge)
            program.draw(p, 1f, 0f, matrix, 1f, FilmStamp.rect(0),kncs=kncs)
            check(glGetError() == GL_NO_ERROR) { "Erro GL ao calcular a LUT" }
        } finally {
            glBindFramebuffer(GL_FRAMEBUFFER, 0)
            glViewport(0, 0, viewport[0], viewport[1])
            glActiveTexture(GL_TEXTURE0)
        }
    }

    private fun allocate(format: Int, type: Int): Boolean {
        glTexImage2D(GL_TEXTURE_2D, 0, format, width, edge, 0, GL_RGBA, type, null)
        if (glGetError() != GL_NO_ERROR) return false
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, table, 0)
        val status = glCheckFramebufferStatus(GL_FRAMEBUFFER)
        return glGetError() == GL_NO_ERROR && status == GL_FRAMEBUFFER_COMPLETE
    }

    fun release() {
        programs.forEach { it?.release() }
        programs.fill(null)
        baker?.release()
        baker = null
        if (fbo != 0) glDeleteFramebuffers(1, intArrayOf(fbo), 0)
        if (table != 0) glDeleteTextures(1, intArrayOf(table), 0)
        table = 0
        half = false
        fbo = 0
        cached = null
        source = null
        recipe = null
        unavailable = false
    }

    companion object {
        private const val VERTEX = """
attribute vec2 aPos;
uniform float uFlipY;
uniform mat2 uA;
uniform mat4 uTexMat;
uniform float uCrop;
varying highp vec2 vUv;
varying highp vec2 vCamera;
void main() {
    vec2 p = uA * aPos;
    gl_Position = vec4(p.x, p.y * uFlipY, 0.0, 1.0);
    vUv = aPos * 0.5 + 0.5;
    vCamera = (uTexMat * vec4(0.5 + aPos * (0.5 / uCrop), 0.0, 1.0)).xy;
}
"""
        private fun fragment(external: Boolean, lens: Boolean, quality: Boolean, edge: Int, finish: Boolean = false, frame: Boolean = false) =
            (if (external) "#extension GL_OES_EGL_image_external : require\n#define INPUT samplerExternalOES\n"
             else "#define INPUT sampler2D\n") + (if (lens) "#define LENS 1\n" else "") +
                (if (quality) "#define QUALITY_LUT 1\n" else "") + (if (finish) "#define LIGHT_GRAIN 1\n" else "") + "#define LUT_EDGE $edge.0\n" +
                (if (frame) "#define FRAME 1\nprecision highp float;\n" + FilmShader.frameFunctions() else "") + BODY

        private const val BODY = """
precision highp float;
varying highp vec2 vCamera;
uniform INPUT uTex;
uniform highp sampler2D uBaked;
#if defined(LENS) || defined(QUALITY_LUT) || defined(LIGHT_GRAIN) || defined(FRAME)
varying highp vec2 vUv;
uniform mat4 uTexMat;
uniform float uAspect, uIntensity;
#endif
#ifdef FRAME
uniform float uFrameType, uCardK, uTurn, uSrcAspect;
uniform vec4 uWin;
#endif
#if defined(FRAME) && !defined(LENS)
uniform float uCrop;
#endif
#ifdef LENS
uniform float uCrop, uDist, uVig, uStampOn;
uniform sampler2D uStamp;
uniform vec4 uStampRect;
#endif
#if defined(QUALITY_LUT) || defined(LIGHT_GRAIN)
uniform float uSeed, uGrain, uGrainSize, uGrainRes;
float luminance(vec3 col) { return dot(col, vec3(0.2126, 0.7152, 0.0722)); }
float noiseAt(vec2 p) {
    vec3 q = fract(vec3(p.xyx) * vec3(0.1031,0.1030,0.0973));
    q += dot(q, q.yzx + 33.33);
    return fract((q.x + q.y) * q.z);
}
#endif
#ifdef QUALITY_LUT
uniform vec2 uLocal;
vec3 localContrast(vec2 pos, vec3 center) {
    // Os quatro vizinhos só entram quando há um ajuste de detalhe.
    if (abs(uLocal.x) < 0.0001) return center;
    vec2 dx = uTexMat[0].xy * (uLocal.y / uAspect);
    vec2 dy = uTexMat[1].xy * uLocal.y;
    vec3 mean = 0.25 * (texture2D(uTex, pos + dx).rgb + texture2D(uTex, pos - dx).rgb
                       + texture2D(uTex, pos + dy).rgb + texture2D(uTex, pos - dy).rgb);
    float y = luminance(center);
    float delta = y - luminance(mean);
    float mask = (1.0 - smoothstep(0.07, 0.30, abs(delta))) * (4.0 * y * (1.0 - y));
    return clamp(center + uLocal.x * delta * mask, 0.0, 1.0);
}
#endif
void main() {
    vec2 pos = vec2(0.0);
#if defined(LENS) || defined(QUALITY_LUT) || defined(LIGHT_GRAIN) || defined(FRAME)
    pos = vUv;
#endif
    float asp = 1.0;
    float shade = 1.0;
#ifdef FRAME
    int turn = int(uTurn + 0.5);
    bool side = turn == 1 || turn == 3;
    float FA = side ? 1.0 / uAspect : uAspect;
    vec2 fuv = turn == 1 ? vec2(vUv.y, 1.0 - vUv.x) : turn == 2 ? 1.0 - vUv : turn == 3 ? vec2(1.0 - vUv.y, vUv.x) : vUv;
    vec2 q = fuv;
    if (uFrameType < 6.5) {
        float K = uCardK > 0.0 ? uCardK : FA;
        float chUv = 1.0;
        float cwUv = K / FA;
        if (cwUv > 1.0) { cwUv = 1.0; chUv = FA / K; }
        vec2 cs = vec2(cwUv, chUv);
        vec2 c0 = 0.5 - cs * 0.5;
        vec2 cuv = (fuv - c0) / cs;
        if (cuv.x < 0.0 || cuv.x > 1.0 || cuv.y < 0.0 || cuv.y > 1.0) {
            gl_FragColor = vec4(frameBackground(fuv, c0, cs), 1.0);
            return;
        }
        vec4 win = uCardK <= 0.0 ? vec4(0.03, 0.03 * K, 0.94, 1.0 - 0.06 * K) : uWin;
        q = (cuv - win.xy) / win.zw;
        if (q.x < 0.0 || q.x > 1.0 || q.y < 0.0 || q.y > 1.0) {
            gl_FragColor = vec4(cardColor(cuv, K, uFrameType), 1.0);
            return;
        }
        float winAsp = win.z * K / win.w;
        asp = side ? 1.0 / winAsp : winAsp;
        vec2 e = min(q, 1.0 - q) * vec2(winAsp, 1.0);
        shade = 1.0 - 0.22 * (1.0 - smoothstep(0.0, 0.02, min(e.x, e.y)));
    } else {
        float ar = uFrameType > 8.5 ? 2.0 : (uFrameType > 7.5 ? 1.85 : 2.39);
        float hv = min(1.0, FA / ar);
        q.y = (fuv.y - 0.5) / hv + 0.5;
        if (q.y < 0.0 || q.y > 1.0) { gl_FragColor = vec4(0.0, 0.0, 0.0, 1.0); return; }
        asp = side ? hv / FA : FA / hv;
    }
    pos = turn == 1 ? vec2(1.0 - q.y, q.x) : turn == 2 ? 1.0 - q : turn == 3 ? vec2(q.y, 1.0 - q.x) : q;
    vec2 gCrop = vec2(min(1.0, asp / uSrcAspect), min(1.0, uSrcAspect / asp));
#elif defined(LENS)
    asp = uAspect;
#endif
#ifdef LENS
    vec2 d = pos - 0.5;
    vec2 v = d * vec2(asp, 1.0);
    float r2 = dot(v, v);
    float max2 = (1.0 + asp * asp) * 0.25;
    float scale = (1.0 + uDist * r2) / ((1.0 + max(uDist, 0.0) * max2) * uCrop);
    vec2 lensPos = d * scale;
#ifdef FRAME
    lensPos *= gCrop;
#endif
    vec2 uv = (uTexMat * vec4(clamp(0.5 + lensPos, 0.0, 1.0), 0.0, 1.0)).xy;
    vec3 src = texture2D(uTex, uv).rgb;
#ifdef QUALITY_LUT
    src = localContrast(uv, src);
#endif
    float vignette = smoothstep(0.30, 1.05, sqrt(r2 / max2));
    src *= sqrt(max(0.0, 1.0 - uVig * uIntensity * pow(vignette, 1.6)));
#else
    vec2 cam = vCamera;
#ifdef FRAME
    cam = (uTexMat * vec4(0.5 + (pos - 0.5) * gCrop / uCrop, 0.0, 1.0)).xy;
#endif
    vec3 src = texture2D(uTex, cam).rgb;
#ifdef QUALITY_LUT
    src = localContrast(cam, src);
#endif
#endif
    const float n = LUT_EDGE;
    vec3 p = clamp(src, 0.0, 1.0) * (n - 1.0);
    float b = min(floor(p.b), n - 2.0);
    vec2 xy = (vec2(b * n + p.r, p.g) + 0.5) / vec2(n*n, n);
    vec3 low = texture2D(uBaked, xy).rgb;
    vec3 high = texture2D(uBaked, xy + vec2(1.0/n, 0.0)).rgb;
    vec3 col = mix(low, high, p.b - b);
#if defined(QUALITY_LUT) || defined(LIGHT_GRAIN)
    // Ruído triangular de média zero. Mesma fase no visor e no vídeo.
    vec2 coord = vUv * vec2(uAspect, 1.0) * (900.0 * uGrainRes);
    #ifdef LIGHT_GRAIN
    vec2 tile = floor(coord / max(1.5, uGrainSize * 1.5));
#else
    vec2 tile = floor(coord / max(0.5, uGrainSize));
#endif
    vec2 phase = vec2(mod(uSeed, 251.0), mod(uSeed, 127.0));
    float t = noiseAt(tile + phase) + noiseAt(tile.yx - phase + 19.0) - 1.0;
    float l = luminance(col);
#ifdef LIGHT_GRAIN
    // Leve: o grão dos looks (~0,6% de desvio) some no codec; aqui entra com ganho 3x (~1,5-2% nos meios-tons), célula >= 1,5 px.
    // teto em 0,05: looks muito granulados (0,10+) passariam de 3% de desvio e virariam ruído de sensor
    float grain = min(uGrain, 0.05) * (0.35 + 2.6 * l * (1.0 - l)) * 0.90;
#else
    float grain = uGrain * (0.35 + 2.6 * l * (1.0 - l)) * 0.30;
#endif
    col = clamp(col + t * (grain + 1.0/255.0) * uIntensity, 0.0, 1.0);
#endif
#ifdef LENS
    if (uStampOn > 0.5) {
        vec2 st = (pos - uStampRect.xy) / vec2(uStampRect.z, uStampRect.w * asp);
        if (st.x > 0.0 && st.x < 1.0 && st.y > 0.0 && st.y < 1.0) {
            vec4 ink = texture2D(uStamp, vec2(st.x, 1.0 - st.y));
            col = mix(col, col * (1.0 - ink.a) + ink.rgb, uIntensity);
        }
    }
#endif
    gl_FragColor = vec4(col * shade, 1.0);
}
"""
    }
}
