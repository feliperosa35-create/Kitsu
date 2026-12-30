package com.example.procam

import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/** Average of the saved video track. Never use the requested rate or audio duration. */
internal data class ClipRate(val frames: Long, val fps: Double) {
    companion object {
        fun fromTrack(frames: Long, scale: Long, ticks: Long): ClipRate? {
            if (frames < 2 || scale <= 0 || ticks <= 0) return null
            val measured = frames.toDouble() * scale / ticks
            return if (measured > 0.0 && measured <= 1000.0) ClipRate(frames, measured) else null
        }
    }
}

/** Inspect only the index of a finalized, nonfragmented MP4. The video track's mdhd
 * gives media duration, stsz the number of samples. Never read the mdat payload.
 * Fixed depth, bounded box count and constant buffer size even for long recordings. */
internal class ClipIndex(private val file: FileChannel) {
    private data class Box(val type: String, val start: Long, val end: Long)
    private val buf = ByteBuffer.allocate(32)
    private var budget = 1024

    private fun load(pos: Long, end: Long, size: Int): Boolean {
        if (pos < 0 || end - pos < size) return false
        buf.clear()
        buf.limit(size)
        while (buf.hasRemaining()) if (file.read(buf,pos+buf.position()) <= 0) return false
        buf.flip()
        return true
    }
    private fun uint() = buf.int.toLong() and 0xffffffffL
    private fun tag() = String(ByteArray(4).also { buf.get(it) }, Charsets.US_ASCII)

    private fun children(parent: Box): Sequence<Box> = sequence {
        var p = parent.start
        while (p < parent.end && budget-- > 0 && load(p,parent.end,8)) {
            var length = uint()
            val type = tag()
            var header = 8
            if (length == 1L) {
                if (!load(p+8,parent.end,8)) break
                length = buf.long
                header = 16
            } else if (length == 0L) length = parent.end-p
            if (length < header || length > parent.end-p) break
            yield(Box(type,p+header,p+length))
            p += length
        }
    }
    private fun Box.child(type: String) = children(this).firstOrNull { it.type == type }

    fun read(): ClipRate? {
        val movie = Box("",0,file.size()).child("moov") ?: return null
        if (movie.child("mvex") != null) return null
        for (track in children(movie)) {
            if (track.type != "trak") continue
            val media = track.child("mdia") ?: continue
            val handler = media.child("hdlr") ?: continue
            if (!load(handler.start+8,handler.end,4) || tag() != "vide") continue
            val header = media.child("mdhd") ?: continue
            if (!load(header.start,header.end,1)) continue
            val v = buf.get().toInt()
            if (v !in 0..1 || !load(header.start+12+8*v,header.end,8+4*v)) continue
            val scale = uint()
            val duration = if (v==0) uint() else buf.long
            if (v==0 && duration==0xffffffffL) continue
            val table = media.child("minf")?.child("stbl")?.child("stsz") ?: continue
            if (!load(table.start+4,table.end,8)) continue
            val fixedSize = uint()
            val frames = uint()
            if (fixedSize==0L && frames > (table.end-table.start-12)/4) continue
            return ClipRate.fromTrack(frames,scale,duration)
        }
        return null
    }
}
