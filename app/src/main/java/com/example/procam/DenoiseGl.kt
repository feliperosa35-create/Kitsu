package com.example.procam

import android.graphics.Bitmap
import android.opengl.GLES20
import android.opengl.GLUtils
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max

/**
 * Filtro de ruído da selfie na GPU (as mesmas contas de SelfieDenoise.denoise, em shaders GLSL ES 1.00).
 *
 * Passes (tudo em texturas RGBA8, contexto fora da tela):
 *   1) Y         luminância em resolução cheia
 *   2) YCbCr/2   Y, Cb e Cr em meia resolução (média 2x2)
 *   3) bilateral de luminância + devolução de alta frequência + textura   (resolução cheia)
 *   4) bilateral de crominância guiado pela luminância                    (meia resolução)
 *   5) reconstrói RGB (+ grão fino no mesmo passe)
 *
 * Segurança (o shader não pôde ser testado em todos os aparelhos):
 *  - qualquer erro de GL, shader ou memória devolve false e o chamador usa o caminho da CPU;
 *  - nas primeiras [VERIFY_PHOTOS] fotos o resultado é comparado, em 2 recortes, com o filtro da CPU;
 *    se divergir, a GPU é desligada até fechar o app. Nada é gravado no bitmap antes dessa conferência.
 */
internal object DenoiseGl {
    @Volatile var disabled = false
    @Volatile var lastUsed = false
    @Volatile private var verified = 0
    private const val VERIFY_PHOTOS = 3
    private val MAX_PIXELS: Long get() = DeviceProfile.gpuMaxPixels

    private const val VS = """
attribute vec2 aPos;
varying highp vec2 vUv;
void main() { vUv = aPos * 0.5 + 0.5; gl_Position = vec4(aPos, 0.0, 1.0); }
"""

    // 1) luminância arredondada (como y0 da CPU)
    private const val FS_Y = """
precision highp float;
varying highp vec2 vUv;
uniform sampler2D uImg;
void main() {
    vec3 c = texture2D(uImg, vUv).rgb * 255.0;
    float y = floor(dot(c, vec3(0.299, 0.587, 0.114)) + 0.5);
    gl_FragColor = vec4(y / 255.0, 0.0, 0.0, 1.0);
}
"""

    // 2) meia resolução: média 2x2 de Y, Cb e Cr (nas bordas, só os pixels que existem)
    private const val FS_HALF = """
precision highp float;
varying highp vec2 vUv;
uniform sampler2D uImg;
uniform vec2 uInv;
uniform vec2 uSize;
uniform vec2 uDst;
void main() {
    vec2 base = floor(vUv * uDst) * 2.0;
    float sy = 0.0; float scb = 0.0; float scr = 0.0; float n = 0.0;
    for (int j = 0; j < 2; j++) {
        for (int i = 0; i < 2; i++) {
            vec2 p = base + vec2(float(i), float(j));
            if (p.x < uSize.x && p.y < uSize.y) {
                vec3 c = texture2D(uImg, (p + 0.5) * uInv).rgb * 255.0;
                float yy = dot(c, vec3(0.299, 0.587, 0.114));
                sy += yy;
                scb += 128.0 + 0.564 * (c.b - yy);
                scr += 128.0 + 0.713 * (c.r - yy);
                n += 1.0;
            }
        }
    }
    gl_FragColor = vec4(sy / n, scb / n, scr / n, 255.0) / 255.0;
}
"""

    // 3) bilateral de luminância; peso espacial por (dx^2+dy^2) em uSp
    private const val FS_LUMA = """
precision highp float;
varying highp vec2 vUv;
uniform sampler2D uY;
uniform vec2 uInv;
uniform vec2 uDst;
uniform int uR;
uniform float uKr;
uniform float uTau2;
uniform float uTex;
uniform float uSp[51];
void main() {
    vec2 p = vUv * uDst;
    float c = texture2D(uY, p * uInv).r * 255.0;
    float acc = 0.0;
    float ws = 0.0;
    for (int dy = -5; dy <= 5; dy++) {
        if (dy < -uR || dy > uR) continue;
        for (int dx = -5; dx <= 5; dx++) {
            if (dx < -uR || dx > uR) continue;
            float v = texture2D(uY, (p + vec2(float(dx), float(dy))) * uInv).r * 255.0;
            float d = v - c;
            mediump float a = -d * d * uKr;
            float wt = uSp[dx * dx + dy * dy] * exp(a);
            acc += wt * v;
            ws += wt;
        }
    }
    float low = acc / ws;
    float high = c - low;
    float h2 = high * high;
    float keep = h2 / (h2 + uTau2);
    float res = low + high * (keep + uTex * (1.0 - keep));
    float o = floor(clamp(res + 0.5, 0.0, 255.0));
    gl_FragColor = vec4(o / 255.0, 0.0, 0.0, 1.0);
}
"""

    // 4) bilateral de crominância em meia resolução, guiado por Y (R=Cb', G=Cr')
    private const val FS_CHROMA = """
precision highp float;
varying highp vec2 vUv;
uniform sampler2D uC;
uniform vec2 uInv;
uniform vec2 uDst;
uniform int uR;
uniform float uKy;
uniform float uKc;
uniform float uSp[33];
void main() {
    vec2 p = vUv * uDst;
    vec3 c0 = texture2D(uC, p * uInv).rgb * 255.0;
    vec2 acc = vec2(0.0);
    float ws = 0.0;
    for (int dy = -4; dy <= 4; dy++) {
        if (dy < -uR || dy > uR) continue;
        for (int dx = -4; dx <= 4; dx++) {
            if (dx < -uR || dx > uR) continue;
            vec3 q = texture2D(uC, (p + vec2(float(dx), float(dy))) * uInv).rgb * 255.0;
            float dY = q.x - c0.x;
            vec2 dc = q.yz - c0.yz;
            mediump float a = -(dY * dY * uKy + dot(dc, dc) * uKc);
            float wt = uSp[dx * dx + dy * dy] * exp(a);
            acc += wt * q.yz;
            ws += wt;
        }
    }
    gl_FragColor = vec4(acc / ws / 255.0, 0.0, 1.0);
}
"""

    // 5) RGB final (+ grão: soma de 3 uniformes, mais forte nos tons médios, como addGrain())
    private const val FS_FINAL = """
precision highp float;
varying highp vec2 vUv;
uniform sampler2D uY;
uniform sampler2D uC;
uniform vec2 uDst;
uniform vec2 uInvF;
uniform vec2 uInvH;
uniform float uGrain;
uniform float uSeed;
float hash13(vec3 p3) {
    p3 = fract(p3 * 0.1031);
    p3 += dot(p3, p3.zyx + 31.32);
    return fract((p3.x + p3.y) * p3.z);
}
void main() {
    vec2 p = vUv * uDst;
    float yy = texture2D(uY, p * uInvF).r * 255.0;
    vec2 cc = texture2D(uC, (floor(p * 0.5) + 0.5) * uInvH).rg * 255.0;
    float cb = cc.x - 128.0;
    float cr = cc.y - 128.0;
    vec3 rgb = floor(clamp(vec3(yy + 1.403 * cr, yy - 0.344 * cb - 0.714 * cr, yy + 1.773 * cb) + 0.5, 0.0, 255.0));
    if (uGrain > 0.0) {
        float l = dot(rgb, vec3(0.299, 0.587, 0.114)) / 255.0;
        float wgt = clamp(4.0 * l * (1.0 - l), 0.15, 1.0);
        float n = hash13(vec3(p, uSeed)) + hash13(vec3(p, uSeed + 1.7)) + hash13(vec3(p, uSeed + 3.1));
        float add = (n * 2.0 - 3.0) * uGrain * 4.0 * wgt;
        rgb = floor(clamp(rgb + add + 0.5, 0.0, 255.0));
    }
    gl_FragColor = vec4(rgb / 255.0, 1.0);
}
"""

    private class Prog(fsSrc: String) {
        val id: Int
        private val loc = HashMap<String, Int>()
        init {
            val vs = compile(GLES20.GL_VERTEX_SHADER, VS)
            val fs = compile(GLES20.GL_FRAGMENT_SHADER, fsSrc)
            id = GLES20.glCreateProgram()
            GLES20.glAttachShader(id, vs)
            GLES20.glAttachShader(id, fs)
            GLES20.glBindAttribLocation(id, 0, "aPos")
            GLES20.glLinkProgram(id)
            val ok = IntArray(1)
            GLES20.glGetProgramiv(id, GLES20.GL_LINK_STATUS, ok, 0)
            if (ok[0] == 0) throw RuntimeException("link: " + GLES20.glGetProgramInfoLog(id))
            GLES20.glDeleteShader(vs)
            GLES20.glDeleteShader(fs)
        }
        private fun compile(type: Int, src: String): Int {
            val s = GLES20.glCreateShader(type)
            GLES20.glShaderSource(s, src)
            GLES20.glCompileShader(s)
            val ok = IntArray(1)
            GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
            if (ok[0] == 0) throw RuntimeException("shader: " + GLES20.glGetShaderInfoLog(s))
            return s
        }
        fun use() = GLES20.glUseProgram(id)
        fun u(n: String): Int = loc.getOrPut(n) { GLES20.glGetUniformLocation(id, n) }
        fun release() = GLES20.glDeleteProgram(id)
    }

    private val quad: FloatBuffer = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); position(0)
    }

    private fun draw() {
        GLES20.glEnableVertexAttribArray(0)
        GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 0, quad)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun newTex(w: Int, h: Int): Int {
        val t = IntArray(1)
        GLES20.glGenTextures(1, t, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, t[0])
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
        return t[0]
    }

    private fun bind(unit: Int, tex: Int, prog: Prog, name: String) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
        GLES20.glUniform1i(prog.u(name), unit)
    }

    private fun target(fbo: Int, tex: Int, w: Int, h: Int) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, tex, 0)
        if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) != GLES20.GL_FRAMEBUFFER_COMPLETE)
            throw RuntimeException("framebuffer incompleto")
        GLES20.glViewport(0, 0, w, h)
    }

    // parâmetros: mesmas fórmulas de SelfieDenoise.denoise (modo não automático). Mantenha as duas em sincronia.
    private class Params(iso: Int, strength: Float) {
        val sn: Float
        val radius: Int
        val rc: Int
        val kR: Float
        val tau2: Float
        val spL = FloatArray(51)
        val spC = FloatArray(33)
        val kY: Float
        val kC: Float
        init {
            val model = SelfieDenoise.noiseSigma(iso)
            sn = max(0.05f, model * strength)
            radius = ((if (iso >= 800) 4 else 3) + (if (strength < 0.5f) -1 else if (strength > 1.5f) 1 else 0)).coerceIn(2, 5)
            val sigS = radius / 1.6f
            for (r2 in 0..50) spL[r2] = exp(-r2 / (2f * sigS * sigS))
            val sigR = 2.5f * sn
            kR = 1f / (2f * sigR * sigR)
            tau2 = (1.2f * sn) * (1.2f * sn)
            rc = if (strength < 0.5f) 2 else if (strength > 1.5f) 4 else 3
            val sigSc = rc / 1.5f
            for (r2 in 0..32) spC[r2] = exp(-r2 / (2f * sigSc * sigSc))
            val sigYg = 4f * sn + 0.5f
            kY = 1f / (2f * sigYg * sigYg)
            val sigC = 6f * max(sn, 0.6f * model * strength) + 0.5f
            kC = 1f / (2f * sigC * sigC)
        }
    }

    /**
     * Filtra [bm] (ARGB_8888, mutável) na GPU. true = bitmap atualizado; false = nada mudou, use a CPU.
     * Só para o modo de força fixa (o automático mede o ruído na CPU).
     */
    fun tryRun(bm: Bitmap, iso: Int, strength: Float, texture: Float, grain: Float): Boolean {
        lastUsed = false
        if (disabled) return false
        val w = bm.width
        val h = bm.height
        if (w < 8 || h < 8 || w.toLong() * h > MAX_PIXELS || bm.config != Bitmap.Config.ARGB_8888) return false
        val t0 = android.os.SystemClock.elapsedRealtime()
        var egl: EglCore? = null
        val progs = ArrayList<Prog>()
        val tex = IntArray(4)
        val fbo = IntArray(1)
        try {
            egl = EglCore(null, 1, 1)
            val mt = IntArray(1)
            GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, mt, 0)
            if (mt[0] in 1 until max(w, h)) return false
            val cw = (w + 1) / 2
            val ch = (h + 1) / 2
            val pr = Params(iso, strength)

            val pY = Prog(FS_Y).also { progs.add(it) }
            val pHalf = Prog(FS_HALF).also { progs.add(it) }
            val pLuma = Prog(FS_LUMA).also { progs.add(it) }
            val pChroma = Prog(FS_CHROMA).also { progs.add(it) }
            val pFinal = Prog(FS_FINAL).also { progs.add(it) }

            // T0 imagem -> (depois) Y' ; T1 Y -> (depois) RGB final ; T2 YCC/2 ; T3 CbCr' /2
            tex[0] = newTex(w, h)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[0])
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bm, 0)
            tex[1] = newTex(w, h)
            tex[2] = newTex(cw, ch)
            tex[3] = newTex(cw, ch)
            GLES20.glGenFramebuffers(1, fbo, 0)
            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glDisable(GLES20.GL_DITHER)

            // 1) Y
            target(fbo[0], tex[1], w, h)
            pY.use(); bind(0, tex[0], pY, "uImg")
            draw()
            // 2) YCC em meia resolução
            target(fbo[0], tex[2], cw, ch)
            pHalf.use(); bind(0, tex[0], pHalf, "uImg")
            GLES20.glUniform2f(pHalf.u("uInv"), 1f / w, 1f / h)
            GLES20.glUniform2f(pHalf.u("uDst"), cw.toFloat(), ch.toFloat())
            GLES20.glUniform2f(pHalf.u("uSize"), w.toFloat(), h.toFloat())
            draw()
            // 3) luminância filtrada (escreve em T0: a imagem original já não é necessária)
            target(fbo[0], tex[0], w, h)
            pLuma.use(); bind(0, tex[1], pLuma, "uY")
            GLES20.glUniform2f(pLuma.u("uInv"), 1f / w, 1f / h)
            GLES20.glUniform2f(pLuma.u("uDst"), w.toFloat(), h.toFloat())
            GLES20.glUniform1i(pLuma.u("uR"), pr.radius)
            GLES20.glUniform1f(pLuma.u("uKr"), pr.kR)
            GLES20.glUniform1f(pLuma.u("uTau2"), pr.tau2)
            GLES20.glUniform1f(pLuma.u("uTex"), texture)
            GLES20.glUniform1fv(pLuma.u("uSp"), 51, pr.spL, 0)
            draw()
            // 4) crominância
            target(fbo[0], tex[3], cw, ch)
            pChroma.use(); bind(0, tex[2], pChroma, "uC")
            GLES20.glUniform2f(pChroma.u("uInv"), 1f / cw, 1f / ch)
            GLES20.glUniform2f(pChroma.u("uDst"), cw.toFloat(), ch.toFloat())
            GLES20.glUniform1i(pChroma.u("uR"), pr.rc)
            GLES20.glUniform1f(pChroma.u("uKy"), pr.kY)
            GLES20.glUniform1f(pChroma.u("uKc"), pr.kC)
            GLES20.glUniform1fv(pChroma.u("uSp"), 33, pr.spC, 0)
            draw()
            // 5) RGB final (escreve em T1)
            target(fbo[0], tex[1], w, h)
            pFinal.use()
            bind(0, tex[0], pFinal, "uY"); bind(1, tex[3], pFinal, "uC")
            GLES20.glUniform2f(pFinal.u("uDst"), w.toFloat(), h.toFloat())
            GLES20.glUniform2f(pFinal.u("uInvF"), 1f / w, 1f / h)
            GLES20.glUniform2f(pFinal.u("uInvH"), 1f / cw, 1f / ch)
            GLES20.glUniform1f(pFinal.u("uGrain"), if (grain > 0.01f) grain else 0f)
            GLES20.glUniform1f(pFinal.u("uSeed"), (System.nanoTime() and 0xFFFF).toFloat() * 0.01f)
            draw()

            val buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
            GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
            val err = GLES20.glGetError()
            if (err != GLES20.GL_NO_ERROR) throw RuntimeException("GL erro 0x" + Integer.toHexString(err))
            val t1 = android.os.SystemClock.elapsedRealtime()

            if (verified < VERIFY_PHOTOS) {
                if (!verify(bm, buf, w, h, iso, strength, texture, grain)) {
                    disabled = true

                    return false
                }
                verified++
            }
            buf.rewind()
            bm.copyPixelsFromBuffer(buf)
            lastUsed = true

            return true
        } catch (t: Throwable) {
            disabled = true

            return false
        } finally {
            if (egl != null) try {
                if (fbo[0] != 0) GLES20.glDeleteFramebuffers(1, fbo, 0)
                val ts = tex.filter { it != 0 }.toIntArray()
                if (ts.isNotEmpty()) GLES20.glDeleteTextures(ts.size, ts, 0)
                progs.forEach { it.release() }
            } catch (_: Throwable) {}
            egl?.release()
        }
    }

    /** Compara 2 recortes de 96x96 (bordas descartadas) entre a GPU e o filtro da CPU. */
    private fun verify(bm: Bitmap, buf: ByteBuffer, w: Int, h: Int, iso: Int, strength: Float, texture: Float, grain: Float): Boolean {
        if (w < 160 || h < 160) return true
        val cs = 96
        val margin = 14 // alcance do filtro (luma 5 + croma 4x2) + folga: dentro disso as bordas do recorte não contam
        val tol = 2.0 + 4.0 * grain // grão da GPU usa outra sequência aleatória
        for ((fx, fy) in listOf(0.5f to 0.5f, 0.3f to 0.7f)) {
            val x0 = (((w - cs) * fx).toInt()) and 1.inv()
            val y0 = (((h - cs) * fy).toInt()) and 1.inv()
            val px = IntArray(cs * cs)
            bm.getPixels(px, 0, cs, x0, y0, cs, cs)
            val crop = Bitmap.createBitmap(cs, cs, Bitmap.Config.ARGB_8888)
            crop.setPixels(px, 0, cs, 0, 0, cs, cs)
            SelfieDenoise.denoise(crop, iso, strength, texture, false, 0f, allowGpu = false)
            crop.getPixels(px, 0, cs, 0, 0, cs, cs)
            crop.recycle()
            var sum = 0L
            var n = 0
            for (j in margin until cs - margin) for (i in margin until cs - margin) {
                val c = px[j * cs + i]
                val o = ((y0 + j) * w + x0 + i) * 4
                sum += abs(((c shr 16) and 255) - (buf.get(o).toInt() and 255)) +
                    abs(((c shr 8) and 255) - (buf.get(o + 1).toInt() and 255)) +
                    abs((c and 255) - (buf.get(o + 2).toInt() and 255))
                n += 3
            }
            val mean = sum.toDouble() / n

            if (mean > tol) return false
        }
        return true
    }
}
