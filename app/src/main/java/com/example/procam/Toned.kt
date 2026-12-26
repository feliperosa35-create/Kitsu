package com.example.procam

import kotlin.math.*

/**
 * Motores de estilo, tirados de fotos de referência. Trabalham em CIELAB (D65):
 * curva de luz (L*), saturação por matiz e tinta nos meios-tons. Preto continua preto.
 * Entrada e saída: sRGB codificado, 0..1.
 */
object Toned {
    class Recipe(
        val label: String,
        /** L* de saída para L* de entrada 0, 10, 25, 50, 75, 90, 100. */
        val tone: DoubleArray,
        /** Saturação geral e nas faixas quente (laranja/pele), verde e azul/ciano. */
        val base: Double, val warm: Double, val green: Double, val blue: Double,
        /** Tinta a*,b* nas sombras e nos meios/altas. */
        val shadowA: Double, val shadowB: Double, val midA: Double, val midB: Double,
        /** Quanto as cores quentes (pele, táxi) escapam da tinta, 0..1. */
        val keepWarm: Double
    ) {
        internal val slopes = Obsidiana.slopes(IN, tone)
    }

    private val IN = doubleArrayOf(0.0, 10.0, 25.0, 50.0, 75.0, 90.0, 100.0)

    val ASFALTO = Recipe("Asfalto", doubleArrayOf(0.0, 3.5, 14.5, 46.0, 80.0, 93.5, 99.5),
        base = 0.42, warm = 1.35, green = 0.20, blue = 0.65,
        shadowA = -4.0, shadowB = -2.5, midA = -7.0, midB = -4.0, keepWarm = 0.90)

    val PENUMBRA = Recipe("Penumbra", doubleArrayOf(0.0, 3.5, 11.0, 28.0, 52.0, 71.0, 85.0),
        base = 0.48, warm = 0.80, green = 0.65, blue = 0.35,
        shadowA = -6.0, shadowB = 1.5, midA = -10.0, midB = 7.0, keepWarm = 0.55)

    private fun curve(r: Recipe, x: Double): Double {
        val l = x.coerceIn(0.0, 100.0)
        var i = 0
        while (i < IN.size - 2 && l > IN[i + 1]) i++
        val h = IN[i + 1] - IN[i]
        val t = (l - IN[i]) / h
        val t2 = t * t
        val t3 = t2 * t
        return (2 * t3 - 3 * t2 + 1) * r.tone[i] + (t3 - 2 * t2 + t) * h * r.slopes[i] +
            (-2 * t3 + 3 * t2) * r.tone[i + 1] + (t3 - t2) * h * r.slopes[i + 1]
    }

    private fun smooth(a: Double, b: Double, x: Double): Double {
        val t = ((x - a) / (b - a)).coerceIn(0.0, 1.0)
        return t * t * (3 - 2 * t)
    }

    /** Peso suave de uma faixa de matiz (graus). */
    private fun band(hue: Double, center: Double, width: Double): Double {
        val d = abs(((hue - center + 540) % 360) - 180)
        return 1.0 - smooth(0.0, width, d)
    }

    private fun f(t: Double) = if (t > 216.0 / 24389) cbrt(t) else (24389.0 / 27 * t + 16) / 116
    private fun fi(t: Double) = if (t * t * t > 216.0 / 24389) t * t * t else (116 * t - 16) * 27 / 24389.0

    fun pixel(recipe: Recipe, r: Double, g: Double, b: Double, out: DoubleArray) {
        val x = Obsidiana.toLinear(r)
        val y = Obsidiana.toLinear(g)
        val z = Obsidiana.toLinear(b)
        val fx = f((0.4124564 * x + 0.3575761 * y + 0.1804375 * z) / 0.95047)
        val fy = f(0.2126729 * x + 0.7151522 * y + 0.0721750 * z)
        val fz = f((0.0193339 * x + 0.1191920 * y + 0.9503041 * z) / 1.08883)
        var a = 500 * (fx - fy)
        var bb = 200 * (fy - fz)
        val light = curve(recipe, 116 * fy - 16)

        val chroma = hypot(a, bb)
        val hue = (Math.toDegrees(atan2(bb, a)) + 360) % 360
        val warm = band(hue, 60.0, 75.0)
        val sat = recipe.base + (recipe.warm - recipe.base) * warm +
            (recipe.green - recipe.base) * band(hue, 140.0, 75.0) +
            (recipe.blue - recipe.base) * band(hue, 245.0, 90.0)
        a *= sat
        bb *= sat

        // Tinta: nasce no preto, some no branco, e poupa as cores quentes já saturadas
        val weight = smooth(0.0, 18.0, light) * (1.0 - 0.75 * smooth(70.0, 100.0, light)) *
            (1.0 - recipe.keepWarm * warm * smooth(8.0, 30.0, chroma))
        val mid = smooth(15.0, 50.0, light)
        a += weight * (recipe.shadowA + (recipe.midA - recipe.shadowA) * mid)
        bb += weight * (recipe.shadowB + (recipe.midB - recipe.shadowB) * mid)

        val gy = (light + 16) / 116
        val cx = 0.95047 * fi(gy + a / 500)
        val cy = fi(gy)
        val cz = 1.08883 * fi(gy - bb / 200)
        var red = 3.2404542 * cx - 1.5371385 * cy - 0.4985314 * cz
        var green = -0.9692660 * cx + 1.8760108 * cy + 0.0415560 * cz
        var blue = 0.0556434 * cx - 0.2040259 * cy + 1.0572252 * cz
        val peak = max(red, max(green, blue))
        if (peak > 1e-9) {
            val scale = 1.0 / max(peak, 1.0)
            red = Obsidiana.compress(red, peak) * scale
            green = Obsidiana.compress(green, peak) * scale
            blue = Obsidiana.compress(blue, peak) * scale
        }
        out[0] = Obsidiana.toSrgb(red)
        out[1] = Obsidiana.toSrgb(green)
        out[2] = Obsidiana.toSrgb(blue)
    }

    fun asGrade(recipe: Recipe): Grade = Grade(
        recipe.label, curve = floatArrayOf(0f, 0f, 1f, 1f), sat = 1f,
        shadows = Tone(0f, 0f), mids = Tone(0f, 0f), highs = Tone(0f, 0f), toned = recipe
    )

    /** LUT no formato da GPU do app: pixel (b*size + r, g), em 8 bits e meia precisão. */
    fun build(name: String, recipe: Recipe, size: Int = Obsidiana.SIZE): Lut {
        val rgba = ByteArray(size * size * size * 4)
        val half = ShortArray(rgba.size)
        val one = toHalfBits(1f)
        val px = DoubleArray(3)
        for (b in 0 until size) for (g in 0 until size) for (r in 0 until size) {
            pixel(recipe, r / (size - 1.0), g / (size - 1.0), b / (size - 1.0), px)
            val o = (g * size * size + b * size + r) * 4
            for (k in 0 until 3) {
                val v = px[k].coerceIn(0.0, 1.0)
                rgba[o + k] = (v * 255.0 + 0.5).toInt().toByte()
                half[o + k] = toHalfBits(v.toFloat())
            }
            rgba[o + 3] = 255.toByte()
            half[o + 3] = one
        }
        return Lut(name, size, rgba, half)
    }
}
