package com.example.procam

import android.content.Context
import java.io.File
import java.io.InputStream

/**
 * LUT 3D pronta para a GPU: faixa RGBA de (size*size) x size pixels; pixel (b*size + r, g).
 *
 * [half]: a mesma tabela em half-float (RGBA16F, 4 shorts por pixel), quando a fonte tem mais que 8 bits (um .cube importado).
 * A GPU com OpenGL ES 3 sobe esta em vez de [rgba] e a LUT deixa de quantizar sombras e ombros (banding). Nulo = só 8 bits.
 * [linear]: a LUT espera luz linear (cabeçalho "# kitsu:space=linear"). O padrão é display (Rec.709/sRGB), como a maioria dos .cube de look.
 */
class Lut(val name: String, val size: Int, val rgba: ByteArray, val half: ShortArray? = null, val linear: Boolean = false)

/** float -> half (IEEE 754 binária16), arredondando ao mais próximo; sem depender da API do Android. */
internal fun toHalfBits(f: Float): Short {
    val bits = java.lang.Float.floatToRawIntBits(f)
    val sign = (bits ushr 16) and 0x8000
    var exp = ((bits ushr 23) and 0xff) - 127 + 15
    var man = bits and 0x7fffff
    if (exp >= 31) return (sign or 0x7c00).toShort()
    if (exp <= 0) {
        if (exp < -10) return sign.toShort()
        man = man or 0x800000
        val shift = 14 - exp
        var h = man ushr shift
        if ((man ushr (shift - 1)) and 1 == 1) h++
        return (sign or h).toShort()
    }
    var h = sign or (exp shl 10) or (man ushr 13)
    if (man and 0x1000 != 0) h++
    return h.toShort()
}

/** Leitor de arquivos .cube (LUT 3D, o formato do DaVinci Resolve, Lightroom, Photoshop...). */
object CubeParser {
    const val MAX_SIZE = 33

    // separa por espaços/tabs sem Regex (um arquivo de 33^3 tem 36 mil linhas)
    private fun tok(s: String): List<String> {
        val t = java.util.StringTokenizer(s)
        val l = ArrayList<String>(4)
        while (t.hasMoreTokens()) l.add(t.nextToken())
        return l
    }

    fun parse(name: String, lines: Sequence<String>): Lut {
        var n = 0
        var dmin = floatArrayOf(0f, 0f, 0f)
        var dmax = floatArrayOf(1f, 1f, 1f)
        var data: FloatArray? = null
        var cnt = 0
        // LUT 1D (curva por canal): vira uma LUT 3D de 33 pontos, para valer no mesmo caminho da GPU
        var n1 = 0
        var d1: FloatArray? = null
        var cnt1 = 0
        var linear = false
        for (raw in lines) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (line[0] == '#') {
                // contrato de espaço de cor: sem marca = display (Rec.709/sRGB)
                if (line.contains("kitsu:space=linear", ignoreCase = true)) linear = true
                continue
            }
            if (line[0].isLetter()) {
                val p = tok(line)
                when (p[0].uppercase()) {
                    "LUT_1D_SIZE" -> {
                        n1 = p.getOrNull(1)?.toIntOrNull() ?: throw IllegalArgumentException("LUT_1D_SIZE inválido")
                        if (n1 < 2 || n1 > 65536) throw IllegalArgumentException("tamanho de LUT fora do esperado ($n1)")
                        d1 = FloatArray(n1 * 3)
                    }
                    "LUT_3D_SIZE" -> {
                        n = p.getOrNull(1)?.toIntOrNull() ?: throw IllegalArgumentException("LUT_3D_SIZE inválido")
                        if (n < 2 || n > 256) throw IllegalArgumentException("tamanho de LUT fora do esperado ($n)")
                        data = FloatArray(n * n * n * 3)
                    }
                    "DOMAIN_MIN" -> dmin = floatArrayOf(p[1].toFloat(), p[2].toFloat(), p[3].toFloat())
                    "DOMAIN_MAX" -> dmax = floatArrayOf(p[1].toFloat(), p[2].toFloat(), p[3].toFloat())
                }
                continue
            }
            val one = d1
            if (one != null && data == null) {
                val p1 = tok(line)
                if (p1.size < 3) continue
                if (cnt1 >= n1) break
                for (k in 0 until 3) {
                    one[cnt1 * 3 + k] = p1[k].toFloat()
                }
                cnt1++
                continue
            }
            val d = data ?: throw IllegalArgumentException("faltou a linha LUT_3D_SIZE")
            val p = tok(line)
            if (p.size < 3) continue
            if (cnt >= n * n * n) break
            for (k in 0 until 3) {
                d[cnt * 3 + k] = p[k].toFloat()
            }
            cnt++
        }
        val one = d1
        if (one != null && data == null) {
            if (cnt1 != n1) throw IllegalArgumentException("arquivo incompleto ($cnt1 de $n1 linhas)")
            return pack(name, MAX_SIZE, expand1d(n1, one, dmin, dmax), linear)
        }
        val d = data ?: throw IllegalArgumentException("arquivo sem LUT 3D")
        if (cnt != n * n * n) throw IllegalArgumentException("arquivo incompleto ($cnt de ${n * n * n} linhas)")
        if (dmin.all { it == 0f } && dmax.all { it == 1f }) return pack(name, n, d, linear)
        return pack(name, MAX_SIZE, redomain(n, d, dmin, dmax), linear)
    }

    /** Posição (0..1) de uma entrada 0..1 dentro do domínio declarado no arquivo. */
    private fun inDomain(x: Float, lo: Float, hi: Float): Float =
        if (hi == lo) x else ((x - lo) / (hi - lo)).coerceIn(0f, 1f)

    /** Reamostra uma tabela 3D com DOMAIN_MIN/MAX diferentes de 0..1 para a entrada 0..1 do app. */
    private fun redomain(n: Int, src: FloatArray, lo: FloatArray, hi: FloatArray): FloatArray {
        val m = MAX_SIZE
        val out = FloatArray(m * m * m * 3)
        var o = 0
        for (b in 0 until m) for (g in 0 until m) for (r in 0 until m) {
            val rgb = intArrayOf(r, g, b)
            val p = FloatArray(3) { inDomain(rgb[it] / (m - 1f), lo[it], hi[it]) * (n - 1) }
            val i = IntArray(3) { p[it].toInt().coerceAtMost(n - 2) }
            for (k in 0 until 3) {
                var v = 0f
                for (corner in 0..7) {
                    var w = 1f
                    val q = IntArray(3) { a -> val up = corner shr a and 1; val f = p[a] - i[a]; w *= if (up == 1) f else 1 - f; i[a] + up }
                    v += w * src[((q[2] * n + q[1]) * n + q[0]) * 3 + k]
                }
                out[o++] = v
            }
        }
        return out
    }

    /** LUT 1D (uma curva por canal, interpolação linear) -> tabela 3D de [MAX_SIZE] pontos, ordem R, G, B (R varia mais rápido). */
    private fun expand1d(n1: Int, c: FloatArray, lo: FloatArray, hi: FloatArray): FloatArray {
        val m = MAX_SIZE
        fun curve(v: Float, k: Int): Float {
            val x = inDomain(v, lo[k], hi[k]).coerceIn(0f, 1f) * (n1 - 1)
            val i = x.toInt().coerceAtMost(n1 - 2)
            val f = x - i
            return c[i * 3 + k] * (1 - f) + c[(i + 1) * 3 + k] * f
        }
        val out = FloatArray(m * m * m * 3)
        var o = 0
        for (b in 0 until m) for (g in 0 until m) for (r in 0 until m) {
            out[o++] = curve(r / (m - 1f), 0); out[o++] = curve(g / (m - 1f), 1); out[o++] = curve(b / (m - 1f), 2)
        }
        return out
    }

    /** Reduz para no máximo [MAX_SIZE] (interpolação trilinear) e monta a faixa RGBA. */
    private fun pack(name: String, n: Int, src: FloatArray, linear: Boolean = false): Lut {
        val m = if (n > MAX_SIZE) MAX_SIZE else n
        val out = ByteArray(m * m * m * 4)
        val half = ShortArray(m * m * m * 4)
        val one = toHalfBits(1f)
        val rgb = FloatArray(3)

        fun at(r: Int, g: Int, b: Int, k: Int) = src[((b * n + g) * n + r) * 3 + k]

        fun sample(rf: Float, gf: Float, bf: Float) {
            val r0 = rf.toInt().coerceIn(0, n - 1); val r1 = (r0 + 1).coerceAtMost(n - 1); val fr = rf - r0
            val g0 = gf.toInt().coerceIn(0, n - 1); val g1 = (g0 + 1).coerceAtMost(n - 1); val fg = gf - g0
            val b0 = bf.toInt().coerceIn(0, n - 1); val b1 = (b0 + 1).coerceAtMost(n - 1); val fb = bf - b0
            for (k in 0 until 3) {
                val c00 = at(r0, g0, b0, k) * (1 - fr) + at(r1, g0, b0, k) * fr
                val c10 = at(r0, g1, b0, k) * (1 - fr) + at(r1, g1, b0, k) * fr
                val c01 = at(r0, g0, b1, k) * (1 - fr) + at(r1, g0, b1, k) * fr
                val c11 = at(r0, g1, b1, k) * (1 - fr) + at(r1, g1, b1, k) * fr
                rgb[k] = (c00 * (1 - fg) + c10 * fg) * (1 - fb) + (c01 * (1 - fg) + c11 * fg) * fb
            }
        }

        val scale = if (m == n) 1f else (n - 1).toFloat() / (m - 1)
        for (b in 0 until m) for (g in 0 until m) for (r in 0 until m) {
            if (m == n) { for (k in 0 until 3) rgb[k] = at(r, g, b, k) } else sample(r * scale, g * scale, b * scale)
            val o = (g * (m * m) + (b * m + r)) * 4
            for (k in 0 until 3) {
                val v = rgb[k].coerceIn(0f, 1f)
                out[o + k] = (v * 255f + 0.5f).toInt().toByte()
                half[o + k] = toHalfBits(v)
            }
            out[o + 3] = 255.toByte()
            half[o + 3] = one
        }
        return Lut(name, m, out, half, linear)
    }
}

/** LUTs importadas: guardadas como cópia do .cube em filesDir/luts. */
object LutStore {
    private val items = ArrayList<Lut>()

    fun all(): List<Lut> = synchronized(items) { items.toList() }
    fun find(name: String?): Lut? = if (name == null) null else synchronized(items) { items.firstOrNull { it.name == name } }

    private fun dir(ctx: Context): File = File(ctx.filesDir, "luts").also { it.mkdirs() }
    private fun safe(name: String): String = name.replace(Regex("[^\\p{L}\\p{N} _.-]"), "_").trim().take(40).ifEmpty { "LUT" }

    /** Lê as LUTs salvas (rode fora da thread principal). */
    fun load(ctx: Context) {
        val list = ArrayList<Lut>()
        dir(ctx).listFiles { f -> f.name.endsWith(".cube") }?.sortedBy { it.name }?.forEach { f ->
            try {
                list.add(CubeParser.parse(f.nameWithoutExtension, f.readText().lineSequence()))
            } catch (_: Exception) {}
        }
        synchronized(items) { items.clear(); items.addAll(list) }
    }

    /** Lê um .cube, guarda a cópia e registra. Lança IllegalArgumentException com o motivo se o arquivo não servir. */
    fun import(ctx: Context, displayName: String, input: InputStream): Lut {
        val text = input.bufferedReader().readText()
        val name = safe(displayName.substringBeforeLast('.', displayName))
        val lut = CubeParser.parse(name, text.lineSequence())
        File(dir(ctx), "$name.cube").writeText(text)
        synchronized(items) { items.removeAll { it.name == name }; items.add(lut); items.sortBy { it.name } }
        return lut
    }

    fun remove(ctx: Context, name: String) {
        File(dir(ctx), "$name.cube").delete()
        synchronized(items) { items.removeAll { it.name == name } }
    }
}
