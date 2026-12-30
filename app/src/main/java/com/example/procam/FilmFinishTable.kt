package com.example.procam

import android.opengl.GLES20.*
import kotlin.math.pow
import kotlin.math.sqrt

/** R: triangular grain (zero-centred); G/B: 16-bit radial vignette curve. Shared per DirectLut context. */
internal object FilmFinishTable {
    const val W = 512
    const val H = 256
    fun bytes(): ByteArray {
        val values = IntArray(W) { x ->
            val radius = sqrt(x.toDouble() / (W - 1) * 1.1025)
            val t = ((radius - 0.30) / 0.75).coerceIn(0.0, 1.0)
            (65535 * (t*t*(3-2*t)).pow(1.6) + 0.5).toInt()
        }
        var state = 0x623da159
        fun next(): Int {
            state = state xor (state shl 13)
            state = state xor (state ushr 17)
            state = state xor (state shl 5)
            return state ushr 24
        }
        return ByteArray(W * H * 4).also { out ->
            for (y in 0 until H) for (x in 0 until W) {
                val i = (y * W + x)*4
                val curve = values[x]
                out[i] = ((next()+next()+1)/2).toByte()
                out[i+1] = (curve ushr 8).toByte()
                out[i+2] = curve.toByte()
                out[i+3] = 255.toByte()
            }
        }
    }
    fun upload(): Int {
        val id = IntArray(1)
        glGenTextures(1,id,0)
        if (id[0] == 0) return 0
        glBindTexture(GL_TEXTURE_2D,id[0])
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE)
        val data = bytes()
        val buf = java.nio.ByteBuffer.allocateDirect(data.size).apply { put(data); rewind() }
        glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA,W,H,0,GL_RGBA,GL_UNSIGNED_BYTE,buf)
        if (glGetError()!=GL_NO_ERROR) { glDeleteTextures(1,id,0); return 0 }
        return id[0]
    }
}
