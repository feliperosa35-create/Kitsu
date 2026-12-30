package com.example.procam

import android.content.Context
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * LUT 3D pronta para a GPU: faixa RGBA de (size*size) x size pixels; pixel (b*size + r, g).
 *
 * [half]: a mesma tabela em half-float (RGBA16F, 4 shorts por pixel), quando a fonte tem mais que 8 bits (um .cube importado).
 * A GPU com OpenGL ES 3 sobe esta em vez de [rgba] e a LUT deixa de quantizar sombras e ombros (banding). Nulo = só 8 bits.
 * [linear]: a LUT espera luz linear (cabeçalho "# kitsu:space=linear"). O padrão é display (Rec.709/sRGB), como a maioria dos .cube de look.
 */
class Lut(val name: String, val size: Int, val rgba: ByteArray, val half: ShortArray? = null, val linear: Boolean = false)

/** A LUT stores normalized, finite positive half floats. Convert without depending on Android. */
internal fun Lut.channel(i: Int): Float {
    val h = half?.get(i)?.toInt()?.and(0x7fff) ?: return (rgba[i].toInt() and 255)/255f
    return if (h < 1024) h / 16777216f else Float.fromBits((h shl 13) + (112 shl 23))
}

/** Only used when making small thumbnails or fitting a driver's atlas limit. */
internal fun Lut.reduced(edge: Int): Lut {
    if (size <= edge) return this
    val rgb = FloatArray(size*size*size*3)
    var j = 0
    for (b in 0 until size) for (g in 0 until size) for (r in 0 until size) {
        val i = ((g*size+b)*size+r)*4
        for (k in 0..2) rgb[j++] = channel(i+k)
    }
    val small = CubeParser.fromSamples(name,size,rgb,edge)
    return Lut(name,edge,small.rgba,small.half,linear)
}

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
    const val MAX_SIZE = 49
    const val MAX_INPUT_SIZE = 65
    const val MAX_BYTES = 16 * 1024 * 1024
    const val MAX_LINE_BYTES = 4096

    internal fun checkBytes(bytes: Long) {
        require(bytes <= MAX_BYTES) { "LUT acima do limite de 16 MiB" }
    }

    /** Read at most the budget plus one sentinel byte, including comments and BOM.
     * No readLine() allocation is allowed before the per-line bound has been checked. */
    internal fun read(name: String, input: InputStream, copy: OutputStream? = null): Lut =
        parse(name, sequence {
            val buffer = ByteArray(8192)
            val line = ByteArray(MAX_LINE_BYTES)
            var length = 0
            var total = 0
            while (true) {
                val count = input.read(buffer, 0, minOf(buffer.size, MAX_BYTES-total+1))
                if (count < 0) break
                require(count > 0) { "falha de leitura" }
                total += count
                checkBytes(total.toLong())
                copy?.write(buffer,0,count)
                for (i in 0 until count) {
                    when (val b = buffer[i]) {
                        10.toByte(), 13.toByte() -> {
                            if (length > 0) yield(String(line,0,length,Charsets.UTF_8))
                            length = 0
                        }
                        else -> {
                            require(length < line.size) { "linha da LUT acima de 4096 bytes" }
                            line[length++] = b
                        }
                    }
                }
            }
            if (length > 0) yield(String(line,0,length,Charsets.UTF_8))
        })

    private fun number(s: String): Float {
        val value = s.toFloatOrNull()
        require(value != null && value.isFinite() && kotlin.math.abs(value) <= 1e15f) { "valor inválido na LUT" }
        return value
    }

    // separa por espaços/tabs sem Regex (um arquivo de 33^3 tem 36 mil linhas)
    private fun tok(s: String): List<String> {
        val t = java.util.StringTokenizer(s)
        val l = ArrayList<String>(4)
        while (t.hasMoreTokens()) {
            require(l.size < 4) { "linha com campos extras" }
            val token = t.nextToken()
            require(token.length <= 64) { "campo longo demais na LUT" }
            l.add(token)
        }
        return l
    }

    fun parse(name: String, lines: Sequence<String>): Lut {
        var n = 0
        var dmin = floatArrayOf(0f, 0f, 0f)
        var dmax = floatArrayOf(1f, 1f, 1f)
        var data: FloatArray? = null
        var cnt = 0
        // LUT 1D (curva por canal): vira uma LUT 3D de 49 pontos, para valer no mesmo caminho da GPU
        var n1 = 0
        var d1: FloatArray? = null
        var cnt1 = 0
        var linear = false
        var range1: Pair<FloatArray,FloatArray>? = null
        var range3: Pair<FloatArray,FloatArray>? = null
        fun range(p:List<String>):Pair<FloatArray,FloatArray> {
            require(p.size == 3) { "faixa de entrada inválida" }
            val lo=number(p[1]); val hi=number(p[2])
            require(lo.isFinite() && hi.isFinite() && hi>lo) { "faixa de entrada inválida" }
            return FloatArray(3){lo} to FloatArray(3){hi}
        }
        val headers = HashSet<String>()
        for (raw in lines) {
            require(raw.length <= MAX_LINE_BYTES) { "linha longa demais" }
            val line = raw.removePrefix("\uFEFF").trim()
            if (line.isEmpty()) continue
            if (line[0] == '#') {
                // contrato de espaço de cor: sem marca = display (Rec.709/sRGB)
                if (line.contains("kitsu:space=linear", ignoreCase = true)) linear = true
                continue
            }
            if (line[0].isLetter()) {
                if (line.substringBefore(' ').substringBefore('\t').equals("TITLE",ignoreCase = true)) continue
                val p = tok(line.substringBefore('#'))
                val h = p[0].uppercase()
                require(cnt == 0 && headers.add(h)) { "cabeçalho duplicado ou fora de ordem" }
                when (h) {
                    "LUT_1D_SIZE" -> {
                        require(p.size==2 && d1==null && cnt==0) { "LUT_1D_SIZE duplicado ou fora de ordem" }
                        n1 = p.getOrNull(1)?.toIntOrNull() ?: throw IllegalArgumentException("LUT_1D_SIZE inválido")
                        if (n1 < 2 || n1 > 65536) throw IllegalArgumentException("tamanho de LUT fora do esperado ($n1)")
                        d1 = FloatArray(n1 * 3)
                    }
                    "LUT_3D_SIZE" -> {
                        require(p.size==2 && data==null) { "LUT_3D_SIZE duplicado" }
                        n = p.getOrNull(1)?.toIntOrNull() ?: throw IllegalArgumentException("LUT_3D_SIZE inválido")
                        require(n in 2..MAX_INPUT_SIZE) { "a LUT 3D precisa ter de 2 a 65 pontos por eixo" }
                        data = FloatArray(n * n * n * 3)
                    }
                    "DOMAIN_MIN" -> { require(p.size == 4); dmin = FloatArray(3) { number(p[it+1]) } }
                    "DOMAIN_MAX" -> { require(p.size == 4); dmax = FloatArray(3) { number(p[it+1]) } }
                    "LUT_1D_INPUT_RANGE" -> range1 = range(p)
                    "LUT_3D_INPUT_RANGE" -> range3 = range(p)
                    else -> throw IllegalArgumentException("cabeçalho ou número inválido na LUT")
                }
                continue
            }
            val p = tok(line.substringBefore('#'))
            require(p.size == 3) { "esperava três canais RGB" }
            // Resolve-style combined .cube: the first n1 rows are the shaper,
            // followed by the n^3 RGB entries, even when both headers precede data.
            val one = d1
            if (one != null && cnt1 < n1) {
                for (k in 0 until 3) one[cnt1*3+k]=number(p[k])
                cnt1++
            } else {
                val d=data ?: throw IllegalArgumentException("dados extras ou faltou LUT_3D_SIZE")
                require(cnt < n*n*n) { "linhas extras na LUT" }
                for (k in 0 until 3) d[cnt*3+k]=number(p[k])
                cnt++
            }
        }
        require((0..2).all { dmin[it].isFinite() && dmax[it].isFinite() && dmax[it]>dmin[it] }) { "domínio inválido" }
        val one=d1
        require((range1==null || one!=null) && (range3==null || data!=null)) { "faixa sem LUT correspondente" }
        if(one!=null) require(cnt1==n1) { "shaper incompleto ($cnt1 de $n1 linhas)" }
        val d=data
        if(one!=null && d==null) {
            val (lo,hi)=range1 ?: (dmin to dmax)
            return pack(name,MAX_SIZE,expand1d(n1,one,lo,hi),linear)
        }
        require(d!=null) { "arquivo sem LUT 3D" }
        require(cnt==n*n*n) { "arquivo incompleto ($cnt de ${n*n*n} linhas)" }
        if(one!=null) {
            // OCIO-inspired composition of a 1D shaper and a 3D color transform,
            // implemented here in Kotlin. No intermediate 8-bit quantization.
            val (lo1,hi1)=range1 ?: (dmin to dmax)
            val (lo3,hi3)=range3 ?: (FloatArray(3) to FloatArray(3){1f})
            return pack(name,MAX_SIZE,compose(n1,one,n,d,lo1,hi1,lo3,hi3),linear)
        }
        val (lo,hi)=range3 ?: (dmin to dmax)
        if(lo.all{it==0f} && hi.all{it==1f}) return pack(name,n,d,linear)
        return pack(name,MAX_SIZE,compose(0,null,n,d,lo,hi,lo,hi),linear)
    }

    /** Compose shaper then cube at the output grid nodes, retaining float precision
     * until pack(). The cube operates in its own input range, not the shaper range. */
    private fun compose(n1:Int, shaper:FloatArray?, n:Int, cube:FloatArray,
                        lo1:FloatArray,hi1:FloatArray,lo3:FloatArray,hi3:FloatArray):FloatArray {
        val m=MAX_SIZE
        val out=FloatArray(m*m*m*3)
        // Precompute coordinates of each channel's shaper at the final grid nodes.
        val coords=Array(3) { k -> FloatArray(m) { j ->
            if (shaper == null) return@FloatArray inDomain(j/(m-1f),lo3[k],hi3[k])*(n-1)
            val p=inDomain(j/(m-1f),lo1[k],hi1[k])*(n1-1)
            val i=p.toInt().coerceAtMost(n1-2)
            val f=p-i
            val shaped=shaper[i*3+k]*(1-f)+shaper[(i+1)*3+k]*f
            inDomain(shaped,lo3[k],hi3[k])*(n-1)
        } }
        var off = 0
        for (b in 0 until m) for (g in 0 until m) for (r in 0 until m) {
            tetrahedral(cube,n,coords[0][r],coords[1][g],coords[2][b],out,off)
            off += 3
        }
        return out
    }

    /** Equal fraction ordering and corner selection to FilmShader.applyLut.
     * Input is red-fastest RGB, atlas packing happens after interpolation. */
    private fun tetrahedral(src: FloatArray, n: Int, r: Float, g: Float, b: Float,
                            out: FloatArray, offset: Int) {
        val x = r.toInt().coerceIn(0,n-2)
        val y = g.toInt().coerceIn(0,n-2)
        val z = b.toInt().coerceIn(0,n-2)
        val index = ((z*n+y)*n+x)*3
        var a = (r-x).coerceIn(0f,1f)
        var d = (g-y).coerceIn(0f,1f)
        var c = (b-z).coerceIn(0f,1f)
        var sa = 3
        var sd = 3*n
        var sc = 3*n*n
        if (a < d) { val v=a; a=d; d=v; val t=sa; sa=sd; sd=t }
        if (d < c) { val v=d; d=c; c=v; val t=sd; sd=sc; sc=t }
        if (a < d) { val v=a; a=d; d=v; val t=sa; sa=sd; sd=t }
        for (k in 0..2) {
            val i = index+k
            out[offset+k] = (1-a)*src[i] + (a-d)*src[i+sa] + (d-c)*src[i+sa+sd] + c*src[i+sa+sd+sc]
        }
    }

    /** Posição (0..1) de uma entrada 0..1 dentro do domínio declarado no arquivo. */
    private fun inDomain(x: Float, lo: Float, hi: Float): Float =
        if (hi == lo) x else ((x - lo) / (hi - lo)).coerceIn(0f, 1f)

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

    /** Tabela compilada incluída no catálogo: mesmo empacotamento e FP16 da importação .cube. */
    internal fun fromSamples(name: String, n: Int, samples: FloatArray, size: Int): Lut {
        require(n in 2..MAX_SIZE && size in 2..MAX_SIZE && samples.size == n * n * n * 3)
        return pack(name, n, samples, targetSize = size)
    }

    /** Reduz para no máximo [MAX_SIZE] (interpolação tetraédrica) e monta a faixa RGBA. */
    private fun pack(name: String, n: Int, src: FloatArray, linear: Boolean = false,
                     targetSize: Int = minOf(n, MAX_SIZE)): Lut {
        val m = targetSize
        val out = ByteArray(m * m * m * 4)
        val half = ShortArray(m * m * m * 4)
        val one = toHalfBits(1f)
        val rgb = FloatArray(3)

        fun at(r: Int, g: Int, b: Int, k: Int) = src[((b * n + g) * n + r) * 3 + k]

        val scale = if (m == n) 1f else (n - 1).toFloat() / (m - 1)
        for (b in 0 until m) for (g in 0 until m) for (r in 0 until m) {
            if (m == n) { for (k in 0 until 3) rgb[k] = at(r, g, b, k) } else tetrahedral(src,n,r * scale,g * scale,b * scale,rgb,0)
            val o = (g * (m * m) + (b * m + r)) * 4
            for (k in 0 until 3) {
                val v = rgb[k].coerceIn(0f, 1f)
                require(v.isFinite()) { "resultado de LUT inválido" }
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
    private fun dir(ctx: Context): File = File(ctx.filesDir, "luts").also { it.mkdirs() }
    private fun safe(name: String): String = name.replace(Regex("[^\\p{L}\\p{N} _.-]"), "_").trim().take(40).ifEmpty { "LUT" }

    private fun readFile(f: File): Lut {
        CubeParser.checkBytes(f.length())
        return f.inputStream().use { CubeParser.read(f.nameWithoutExtension,it) }
    }

    // These calls run on the panel's serial worker. Only thumbnails remain in the list.
    fun load(ctx: Context, selected: String?): Lut? {
        val list = ArrayList<Lut>()
        var active: Lut? = null
        dir(ctx).listFiles { f -> f.name.endsWith(".cube") }?.sortedBy { it.name }?.forEach { file ->
            try {
                val lut = readFile(file)
                if(lut.name == selected) active = lut
                list.add(lut.reduced(9))
            } catch (_: Exception) { /* Invalid legacy file. Leave the original intact. */ }
        }
        synchronized(items) { items.clear(); items.addAll(list) }
        return active
    }

    fun open(ctx: Context, name: String): Lut = readFile(File(dir(ctx), safe(name)+".cube"))

    fun import(ctx: Context, displayName: String, input: InputStream): Lut =
        importInto(dir(ctx),displayName,input)

    internal fun importInto(folder: File, displayName: String, input: InputStream): Lut =
        stage(folder,displayName) { tmp, name ->
            tmp.outputStream().buffered().use { out -> CubeParser.read(name,input,out) }
        }

    internal fun save(ctx: Context, name: String, base: Lut, recipe: ApplyRecipe): Lut =
        stage(dir(ctx),name+".cube") { tmp, title ->
            tmp.bufferedWriter().use { recipe.write(base,title,it) }
            readFile(tmp).let { Lut(title,it.size,it.rgba,it.half,it.linear) }
        }

    private fun stage(folder: File, displayName: String, prepare: (File,String) -> Lut): Lut {
        val name = safe(displayName.substringBeforeLast('.', displayName))
        val tmp = File.createTempFile("cube-", ".part", folder)
        try {
            val lut = prepare(tmp,name)
            val thumbnail = lut.reduced(9)
            val destination = File(folder, "$name.cube")
            synchronized(items) {
                Files.move(tmp.toPath(),destination.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
                items.removeAll { it.name == name }
                items.add(thumbnail)
                items.sortBy { it.name }
            }
            return lut
        } finally {
            tmp.delete()
        }
    }

    fun remove(ctx: Context, name: String) {
        synchronized(items) {
            File(dir(ctx), safe(name)+".cube").delete()
            items.removeAll { it.name == name }
        }
    }
}
