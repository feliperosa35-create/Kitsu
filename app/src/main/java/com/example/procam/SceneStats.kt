package com.example.procam

import kotlin.math.max
import kotlin.math.min

/**
 * Medidas de uma cena, tiradas do que ENTRA na LUT (valores de código sRGB, 0..1).
 * Código puro (sem Android): roda em teste local com o Kotlin CLI. Ver tools/adaptive/.
 */
class SceneStats(
    /** Percentis de luminância. */
    val p02: Float, val p10: Float, val p50: Float, val p90: Float, val p98: Float,
    /** Fração de pixels estourados (luma >= 0,97) e esmagados (luma <= 0,04). */
    val clipHi: Float, val clipLo: Float,
    /** Croma médio (max - min do RGB) nos meios-tons, 0..1. */
    val chroma: Float,
    /** Fração de pixels com cor de pele (mesmo teste do shader). */
    val skin: Float,
    /** Fração de pixels claros, muito saturados e fora do laranja (ciano, magenta, verde, azul de letreiro). */
    val neon: Float = 0f
) {
    override fun toString() = "p02=%.2f p10=%.2f p50=%.2f p90=%.2f p98=%.2f clipHi=%.3f clipLo=%.3f chroma=%.2f pele=%.3f neon=%.3f"
        .format(p02, p10, p50, p90, p98, clipHi, clipLo, chroma, skin, neon)

    companion object {
        private fun smooth(a: Float, b: Float, x: Float): Float {
            val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
            return t * t * (3f - 2f * t)
        }

        /** Mesmo teste de pele do shader (FilmShader: sk) e do CineGrade, em código sRGB. */
        fun skinWeight(r: Float, g: Float, b: Float): Float {
            val rg = r - g
            return smooth(0.02f, 0.10f, rg) * smooth(0f, 0.08f, g - b) * (1f - smooth(0.35f, 0.6f, rg)) * smooth(0.15f, 0.35f, r)
        }

        /** [argb]: pixels ARGB_8888 como em Bitmap.getPixels. Devolve null se a amostra for pequena demais. */
        fun measure(argb: IntArray): SceneStats? {
            val n = argb.size
            if (n < 64) return null
            val hist = IntArray(256)
            var hi = 0; var lo = 0; var chromaSum = 0L; var chromaN = 0; var skin = 0; var neon = 0
            for (c in argb) {
                val r = (c shr 16) and 255; val g = (c shr 8) and 255; val b = c and 255
                val y = (54 * r + 183 * g + 19 * b) shr 8
                hist[y]++
                if (y >= 247) hi++
                if (y <= 10) lo++
                if (y in 26..230) { chromaSum += max(r, max(g, b)) - min(r, min(g, b)); chromaN++ }
                if (skinWeight(r / 255f, g / 255f, b / 255f) > 0.5f) skin++
                val mx = max(r, max(g, b)); val mn = min(r, min(g, b))
                // luz de letreiro: clara, saturada e fora do laranja/amarelo (r dominante com g >= b)
                if (mx > 170 && (mx - mn) * 100 > 65 * mx && !(r == mx && g >= b)) neon++
            }
            fun pct(q: Float): Float {
                val target = q * n
                var acc = 0
                for (i in 0..255) { acc += hist[i]; if (acc >= target) return i / 255f }
                return 1f
            }
            val chroma = if (chromaN > 0) chromaSum.toFloat() / chromaN / 255f else 0f
            return SceneStats(pct(0.02f), pct(0.10f), pct(0.50f), pct(0.90f), pct(0.98f),
                hi.toFloat() / n, lo.toFloat() / n, chroma, skin.toFloat() / n, neon.toFloat() / n)
        }
    }
}
