package com.example.procam

import android.opengl.GLES20
import android.opengl.GLES30
import android.util.Log

/**
 * Medição do caminho de filme. Ligada em build debug ou com `adb shell setprop log.tag.KitsuPerf DEBUG`.
 * Saída: `adb logcat -s KitsuPerf`. Usar somente na thread de GL do preview (a revelação da foto registra à parte).
 */
internal object FilmPerf {
    const val TAG = "KitsuPerf"
    private const val EVERY = 120
    @Volatile var debugBuild = false
    val enabled get() = debugBuild || Log.isLoggable(TAG, Log.DEBUG)
    /** Comparação A/B no aparelho: `adb shell setprop log.tag.KitsuGlowOff DEBUG` volta às 8 leituras por pixel. */
    val glowOff get() = Log.isLoggable("KitsuGlowOff", Log.DEBUG)

    val fullPrecision get() = Log.isLoggable("KitsuFilmHighp", Log.DEBUG)
    val textureOff get() = Log.isLoggable("KitsuFilmTextureOff", Log.DEBUG)
    val clarityOff get() = Log.isLoggable("KitsuFilmClarityOff", Log.DEBUG)
    val computeOn get() = Log.isLoggable("KitsuBetaCompute", Log.DEBUG)
    val volumeOff get() = Log.isLoggable("KitsuBetaAtlas", Log.DEBUG)
    val sharedOn get() = Log.isLoggable("KitsuFilmShared", Log.DEBUG)
    private val samples = LinkedHashMap<String, ArrayList<Float>>()
    private var frames = 0

    fun add(name: String, ms: Float) { samples.getOrPut(name) { ArrayList(EVERY) }.add(ms) }

    fun frame(info: ()->String) {
        if (++frames < EVERY) return
        frames = 0
        val line = samples.entries.filter { it.value.isNotEmpty() }.joinToString("  ") { (name, v) ->
            v.sort()
            "%s p50=%.1f p95=%.1f".format(name, v[v.size / 2], v[(v.size - 1) * 95 / 100])
        }
        Log.i(TAG, "${info()} | $line")
        samples.values.forEach { it.clear() }
    }

    fun reset() { frames = 0; samples.clear() }
}

/**
 * Tempo de GPU por passada (GL_EXT_disjoint_timer_query). Sem a extensão, não faz nada.
 * Consultas não podem ser aninhadas. Em GPU por blocos (Mali) os valores são aproximados.
 */
internal class GlTimer {
    private var supported: Boolean? = null
    private val pending = ArrayDeque<Pair<String, Int>>()
    private var open = false
    private var frame=0
    private var sample=false
    private val free=ArrayDeque<Int>()
    private val out=IntArray(1)
    private val disjoint=IntArray(1)

    fun beginFrame() { sample=(frame++ and 7)==0 }

    fun measure(name: String, block: () -> Unit) {
        val ok = sample && FilmPerf.enabled && available() && !open && pending.size < 24
        if (!ok) { block(); return }
        val id = if(free.isEmpty()) { GLES30.glGenQueries(1,out,0);out[0] } else free.removeFirst()
        if(id==0) {block();return}
        GLES30.glBeginQuery(TIME_ELAPSED, id)
        open = true
        try { block() } finally {
            GLES30.glEndQuery(TIME_ELAPSED)
            open = false
            pending.addLast(name to id)
        }
    }

    fun <T> measureResult(name:String, block:()->T):T {
        var result: Any? = null
        measure(name) { result=block() }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    /** Recolhe resultados prontos, sem esperar a GPU. */
    fun poll() {
        if (pending.isEmpty() || !sample) return
        GLES20.glGetIntegerv(GPU_DISJOINT, disjoint, 0)
        while (pending.isNotEmpty()) {
            val (name, id) = pending.first()
            GLES30.glGetQueryObjectuiv(id, GLES30.GL_QUERY_RESULT_AVAILABLE, out, 0)
            if (out[0] == 0) break
            GLES30.glGetQueryObjectuiv(id, GLES30.GL_QUERY_RESULT, out, 0)
            if (disjoint[0] == 0) FilmPerf.add("gpu_$name", (out[0].toLong() and 0xffffffffL) / 1_000_000f)
            free.addLast(id)
            pending.removeFirst()
        }
    }

    /** Chamar com o contexto atual, antes de destruí-lo. */
    fun release() {
        pending.forEach { GLES30.glDeleteQueries(1, intArrayOf(it.second), 0) }
        pending.clear()
        free.forEach { GLES30.glDeleteQueries(1,intArrayOf(it),0) }
        free.clear();frame=0;sample=false
        supported = null
    }

    private fun available() = supported ?: (
        GLES20.glGetString(GLES20.GL_VERSION)?.startsWith("OpenGL ES 3") == true &&
            GLES20.glGetString(GLES20.GL_EXTENSIONS)?.contains("GL_EXT_disjoint_timer_query") == true
        ).also { supported = it }

    private companion object {
        const val TIME_ELAPSED = 0x88BF
        const val GPU_DISJOINT = 0x8FBB
    }
}
