package com.example.procam

import kotlin.math.*

/**
 * Contas do balanço de branco em Kelvin, sem Android (dá para testar no computador).
 * Matrizes 3x3 em ordem de linhas, levando XYZ para a resposta do sensor (como no DNG).
 */
object WhiteBalance {
    const val MIN_K = 2500
    const val MAX_K = 10000

    /** Cromaticidade da luz: corpo negro em luz quente, luz do dia (CIE D) acima, com passagem suave. */
    fun chromaticity(kelvin: Double): DoubleArray {
        val t = kelvin.coerceIn(2222.0, 25000.0)
        val w = ((t - 3500.0) / 1500.0).coerceIn(0.0, 1.0)
        val mix = w * w * (3 - 2 * w)
        if (mix <= 0.0) return planck(t)
        if (mix >= 1.0) return daylight(t)
        val a = planck(t)
        val b = daylight(t)
        return DoubleArray(2) { a[it] + (b[it] - a[it]) * mix }
    }

    private fun planck(t: Double): DoubleArray {
        val x = if (t < 4000) -0.2661239e9 / (t * t * t) - 0.2343589e6 / (t * t) + 0.8776956e3 / t + 0.179910
            else -3.0258469e9 / (t * t * t) + 2.1070379e6 / (t * t) + 0.2226347e3 / t + 0.240390
        val y = if (t < 4000) -0.9549476 * x * x * x - 1.37418593 * x * x + 2.09137015 * x - 0.16748867
            else 3.0817580 * x * x * x - 5.87338670 * x * x + 3.75112997 * x - 0.37001483
        return doubleArrayOf(x, y)
    }

    private fun daylight(t: Double): DoubleArray {
        val x = if (t <= 7000) -4.6070e9 / (t * t * t) + 2.9678e6 / (t * t) + 0.09911e3 / t + 0.244063
            else -2.0064e9 / (t * t * t) + 1.9018e6 / (t * t) + 0.24748e3 / t + 0.237040
        return doubleArrayOf(x, -3.0 * x * x + 2.87 * x - 0.275)
    }

    /** Ganhos (R, G, B) que deixam neutro um cinza sob essa luz, pela matriz de cor do sensor. */
    fun fromSensor(kelvin: Double, cm1: DoubleArray, t1: Double, cm2: DoubleArray?, t2: Double): DoubleArray? {
        val w = if (cm2 == null || t1 == t2) 0.0
            else ((1 / kelvin - 1 / t1) / (1 / t2 - 1 / t1)).coerceIn(0.0, 1.0)
        val m = DoubleArray(9) { cm1[it] + if (cm2 == null) 0.0 else (cm2[it] - cm1[it]) * w }
        val (x, y) = chromaticity(kelvin).let { it[0] to it[1] }
        val xyz = doubleArrayOf(x / y, 1.0, (1 - x - y) / y)
        val n = DoubleArray(3) { r -> m[r * 3] * xyz[0] + m[r * 3 + 1] * xyz[1] + m[r * 3 + 2] * xyz[2] }
        if (n.any { it <= 1e-6 }) return null
        return doubleArrayOf(n[1] / n[0], 1.0, n[1] / n[2])
    }

    /**
     * Sem dados do sensor: parte dos ganhos que o automático usou em [refKelvin] (assumido)
     * e desloca pela razão das cores da luz. É uma aproximação.
     */
    fun approximate(kelvin: Double, ref: DoubleArray, refKelvin: Double = 5500.0): DoubleArray {
        fun rgb(k: Double): DoubleArray {
            val (x, y) = chromaticity(k).let { it[0] to it[1] }
            val cx = x / y
            val cz = (1 - x - y) / y
            return doubleArrayOf(3.2406 * cx - 1.5372 - 0.4986 * cz, -0.9689 * cx + 1.8758 + 0.0415 * cz,
                0.0557 * cx - 0.2040 + 1.0570 * cz)
        }
        val a = rgb(refKelvin)
        val b = rgb(kelvin)
        return DoubleArray(3) { c -> ref[c] * (a[c] / a[1]) / (max(b[c], 0.02) / b[1]) }
    }

    /** Tinta: positivo puxa para o magenta, negativo para o verde. O menor ganho vira 1. */
    fun finish(gains: DoubleArray, tint: Int): DoubleArray {
        val out = gains.copyOf()
        out[1] *= 1.0 - tint.coerceIn(-50, 50) / 250.0
        val low = max(minOf(out[0], out[1], out[2]), 1e-6)
        return DoubleArray(3) { out[it] / low }
    }

    private fun linear(v: Double) = if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)

    /** Ganhos novos a partir da média (sRGB 0..1) de uma área que deveria ser cinza. Null se não dá para medir. */
    fun fromGray(current: DoubleArray, r: Double, g: Double, b: Double): DoubleArray? {
        if (maxOf(r, g, b) > 0.97 || g < 0.06 || minOf(r, b) < 0.02) return null
        val lg = linear(g)
        return doubleArrayOf(current[0] * (lg / linear(r)).coerceIn(0.4, 2.5), current[1],
            current[2] * (lg / linear(b)).coerceIn(0.4, 2.5))
    }
}
