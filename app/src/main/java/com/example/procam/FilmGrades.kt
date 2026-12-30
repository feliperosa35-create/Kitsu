package com.example.procam

import java.util.concurrent.Executors
import kotlin.math.*

/**
 * Color grading dos filmes "de cinema": cada [Grade] vira uma LUT 3D 49³ ou 33³, usada pelo mesmo caminho das LUTs .cube.
 *
 * Ordem, para cada cor de entrada (sRGB):
 * 1. conversão para OKLab antes de ajustar as cores;
 * 2. curva de contraste sobre a luminosidade perceptual, independente do matiz;
 * 3. ajustes por faixa de matiz ([bands]): gira o matiz, muda saturação e brilho só daquela cor;
 * 4. saturação geral;
 * 5. tons separados em sombras, meios-tons e altas luzes (cinzas também ganham cor);
 * 6. ponto de preto e de branco coloridos; cores fora do sRGB perdem croma, sem mudar o matiz.
 *
 * Matizes OKLab, em graus: vermelho 29, laranja 60, amarelo 105, verde 142, ciano 195, azul 260, magenta 330.
 */

/** Faixa em torno de [center] (meia largura [width]): [to] = matiz de destino, [pull] = quanto puxar (0..1). */
class Band(val center: Float, val width: Float, val to: Float = center, val pull: Float = 0f, val sat: Float = 1f, val light: Float = 0f)

/** Tinta de uma zona de luz: matiz e quantidade de croma (0.03 discreto, 0.08 forte). */
class Tone(val hue: Float, val amount: Float)

class Grade(
    val name: String,
    /** Pares entrada/saída, em ordem crescente de entrada. */
    val curve: FloatArray,
    val sat: Float,
    val shadows: Tone, val mids: Tone, val highs: Tone,
    val bands: List<Band> = emptyList(),
    val black: FloatArray = floatArrayOf(0f, 0f, 0f),
    val white: FloatArray = floatArrayOf(1f, 1f, 1f),
    /** Peso do tom dividido, independente da curva e das bandas. */
    val split: Float = 1f,
    /** Giro de matiz em graus, para todas as cores. */
    val hueShift: Float = 0f,
    /** Look de cinema (CineGrade): quando existe, a LUT vem do motor de cinema e os demais campos são ignorados. */
    val cine: CineLook? = null,
    /** Emulação de espaço de cor (Obsidiana): quando existe, a LUT vem de [Obsidiana] e os demais campos são ignorados. */
    val space: Obsidiana.Mode? = null,
    /** Motor de estilo (Asfalto, Penumbra): a LUT vem de [Toned]. */
    val toned: Toned.Recipe? = null,
    /** Densidade cromática nas extremidades, sem alterar a curva de L. Todos os looks OKLab usam o mesmo motor. */
    val densityStrength: Float = 0.12f,
    /** Peso da tinta sobre cinzas (0 = neutros protegidos; 1 = tinta plena). */
    val neutralTone: Float = 0.36f,
    /** Tabela SDR fixa, quando o look já foi calibrado/avaliado como uma LUT .cube. */
    val fixedTable: ((String, Int) -> Lut)? = null
)

object FilmGrades {
    private const val N = 33
    @Volatile internal var openNative: ((String) -> java.io.InputStream)? = null
    private data class Key(val name: String, val size: Int)
    private val cache = object : LinkedHashMap<Key,Lut>(8, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key,Lut>) = size > 4
    }
    private val pending = HashMap<Key,MutableList<() -> Unit>>()
    private val worker = Executors.newSingleThreadExecutor()

    fun ready(g: Grade, size: Int = N): Lut? = synchronized(cache) { cache[Key(g.name,size)] }

    /** Only lookup and publication hold the lock. Decoding and fallback generation run off the UI thread. */
    fun lut(g: Grade, size: Int = N): Lut {
        ready(g,size)?.let { return it }
        val open = openNative
        val loaded = if (size == 49 && open != null) {
            try { open(NativeFilmTable.path(g.name)).use { NativeFilmTable.read(g.name,it) } }
            catch (_: java.io.IOException) { null }
            catch (_: IllegalArgumentException) { null }
        } else null
        val value = loaded ?: build(g,size)
        return synchronized(cache) { cache.getOrPut(Key(g.name,size)) { value } }
    }

    fun request(g: Grade, size: Int = N, onReady: () -> Unit) {
        val key = Key(g.name,size)
        synchronized(pending) {
            pending[key]?.let { it.add(onReady); return }
            pending[key] = mutableListOf(onReady)
        }
        worker.execute {
            val callbacks: List<() -> Unit>
            try { lut(g,size) }
            finally { callbacks = synchronized(pending) { pending.remove(key).orEmpty() } }
            callbacks.forEach { it() }
        }
    }

    // Curvas em milésimos de L (OKLab). Âncoras de sombra, pele, luz difusa e reflexo.
    private fun density(toe:Int, low:Int, mid:Int, high:Int, shoulder:Int) =
        f(0f,0f, .12f,toe/1000f, .25f,low/1000f, .50f,mid/1000f,
            .75f,high/1000f, .90f,shoulder/1000f, 1f,1f)

    fun build(g: Grade, size: Int = N): Lut {
        g.fixedTable?.let { return it(g.name, size) }
        g.cine?.let { return CineGrade.build(it, size) }
        g.space?.let { return Obsidiana.build(g.name, it, size) }
        g.toned?.let { return Toned.build(g.name, it, size) }
        val out = ByteArray(size * size * size * 4)
        val half = if (size >= N) ShortArray(out.size) else null
        val one = toHalfBits(1f)
        val tone = FloatArray(1025) { spline(g.curve, it / 1024f) }
        val linear = FloatArray(size) { toLinear(it / (size - 1f)) }
        val lab = FloatArray(3)
        for (b in 0 until size) for (gr in 0 until size) for (r in 0 until size) {
            LutColor.lab(linear[r], linear[gr], linear[b], lab, 0)
            val c = grade(g, lab, tone)
            val o = (gr * size * size + b * size + r) * 4
            for (k in 0 until 3) {
                val v = c[k].coerceIn(0f, 1f)
                out[o + k] = (v * 255f + 0.5f).toInt().toByte()
                half?.set(o + k, toHalfBits(v))
            }
            out[o + 3] = 255.toByte()
            half?.set(o + 3, one)
        }
        return Lut(g.name, size, out, half)
    }

    /** Hermite monotônica (Fritsch-Carlson): sem ondulações nem inversões de tom. */
    private fun spline(p: FloatArray, x: Float): Float {
        val n = p.size / 2
        fun xs(i: Int) = p[i * 2]
        fun ys(i: Int) = p[i * 2 + 1]
        fun d(i: Int) = (ys(i + 1) - ys(i)) / (xs(i + 1) - xs(i))
        fun m(i: Int): Float = when {
            i == 0 -> d(0)
            i == n - 1 -> d(n - 2)
            d(i - 1) * d(i) <= 0f -> 0f
            else -> 2f / (1f / d(i - 1) + 1f / d(i))
        }
        if (x <= xs(0)) return ys(0)
        if (x >= xs(n - 1)) return ys(n - 1)
        var i = 0
        while (x > xs(i + 1)) i++
        val h = xs(i + 1) - xs(i)
        val t = (x - xs(i)) / h
        val t2 = t * t
        val t3 = t2 * t
        return (2 * t3 - 3 * t2 + 1) * ys(i) + (t3 - 2 * t2 + t) * h * m(i) +
            (-2 * t3 + 3 * t2) * ys(i + 1) + (t3 - t2) * h * m(i + 1)
    }

    private fun smooth(a: Float, b: Float, x: Float): Float {
        val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun toLinear(c: Float) = if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
    private fun toSrgb(c: Float) = if (c <= 0.0031308f) c * 12.92f else 1.055f * c.pow(1f / 2.4f) - 0.055f

    private fun labToLinear(l: Float, a: Float, b: Float): FloatArray {
        val x = (l + 0.3963377774f * a + 0.2158037573f * b).pow(3)
        val y = (l - 0.1055613458f * a - 0.0638541728f * b).pow(3)
        val z = (l - 0.0894841775f * a - 1.2914855480f * b).pow(3)
        return floatArrayOf(
            4.0767416621f * x - 3.3077115913f * y + 0.2309699292f * z,
            -1.2684380046f * x + 2.6097574011f * y - 0.3413193965f * z,
            -0.0041960863f * x - 0.7034186147f * y + 1.7076147010f * z
        )
    }

    private fun grade(g: Grade, lab: FloatArray, tone: FloatArray): FloatArray {
        val source = lab[0]
        val pos = source * 1024f
        val i = pos.toInt().coerceAtMost(1023)
        var lum = tone[i] + (pos - i) * (tone[i + 1] - tone[i])
        var chroma = lab[1]
        val hue = lab[2]

        // faixas de matiz: cinzas quase não têm matiz, então o peso cresce com o croma
        val colored = smooth(0.005f, 0.055f, chroma)
        var turn = g.hueShift
        var satMul = 1f
        var light = 0f
        for (band in g.bands) {
            val dist = abs(angle(hue - band.center))
            if (dist >= band.width) continue
            val w = (0.5f + 0.5f * cos(PI.toFloat() * dist / band.width)) * colored
            turn += angle(band.to - hue) * band.pull * w
            satMul *= 1f + (band.sat - 1f) * w
            light += band.light * w
        }
        // Proteção cromática gradual, inclusive nas peles mais escuras.
        val skin = (1f - smooth(14f, 39f, abs(angle(hue - 50f)))) *
            smooth(0.005f, 0.028f, chroma) * (1f - smooth(0.14f, 0.205f, chroma))
        // A curva ainda modela o rosto, preservando textura nas sombras.
        lum += (source - lum) * 0.28f * skin
        turn *= 1f - 0.78f * skin
        light *= 1f - 0.65f * skin
        val rad = Math.toRadians((hue + turn).toDouble()).toFloat()
        val gain = (satMul * g.sat - 1f) * (1f - 0.72f * skin)
        // Cores já intensas ganham menos saturação. Dessaturação continua seletiva.
        val headroom = if (gain > 0f) 1f - 0.82f * smooth(0.10f, 0.26f, chroma) else 1f
        chroma *= 1f + gain * headroom
        // Densidade de negativo: controla croma próximo ao preto e ao branco, não a exposição.
        val extremes = max(1f - smooth(0.12f, 0.40f, source), smooth(0.72f, 0.98f, source))
        chroma *= 1f - g.densityStrength.coerceIn(0f, 0.65f) * extremes * (1f - 0.70f * skin)
        lum = (lum + light * 4f * lum * (1f - lum)).coerceIn(0f, 1f)

        var a = chroma * cos(rad)
        var bb = chroma * sin(rad)

        // Zonas definidas pela entrada, de modo que a curva não desloque o ponto de transição.
        val wS = 1f - smooth(0.24f, 0.59f, source)
        val wH = smooth(0.58f, 0.87f, source)
        val wM = (1f - wS - wH).coerceAtLeast(0f)
        // Em contraluz, deixe céus azuis e reflexos frios contrastarem com a luz quente.
        val cool = smooth(0.015f, 0.065f, chroma) * (1f - smooth(28f, 70f, abs(angle(hue - 248f))))
        val warmLight = (1f - smooth(20f, 65f, abs(angle(g.highs.hue - 73f)))) * wH
        val guard = (1f - 0.65f * cool * warmLight) * smooth(0.05f, 0.34f, lum) * (1f - smooth(0.80f, 0.985f, lum)) *
            (g.neutralTone + (1f - g.neutralTone) * colored) * (1f - 0.78f * skin) * g.split
        fun add(t: Tone, w: Float) {
            val h = Math.toRadians(t.hue.toDouble()).toFloat()
            a += cos(h) * t.amount * w * guard
            bb += sin(h) * t.amount * w * guard
        }
        add(g.shadows, wS)
        add(g.mids, wM)
        add(g.highs, wH)

        // gamut: reduz o croma até caber no sRGB
        var rgb = labToLinear(lum, a, bb)
        if (rgb.any { it < -0.0005f || it > 1.0005f }) {
            var lo = 0f
            var hi = 1f
            repeat(10) {
                val mid = (lo + hi) / 2f
                if (labToLinear(lum, a * mid, bb * mid).any { it < 0f || it > 1f }) hi = mid else lo = mid
            }
            rgb = labToLinear(lum, a * lo, bb * lo)
        }
        return FloatArray(3) {
            val value = toSrgb(rgb[it].coerceIn(0f, 1f))
            value + 0.08f * (g.black[it] * (1f - value) + (g.white[it] - 1f) * value)
        }
    }

    private fun angle(d: Float): Float {
        var x = d % 360f
        if (x > 180f) x -= 360f
        if (x < -180f) x += 360f
        return x
    }

    // ---------------------------------------------------------------- primeira coleção

    private fun f(vararg v: Float) = v
    private fun band(c: Int, w: Int, to: Int = c, pull: Float = 0f, sat: Float = 1f, light: Float = 0f) =
        Band(c.toFloat(), w.toFloat(), to.toFloat(), pull, sat, light)
    private fun t(hue: Int, amount: Float) = Tone(hue.toFloat(), amount)

    val GOLDEN_HOUR = Grade("Golden Hour",
        curve = density(93, 214, 520, 808, 936), sat = 1.07f, split = .90f,
        shadows = t(233, 0.022f), mids = t(64, 0.042f), highs = t(79, 0.058f),
        bands = listOf(band(30, 50, 45, 0.45f, 1.05f), band(105, 60, 85, 0.55f, 1.05f, 0.02f),
            band(145, 55, 124, 0.38f, 0.84f), band(250, 80, 231, 0.32f, 0.90f)),
        black = f(0.018f, 0.025f, 0.015f), white = f(1f, 0.955f, 0.895f))

    val CINEMATIC_GREEN = Grade("Cinematic Green",
        curve = density(85, 192, 452, 742, 904), sat = .88f, split = .86f,
        shadows = t(187, 0.040f), mids = t(146, 0.034f), highs = t(93, 0.027f),
        bands = listOf(band(142, 70, 151, 0.58f, 1.12f, -0.045f), band(100, 45, 112, 0.4f),
            band(255, 80, 210, 0.60f, 0.75f), band(330, 60, sat = 0.60f), band(50, 40, sat = 1.05f)),
        black = f(0.008f, 0.020f, 0.022f), white = f(0.965f, 0.960f, 0.870f))

    val WARM = Grade("Warm",
        curve = density(96, 212, 494, 786, 924), sat = 1.02f, split = .77f,
        shadows = t(55, 0.025f), mids = t(60, 0.052f), highs = t(82, 0.058f),
        bands = listOf(band(25, 45, 35, 0.4f, 1.12f, -0.02f), band(115, 60, 85, 0.65f, 0.85f),
            band(160, 55, 110, 0.5f, 0.65f), band(250, 90, sat = 0.40f)),
        black = f(0.045f, 0.028f, 0.018f), white = f(1f, 0.950f, 0.860f))

    val ORANGE_TEAL = Grade("Orange and Teal",
        curve = density(82, 188, 491, 806, 938), sat = 1.08f, split = .73f,
        shadows = t(215, 0.075f), mids = t(215, 0.008f), highs = t(60, 0.052f),
        bands = listOf(band(55, 65, 52, 0.55f, 1.30f), band(115, 55, 80, 0.55f, 0.70f),
            band(155, 60, 190, 0.55f, 0.75f), band(255, 85, 218, 0.55f, 0.95f, -0.02f), band(330, 55, 20, 0.4f, 0.7f)),
        black = f(0f, 0.008f, 0.014f))

    val URBAN = Grade("Urban",
        curve = density(79, 190, 453, 753, 906), sat = .61f, split = .82f,
        shadows = t(245, 0.040f), mids = t(215, 0.022f), highs = t(345, 0.024f),
        bands = listOf(band(130, 70, 170, 0.55f, 0.75f), band(100, 40, sat = 0.55f),
            band(260, 70, 245, 0.4f, 1.20f), band(30, 40, sat = 1.25f), band(330, 45, sat = 1.20f), band(55, 35, sat = 1.35f)),
        black = f(0.006f, 0.010f, 0.016f), white = f(0.965f, 0.965f, 0.980f))

    val STREET = Grade("Street",
        curve = density(70, 170, 470, 812, 942), sat = .96f, split = .78f,
        shadows = t(150, 0.026f), mids = t(108, 0.045f), highs = t(95, 0.038f),
        bands = listOf(band(28, 45, 38, 0.5f, 1.35f, -0.03f), band(62, 35, 48, 0.4f, 1.22f),
            band(105, 45, 98, 0.4f, 1.10f, -0.02f), band(145, 55, 118, 0.6f, 0.85f, -0.05f),
            band(260, 80, 220, 0.45f, 0.48f), band(330, 55, sat = 0.55f)),
        black = f(0f, 0f, 0f), white = f(0.975f, 0.945f, 0.865f))

    val SERTAO = Grade("Sertão",
        curve = density(92, 225, 552, 838, 948), sat = .92f, split = .76f,
        shadows = t(50, 0.036f), mids = t(70, 0.060f), highs = t(88, 0.030f),
        bands = listOf(band(30, 45, 43, 0.6f, 1.05f), band(65, 35, 60, 0.3f, 1.05f),
            band(110, 45, 80, 0.55f, 1.0f), band(150, 60, 105, 0.80f, 0.50f, -0.04f),
            band(250, 90, 215, 0.45f, 0.35f, 0.05f), band(330, 55, 30, 0.5f, 0.5f)),
        black = f(0.038f, 0.020f, 0.008f), white = f(1f, 0.980f, 0.925f))

    val NEON_RAIN = Grade("Neon Rain",
        curve = density(70, 166, 435, 782, 942), sat = .91f, split = .86f,
        shadows = t(200, 0.058f), mids = t(235, 0.016f), highs = t(325, 0.050f),
        bands = listOf(band(260, 70, 262, 0.3f, 1.40f), band(330, 70, 335, 0.3f, 1.45f),
            band(25, 45, 5, 0.55f, 1.25f), band(90, 55, sat = 0.50f), band(150, 55, 190, 0.7f, 0.90f)),
        black = f(0f, 0.014f, 0.022f), white = f(0.975f, 0.955f, 1f))

    val SOFT_DAWN = Grade("Soft Dawn",
        curve = density(134, 269, 555, 790, 909), sat = .78f, split = .93f,
        shadows = t(270, 0.036f), mids = t(15, 0.024f), highs = t(60, 0.032f),
        bands = listOf(band(40, 55, 35, 0.35f, 1.15f, 0.03f), band(110, 50, sat = 0.70f, light = 0.03f),
            band(150, 55, 185, 0.5f, 0.60f), band(260, 70, 275, 0.45f, 0.95f, 0.06f)),
        black = f(0.085f, 0.080f, 0.110f), white = f(1f, 0.970f, 0.945f))

    val INDUSTRIAL_DUST = Grade("Industrial Dust",
        curve = density(89, 184, 460, 758, 899), sat = .65f, split = .94f,
        shadows = t(65, 0.016f), mids = t(105, 0.032f), highs = t(95, 0.034f),
        bands = listOf(band(30, 45, 45, 0.5f, 1.30f, -0.04f), band(65, 40, 50, 0.5f, 1.20f, -0.03f),
            band(140, 70, 150, 0.4f, 0.90f, -0.04f), band(255, 90, 195, 0.6f, 0.55f)),
        black = f(0.004f, 0.002f, 0f), white = f(0.945f, 0.930f, 0.865f))

    val ATLANTIC_FADE = Grade("Atlantic Fade",
        curve = density(113, 212, 464, 731, 892), sat = .72f, split = .94f,
        shadows = t(248, 0.052f), mids = t(165, 0.028f), highs = t(85, 0.040f),
        bands = listOf(band(255, 75, 245, 0.4f, 1.10f, -0.04f), band(140, 65, 170, 0.55f, 0.85f),
            band(30, 45, sat = 0.85f), band(65, 40, sat = 1.10f)),
        black = f(0.040f, 0.055f, 0.075f), white = f(0.975f, 0.955f, 0.900f))

    val EMBER_NIGHT = Grade("Ember Night",
        curve = density(73, 163, 417, 769, 932), sat = 1.02f, split = .64f,
        shadows = t(40, 0.030f), mids = t(55, 0.064f), highs = t(48, 0.078f),
        bands = listOf(band(40, 60, 40, 0.5f, 1.38f), band(105, 55, 68, 0.75f, 1.05f, -0.03f),
            band(150, 60, 90, 0.6f, 0.45f, -0.06f), band(255, 95, sat = 0.22f, light = -0.07f), band(330, 55, 25, 0.7f, 0.9f)),
        black = f(0.022f, 0.008f, 0.002f), white = f(1f, 0.925f, 0.820f))

    val JAPAN_STREET = Grade("Japan Street",
        curve = density(74, 171, 450, 799, 943), sat = .97f, split = .72f,
        shadows = t(222, 0.076f), mids = t(175, 0.022f), highs = t(345, 0.055f),
        bands = listOf(band(25, 48, 22, 0.4f, 1.45f), band(335, 70, 348, 0.3f, 1.45f, 0.02f),
            band(100, 50, sat = 0.62f), band(145, 55, 175, 0.6f, 0.75f), band(250, 80, 232, 0.4f, 1.20f, -0.02f)),
        black = f(0f, 0.006f, 0.016f), white = f(1f, 0.965f, 0.990f))

    // ---------------------------------------------------------------- segunda coleção

    val DIA_DE_FLORES = Grade("Dia de Flores",
        curve = density(114, 260, 553, 797, 923), sat = 1.06f, split = 1.05f,
        shadows = t(250, 0.030f), mids = t(350, 0.018f), highs = t(80, 0.032f),
        bands = listOf(band(10, 50, 0, 0.4f, 1.12f, 0.04f), band(325, 60, 315, 0.35f, 1.15f, 0.05f),
            band(135, 60, 145, 0.5f, 1.12f, 0.04f), band(255, 70, 280, 0.35f, 0.80f, 0.04f), band(60, 35, sat = 0.92f)),
        black = f(0.055f, 0.062f, 0.080f), white = f(1f, 0.975f, 0.935f))

    val GOIABADA = Grade("Doce de Goiabada",
        curve = density(102, 217, 513, 805, 932), sat = .98f, split = .89f,
        shadows = t(45, 0.034f), mids = t(30, 0.044f), highs = t(75, 0.046f),
        bands = listOf(band(28, 50, 25, 0.4f, 1.18f), band(60, 40, 40, 0.55f, 1.05f),
            band(105, 50, 75, 0.55f, 0.75f), band(150, 60, 110, 0.5f, 0.55f),
            band(255, 90, sat = 0.45f), band(330, 60, 5, 0.55f, 0.95f)),
        black = f(0.060f, 0.028f, 0.022f), white = f(1f, 0.945f, 0.885f))

    val CHOCOLATE = Grade("Chocolate",
        curve = density(81, 178, 438, 735, 887), sat = .80f, split = .75f,
        shadows = t(112, 0.028f), mids = t(55, 0.052f), highs = t(75, 0.050f),
        bands = listOf(band(30, 45, 42, 0.5f, 1.08f, -0.04f), band(65, 45, 55, 0.4f, 1.20f, -0.04f),
            band(105, 45, 80, 0.55f, 0.85f, -0.03f), band(145, 60, 110, 0.6f, 0.60f, -0.05f),
            band(255, 90, sat = 0.35f, light = -0.03f), band(330, 55, 25, 0.5f, 0.55f)),
        black = f(0.016f, 0.015f, 0.004f), white = f(1f, 0.935f, 0.830f))

    val VERDE_MENTA = Grade("Verde Menta",
        curve = density(103, 232, 536, 816, 935), sat = .99f, split = .91f,
        shadows = t(235, 0.032f), mids = t(175, 0.040f), highs = t(185, 0.024f),
        bands = listOf(band(140, 70, 168, 0.55f, 1.05f, 0.05f), band(200, 55, 185, 0.4f, 1.15f, 0.04f),
            band(105, 40, 125, 0.4f, 0.80f), band(260, 65, 230, 0.4f, 0.95f, 0.03f), band(48, 40, sat = 1.18f, light = 0.03f)),
        black = f(0.030f, 0.048f, 0.062f), white = f(0.965f, 0.995f, 1f))

    val RUSH_HOUR = Grade("Rush Hour",
        curve = density(64, 156, 490, 841, 958), sat = .99f, split = .71f,
        shadows = t(220, 0.062f), mids = t(78, 0.040f), highs = t(90, 0.040f),
        bands = listOf(band(55, 55, 50, 0.45f, 1.35f), band(105, 45, 92, 0.45f, 1.10f, -0.04f),
            band(28, 35, sat = 1.25f), band(150, 60, 120, 0.4f, 0.55f), band(255, 80, 230, 0.5f, 0.70f),
            band(330, 55, sat = 0.45f)),
        black = f(0f, 0.004f, 0.008f), white = f(1f, 0.985f, 0.935f))

    val LOST_IN_WOODS = Grade("Lost in Woods",
        curve = density(92, 187, 428, 700, 876), sat = .79f, split = .87f,
        shadows = t(240, 0.038f), mids = t(125, 0.032f), highs = t(88, 0.045f),
        bands = listOf(band(142, 65, 132, 0.5f, 1.10f, -0.07f), band(105, 45, 118, 0.5f, 1.0f, -0.04f),
            band(60, 40, 68, 0.35f, 0.90f, -0.03f), band(255, 80, 225, 0.4f, 0.65f, -0.03f),
            band(330, 60, sat = 0.50f)),
        black = f(0.012f, 0.024f, 0.032f), white = f(0.985f, 0.955f, 0.870f))

    val WINTERS_DAY = Grade("Winter’s Day",
        curve = density(122, 246, 529, 782, 923), sat = .52f, split = .98f,
        shadows = t(310, 0.020f), mids = t(250, 0.030f), highs = t(240, 0.022f),
        bands = listOf(band(255, 75, 250, 0.3f, 1.30f), band(60, 45, sat = 0.95f),
            band(140, 70, 195, 0.5f, 0.60f), band(105, 45, sat = 0.50f)),
        black = f(0.050f, 0.056f, 0.078f), white = f(0.945f, 0.968f, 1f))

    val GIRASSOIS = Grade("Girassóis Mágicos",
        curve = density(80, 195, 524, 823, 943), sat = 1.04f, split = .81f,
        shadows = t(142, 0.038f), mids = t(88, 0.034f), highs = t(95, 0.052f),
        bands = listOf(band(100, 55, 92, 0.45f, 1.45f, 0.04f), band(60, 40, 68, 0.3f, 1.10f, 0.02f),
            band(145, 55, 138, 0.4f, 1.18f), band(255, 85, 235, 0.3f, 0.75f), band(330, 55, sat = 0.75f)),
        black = f(0.004f, 0.014f, 0.004f), white = f(1f, 0.975f, 0.890f))

    val NOSTALGIC = Grade("Nostalgic Feeling",
        curve = density(132, 223, 475, 724, 875), sat = .55f, split = .82f,
        shadows = t(55, 0.040f), mids = t(72, 0.044f), highs = t(92, 0.042f),
        bands = listOf(band(15, 50, 10, 0.35f, 1.30f), band(60, 45, sat = 1.10f),
            band(145, 65, 110, 0.55f, 0.65f), band(255, 90, sat = 0.50f), band(340, 55, 5, 0.4f, 1.10f)),
        black = f(0.090f, 0.062f, 0.045f), white = f(0.985f, 0.950f, 0.875f))

    val ETERNAL_SUNSHINE = Grade("Eternal Sunshine",
        curve = density(137, 278, 566, 814, 925), sat = .79f, split = .92f,
        shadows = t(245, 0.038f), mids = t(195, 0.024f), highs = t(45, 0.032f),
        bands = listOf(band(255, 70, 240, 0.35f, 1.10f, 0.07f), band(145, 65, 180, 0.55f, 0.90f, 0.05f),
            band(40, 50, 38, 0.3f, 1.15f, 0.03f), band(105, 45, sat = 0.65f), band(340, 60, 10, 0.35f, 1.0f, 0.03f)),
        black = f(0.065f, 0.085f, 0.120f), white = f(1f, 0.980f, 0.975f))

    // ---------------------------------------------------------------- terceira coleção

    val MIDNIGHT_MARKET = Grade("Midnight Market",
        curve = density(74, 168, 451, 800, 940), sat = .97f, split = .72f,
        shadows = t(235, 0.050f), mids = t(120, 0.020f), highs = t(72, 0.070f),
        bands = listOf(band(55, 55, 55, 0.35f, 1.38f), band(100, 50, 85, 0.5f, 1.15f, -0.03f),
            band(145, 60, 118, 0.6f, 0.75f, -0.04f), band(255, 80, 245, 0.35f, 0.60f), band(330, 60, sat = 0.55f)),
        black = f(0f, 0.008f, 0.014f), white = f(1f, 0.950f, 0.840f))

    val SOFT_CONCRETE = Grade("Soft Concrete",
        curve = density(113, 207, 457, 713, 878), sat = .47f, split = 1.05f,
        shadows = t(240, 0.022f), mids = t(205, 0.016f), highs = t(160, 0.010f),
        bands = listOf(band(140, 70, 160, 0.4f, 0.90f), band(255, 75, 245, 0.3f, 1.20f),
            band(55, 45, sat = 1.15f), band(330, 60, sat = 0.70f)),
        black = f(0.048f, 0.060f, 0.068f), white = f(0.965f, 0.975f, 0.975f))

    val AMBER_HAZE = Grade("Amber Haze",
        curve = density(123, 249, 534, 803, 923), sat = .77f, split = .59f,
        shadows = t(58, 0.052f), mids = t(70, 0.085f), highs = t(80, 0.070f),
        bands = listOf(band(100, 55, 75, 0.55f, 1.05f), band(145, 65, 95, 0.65f, 0.65f),
            band(255, 100, sat = 0.25f), band(330, 65, 40, 0.5f, 0.60f)),
        black = f(0.095f, 0.052f, 0.020f), white = f(1f, 0.925f, 0.790f))

    val COLD_HARBOR = Grade("Cold Harbor",
        curve = density(79, 182, 443, 767, 917), sat = .70f, split = .75f,
        shadows = t(240, 0.068f), mids = t(215, 0.018f), highs = t(160, 0.030f),
        bands = listOf(band(255, 75, 245, 0.35f, 1.30f, -0.04f), band(200, 55, 210, 0.3f, 1.25f),
            band(140, 65, 175, 0.55f, 0.70f), band(100, 45, sat = 0.55f), band(50, 45, sat = 1.05f)),
        black = f(0f, 0.016f, 0.032f), white = f(0.935f, 0.980f, 0.960f))

    val PEACH_MILK = Grade("Peach Milk",
        curve = density(152, 297, 575, 822, 938), sat = .78f, split = .87f,
        shadows = t(305, 0.030f), mids = t(40, 0.036f), highs = t(90, 0.034f),
        bands = listOf(band(35, 55, 45, 0.4f, 1.18f, 0.04f), band(105, 50, 95, 0.3f, 0.85f, 0.03f),
            band(145, 60, 120, 0.4f, 0.55f, 0.04f), band(260, 75, 295, 0.5f, 0.80f, 0.07f)),
        black = f(0.110f, 0.085f, 0.105f), white = f(1f, 0.975f, 0.920f))

    val RUST_AND_FOG = Grade("Rust & Fog",
        curve = density(95, 199, 451, 719, 875), sat = .67f, split = .97f,
        shadows = t(50, 0.026f), mids = t(48, 0.024f), highs = t(235, 0.022f),
        bands = listOf(band(45, 55, 45, 0.5f, 1.60f, -0.04f), band(100, 55, 65, 0.65f, 0.90f, -0.04f),
            band(145, 65, 110, 0.4f, 0.35f), band(255, 90, sat = 0.40f)),
        black = f(0.012f, 0.004f, 0f), white = f(0.955f, 0.965f, 0.975f))

    val ELECTRIC_ORCHID = Grade("Electric Orchid",
        curve = density(77, 180, 469, 808, 950), sat = .93f, split = .67f,
        shadows = t(198, 0.085f), mids = t(290, 0.014f), highs = t(325, 0.075f),
        bands = listOf(band(325, 70, 325, 0.3f, 1.55f), band(285, 60, 305, 0.4f, 1.40f),
            band(200, 60, 198, 0.3f, 1.45f), band(145, 55, 185, 0.55f, 1.0f),
            band(100, 50, sat = 0.45f), band(40, 40, 20, 0.3f, 1.05f)),
        black = f(0f, 0.012f, 0.024f), white = f(1f, 0.955f, 1f))

    val ROCK_N_ROLL = Grade("Rock 'n' roll",
        curve = density(61, 152, 479, 847, 959), sat = .86f, split = .73f,
        shadows = t(155, 0.028f), mids = t(55, 0.042f), highs = t(95, 0.038f),
        bands = listOf(band(28, 45, 32, 0.4f, 1.50f, -0.05f), band(60, 40, 48, 0.4f, 1.25f, -0.02f),
            band(105, 45, 92, 0.4f, 0.72f), band(145, 60, 125, 0.4f, 0.50f, -0.04f),
            band(255, 85, 225, 0.4f, 0.38f), band(330, 55, 10, 0.45f, 0.70f)),
        black = f(0f, 0.002f, 0f), white = f(1f, 0.975f, 0.905f))

    // ---------------------------------------------------------------- coleção "color grading"
    // curve = pares entrada/saída em L (OKLab); o pivô (~0.55 L = ~45 IRE) fica no lugar.

    val ARDOSIA = Grade("Ardósia",
        curve = f(0f,0f, .12f,.108f, .28f,.262f, .55f,.550f, .75f,.758f, .90f,.892f, 1f,.982f),
        sat = .91f, split = .90f,
        shadows = t(245, 0.022f), mids = t(225, 0.011f), highs = t(215, 0.006f),
        bands = listOf(band(260, 75, 242, 0.30f, 0.76f), band(142, 70, 120, 0.50f, 0.72f, -0.02f),
            band(105, 45, sat = 0.88f), band(50, 45, sat = 0.95f)),
        black = f(0.004f, 0.010f, 0.020f))

    val BRASA_FRIA = Grade("Brasa Fria",
        curve = f(0f,0f, .12f,.078f, .28f,.230f, .55f,.550f, .75f,.775f, .90f,.895f, 1f,.962f),
        sat = .70f, split = 1.15f,
        shadows = t(228, 0.058f), mids = t(215, 0.016f), highs = t(220, 0.014f),
        bands = listOf(band(40, 45, 36, 0.25f, 2.30f), band(70, 30, 58, 0.30f, 1.65f),
            band(250, 90, 232, 0.55f, 0.95f, -0.03f), band(142, 70, 185, 0.50f, 0.55f, -0.02f)),
        black = f(0f, 0.008f, 0.018f))

    val PELICULA_35 = Grade("Película 35",
        curve = f(0f,.012f, .12f,.142f, .28f,.275f, .55f,.552f, .75f,.760f, .90f,.886f, 1f,.972f),
        sat = 1.06f, split = .70f,
        shadows = t(60, 0.012f), mids = t(58, 0.018f), highs = t(78, 0.022f),
        bands = listOf(band(28, 40, 33, 0.30f, 1.08f), band(60, 35, 55, 0.35f, 1.09f),
            band(105, 45, 85, 0.40f, 1.0f), band(142, 60, 128, 0.35f, 0.84f), band(255, 80, 232, 0.25f, 0.88f)),
        black = f(0.035f, 0.028f, 0.022f), white = f(1f, 0.975f, 0.930f))

    val VIGILIA_AZUL = Grade("Vigília Azul",
        curve = f(0f,0f, .12f,.100f, .28f,.252f, .55f,.545f, .75f,.757f, .90f,.900f, 1f,.985f),
        sat = .92f, split = 1.0f,
        shadows = t(245, 0.034f), mids = t(245, 0.015f), highs = t(230, 0.012f),
        bands = listOf(band(260, 75, 255, 0.20f, 0.96f, -0.03f), band(142, 70, 185, 0.30f, 0.70f),
            band(105, 45, 125, 0.30f, 0.82f), band(50, 45, sat = 0.95f)),
        black = f(0.006f, 0.012f, 0.026f), white = f(0.965f, 0.985f, 1f))

    val GRANDE_ESTREIA = Grade("Grande Estreia",
        curve = f(0f,0f, .12f,.088f, .28f,.245f, .55f,.565f, .75f,.792f, .90f,.925f, 1f,.992f),
        sat = .95f, split = 1.05f,
        shadows = t(210, 0.064f), mids = t(205, 0.008f), highs = t(68, 0.040f),
        bands = listOf(band(45, 45, 48, 0.45f, 1.90f), band(80, 35, 62, 0.45f, 1.35f),
            band(250, 85, 212, 0.65f, 1.12f, -0.02f), band(142, 70, 182, 0.42f, 0.62f)),
        black = f(0f, 0.008f, 0.014f))
}
