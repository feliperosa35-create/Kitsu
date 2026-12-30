package com.example.procam

import kotlin.math.*

/**
 * Motor de look de CINEMA (LUT 3D gerada no app, mesmo caminho das LUTs .cube e do FilmGrades).
 *
 * Por que isto é diferente de um "filtro de cor": em vez de somar tintas na imagem de vídeo, o motor reproduz o que faz
 * um fotograma de cinema parecer cinema, na ordem em que o filme faz:
 *
 *  1. sRGB -> luz linear, exposição e balanço de branco em luz linear;
 *  2. acoplamento de corantes (dye): mistura leve entre canais, preserva neutros e tira o "digital" das cores puras;
 *  3. curva de filme POR CANAL em stops (não em gama): pé (toe) e ombro (shoulder) exponenciais, contraste por canal e
 *     deslocamento por canal (cross-over: sombras e altas luzes ganham matizes diferentes sem tinta artificial).
 *     O branco de entrada é reescalonado para [CineLook.wmax]: realces rolam para um branco quente em vez de estourar;
 *  4. OKLab: croma em função da luminosidade (cor rica nos meios-tons, altas luzes caminham para o branco),
 *     densidade (cor saturada fica mais escura, como corante subtrativo), faixas de matiz com proteção de pele;
 *  5. tons separados discretos, compressão de gamut em L e matiz constantes (sem recorte de cor) e bleach bypass opcional.
 *
 * Código puro (sem Android): roda em teste local com o Kotlin CLI. A tabela final é 33x33x33, igual ao resto do app.
 */

/** Faixa de matiz OKLab (graus): [center] meia largura [width]; [to] destino, [pull] quanto puxar, [sat] croma x, [light] luz. */
class CineHue(val center: Float, val width: Float, val to: Float, val pull: Float, val sat: Float, val light: Float)

class CineLook(
    val name: String,
    /** Exposição em stops antes da curva. */
    val exp: Float = 0f,
    /** Balanço de branco em luz linear (R, G, B). */
    val gain: FloatArray = floatArrayOf(1f, 1f, 1f),
    /** Contraste por canal (valor codificado por stop). 0.21 é um cinema neutro; mais alto = mais duro. */
    val g: FloatArray = floatArrayOf(0.21f, 0.21f, 0.21f),
    /** Deslocamento por canal em stops (cross-over). R negativo + B positivo = sombras azuladas e luz quente. */
    val x0: FloatArray = floatArrayOf(0f, 0f, 0f),
    /** Preto (assíntota do pé) por canal: preto levantado e colorido. */
    val y0: FloatArray = floatArrayOf(0.02f, 0.02f, 0.02f),
    /** Assíntota do ombro por canal: branco colorido das altas luzes. */
    val y1: FloatArray = floatArrayOf(0.985f, 0.985f, 0.985f),
    /** Valor codificado do cinza médio (0.18 linear). */
    val yc: Float = 0.46f,
    /** Stops de folga acima do branco de entrada: maior = ombro mais longo e suave. */
    val head: Float = 1f,
    /** Nível de saída do branco de entrada. */
    val wmax: Float = 0.985f,
    /** Acoplamento de corantes 0..0.3. */
    val dye: Float = 0f,
    /** Croma x luminosidade: sombras, meios-tons, altas luzes. */
    val chroma: FloatArray = floatArrayOf(1f, 1.08f, 0.8f),
    /** Cor saturada escurece (subtrativo). 0..0.5. */
    val density: Float = 0f,
    val shadowHue: Float = 0f, val shadowAmt: Float = 0f,
    val highHue: Float = 0f, val highAmt: Float = 0f,
    /** Proteção de pele 0..1. */
    val skin: Float = 0.8f,
    /** Bleach bypass 0..1. */
    val bleach: Float = 0f,
    val hues: List<CineHue> = emptyList()
)

object CineGrade {
    const val SIZE = 33
    private const val XW0 = 2.4739311883324122  // log2(1 / 0.18)
    /** Folga máxima (stops) acima do branco de entrada. 0,4 leva o branco neutro a ~0,94 (era ~0,91). */
    private const val HEAD_CAP = 0.4f

    /** Grade do catálogo do app (FilmGrades): a LUT é gerada por [build]. */
    fun asGrade(l: CineLook): Grade = Grade(
        l.name, curve = floatArrayOf(0f, 0f, 1f, 1f), sat = 1f,
        shadows = Tone(0f, 0f), mids = Tone(0f, 0f), highs = Tone(0f, 0f), cine = l
    )

    fun build(look: CineLook, size: Int = SIZE): Lut {
        val out = ByteArray(size * size * size * 4)
        val half = if (size >= SIZE) ShortArray(out.size) else null
        val one = toHalfBits(1f)
        val pre = Pre(look)
        val px = DoubleArray(3)
        for (b in 0 until size) for (g in 0 until size) for (r in 0 until size) {
            grade(look, pre, r / (size - 1.0), g / (size - 1.0), b / (size - 1.0), px)
            val o = (g * size * size + b * size + r) * 4
            for (k in 0 until 3) {
                val v=px[k].coerceIn(0.0, 1.0)
                out[o + k] = (v * 255.0 + 0.5).toInt().toByte()
                half?.set(o + k, toHalfBits(v.toFloat()))
            }
            out[o + 3] = 255.toByte()
            half?.set(o + 3, one)
        }
        return Lut(look.name, size, out, half)
    }

    /** Tabela em ponto flutuante (R varia mais rápido, depois G, depois B): ordem do .cube. */
    fun table(look: CineLook, size: Int): FloatArray {
        val t = FloatArray(size * size * size * 3)
        val pre = Pre(look)
        val px = DoubleArray(3)
        var i = 0
        for (b in 0 until size) for (g in 0 until size) for (r in 0 until size) {
            grade(look, pre, r / (size - 1.0), g / (size - 1.0), b / (size - 1.0), px)
            for (k in 0 until 3) t[i++] = px[k].coerceIn(0.0, 1.0).toFloat()
        }
        return t
    }

    /** .cube de 65 pontos (ou outro) para usar o mesmo look no Resolve, Premiere, Lightroom etc. Entrada e saída sRGB. */
    fun toCube(look: CineLook, size: Int = 65): String {
        val t = table(look, size)
        val sb = StringBuilder(size * size * size * 24)
        sb.append("TITLE \"").append(look.name).append("\"\n")
        sb.append("# Kitsu Cinema: entrada sRGB (gama), saída sRGB\n")
        sb.append("LUT_3D_SIZE ").append(size).append("\nDOMAIN_MIN 0 0 0\nDOMAIN_MAX 1 1 1\n")
        var i = 0
        while (i < t.size) {
            sb.append(String.format(java.util.Locale.US, "%.6f %.6f %.6f\n", t[i], t[i + 1], t[i + 2]))
            i += 3
        }
        return sb.toString()
    }

    // ------------------------------------------------------------------------------------------------ núcleo

    /** Valores que não dependem do pixel. */
    private class Pre(val l: CineLook) {
        val factor = DoubleArray(3)
        val gainExp = DoubleArray(3)
        init {
            // SDR do celular não tem informação acima do branco: com head alto o branco de entrada sai ~0,91 (visual "matte").
            // O teto vale para os looks de branco pleno; Drama Suave (wmax < 0,97) mantém o branco baixo de propósito.
            val head = if (l.wmax >= 0.97f) min(l.head, HEAD_CAP) else l.head
            val xw = XW0 + head
            for (k in 0 until 3) {
                val top = raw(xw, l.g[k].toDouble(), l.y0[k].toDouble(), l.y1[k].toDouble(), l.yc.toDouble())
                factor[k] = (l.wmax - l.y0[k]) / (top - l.y0[k])
                gainExp[k] = l.gain[k] * 2.0.pow(l.exp.toDouble())
            }
        }
    }

    private fun raw(x: Double, g: Double, y0: Double, y1: Double, yc: Double): Double =
        if (x >= 0.0) yc + (y1 - yc) * (1.0 - exp(-g * x / (y1 - yc)))
        else y0 + (yc - y0) * exp(g * x / (yc - y0))

    private fun smooth(a: Double, b: Double, x: Double): Double {
        val t = ((x - a) / (b - a)).coerceIn(0.0, 1.0)
        return t * t * (3.0 - 2.0 * t)
    }

    private fun ang(d: Double): Double = ((d + 180.0) % 360.0 + 360.0) % 360.0 - 180.0

    private fun srgbToLinear(c: Double): Double =
        if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)

    private fun linearToSrgb(c0: Double): Double {
        val c = c0.coerceIn(0.0, 1.0)
        return if (c <= 0.0031308) c * 12.92 else 1.055 * c.pow(1.0 / 2.4) - 0.055
    }

    private fun toLab(r: Double, g: Double, b: Double, o: DoubleArray) {
        val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
        val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
        val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
        o[0] = 0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s
        o[1] = 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s
        o[2] = 0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s
    }

    private fun fromLab(l: Double, a: Double, b: Double, o: DoubleArray) {
        val x = (l + 0.3963377774 * a + 0.2158037573 * b).let { it * it * it }
        val y = (l - 0.1055613458 * a - 0.0638541728 * b).let { it * it * it }
        val z = (l - 0.0894841775 * a - 1.2914855480 * b).let { it * it * it }
        o[0] = 4.0767416621 * x - 3.3077115913 * y + 0.2309699292 * z
        o[1] = -1.2684380046 * x + 2.6097574011 * y - 0.3413193965 * z
        o[2] = -0.0041960863 * x - 0.7034186147 * y + 1.7076147010 * z
    }

    /** sRGB (gama, 0..1) -> sRGB (gama, 0..1). */
    fun grade(l: CineLook, pre: Any, r0: Double, g0: Double, b0: Double, out: DoubleArray) {
        pre as Pre
        var r = srgbToLinear(r0) * pre.gainExp[0]
        var g = srgbToLinear(g0) * pre.gainExp[1]
        var b = srgbToLinear(b0) * pre.gainExp[2]
        if (l.dye > 0f) {
            val d = l.dye.toDouble()
            val h = d / 2.0
            val nr = (1 - d) * r + h * g + h * b
            val ng = h * r + (1 - d) * g + h * b
            val nb = h * r + h * g + (1 - d) * b
            r = nr; g = ng; b = nb
        }
        val lin = doubleArrayOf(r, g, b)
        val enc = DoubleArray(3)
        for (k in 0 until 3) {
            val x = ln(max(lin[k], 1e-5) / 0.18) / ln(2.0) + l.x0[k]
            val y = raw(x, l.g[k].toDouble(), l.y0[k].toDouble(), l.y1[k].toDouble(), l.yc.toDouble())
            enc[k] = l.y0[k] + (y - l.y0[k]) * pre.factor[k]
        }
        val lab = DoubleArray(3)
        toLab(srgbToLinear(enc[0]), srgbToLinear(enc[1]), srgbToLinear(enc[2]), lab)
        var lum = lab[0]
        val chroma0 = hypot(lab[1], lab[2])
        val hue = Math.toDegrees(atan2(lab[2], lab[1])).let { if (it < 0) it + 360.0 else it }
        val colored = smooth(0.004, 0.05, chroma0)
        val skin = (1 - smooth(14.0, 39.0, abs(ang(hue - 50.0)))) * smooth(0.008, 0.035, chroma0) *
            (1 - smooth(0.14, 0.205, chroma0)) * l.skin
        val cs = if (lum < 0.5) l.chroma[0] + (l.chroma[1] - l.chroma[0]) * smooth(0.05, 0.5, lum)
        else l.chroma[1] + (l.chroma[2] - l.chroma[1]) * smooth(0.5, 0.95, lum)
        var turn = 0.0
        var sm = 1.0
        var lt = 0.0
        for (h in l.hues) {
            val dist = abs(ang(hue - h.center))
            if (dist >= h.width) continue
            val w = (0.5 + 0.5 * cos(PI * dist / h.width)) * colored
            turn += ang(h.to - hue) * h.pull * w
            sm *= 1 + (h.sat - 1) * w
            lt += h.light * w
        }
        turn *= 1 - 0.8 * skin
        lt *= 1 - 0.65 * skin
        sm = 1 + (sm - 1) * (1 - 0.7 * skin)
        val c2 = chroma0 * cs * sm
        lum = (lum + lt * 4 * lum * (1 - lum) - l.density * c2 * (1 - smooth(0.7, 1.0, lum)) * (1 - 0.8 * skin)).coerceIn(0.0, 1.0)
        val rad = Math.toRadians(hue + turn)
        var a = c2 * cos(rad)
        var bb = c2 * sin(rad)
        val tintGuard = (0.4 + 0.6 * colored) * (1 - 0.7 * skin)
        if (l.shadowAmt != 0f) {
            val w = 1 - smooth(0.15, 0.55, lum)
            val th = Math.toRadians(l.shadowHue.toDouble())
            a += cos(th) * l.shadowAmt * w * tintGuard; bb += sin(th) * l.shadowAmt * w * tintGuard
        }
        if (l.highAmt != 0f) {
            val w = smooth(0.55, 0.9, lum)
            val th = Math.toRadians(l.highHue.toDouble())
            a += cos(th) * l.highAmt * w * tintGuard; bb += sin(th) * l.highAmt * w * tintGuard
        }
        val rgb = DoubleArray(3)
        fromLab(lum, a, bb, rgb)
        if (rgb.any { it < -0.0005 || it > 1.0005 }) {
            var lo = 0.0
            var hi = 1.0
            val t = DoubleArray(3)
            repeat(12) {
                val mid = (lo + hi) / 2
                fromLab(lum, a * mid, bb * mid, t)
                if (t.any { it < 0.0 || it > 1.0 }) hi = mid else lo = mid
            }
            fromLab(lum, a * lo, bb * lo, rgb)
        }
        var or = linearToSrgb(rgb[0]); var og = linearToSrgb(rgb[1]); var ob = linearToSrgb(rgb[2])
        if (l.bleach > 0f) {
            val k = l.bleach.toDouble()
            val y = 0.2126 * or + 0.7152 * og + 0.0722 * ob
            val con = (0.5 + (y - 0.5) * 1.35).coerceIn(0.0, 1.0)
            or = or * (1 - k) + (or * 0.35 + con * 0.65) * k
            og = og * (1 - k) + (og * 0.35 + con * 0.65) * k
            ob = ob * (1 - k) + (ob * 0.35 + con * 0.65) * k
        }
        out[0] = or; out[1] = og; out[2] = ob
    }

    fun grade(look: CineLook, r: Double, g: Double, b: Double, out: DoubleArray) = grade(look, Pre(look), r, g, b, out)

    // ------------------------------------------------------------------------------------------------ catálogo

    val BLOCKBUSTER = CineLook("Cine Blockbuster",
        exp = -0.12f, gain = floatArrayOf(1.03f, 1f, 0.93f), g = floatArrayOf(0.235f, 0.235f, 0.245f), x0 = floatArrayOf(-0.12f, 0f, 0.2f),
        y0 = floatArrayOf(0.02f, 0.026f, 0.04f), y1 = floatArrayOf(0.99f, 0.975f, 0.93f), yc = 0.46f, head = 0.8f, wmax = 0.985f,
        dye = 0.05f, chroma = floatArrayOf(0.95f, 1.12f, 0.72f), density = 0.35f,
        shadowHue = 215f, shadowAmt = 0.02f, highHue = 65f, highAmt = 0.018f,
        skin = 0.8f, bleach = 0f,
        hues = listOf(
            CineHue(55f, 55f, 52f, 0.35f, 1.12f, 0f),
            CineHue(195f, 70f, 200f, 0.5f, 1.2f, -0.01f),
            CineHue(255f, 80f, 222f, 0.55f, 0.95f, -0.02f),
            CineHue(130f, 60f, 175f, 0.5f, 0.7f, -0.03f)))

    val PRINT_QUENTE = CineLook("Cine Print Quente",
        exp = -0.05f, gain = floatArrayOf(1.05f, 1f, 0.91f), g = floatArrayOf(0.225f, 0.222f, 0.215f), x0 = floatArrayOf(0f, 0.03f, 0.14f),
        y0 = floatArrayOf(0.03f, 0.026f, 0.024f), y1 = floatArrayOf(0.985f, 0.97f, 0.92f), yc = 0.46f, head = 0.9f, wmax = 0.985f,
        dye = 0.09f, chroma = floatArrayOf(1f, 1.04f, 0.65f), density = 0.25f,
        shadowHue = 240f, shadowAmt = 0.01f, highHue = 75f, highAmt = 0.02f,
        skin = 0.8f, bleach = 0f,
        hues = listOf(
            CineHue(142f, 70f, 115f, 0.45f, 0.75f, -0.03f),
            CineHue(255f, 80f, 235f, 0.4f, 0.95f, 0f)))

    val TUNGSTENIO_500 = CineLook("Cine Tungstênio 500",
        exp = -0.08f, gain = floatArrayOf(0.97f, 1f, 1.04f), g = floatArrayOf(0.22f, 0.22f, 0.23f), x0 = floatArrayOf(-0.1f, 0f, 0.1f),
        y0 = floatArrayOf(0.018f, 0.026f, 0.045f), y1 = floatArrayOf(0.99f, 0.97f, 0.93f), yc = 0.46f, head = 1f, wmax = 0.985f,
        dye = 0.07f, chroma = floatArrayOf(1.05f, 1.15f, 0.8f), density = 0.3f,
        shadowHue = 245f, shadowAmt = 0.026f, highHue = 60f, highAmt = 0.022f,
        skin = 0.8f, bleach = 0f,
        hues = listOf(
            CineHue(55f, 60f, 48f, 0.4f, 1.2f, 0f),
            CineHue(250f, 80f, 245f, 0.4f, 1.15f, -0.02f),
            CineHue(135f, 60f, 170f, 0.5f, 0.6f, -0.02f)))

    val NOIR_PRATA = CineLook("Cine Noir Prata",
        exp = -0.18f, gain = floatArrayOf(0.97f, 1f, 1.04f), g = floatArrayOf(0.25f, 0.25f, 0.25f), x0 = floatArrayOf(0f, 0f, 0f),
        y0 = floatArrayOf(0.01f, 0.014f, 0.024f), y1 = floatArrayOf(0.97f, 0.98f, 1f), yc = 0.46f, head = 1f, wmax = 0.985f,
        dye = 0f, chroma = floatArrayOf(0.7f, 0.55f, 0.4f), density = 0.3f,
        shadowHue = 245f, shadowAmt = 0.025f, highHue = 210f, highAmt = 0.012f,
        skin = 0.8f, bleach = 0f)

    val BLEACH = CineLook("Cine Bleach",
        exp = -0.12f, gain = floatArrayOf(1f, 1f, 1f), g = floatArrayOf(0.26f, 0.26f, 0.26f), x0 = floatArrayOf(0f, 0f, 0f),
        y0 = floatArrayOf(0.012f, 0.014f, 0.02f), y1 = floatArrayOf(0.97f, 0.975f, 0.98f), yc = 0.46f, head = 1f, wmax = 0.985f,
        dye = 0f, chroma = floatArrayOf(0.8f, 0.75f, 0.6f), density = 0.2f,
        shadowHue = 225f, shadowAmt = 0.012f, highHue = 0f, highAmt = 0f,
        skin = 0.8f, bleach = 0.45f)

    val WESTERN = CineLook("Cine Western",
        exp = -0.05f, gain = floatArrayOf(1.06f, 1f, 0.88f), g = floatArrayOf(0.215f, 0.212f, 0.205f), x0 = floatArrayOf(0f, 0.04f, 0.18f),
        y0 = floatArrayOf(0.04f, 0.032f, 0.02f), y1 = floatArrayOf(0.99f, 0.965f, 0.9f), yc = 0.46f, head = 0.9f, wmax = 0.985f,
        dye = 0.1f, chroma = floatArrayOf(0.95f, 1f, 0.6f), density = 0.3f,
        shadowHue = 50f, shadowAmt = 0.016f, highHue = 80f, highAmt = 0.026f,
        skin = 0.8f, bleach = 0f,
        hues = listOf(
            CineHue(30f, 50f, 42f, 0.5f, 1.1f, -0.02f),
            CineHue(105f, 60f, 80f, 0.6f, 0.7f, -0.02f),
            CineHue(145f, 60f, 100f, 0.6f, 0.5f, -0.03f),
            CineHue(255f, 90f, 225f, 0.45f, 0.6f, 0f)))

    val NORDICO = CineLook("Cine Nórdico",
        exp = -0.08f, gain = floatArrayOf(0.97f, 1f, 1.03f), g = floatArrayOf(0.21f, 0.21f, 0.215f), x0 = floatArrayOf(0.04f, 0f, -0.04f),
        y0 = floatArrayOf(0.03f, 0.036f, 0.046f), y1 = floatArrayOf(0.97f, 0.985f, 0.995f), yc = 0.46f, head = 1f, wmax = 0.985f,
        dye = 0.12f, chroma = floatArrayOf(0.75f, 0.62f, 0.45f), density = 0.15f,
        shadowHue = 215f, shadowAmt = 0.018f, highHue = 190f, highAmt = 0.008f,
        skin = 0.8f, bleach = 0f,
        hues = listOf(
            CineHue(30f, 50f, 40f, 0.3f, 0.9f, 0f),
            CineHue(142f, 70f, 175f, 0.5f, 0.7f, 0f),
            CineHue(255f, 80f, 235f, 0.35f, 1f, 0f)))

    val NEON_NOIR = CineLook("Cine Neon Noir",
        exp = -0.2f, gain = floatArrayOf(1f, 1f, 1f), g = floatArrayOf(0.25f, 0.25f, 0.26f), x0 = floatArrayOf(-0.03f, 0.03f, -0.02f),
        y0 = floatArrayOf(0.016f, 0.02f, 0.036f), y1 = floatArrayOf(0.99f, 0.975f, 0.99f), yc = 0.46f, head = 0.8f, wmax = 0.985f,
        dye = 0f, chroma = floatArrayOf(1.1f, 1.25f, 0.9f), density = 0.35f,
        shadowHue = 235f, shadowAmt = 0.03f, highHue = 330f, highAmt = 0.022f,
        skin = 0.8f, bleach = 0f,
        hues = listOf(
            CineHue(330f, 70f, 335f, 0.3f, 1.35f, 0f),
            CineHue(200f, 60f, 198f, 0.3f, 1.35f, 0f),
            CineHue(55f, 55f, 45f, 0.4f, 1.1f, 0f),
            CineHue(142f, 60f, 185f, 0.6f, 0.7f, -0.03f)))

    val EPICO_VERDE = CineLook("Cine Épico Verde",
        exp = -0.06f, gain = floatArrayOf(1.02f, 1f, 0.94f), g = floatArrayOf(0.225f, 0.225f, 0.23f), x0 = floatArrayOf(0f, -0.02f, 0.1f),
        y0 = floatArrayOf(0.02f, 0.028f, 0.022f), y1 = floatArrayOf(0.985f, 0.985f, 0.93f), yc = 0.46f, head = 0.9f, wmax = 0.985f,
        dye = 0.05f, chroma = floatArrayOf(1f, 1.15f, 0.75f), density = 0.35f,
        shadowHue = 170f, shadowAmt = 0.014f, highHue = 88f, highAmt = 0.026f,
        skin = 0.8f, bleach = 0f,
        hues = listOf(
            CineHue(142f, 70f, 128f, 0.4f, 1.2f, -0.03f),
            CineHue(100f, 50f, 110f, 0.4f, 1.1f, -0.02f),
            CineHue(255f, 80f, 215f, 0.5f, 0.7f, 0f)))

    val DRAMA_SUAVE = CineLook("Cine Drama Suave",
        exp = 0f, gain = floatArrayOf(1.01f, 1f, 0.98f), g = floatArrayOf(0.18f, 0.18f, 0.18f), x0 = floatArrayOf(0f, 0f, 0f),
        y0 = floatArrayOf(0.075f, 0.075f, 0.085f), y1 = floatArrayOf(0.97f, 0.975f, 0.97f), yc = 0.46f, head = 1.2f, wmax = 0.955f,
        dye = 0.1f, chroma = floatArrayOf(0.85f, 0.85f, 0.6f), density = 0.1f,
        shadowHue = 250f, shadowAmt = 0.022f, highHue = 60f, highAmt = 0.02f,
        skin = 0.8f, bleach = 0f,
        hues = listOf(
            CineHue(30f, 50f, 40f, 0.3f, 1f, 0.02f),
            CineHue(145f, 65f, 170f, 0.45f, 0.6f, 0.03f),
            CineHue(255f, 80f, 240f, 0.4f, 0.9f, 0.03f)))

    val SCIFI_FRIO = CineLook("Cine Sci-Fi Frio",
        exp = -0.12f, gain = floatArrayOf(0.95f, 1f, 1.06f), g = floatArrayOf(0.245f, 0.245f, 0.25f), x0 = floatArrayOf(0.06f, 0f, -0.1f),
        y0 = floatArrayOf(0.014f, 0.02f, 0.034f), y1 = floatArrayOf(0.97f, 0.98f, 1f), yc = 0.46f, head = 0.9f, wmax = 0.985f,
        dye = 0.06f, chroma = floatArrayOf(0.8f, 0.85f, 0.55f), density = 0.25f,
        shadowHue = 225f, shadowAmt = 0.026f, highHue = 215f, highAmt = 0.012f,
        skin = 0.8f, bleach = 0f,
        hues = listOf(
            CineHue(55f, 55f, 52f, 0.4f, 0.9f, 0f),
            CineHue(250f, 90f, 225f, 0.4f, 1.1f, -0.02f),
            CineHue(142f, 70f, 190f, 0.6f, 0.7f, 0f)))

    val THRILLER_VERDE = CineLook("Cine Thriller Verde",
        exp = -0.15f, gain = floatArrayOf(0.98f, 1.03f, 0.97f), g = floatArrayOf(0.24f, 0.24f, 0.24f), x0 = floatArrayOf(0.05f, -0.1f, 0.05f),
        y0 = floatArrayOf(0.016f, 0.03f, 0.022f), y1 = floatArrayOf(0.97f, 0.99f, 0.94f), yc = 0.46f, head = 0.9f, wmax = 0.985f,
        dye = 0.06f, chroma = floatArrayOf(0.8f, 0.8f, 0.55f), density = 0.25f,
        shadowHue = 160f, shadowAmt = 0.026f, highHue = 100f, highAmt = 0.016f,
        skin = 0.8f, bleach = 0f,
        hues = listOf(
            CineHue(30f, 50f, 45f, 0.4f, 0.9f, 0f),
            CineHue(255f, 80f, 200f, 0.5f, 0.6f, 0f),
            CineHue(330f, 60f, 20f, 0.4f, 0.6f, 0f)))

    val VERAO_DOURADO = CineLook("Cine Verão Dourado",
        exp = 0f, gain = floatArrayOf(1.05f, 1f, 0.9f), g = floatArrayOf(0.215f, 0.212f, 0.205f), x0 = floatArrayOf(-0.04f, 0f, 0.14f),
        y0 = floatArrayOf(0.028f, 0.026f, 0.022f), y1 = floatArrayOf(0.99f, 0.975f, 0.92f), yc = 0.46f, head = 0.9f, wmax = 0.98f,
        dye = 0.06f, chroma = floatArrayOf(1f, 1.1f, 0.8f), density = 0.25f,
        shadowHue = 235f, shadowAmt = 0.012f, highHue = 65f, highAmt = 0.03f,
        skin = 0.8f, bleach = 0f,
        hues = listOf(
            CineHue(40f, 50f, 45f, 0.4f, 1.15f, 0.02f),
            CineHue(142f, 60f, 125f, 0.45f, 0.9f, 0f),
            CineHue(250f, 80f, 228f, 0.4f, 1.05f, -0.01f)))

    val PB_PELICULA = CineLook("Cine P&B Película",
        exp = -0.1f, gain = floatArrayOf(1f, 1f, 1f), g = floatArrayOf(0.24f, 0.24f, 0.24f), x0 = floatArrayOf(0f, 0f, 0f),
        y0 = floatArrayOf(0.016f, 0.016f, 0.016f), y1 = floatArrayOf(0.975f, 0.975f, 0.975f), yc = 0.46f, head = 1f, wmax = 0.985f,
        dye = 0f, chroma = floatArrayOf(0f, 0f, 0f), density = 0f,
        shadowHue = 0f, shadowAmt = 0f, highHue = 0f, highAmt = 0f,
        skin = 0.8f, bleach = 0f)

    val all: List<CineLook> = listOf(
        BLOCKBUSTER, PRINT_QUENTE, TUNGSTENIO_500, NOIR_PRATA, BLEACH, WESTERN, NORDICO,
        NEON_NOIR, EPICO_VERDE, DRAMA_SUAVE, SCIFI_FRIO, THRILLER_VERDE, VERAO_DOURADO, PB_PELICULA
    )
}
