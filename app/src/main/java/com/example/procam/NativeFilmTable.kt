package com.example.procam

import java.io.*
import java.util.zip.InflaterInputStream

/** Independent, lossless assets. Each plane carries deltas in atlas order. No Android context retained. */
internal object NativeFilmTable {
    const val MAGIC = 0x4b4c5431 // KLT1
    const val EDGE = 49
    fun path(name: String) = "film49/" + name.hashCode().toUInt().toString(16) + ".klut"

    fun read(name: String, input: InputStream): Lut {
        val n = EDGE
        val count = n*n*n
        val half = ShortArray(4*count)
        val bytes = ByteArray(half.size)
        val plane = ByteArray(2*count)
        DataInputStream(InflaterInputStream(input.buffered())).use { data ->
            require(data.readInt() == MAGIC && data.readUTF() == name && data.readInt() == n)
            for (channel in 0..2) {
                data.readFully(plane)
                var bits = 0
                for (i in 0 until count) {
                    bits = (bits + (plane[i].toInt() and 255) + (plane[i+count].toInt() shl 8)) and 65535
                    require(bits <= 0x3c00 || bits == 0x8000)
                    half[i*4+channel] = bits.toShort()
                }
                data.readFully(plane,0,count)
                var v = 0
                for (i in 0 until count) {
                    v += plane[i]
                    bytes[i*4+channel] = v.toByte()
                }
            }
            require(data.read() == -1)
        }
        val one = toHalfBits(1f)
        for (i in 3 until half.size step 4) { half[i] = one; bytes[i] = -1 }
        return Lut(name,n,bytes,half)
    }
}
