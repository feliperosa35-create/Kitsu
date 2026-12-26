package com.example.procam

import kotlin.math.*

/** Cálculos compartilhados com os testes sem câmera. */
internal object PlusMath {
    const val DENOM = 120
    const val EXP_NS = 1_000_000_000L / DENOM
    const val MAX_ROLL = 0.13962634f

    fun fps(base: Int, enabled: Boolean, steady: Boolean, fullTier: Boolean) =
        if (enabled && steady && !fullTier && base > 30) 30 else base

    fun isoNeeded(iso: Int, exposureNs: Long): Int =
        (iso * (exposureNs.toDouble() / EXP_NS)).roundToInt()

    fun progress(value: Int, low: Double, high: Double, max: Int): Int {
        if (high <= low || low <= 0 || max <= 0) return 0
        return (max * ln(value.toDouble().coerceIn(low, high) / low) / ln(high / low))
            .roundToInt().coerceIn(0, max)
    }

    fun gate(before: Boolean, acceleration: Float) =
        if (before) acceleration <= 0.80f else acceleration < 0.45f

    fun blend(current: Float, on: Boolean, dt: Float): Float =
        current + ((if (on) 1f else 0f) - current) *
            (1f - exp(-(if (dt > 0f) dt else 0.033f) / 0.4f))

    fun roll(raw: Float, offset: Float, blend: Float): Float {
        val delta = raw - offset
        return -atan2(sin(delta), cos(delta)).coerceIn(-MAX_ROLL, MAX_ROLL) * blend
    }

    /** Rotação no espaço de pixels. A matriz recebe UV normalizado, daí a proporção. */
    fun rotation(r: FloatArray, angle: Float, aspect: Float) {
        val c = cos(angle)
        val s = sin(angle)
        r[0] = c
        r[1] = s * aspect
        r[4] = -s / aspect
        r[5] = c
        r[12] = 0.5f - 0.5f * (r[0] + r[4])
        r[13] = 0.5f - 0.5f * (r[1] + r[5])
    }

    /** Com inclinação e translação simultâneas, mantém os quatro cantos dentro da textura. */
    fun fit(m: FloatArray): Float {
        val dx = m[12] + 0.5f * (m[0] + m[4]) - 0.5f
        val dy = m[13] + 0.5f * (m[1] + m[5]) - 0.5f
        val span = max(abs(m[0]) + abs(m[4]) + 2f * abs(dx),
            abs(m[1]) + abs(m[5]) + 2f * abs(dy))
        if (span <= 1f) return 1f
        m[0] /= span
        m[1] /= span
        m[4] /= span
        m[5] /= span
        m[12] = 0.5f + (m[12] - 0.5f) / span
        m[13] = 0.5f + (m[13] - 0.5f) / span
        return span
    }
}

internal class RollingSamples {
    companion object {
        const val W = 45
        const val H = 80
        const val TARGET = 60
        fun tilt(y: ByteArray): Float {
            fun xAt(start: Int): Float {
                var num = 0f
                var den = 0f
                for (r in start until start + 8) for (c in 1 until W - 1) {
                    val i = r * W + c
                    val g = abs((y[i + 1].toInt() and 255) - (y[i - 1].toInt() and 255))
                    num += g * c
                    den += g
                }
                return if (den > 0f) num / den else Float.NaN
            }
            return xAt(72) - xAt(0)
        }
    }
    private val readouts = mutableListOf<Float>()
    private val periods = mutableListOf<Float>()
    val count get() = readouts.size

    fun add(dt: Float, tilt: Float, dx: Float, dy: Float, error: Float) {
        if (dt !in 0.02f..0.05f || !tilt.isFinite() || abs(tilt) > 12f) return
        val q = (1f - error / 40f).coerceIn(0f, 1f)
        // Conservar o sinal do deslocamento para que a volta não cancele a ida.
        val speed = hypot(dx, dy) / dt
        if (!(q > 0.6f) || speed !in 25f..500f || dx == 0f) return
        readouts.add(tilt / if (dx < 0f) -speed else speed)
        periods.add(dt)
    }

    private fun median(v: List<Float>) = v.sorted()[v.size / 2]
    fun readoutSeconds() = abs(median(readouts))
    fun rho(): Float? {
        if (count < 20) return null
        val tr = readoutSeconds()
        if (tr !in 0.005f..0.045f) return null
        return (tr / median(periods)).takeIf { it in 0.15f..1.35f }
    }
}
