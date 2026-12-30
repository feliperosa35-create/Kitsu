package com.example.procam

/** Owned by one GL thread. Only retired passes enter this pool. */
internal class RetiredPasses<T : Any>(private val dispose: (T) -> Unit) {
    private val idle = ArrayList<T>(2)
    fun exchange(old: T?, matches: (T) -> Boolean): T? {
        val i = idle.indexOfFirst(matches)
        val hit = if (i >= 0) idle.removeAt(i) else null
        if (old != null) {
            if (idle.size == 2) dispose(idle.removeAt(0))
            idle.add(old)
        }
        return hit
    }
    fun clear() {
        idle.forEach(dispose)
        idle.clear()
    }
}

internal fun halfUploadBuffer(reuse: java.nio.ByteBuffer?, bytes: Int): java.nio.ByteBuffer {
    val buffer = reuse?.takeIf { it.capacity() >= bytes } ?: java.nio.ByteBuffer.allocateDirect(bytes)
    buffer.clear()
    buffer.order(java.nio.ByteOrder.nativeOrder()).limit(bytes)
    return buffer
}
