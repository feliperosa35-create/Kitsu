package com.example.procam

/**
 * Ponte para a biblioteca Rust (native/foxycore). Se a .so não estiver no APK (ou falhar), [available] fica false
 * e quem chama usa o laço em Kotlin: o app funciona igual, só mais devagar.
 */
object NativeCore {
    @JvmField val available: Boolean = try { System.loadLibrary("foxycore"); true } catch (_: Throwable) { false }

    /** Threads para o processamento pós-disparo: deixa 1 núcleo livre para a interface. */
    fun threads(): Int = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 6)

    // A biblioteca pode ser de uma versão anterior, inclusive em instalações sem cargo-ndk.
    @Volatile private var motionAvailable = available

    internal fun tryMotion(call: () -> Boolean): Boolean {
        if (!motionAvailable) return false
        return try {
            call()
        } catch (_: UnsatisfiedLinkError) {
            motionAvailable = false
            false
        }
    }

    @JvmStatic external fun filmPlan(flags: Int, width: Int, height: Int, glow: Float, halo: Float,
        clarity: Float, fine: Float, intensity: Float, grain: Float): Long
    @JvmStatic external fun filmCopySlices(edge: Int): Boolean
    @JvmStatic external fun filmUniforms(buffer: java.nio.ByteBuffer, count: Int): Boolean

    @JvmStatic external fun selfieHdr(frames:Array<ByteArray>,out:ByteArray,w:Int,h:Int,iso:Int,
        face:FloatArray,flags:Int,threads:Int,stats:IntArray):Boolean

    @JvmStatic external fun selfieAllocBuffer(size:Int):java.nio.ByteBuffer?
    @JvmStatic external fun selfieReleaseBuffer(buffer:java.nio.ByteBuffer):Boolean
    @JvmStatic external fun selfiePrepareBuffer(buffer:java.nio.ByteBuffer,w:Int,h:Int):Boolean
    @JvmStatic external fun selfieHdrDirect(frames:Array<java.nio.ByteBuffer>,out:ByteArray,w:Int,h:Int,iso:Int,
        face:FloatArray,flags:Int,threads:Int,stats:IntArray):Boolean

    @JvmStatic external fun steadyVersion(): Int

    /** NV21 ou Bitmap ARGB_8888. 0 falha, 1 Lanczos, 2 fusão subpixel, 3 rede local. */
    @JvmStatic external fun selfieRender(src: Any, dst: Any, w: Int, h: Int, dw: Int, dh: Int,
        flags: Int, iso: Int, threads: Int, planes: Array<ByteArray>, shifts: Array<FloatArray>, tile: Int): Int

    /** Ampliação Lanczos-3 + unsharp de luminância (selfie "Realçar resolução"). Buffers DIRETOS RGBA, como Bitmap.copyPixelsToBuffer. */
    @JvmStatic external fun lanczosScale(src: java.nio.ByteBuffer, sw: Int, sh: Int, dst: java.nio.ByteBuffer, dw: Int, dh: Int,
        amount: Float, radius: Float, threshold: Float, threads: Int): Boolean
    @Volatile private var lanczosAvailable = available
    /** false = sem biblioteca (ou antiga) ou falha: quem chama fica com a imagem original. */
    internal fun lanczos(src: java.nio.ByteBuffer, sw: Int, sh: Int, dst: java.nio.ByteBuffer, dw: Int, dh: Int,
        amount: Float, radius: Float, threshold: Float): Boolean {
        if (!lanczosAvailable) return false
        return try { lanczosScale(src, sw, sh, dst, dw, dh, amount, radius, threshold, threads()) }
        catch (_: UnsatisfiedLinkError) { lanczosAvailable = false; false }
    }
    @JvmStatic external fun steadyStep(previous:java.nio.ByteBuffer,current:java.nio.ByteBuffer,
        state:FloatArray,aspect:Float,dt:Float,level:Int,shake:Float,spin:Float):Boolean

    // steadyStep mais o fluxo do gravador (Cinema+). Retorna 0 em falha, 1 se o estado do visor foi atualizado mas ainda
    // não há matriz para o gravador, 2 se `matrix` traz o recorte do quadro `frames` posições atrás. Biblioteca v3.
    @JvmStatic external fun steadyStepLA(previous:java.nio.ByteBuffer,current:java.nio.ByteBuffer,
        state:FloatArray,aspect:Float,dt:Float,level:Int,shake:Float,spin:Float,
        look:FloatArray,frames:Int,matrix:FloatArray):Int

    // Ajuste fino do Steady (biblioteca v4): fração de leitura do rolling shutter (0 = desligado), eixo de leitura
    // (0 = x, 1 = y, no espaço do quadro em pé), sentido (+1/-1) e multiplicador da zona morta (0 = desligada, 1 = padrão).
    @JvmStatic external fun steadyTune(rho:Float,axis:Int,sign:Float,dead:Float):Boolean

    @JvmStatic external fun motionEstimate(reference: ByteArray, target: ByteArray,
        width: Int, height: Int, pose: FloatArray): Boolean

    // Aplica uma LUT até 49³ (faixa RGBA) a pixels ARGB, bit a bit igual a LutSampler.mapKotlin. Biblioteca com lut_map.
    @JvmStatic external fun lutMap(rgba: ByteArray, size: Int, pixels: IntArray, out: IntArray, threads: Int): Boolean

    /** true = [out] preenchido pelo Rust; false = use o laço em Kotlin (sem .so, .so antiga ou falha). */
    fun lutMapped(rgba: ByteArray, size: Int, pixels: IntArray, out: IntArray): Boolean =
        tryMotion { lutMap(rgba, size, pixels, out, threads()) }

    @JvmStatic external fun finishLutFp(lab: FloatArray, adaptation: FloatArray,
        ramps: FloatArray, rgba: ByteArray, half: ShortArray?): Boolean

    @JvmStatic external fun klogRaw(input: java.nio.ByteBuffer, output: java.nio.ByteBuffer,
        table: java.nio.ByteBuffer, geometry: IntArray, color: FloatArray): Boolean

    @JvmStatic external fun bilateralLuma(
        y0: ByteArray, out: ByteArray, w: Int, h: Int, radius: Int,
        spatial: FloatArray, rangeLut: FloatArray, tau2: Float, texture: Float, threads: Int): Boolean

    @JvmStatic external fun bilateralChroma(
        sumY: FloatArray, sumCb: FloatArray, sumCr: FloatArray, outCb: FloatArray, outCr: FloatArray,
        cw: Int, ch: Int, rc: Int, spC: FloatArray, yLut: FloatArray, cLut: FloatArray, threads: Int): Boolean

    @JvmStatic external fun mergeStrip(
        refBuf: IntArray, out: IntArray, w: Int, rows: Int, ys: Int, tilesX: Int, tilesY: Int, tile: Int, t0: Float, t1: Float,
        others: Array<IntArray>, otherTop: IntArray, otherRows: IntArray, tox: Array<IntArray>, toy: Array<IntArray>, threads: Int): Boolean

    /** Empilhamento de uma faixa (SelfieDenoise.stackMerge). true = [out] preenchido pelo Rust; false = use o laço em Kotlin. */
    fun merge(refBuf: IntArray, out: IntArray, w: Int, rows: Int, ys: Int, tilesX: Int, tilesY: Int, tile: Int, t0: Float, t1: Float,
              others: Array<IntArray>, otherTop: IntArray, otherRows: IntArray, tox: Array<IntArray>, toy: Array<IntArray>): Boolean {
        if (!available) return false
        return try { mergeStrip(refBuf, out, w, rows, ys, tilesX, tilesY, tile, t0, t1, others, otherTop, otherRows, tox, toy, threads()) }
        catch (_: Throwable) { false }
    }

    /** true = [out] preenchido pelo Rust; false = use o caminho em Kotlin. */
    fun luma(y0: ByteArray, out: ByteArray, w: Int, h: Int, radius: Int,
             spatial: FloatArray, rangeLut: FloatArray, tau2: Float, texture: Float): Boolean {
        if (!available) return false
        return try { bilateralLuma(y0, out, w, h, radius, spatial, rangeLut, tau2, texture, threads()) } catch (_: Throwable) { false }
    }

    fun chroma(sumY: FloatArray, sumCb: FloatArray, sumCr: FloatArray, outCb: FloatArray, outCr: FloatArray,
               cw: Int, ch: Int, rc: Int, spC: FloatArray, yLut: FloatArray, cLut: FloatArray): Boolean {
        if (!available) return false
        return try { bilateralChroma(sumY, sumCb, sumCr, outCb, outCr, cw, ch, rc, spC, yLut, cLut, threads()) } catch (_: Throwable) { false }
    }
}
