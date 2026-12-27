package com.example.procam

import kotlin.math.ln
import kotlin.math.roundToInt

/** Pure mappings used when adopting the last automatic camera result into the existing manual sliders. */
internal object RecordingControlMath {
    fun logarithmicProgress(value: Double, lower: Double, upper: Double, steps: Int, fallback: Int): Int {
        if (steps <= 0) return 0
        if (!value.isFinite() || value <= 0 || !lower.isFinite() || !upper.isFinite() || lower <= 0 || upper <= lower)
            return fallback.coerceIn(0, steps)
        return (steps * ln(value.coerceIn(lower, upper) / lower) / ln(upper / lower))
            .roundToInt().coerceIn(0, steps)
    }

    fun shutterProgress(exposureNs: Long, sensorFps: Int, lowerDenom: Double, upperDenom: Double,
                        steps: Int, fallback: Int): Int {
        if (exposureNs <= 0 || sensorFps <= 0) return fallback.coerceIn(0, steps)
        val denominator = maxOf(sensorFps.toDouble(), 1e9 / exposureNs)
        return logarithmicProgress(denominator, lowerDenom, upperDenom, steps, fallback)
    }

    fun focusProgress(diopters: Float?, maximum: Float, steps: Int, fallback: Int): Int {
        if (steps <= 0) return 0
        if (diopters == null || !diopters.isFinite() || !maximum.isFinite() || maximum <= 0f)
            return fallback.coerceIn(0, steps)
        return (steps * diopters.coerceIn(0f, maximum) / maximum).roundToInt().coerceIn(0, steps)
    }
}
