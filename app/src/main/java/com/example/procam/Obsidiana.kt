package com.example.procam

import kotlin.math.*

/**
 * OBSIDIANA: emulação da ciência de cor Blackmagic Generation 5 (primárias Blackmagic Wide Gamut + curva Film Gen 5).
 * É uma aproximação feita a partir do sinal SDR do celular; não é um produto nem uma LUT oficial da Blackmagic.
 *
 * Entrada de [pixel]: sRGB/Rec.709 codificado, 0..1.
 * [Mode.FLAT]: Rec.709 linear -> Blackmagic Wide Gamut -> Film Gen 5. Saída em log, para corrigir no editor.
 * [Mode.LOOK]: o mesmo, seguido de uma curva de exibição POR CANAL dentro do gamut amplo e da volta para Rec.709.
 * A matriz de ida e volta sozinha se cancelaria: é a curva aplicada nas primárias amplas que muda as cores.
 */
object Obsidiana {
    enum class Mode { LOOK, FLAT }

    const val SIZE = 33

    // Curva Blackmagic Film Generation 5 (constantes publicadas pela Blackmagic)
    private const val A = 0.08692876065491224
    private const val B = 0.005494072432257808
    private const val C = 0.5300133392291939
    private const val D = 8.283605932402494
    private const val E = 0.09246575342465753
    private const val LIN_CUT = 0.005

    /**
     * Rec.709 linear -> Blackmagic Wide Gamut Gen 5 (D65, adaptação Bradford).
     * Primárias BMD: R(0.7177215, 0.3171181) G(0.2280410, 0.8615690) B(0.1005841, -0.0820452).
     * Cada linha é normalizada para somar 1, para o cinza continuar cinza.
     */
    internal val TO_WIDE: Array<DoubleArray> = normalized(
        doubleArrayOf(0.6549603, 0.2686890, 0.0764465),
        doubleArrayOf(0.0488243, 0.7920479, 0.1590912),
        doubleArrayOf(0.0355288, 0.1624180, 0.8020050)
    )
    internal val FROM_WIDE: Array<DoubleArray> = invert(TO_WIDE)

    // Curva de exibição do LOOK: (luz linear de entrada, valor sRGB de saída). Preto e branco ficam no lugar.
    private val SCENE = doubleArrayOf(0.0, 0.01, 0.045, 0.18, 0.45, 0.75, 1.0)
    private val SHOWN = doubleArrayOf(0.0, 0.080, 0.218, 0.461, 0.722, 0.897, 1.0)
    private val KNOTS = DoubleArray(SCENE.size) { encode(SCENE[it]) }
    private val SLOPES = slopes(KNOTS, SHOWN)
    private const val SATURATION = 0.96
    private const val LIMIT = 0.95

    fun encode(x: Double): Double = if (x < LIN_CUT) D * x + E else A * ln(x + B) + C

    fun decode(y: Double): Double = if (y < D * LIN_CUT + E) (y - E) / D else exp((y - C) / A) - B

    /** Curva Film Gen 5 (log) -> valor de exibição sRGB, por canal. Spline monotônica: nunca inverte tons. */
    internal fun display(log: Double): Double {
        if (log <= KNOTS.first()) return SHOWN.first()
        if (log >= KNOTS.last()) return SHOWN.last()
        var i = 0
        while (log > KNOTS[i + 1]) i++
        val h = KNOTS[i + 1] - KNOTS[i]
        val t = (log - KNOTS[i]) / h
        val t2 = t * t
        val t3 = t2 * t
        return (2 * t3 - 3 * t2 + 1) * SHOWN[i] + (t3 - 2 * t2 + t) * h * SLOPES[i] +
            (-2 * t3 + 3 * t2) * SHOWN[i + 1] + (t3 - t2) * h * SLOPES[i + 1]
    }

    /** Blackmagic Film Gen 5 / Wide Gamut (o FLAT) -> sRGB com o visual Obsidiana. */
    fun develop(r: Double, g: Double, b: Double, out: DoubleArray) {
        val x = toLinear(display(r))
        val y = toLinear(display(g))
        val z = toLinear(display(b))
        val m = FROM_WIDE
        var red = m[0][0] * x + m[0][1] * y + m[0][2] * z
        var green = m[1][0] * x + m[1][1] * y + m[1][2] * z
        var blue = m[2][0] * x + m[2][1] * y + m[2][2] * z
        val luma = 0.2126 * red + 0.7152 * green + 0.0722 * blue
        red = luma + (red - luma) * SATURATION
        green = luma + (green - luma) * SATURATION
        blue = luma + (blue - luma) * SATURATION
        // Compressão suave de gamut: só cores quase no limite do Rec.709 (ou fora dele) são puxadas para dentro,
        // sem quina, para a LUT 33³ interpolar sem erro visível. Acima de 1, escala os três canais juntos.
        val peak = max(red, max(green, blue))
        if (peak > 1e-9) {
            val scale = 1.0 / max(peak, 1.0)
            red = compress(red, peak) * scale
            green = compress(green, peak) * scale
            blue = compress(blue, peak) * scale
        }
        out[0] = toSrgb(red)
        out[1] = toSrgb(green)
        out[2] = toSrgb(blue)
    }

    /** Comprime a distância do canal até o maior canal quando passa de [LIMIT]; nunca chega a ficar negativo. */
    internal fun compress(c: Double, peak: Double): Double {
        val d = (peak - c) / peak
        if (d <= LIMIT) return c
        val room = 1.0 - LIMIT
        return peak * (1.0 - (LIMIT + room * (1.0 - exp(-(d - LIMIT) / room))))
    }

    /** Um pixel sRGB (0..1) -> saída do modo escolhido, em [out]. */
    fun pixel(mode: Mode, r: Double, g: Double, b: Double, out: DoubleArray) {
        val x = toLinear(r)
        val y = toLinear(g)
        val z = toLinear(b)
        for (k in 0 until 3) {
            val m = TO_WIDE[k]
            out[k] = encode(max(m[0] * x + m[1] * y + m[2] * z, 0.0)).coerceIn(0.0, 1.0)
        }
        if (mode == Mode.LOOK) develop(out[0], out[1], out[2], out)
    }

    /** Grade do catálogo do app (FilmGrades): a LUT é gerada por [build]. */
    fun asGrade(name: String, mode: Mode): Grade = Grade(
        name, curve = floatArrayOf(0f, 0f, 1f, 1f), sat = 1f,
        shadows = Tone(0f, 0f), mids = Tone(0f, 0f), highs = Tone(0f, 0f), space = mode
    )

    /** LUT no formato da GPU do app: pixel (b*size + r, g). Leva também meia-precisão, para não quantizar em 8 bits. */
    fun build(name: String, mode: Mode, size: Int = SIZE): Lut {
        val rgba = ByteArray(size * size * size * 4)
        val half = ShortArray(rgba.size)
        val one = toHalfBits(1f)
        val px = DoubleArray(3)
        for (b in 0 until size) for (g in 0 until size) for (r in 0 until size) {
            pixel(mode, r / (size - 1.0), g / (size - 1.0), b / (size - 1.0), px)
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

    internal fun toLinear(c: Double): Double =
        if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)

    internal fun toSrgb(c0: Double): Double {
        val c = c0.coerceIn(0.0, 1.0)
        return if (c <= 0.0031308) c * 12.92 else 1.055 * c.pow(1.0 / 2.4) - 0.055
    }

    /** Inclinações de Fritsch-Carlson (média harmônica) para uma Hermite monotônica. */
    internal fun slopes(x: DoubleArray, y: DoubleArray): DoubleArray {
        val d = DoubleArray(x.size - 1) { (y[it + 1] - y[it]) / (x[it + 1] - x[it]) }
        return DoubleArray(x.size) {
            when {
                it == 0 -> d[0]
                it == x.size - 1 -> d[it - 1]
                d[it - 1] * d[it] <= 0.0 -> 0.0
                else -> 2.0 / (1.0 / d[it - 1] + 1.0 / d[it])
            }
        }
    }

    private fun normalized(vararg rows: DoubleArray): Array<DoubleArray> =
        Array(3) { i -> val s = rows[i].sum(); DoubleArray(3) { rows[i][it] / s } }

    private fun invert(m: Array<DoubleArray>): Array<DoubleArray> {
        fun cof(r: Int, c: Int) = m[(r + 1) % 3][(c + 1) % 3] * m[(r + 2) % 3][(c + 2) % 3] -
            m[(r + 1) % 3][(c + 2) % 3] * m[(r + 2) % 3][(c + 1) % 3]
        val det = (0..2).sumOf { m[0][it] * cof(0, it) }
        return Array(3) { r -> DoubleArray(3) { c -> cof(c, r) / det } }
    }
}
