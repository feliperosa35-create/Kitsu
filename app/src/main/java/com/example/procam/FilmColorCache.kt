package com.example.procam

/**
 * Independent Kitsu implementation of dependency-based color processing/caching.
 * Architectural references: OpenColorIO GPUProcessor/GpuShaderDesc (composed color
 * transforms) and libplacebo cache.h (bounded expensive-result caches).
 *
 * Only uniforms read by FilmShader.BAKE_LUT belong here; spatial effects, geometry,
 * and frame/seed are deliberately excluded. A LUT is immutable after publication.
 * Array snapshots prevent accidental mutable-array aliasing in the key.
 */
internal class FilmColorKey(p: FilmParams, private val kncs: Kncs, private val sourceHalf:Boolean=false) {
    private val lut = p.lut
    private val imported = p.importedCube
    private val bw = p.bw
    private val exp = p.exp
    private val contrast = p.contrast
    private val sat = p.sat
    private val fade = p.fade
    private val white = p.white
    private val intensity = p.intensity
    private val knee = p.knee
    private val apply = p.apply
    private val contrastRgb = p.contrastRgb.copyOf()
    private val mix = p.mix.copyOf()
    private val shadow = p.shadowTint.copyOf()
    private val highlight = p.hiTint.copyOf()
    private val weights = p.bwWeights.copyOf()
    fun matches(p: FilmParams, k: Kncs, half:Boolean=false): Boolean =
        lut === p.lut && sourceHalf == half && kncs == k && imported == p.importedCube && bw == p.bw &&
        exp == p.exp && contrast == p.contrast && sat == p.sat && fade == p.fade &&
        white == p.white && intensity == p.intensity && knee == p.knee &&
        apply.shadows == p.apply.shadows && apply.mids == p.apply.mids &&
        apply.highs == p.apply.highs && apply.saturation == p.apply.saturation &&
        apply.skin == p.apply.skin && contrastRgb.contentEquals(p.contrastRgb) &&
        mix.contentEquals(p.mix) && shadow.contentEquals(p.shadowTint) &&
        highlight.contentEquals(p.hiTint) && weights.contentEquals(p.bwWeights)
}

/** Most-recent first. Owned by a single GL context/thread; no live texture leaves it. */
internal class FilmColorCache<T>(private val dispose: (T) -> Unit) {
    private data class Entry<T>(val key: FilmColorKey, val value: T)
    private val entries = ArrayList<Entry<T>>(2)
    fun find(p: FilmParams, kncs: Kncs, sourceHalf:Boolean=false): T? {
        val i = entries.indexOfFirst { it.key.matches(p, kncs, sourceHalf) }
        if (i < 0) return null
        val e = entries[i]
        if (i != 0) { entries.removeAt(i); entries.add(0, e) }
        return e.value
    }
    fun trim(capacity: Int) {
        require(capacity >= 0)
        while (entries.size > capacity) dispose(entries.removeAt(entries.lastIndex).value)
    }
    /** Recycle an LRU allocation on a miss; caller must replace its contents. */
    fun recycle(capacity: Int): T? {
        require(capacity > 0)
        trim(capacity)
        return if (entries.size == capacity) entries.removeAt(entries.lastIndex).value else null
    }
    fun add(key: FilmColorKey, value: T, capacity: Int) {
        require(capacity > 0)
        trim(capacity - 1)
        entries.add(0, Entry(key, value))
    }
    fun clear() = trim(0)
}
