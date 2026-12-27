package com.example.procam

/** One cache per EGL context. Only film-gl may touch it. */
internal class LiveLutPrograms {
    class Pair(val preview: FilmProgram, val encoder: FilmProgram)
    private val pairs = arrayOfNulls<Pair>(2)
    private val failed = BooleanArray(2)

    fun get(external: Boolean, allowCompile:Boolean=true): Pair? {
        val key = if (external) 1 else 0
        if (failed[key]) return null
        pairs[key]?.let { return it }
        if (!allowCompile) return null
        var light: FilmProgram? = null
        return try {
            val preview = FilmProgram(external, 2, lite = true, liveLut = true)
            light = preview
            val full = FilmProgram(external, DeviceProfile.previewTaps, liveLut = true)

            Pair(preview, full).also { pairs[key] = it }
        } catch (ex: RuntimeException) {
            light?.release()
            failed[key] = true

            null
        }
    }

    fun release() {
        for (pair in pairs) {
            pair?.preview?.release()
            pair?.encoder?.release()
        }
        pairs.fill(null)
        failed.fill(false)
    }
}
