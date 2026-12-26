package com.example.procam

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Pós-processamento da selfie (modo foto), feito no JPEG já capturado:
 *  1) [stackMerge]  (opcional) empilha vários quadros alinhados, rejeitando o que se moveu (sem "fantasmas");
 *  2) [denoise]     filtro bilateral com separação de frequências:
 *                   baixa = bilateral(Y)  ->  alta = Y - baixa  ->  alta é devolvida só onde é detalhe (ganho tipo Wiener);
 *                   a crominância (onde mora o ruído colorido da câmera frontal) é filtrada à parte, em meia resolução.
 * A força do filtro acompanha o ISO lido do EXIF.
 */
object SelfieDenoise {

    private val EXIF_TAGS = arrayOf(
        ExifInterface.TAG_ORIENTATION, ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL,
        ExifInterface.TAG_DATETIME_DIGITIZED, ExifInterface.TAG_SUBSEC_TIME, ExifInterface.TAG_SUBSEC_TIME_ORIGINAL,
        ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_F_NUMBER,
        ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, ExifInterface.TAG_EXPOSURE_BIAS_VALUE,
        ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
        ExifInterface.TAG_WHITE_BALANCE, ExifInterface.TAG_FLASH
    )

    /**
     * Ponto de entrada: 1 quadro = só filtro; vários quadros = empilha e depois filtra. Nunca lança: na falha devolve o 1º JPEG.
     * auto = mede o ruído na própria foto em vez de supor pelo ISO. grain = grão fino devolvido no fim (0..1).
     * O resultado leva no EXIF (descrição) tudo o que rodou, para conferir qualquer foto depois.
     */
    /** [bytes] = JPEG final; [mirrored] = a orientação EXIF já foi espelhada aqui (selfie), então quem salva não precisa reescrever o arquivo. */
    class Out(val bytes: ByteArray, val mirrored: Boolean, val info:String="Original")

    internal fun process(frames: List<ByteArray>, strength: Float = 1f, texture: Float = 0f, grain: Float = 0f,
                auto: Boolean = false, fmt: String = "JPEG", mirror: Boolean = false, plan: SelfiePlan = SelfiePlan()): Out {
        if (frames.isEmpty()) return Out(ByteArray(0), false)
        val first = frames[0]
        val stacked = frames.size > 1
        val iso = readIso(first)
        val off = strength <= 0.01f
        if (!stacked && off && grain <= 0.01f && !plan.active) // nada a fazer: só marca o EXIF, sem recomprimir
            return Out(stampExif(first, describe(fmt, iso, frames.size, strength, texture, grain, auto, 0f), mirror), mirror)
        return try {
            val holder=CapturePlanes()
            var bmp = (if (stacked) stackMerge(frames, noiseSigma(iso), if(plan.multi) holder else null) else null)
                ?: decode(first, 1, true)
                ?: return Out(first, false)
            var measured = 0f
            DenoiseGl.lastUsed = false
            // com empilhamento o ruído já caiu: no modo fixo filtra menos; no automático a medição já enxerga isso
            if (!off) measured = denoise(bmp, iso, strength * (if (stacked && !auto) 0.7f else 1f),
                texture, auto, if(plan.active) 0f else grain)
            else if (!plan.active && grain > 0.01f) addGrain(bmp, grain)
            val big=SelfieUpscale.bitmap(bmp,plan,iso,holder.samples)
            holder.samples=null
            if (big != null) { bmp.recycle(); bmp = big.image }
            if(plan.active && grain>0.01f) addGrain(bmp,grain)
            val out = ByteArrayOutputStream(bmp.width * bmp.height / 4)
            val width=bmp.width
            val height=bmp.height
            val info=(big?.info ?: plan.label(0,1f))+" ($width x $height)"
            check(bmp.compress(Bitmap.CompressFormat.JPEG, 95, out))
            bmp.recycle()
            val res = copyExif(first, out.toByteArray(), describe(fmt, iso, frames.size, strength, texture, grain, auto, measured) +
                " | "+info.replace("·","|"), mirror)
            Out(res, mirror,info)
        } catch (t: Throwable) {
            Unit
            Out(first, false)
        }
    }

    private fun describe(fmt: String, iso: Int, n: Int, strength: Float, texture: Float, grain: Float, auto: Boolean, measured: Float): String {
        val nr = if (strength <= 0.01f) "NR off" else
            String.format(Locale.US, "NR %d%%%s", Math.round(strength * 50f), if (auto) String.format(Locale.US, " auto(sigma=%.1f)", measured) else "")
        return String.format(Locale.US, "Kitsu | fmt %s | ISO %s | frames %d | %s | texture %d%% | grain %d%%",
            fmt, if (iso > 0) iso.toString() else "?", n, nr, Math.round(texture * 100f), Math.round(grain * 100f))
    }

    /** Escreve só os metadados (sem recomprimir a imagem). */
    private fun stampExif(jpeg: ByteArray, desc: String, flip: Boolean = false): ByteArray {
        val tmp = File.createTempFile("fs_", ".jpg")
        return try {
            tmp.writeBytes(jpeg)
            val ex = ExifInterface(tmp.absolutePath)
            ex.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, desc)
            ex.setAttribute(ExifInterface.TAG_SOFTWARE, "Kitsu")
            if (flip) flipOrientation(ex)
            ex.saveAttributes()
            tmp.readBytes()
        } catch (_: Exception) { jpeg } finally { tmp.delete() }
    }

    /** Espelha na horizontal só trocando a orientação do EXIF (não mexe nos pixels). */
    private fun flipOrientation(ex: ExifInterface) {
        val cur = ex.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        val f = when (cur) { 1, 0 -> 2; 2 -> 1; 3 -> 4; 4 -> 3; 5 -> 6; 6 -> 5; 7 -> 8; 8 -> 7; else -> cur }
        ex.setAttribute(ExifInterface.TAG_ORIENTATION, f.toString())
    }

    // ---------------------------------------------------------------- utilidades

    internal fun noiseSigma(iso: Int): Float {
        val i = if (iso <= 0) 400 else iso
        return 1.5f * sqrt(i / 100f) + 0.5f // desvio-padrão estimado do ruído (escala 0..255)
    }

    private fun readIso(b: ByteArray): Int = try {
        ExifInterface(ByteArrayInputStream(b)).getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 0)
    } catch (_: Exception) { 0 }

    private fun decode(b: ByteArray, sample: Int, mutable: Boolean): Bitmap? {
        val o = BitmapFactory.Options().apply {
            inSampleSize = sample
            inMutable = mutable
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(b, 0, b.size, o)
    }

    private fun lumaPlane(bm: Bitmap): ByteArray {
        val w = bm.width
        val h = bm.height
        val y = ByteArray(w * h)
        val row = IntArray(w)
        for (j in 0 until h) {
            bm.getPixels(row, 0, w, 0, j, w, 1)
            for (i in 0 until w) {
                val p = row[i]
                y[j * w + i] = ((((p shr 16) and 255) * 77 + ((p shr 8) and 255) * 150 + (p and 255) * 29) shr 8).toByte()
            }
        }
        return y
    }

    private fun parallel(rows: Int, body: (Int, Int) -> Unit) {
        val n = max(1, min(6, Runtime.getRuntime().availableProcessors() - 1))
        if (n == 1 || rows <= 16) { body(0, rows); return }
        // faixas pequenas pegas sob demanda: núcleos rápidos pegam mais faixas (big.LITTLE), ninguém espera o mais lento
        val band = 8
        val next = java.util.concurrent.atomic.AtomicInteger(0)
        val threads = (0 until n).map {
            Thread {
                while (true) {
                    val a = next.getAndAdd(band)
                    if (a >= rows) break
                    try { body(a, min(rows, a + band)) } catch (t: Throwable) { Unit }
                }
            }.also { it.start() }
        }
        threads.forEach { it.join() }
    }

    private fun copyExif(src: ByteArray, jpeg: ByteArray, desc: String, flip: Boolean = false): ByteArray {
        val tmp = File.createTempFile("fx_", ".jpg")
        return try {
            tmp.writeBytes(jpeg)
            val from = ExifInterface(ByteArrayInputStream(src))
            val to = ExifInterface(tmp.absolutePath)
            for (t in EXIF_TAGS) from.getAttribute(t)?.let { to.setAttribute(t, it) }
            to.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, desc)
            to.setAttribute(ExifInterface.TAG_SOFTWARE, "Kitsu")
            if (flip) flipOrientation(to)
            to.saveAttributes()
            tmp.readBytes()
        } catch (_: Exception) { jpeg } finally { tmp.delete() }
    }

    // ---------------------------------------------------------------- filtro bilateral + separação de frequências

    fun denoise(bm: Bitmap, iso: Int, strength: Float, texture: Float = 0f, auto: Boolean = false, grain: Float = 0f,
                allowGpu: Boolean = true): Float {
        // GPU (shaders) quando possível; qualquer problema cai para os laços da CPU abaixo. Força automática mede o ruído na CPU.
        if (allowGpu && !auto && DenoiseGl.tryRun(bm, iso, strength, texture, grain)) return noiseSigma(iso)
        val w = bm.width
        val h = bm.height

        // 1) planos: Y em resolução total; Cb, Cr e Y-guia em meia resolução
        val cw = (w + 1) / 2
        val ch = (h + 1) / 2
        val y0 = ByteArray(w * h)
        val sumY = FloatArray(cw * ch)
        val sumCb = FloatArray(cw * ch)
        val sumCr = FloatArray(cw * ch)
        val cnt = ByteArray(cw * ch)
        val chunk = 64
        val buf = IntArray(w * chunk)
        var ys = 0
        while (ys < h) {
            val rows = min(chunk, h - ys)
            bm.getPixels(buf, 0, w, 0, ys, w, rows)
            for (r in 0 until rows) {
                val y = ys + r
                for (x in 0 until w) {
                    val p = buf[r * w + x]
                    val rr = ((p shr 16) and 255).toFloat()
                    val gg = ((p shr 8) and 255).toFloat()
                    val bb = (p and 255).toFloat()
                    val yy = 0.299f * rr + 0.587f * gg + 0.114f * bb
                    y0[y * w + x] = (yy + 0.5f).toInt().coerceIn(0, 255).toByte()
                    val c = (y shr 1) * cw + (x shr 1)
                    sumY[c] += yy
                    sumCb[c] += 128f + 0.564f * (bb - yy)
                    sumCr[c] += 128f + 0.713f * (rr - yy)
                    cnt[c] = (cnt[c] + 1).toByte()
                }
            }
            ys += rows
        }
        for (i in 0 until cw * ch) {
            val n = cnt[i].toInt().coerceAtLeast(1).toFloat()
            sumY[i] /= n; sumCb[i] /= n; sumCr[i] /= n
        }

        // ruído de referência: modelo por ISO, ou medido na foto (limitado a 0,5x..2x do modelo para não se enganar com textura)
        val model = noiseSigma(iso)
        val snBase = if (auto) estimateLumaNoise(y0, w, h).coerceIn(0.5f * model, 2f * model) else model
        val sn = max(0.05f, snBase * strength) // proporcional à força; piso evita divisão por zero

        // 2) luminância: bilateral (espacial gaussiano x intensidade gaussiano) -> baixa; alta = original - baixa
        // raio acompanha ISO e força: força baixa = vizinhança menor, força alta = maior
        val radius = ((if (iso >= 800) 4 else 3) + (if (strength < 0.5f) -1 else if (strength > 1.5f) 1 else 0)).coerceIn(2, 5)
        val side = 2 * radius + 1
        val sigS = radius / 1.6f
        val spatial = FloatArray(side * side)
        for (dy in -radius..radius) for (dx in -radius..radius)
            spatial[(dy + radius) * side + dx + radius] = exp(-(dx * dx + dy * dy) / (2f * sigS * sigS))
        val sigR = 2.5f * sn
        val rangeLut = FloatArray(256) { d -> exp(-(d * d) / (2f * sigR * sigR)) }
        val tau2 = (1.2f * sn) * (1.2f * sn)
        val outY = y0.copyOf() // se algum trecho falhar, mantém o original (nunca fica preto)

        // Rust (se a .so estiver no APK) ou o laço em Kotlin abaixo; as contas são as mesmas
        val nativeLuma = NativeCore.luma(y0, outY, w, h, radius, spatial, rangeLut, tau2, texture)
        if (!nativeLuma) parallel(h) { ra, rb ->
            for (y in ra until rb) {
                for (x in 0 until w) {
                    val c = y0[y * w + x].toInt() and 255
                    var acc = 0f
                    var wsum = 0f
                    for (dy in -radius..radius) {
                        var yy = y + dy
                        if (yy < 0) yy = 0 else if (yy >= h) yy = h - 1
                        val base = yy * w
                        val sRow = (dy + radius) * side + radius
                        for (dx in -radius..radius) {
                            var xx = x + dx
                            if (xx < 0) xx = 0 else if (xx >= w) xx = w - 1
                            val v = y0[base + xx].toInt() and 255
                            val d = if (v > c) v - c else c - v
                            val wt = spatial[sRow + dx] * rangeLut[d]
                            acc += wt * v
                            wsum += wt
                        }
                    }
                    val low = acc / wsum
                    val high = c - low
                    // devolve a alta frequência só onde é detalhe: ruído pequeno é atenuado, borda/textura forte passa quase inteira
                    val keep = (high * high) / (high * high + tau2)
                    // textura: devolve parte do detalhe fino que o filtro removeu (0 = nada, 1 = tudo, inclusive o grão)
                    val res = low + high * (keep + texture * (1f - keep))
                    outY[y * w + x] = (res + 0.5f).toInt().coerceIn(0, 255).toByte()
                }
            }
        }

        // 3) crominância: bilateral em meia resolução, guiado pela luminância (não deixa a cor vazar nas bordas)
        val rc = if (strength < 0.5f) 2 else if (strength > 1.5f) 4 else 3
        val sideC = 2 * rc + 1
        val sigSc = rc / 1.5f
        val spC = FloatArray(sideC * sideC)
        for (dy in -rc..rc) for (dx in -rc..rc)
            spC[(dy + rc) * sideC + dx + rc] = exp(-(dx * dx + dy * dy) / (2f * sigSc * sigSc))
        val sigYg = 4f * sn + 0.5f // guia de luminância da cor: proporcional à força
        val yLut = FloatArray(256) { d -> exp(-(d * d) / (2f * sigYg * sigYg)) }
        val sigC = 6f * max(sn, 0.6f * model * strength) + 0.5f  // tolerância de cor: proporcional à força (antes tinha uma base fixa que escondia o slider)
        val cLut = FloatArray(2048) { i -> exp(-(i * 64f) / (2f * sigC * sigC)) }
        val outCb = sumCb.copyOf()
        val outCr = sumCr.copyOf()

        val nativeChroma = NativeCore.chroma(sumY, sumCb, sumCr, outCb, outCr, cw, ch, rc, spC, yLut, cLut)
        if (!nativeChroma) parallel(ch) { ra, rb ->
            for (y in ra until rb) {
                for (x in 0 until cw) {
                    val i0 = y * cw + x
                    val yc = sumY[i0]
                    val cb0 = sumCb[i0]
                    val cr0 = sumCr[i0]
                    var aCb = 0f
                    var aCr = 0f
                    var ws = 0f
                    for (dy in -rc..rc) {
                        var yy = y + dy
                        if (yy < 0) yy = 0 else if (yy >= ch) yy = ch - 1
                        for (dx in -rc..rc) {
                            var xx = x + dx
                            if (xx < 0) xx = 0 else if (xx >= cw) xx = cw - 1
                            val j = yy * cw + xx
                            val dY = abs(sumY[j] - yc).toInt().coerceAtMost(255)
                            val dCb = sumCb[j] - cb0
                            val dCr = sumCr[j] - cr0
                            val d2 = ((dCb * dCb + dCr * dCr) / 64f).toInt().coerceAtMost(2047)
                            val wt = spC[(dy + rc) * sideC + dx + rc] * yLut[dY] * cLut[d2]
                            aCb += wt * sumCb[j]
                            aCr += wt * sumCr[j]
                            ws += wt
                        }
                    }
                    outCb[i0] = aCb / ws
                    outCr[i0] = aCr / ws
                }
            }
        }

        // 4) reconstrói RGB e grava de volta no bitmap (com grão fino no mesmo passe, se pedido)
        val gAmp = if (grain > 0.01f) grain * 4f else 0f
        var gSeed = (0x2545F491 xor System.nanoTime().toInt()).let { if (it == 0) 1 else it }
        ys = 0
        while (ys < h) {
            val rows = min(chunk, h - ys)
            for (r in 0 until rows) {
                val y = ys + r
                for (x in 0 until w) {
                    val c = (y shr 1) * cw + (x shr 1)
                    val yy = (outY[y * w + x].toInt() and 255).toFloat()
                    val cb = outCb[c] - 128f
                    val cr = outCr[c] - 128f
                    var rr = (yy + 1.403f * cr + 0.5f).toInt().coerceIn(0, 255)
                    var gg = (yy - 0.344f * cb - 0.714f * cr + 0.5f).toInt().coerceIn(0, 255)
                    var bb = (yy + 1.773f * cb + 0.5f).toInt().coerceIn(0, 255)
                    if (gAmp > 0f) { // mesma conta de addGrain(), sobre o pixel já filtrado
                        gSeed = gSeed xor (gSeed shl 13); gSeed = gSeed xor (gSeed ushr 17); gSeed = gSeed xor (gSeed shl 5)
                        val u1 = (gSeed and 0xFFFF) / 32768f - 1f
                        val u2 = ((gSeed ushr 16) and 0xFFFF) / 32768f - 1f
                        gSeed = gSeed xor (gSeed shl 13); gSeed = gSeed xor (gSeed ushr 17); gSeed = gSeed xor (gSeed shl 5)
                        val u3 = (gSeed and 0xFFFF) / 32768f - 1f
                        val l = (0.299f * rr + 0.587f * gg + 0.114f * bb) / 255f
                        val add = (u1 + u2 + u3) * gAmp * (4f * l * (1f - l)).coerceIn(0.15f, 1f)
                        rr = (rr + add + 0.5f).toInt().coerceIn(0, 255)
                        gg = (gg + add + 0.5f).toInt().coerceIn(0, 255)
                        bb = (bb + add + 0.5f).toInt().coerceIn(0, 255)
                    }
                    buf[r * w + x] = (0xFF shl 24) or (rr shl 16) or (gg shl 8) or bb
                }
            }
            bm.setPixels(buf, 0, w, 0, ys, w, rows)
            ys += rows
        }
        return snBase
    }

    /** Desvio do ruído de luminância medido na própria imagem: máscara de Immerkaer em blocos esparsos; usa o percentil 20% (zonas lisas). */
    private fun estimateLumaNoise(y: ByteArray, w: Int, h: Int): Float {
        val bs = 32
        val step = 96
        val sig = ArrayList<Float>()
        var by = 1
        while (by + bs < h - 1) {
            var bx = 1
            while (bx + bs < w - 1) {
                var sum = 0L
                for (j in by until by + bs) {
                    val r0 = (j - 1) * w
                    val r1 = j * w
                    val r2 = (j + 1) * w
                    for (i in bx until bx + bs) {
                        val v = (y[r0 + i - 1].toInt() and 255) - 2 * (y[r0 + i].toInt() and 255) + (y[r0 + i + 1].toInt() and 255) -
                            2 * (y[r1 + i - 1].toInt() and 255) + 4 * (y[r1 + i].toInt() and 255) - 2 * (y[r1 + i + 1].toInt() and 255) +
                            (y[r2 + i - 1].toInt() and 255) - 2 * (y[r2 + i].toInt() and 255) + (y[r2 + i + 1].toInt() and 255)
                        sum += abs(v)
                    }
                }
                sig.add((sum.toDouble() / (bs * bs) * sqrt(PI / 2.0) / 6.0).toFloat())
                bx += step
            }
            by += step
        }
        if (sig.isEmpty()) return 2f
        sig.sort()
        return sig[(sig.size * 0.2f).toInt().coerceIn(0, sig.size - 1)]
    }

    /** Grão fino de luminância (mais nos tons médios, menos nas sombras e luzes). amount 0..1 = até ~4 níveis de desvio. */
    fun addGrain(bm: Bitmap, amount: Float) {
        val w = bm.width
        val h = bm.height
        val amp = amount * 4f
        val chunk = 64
        val buf = IntArray(w * chunk)
        var seed = (0x2545F491 xor System.nanoTime().toInt()).let { if (it == 0) 1 else it }
        var ys = 0
        while (ys < h) {
            val rows = min(chunk, h - ys)
            bm.getPixels(buf, 0, w, 0, ys, w, rows)
            for (i in 0 until w * rows) {
                seed = seed xor (seed shl 13); seed = seed xor (seed ushr 17); seed = seed xor (seed shl 5)
                val u1 = (seed and 0xFFFF) / 32768f - 1f
                val u2 = ((seed ushr 16) and 0xFFFF) / 32768f - 1f
                seed = seed xor (seed shl 13); seed = seed xor (seed ushr 17); seed = seed xor (seed shl 5)
                val u3 = (seed and 0xFFFF) / 32768f - 1f
                val p = buf[i]
                val r = (p shr 16) and 255
                val g = (p shr 8) and 255
                val b = p and 255
                val l = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
                val wgt = (4f * l * (1f - l)).coerceIn(0.15f, 1f)
                val add = (u1 + u2 + u3) * amp * wgt // soma de 3 uniformes ~ desvio 1
                val rr = (r + add + 0.5f).toInt().coerceIn(0, 255)
                val gg = (g + add + 0.5f).toInt().coerceIn(0, 255)
                val bb = (b + add + 0.5f).toInt().coerceIn(0, 255)
                buf[i] = (0xFF shl 24) or (rr shl 16) or (gg shl 8) or bb
            }
            bm.setPixels(buf, 0, w, 0, ys, w, rows)
            ys += rows
        }
    }

    // ---------------------------------------------------------------- empilhamento de quadros

    private class CapturePlanes(var samples:SrSamples?=null)

    // Guarda apenas Y dos blocos já decodificados. Não decodifica novamente os JPEGs da rajada.
    private fun collectY(src:IntArray,dst:ByteArray,at:Int,n:Int) {
        for(i in 0 until n) {
            val p=src[i]
            dst[at+i]=(((p shr 16 and 255)*77+(p shr 8 and 255)*150+(p and 255)*29) shr 8).toByte()
        }
    }
    /** Alinha os quadros ao mais nítido e faz a média, descartando pixels que mudaram (movimento). Devolve o bitmap final (mutável). */
    private fun stackMerge(frames: List<ByteArray>, sn: Float, capture:CapturePlanes?): Bitmap? {
        // luminância em meia resolução, só para estimar o deslocamento
        val lumas = ArrayList<ByteArray>()
        var hw = 0
        var hh = 0
        for (f in frames) {
            val b = decode(f, 2, false) ?: return null
            if(hw!=0 && (hw!=b.width || hh!=b.height)) { b.recycle(); return null }
            hw = b.width; hh = b.height
            lumas.add(lumaPlane(b))
            b.recycle()
        }
        // referência: quadro mais nítido (maior energia de gradiente)
        var ref = 0
        var bestSharp = -1L
        for (k in lumas.indices) {
            val p = lumas[k]
            var s = 0L
            var y = 1
            while (y < hh - 1) {
                var x = 1
                while (x < hw - 1) {
                    val i = y * hw + x
                    val c = p[i].toInt() and 255
                    s += abs(c - (p[i + 1].toInt() and 255)) + abs(c - (p[i + hw].toInt() and 255))
                    x += 2
                }
                y += 2
            }
            if (s > bestSharp) { bestSharp = s; ref = k }
        }
        // deslocamento (em pixels de resolução total) de cada quadro em relação à referência
        val offX = IntArray(frames.size)
        val offY = IntArray(frames.size)
        val tile = 32 // lado do bloco, em pixels de meia resolução (64 px na foto final)
        val tilesX = (hw + tile - 1) / tile
        val tilesY = (hh + tile - 1) / tile
        val tOx = arrayOfNulls<IntArray>(frames.size)
        val tOy = arrayOfNulls<IntArray>(frames.size)
        for (k in frames.indices) {
            if (k == ref) continue
            val o = align(lumas[ref], lumas[k], hw, hh)
            offX[k] = o[0] * 2
            offY[k] = o[1] * 2
            // movimento local: cada bloco refina o deslocamento global em +-2 px (meia resolução)
            val ox = IntArray(tilesX * tilesY) { o[0] }
            val oy = IntArray(tilesX * tilesY) { o[1] }
            tileAlign(lumas[ref], lumas[k], hw, hh, o[0], o[1], tile, tilesX, tilesY, ox, oy)
            tOx[k] = ox
            tOy[k] = oy
        }
        lumas.clear()

        val decs = ArrayList<BitmapRegionDecoder>()
        try {
            for (f in frames) {
                @Suppress("DEPRECATION")
                decs.add(BitmapRegionDecoder.newInstance(f, 0, f.size, false))
            }
            val w = decs[ref].width
            val h = decs[ref].height
            if(decs.any { it.width!=w || it.height!=h }) return null
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val t0 = 2.5f * sn   // abaixo disso a diferença é ruído: usa o pixel com peso total
            val t1 = 5f * sn     // acima disso é movimento: ignora o pixel
            val strip = 96
            val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
            val refBuf = IntArray(w * strip)
            val margin = 6 // 2 px de refino por bloco em meia resolução = 4 px na foto final, +2 de folga
            val otherBuf = Array(frames.size) { IntArray(w * (strip + 2 * margin)) }
            val otherTop = IntArray(frames.size)
            val otherRows = IntArray(frames.size)
            val outBuf = IntArray(w * strip)
            // para o Rust: só os quadros que não são a referência, em ordem
            val oIdx = frames.indices.filter { it != ref }
            val extra=oIdx.take(3)
            if(capture!=null && extra.size>=2 && w.toLong()*h<=8_888_888 &&
                tilesX==(w+63)/64 && tilesY==(h+63)/64 &&
                SelfieUpscale.freeHeap()>w.toLong()*h*(extra.size+6)+48L*1048576) {
                try {
                    val seeds=Array(extra.size) { j ->
                        val ix=extra[j]
                        FloatArray(tilesX*tilesY*2){ u ->
                            2f*(if((u and 1)==0) tOx[ix]!![u/2] else tOy[ix]!![u/2])
                        }
                    }
                    capture.samples=SrSamples(Array(extra.size+1){ByteArray(w*h)},seeds,64)
                } catch(_:OutOfMemoryError) { capture.samples=null }
            }
            val oBufs = Array(oIdx.size) { otherBuf[oIdx[it]] }
            val oTox = Array(oIdx.size) { tOx[oIdx[it]]!! }
            val oToy = Array(oIdx.size) { tOy[oIdx[it]]!! }
            val oTop = IntArray(oIdx.size)
            val oRows = IntArray(oIdx.size)
            var ys = 0
            while (ys < h) {
                val rows = min(strip, h - ys)
                readRegion(decs[ref], opts, w, ys, ys + rows, refBuf)
                for (k in frames.indices) {
                    if (k == ref) continue
                    val a = max(0, ys + offY[k] - margin)
                    val b = min(h, ys + rows + offY[k] + margin)
                    otherTop[k] = a
                    otherRows[k] = if (a < b) b - a else 0
                    if (a < b) readRegion(decs[k], opts, w, a, b, otherBuf[k])
                }
                for (j in oIdx.indices) { oTop[j] = otherTop[oIdx[j]]; oRows[j] = otherRows[oIdx[j]] }
                capture?.samples?.let { sr ->
                    collectY(refBuf,sr.planes[0],ys*w,rows*w)
                    for(j in extra.indices) {
                        val ix=extra[j]
                        if(otherRows[ix]>0) collectY(otherBuf[ix],sr.planes[j+1],otherTop[ix]*w,otherRows[ix]*w)
                    }
                }
                val mergedNative = NativeCore.merge(refBuf, outBuf, w, rows, ys, tilesX, tilesY, tile, t0, t1, oBufs, oTop, oRows, oTox, oToy)
                if (!mergedNative) for (r in 0 until rows) {
                    val y = ys + r
                    for (x in 0 until w) {
                        val p0 = refBuf[r * w + x]
                        val l0 = lum3(refBuf, r * w, x, w)
                        val tIdx = min(tilesY - 1, (y shr 1) / tile) * tilesX + min(tilesX - 1, (x shr 1) / tile)
                        var sr = ((p0 shr 16) and 255).toFloat()
                        var sg = ((p0 shr 8) and 255).toFloat()
                        var sb = (p0 and 255).toFloat()
                        var sw = 1f
                        for (k in frames.indices) {
                            if (k == ref) continue
                            val yy = y + tOy[k]!![tIdx] * 2
                            val xx = x + tOx[k]!![tIdx] * 2
                            val rowIn = yy - otherTop[k]
                            if (xx < 0 || xx >= w || rowIn < 0 || rowIn >= otherRows[k]) continue
                            val pk = otherBuf[k][rowIn * w + xx]
                            val lk = lum3(otherBuf[k], rowIn * w, xx, w)
                            val d = abs(lk - l0).toFloat()
                            val wt = if (d <= t0) 1f else if (d >= t1) 0f else (t1 - d) / (t1 - t0)
                            if (wt > 0f) {
                                sr += wt * ((pk shr 16) and 255)
                                sg += wt * ((pk shr 8) and 255)
                                sb += wt * (pk and 255)
                                sw += wt
                            }
                        }
                        val rr = (sr / sw + 0.5f).toInt().coerceIn(0, 255)
                        val gg = (sg / sw + 0.5f).toInt().coerceIn(0, 255)
                        val bb = (sb / sw + 0.5f).toInt().coerceIn(0, 255)
                        outBuf[r * w + x] = (0xFF shl 24) or (rr shl 16) or (gg shl 8) or bb
                    }
                }
                out.setPixels(outBuf, 0, w, 0, ys, w, rows)
                ys += rows
            }
            return out
        } finally {
            for (d in decs) try { d.recycle() } catch (_: Exception) {}
        }
    }

    /** Luminância média de 3 pixels vizinhos na horizontal: compara quadros com menos influência do ruído de um pixel só. */
    private fun lum3(buf: IntArray, rowBase: Int, x: Int, w: Int): Int {
        val xl = if (x > 0) x - 1 else x
        val xr = if (x < w - 1) x + 1 else x
        val p1 = buf[rowBase + xl]
        val p2 = buf[rowBase + x]
        val p3 = buf[rowBase + xr]
        val s = ((((p1 shr 16) and 255) + ((p2 shr 16) and 255) + ((p3 shr 16) and 255)) * 77 +
                (((p1 shr 8) and 255) + ((p2 shr 8) and 255) + ((p3 shr 8) and 255)) * 150 +
                ((p1 and 255) + (p2 and 255) + (p3 and 255)) * 29) shr 8
        return s / 3
    }

    /** Refina o deslocamento de cada bloco (SAD em amostras do bloco, +-2 px ao redor do global). Escreve em ox/oy. */
    private fun tileAlign(a: ByteArray, b: ByteArray, w: Int, h: Int, gx: Int, gy: Int, t: Int,
                          tilesX: Int, tilesY: Int, ox: IntArray, oy: IntArray) {
        for (ty in 0 until tilesY) {
            for (tx in 0 until tilesX) {
                val x0 = tx * t
                val y0 = ty * t
                val x1 = min(w, x0 + t)
                val y1 = min(h, y0 + t)
                var best = Long.MAX_VALUE
                var bx = gx
                var by = gy
                for (dy in gy - 2..gy + 2) {
                    for (dx in gx - 2..gx + 2) {
                        var s = 0L
                        var n = 0
                        var y = y0
                        while (y < y1) {
                            val yy = y + dy
                            if (yy in 0 until h) {
                                var x = x0
                                while (x < x1) {
                                    val xx = x + dx
                                    if (xx in 0 until w) {
                                        s += abs((a[y * w + x].toInt() and 255) - (b[yy * w + xx].toInt() and 255))
                                        n++
                                    }
                                    x += 2
                                }
                            }
                            y += 2
                        }
                        if (n < 16) continue
                        // normaliza pelo nº de amostras e prefere o deslocamento global em blocos sem textura
                        val score = s * 256L / n + (abs(dx - gx) + abs(dy - gy)) * 96L
                        if (score < best) { best = score; bx = dx; by = dy }
                    }
                }
                ox[ty * tilesX + tx] = bx
                oy[ty * tilesX + tx] = by
            }
        }
    }

    private fun readRegion(dec: BitmapRegionDecoder, opts: BitmapFactory.Options, w: Int, top: Int, bottom: Int, dst: IntArray) {
        val bm = dec.decodeRegion(Rect(0, top, w, bottom), opts) ?: return
        val rows = min(bm.height, bottom - top)
        bm.getPixels(dst, 0, w, 0, 0, w, rows)
        bm.recycle()
    }

    private fun down2(a: ByteArray, w: Int, h: Int): ByteArray {
        val w2 = w / 2
        val h2 = h / 2
        val o = ByteArray(w2 * h2)
        for (y in 0 until h2) for (x in 0 until w2) {
            val i = (2 * y) * w + 2 * x
            o[y * w2 + x] = (((a[i].toInt() and 255) + (a[i + 1].toInt() and 255) + (a[i + w].toInt() and 255) + (a[i + w + 1].toInt() and 255)) shr 2).toByte()
        }
        return o
    }

    /** Deslocamento (dx, dy) tal que ref(x, y) ~ img(x + dx, y + dy), em pixels da resolução de entrada. Busca grossa e depois fina. */
    private fun align(ref: ByteArray, img: ByteArray, w: Int, h: Int): IntArray {
        val c = search(down2(ref, w, h), down2(img, w, h), w / 2, h / 2, 0, 0, 8, 2)
        return search(ref, img, w, h, c[0] * 2, c[1] * 2, 3, 3)
    }

    private fun search(a: ByteArray, b: ByteArray, w: Int, h: Int, cx: Int, cy: Int, r: Int, step: Int): IntArray {
        val mx = abs(cx) + r + 2
        val my = abs(cy) + r + 2
        if (w <= 2 * mx + 4 || h <= 2 * my + 4) return intArrayOf(cx, cy)
        var best = Long.MAX_VALUE
        var bx = cx
        var by = cy
        for (dy in cy - r..cy + r) {
            for (dx in cx - r..cx + r) {
                var s = 0L
                var y = my
                while (y < h - my) {
                    val ra = y * w
                    val rb = (y + dy) * w
                    var x = mx
                    while (x < w - mx) {
                        s += abs((a[ra + x].toInt() and 255) - (b[rb + x + dx].toInt() and 255))
                        x += step
                    }
                    y += step
                }
                s += (abs(dx) + abs(dy)).toLong() // desempate: prefere o menor deslocamento
                if (s < best) { best = s; bx = dx; by = dy }
            }
        }
        return intArrayOf(bx, by)
    }
}
