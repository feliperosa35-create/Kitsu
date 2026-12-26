package com.example.procam

import android.content.res.Resources
import android.opengl.GLES20.*
import java.nio.ByteBuffer
import kotlin.math.*

/** One immutable, precomputed signed correction table, shared by the photo and video contexts. */
internal object KncsNatural {
    private const val EDGE=33
    @Volatile private var rgba:ByteBuffer?=null
    @Synchronized fun load(resources:Resources) {
        if(rgba!=null) return
        val data=resources.openRawResource(R.raw.kncs_natural).use { it.readBytes() }
        check(data.size==EDGE*EDGE*EDGE*4)
        rgba=ByteBuffer.allocateDirect(data.size).apply { put(data); rewind() }
    }
    // Called only with a current EGL context. Unit 4 is dedicated to the natural profile.
    fun bind(tex:Int):Int {
        glActiveTexture(GL_TEXTURE4)
        try {
            if (tex!=0) {
                glBindTexture(GL_TEXTURE_2D,tex)
                return tex
            }
            val id=IntArray(1)
            glGenTextures(1,id,0)
            glBindTexture(GL_TEXTURE_2D,id[0])
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR)
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR)
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE)
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE)
            glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA,EDGE*EDGE,EDGE,0,GL_RGBA,GL_UNSIGNED_BYTE,
                checkNotNull(rgba).duplicate())
            return id[0]
        } finally { glActiveTexture(GL_TEXTURE0) }
    }
}

/** A bounded reduction of chroma gain, never a second white balance.
 * The relative B/R gain is only a proxy for strong illuminant compensation, not a CCT. */
internal class KncsLight {
    private var time=0L
    private var updated=0L
    private var filtered=0f
    @Volatile var amount=0f
        private set
    @Synchronized fun reset() {
        time=0L; updated=0L; filtered=0f; amount=0f
    }
    @Synchronized fun observe(ns:Long,iso:Int,red:Float,blue:Float) {
        if(ns<=time) return
        val warm=if (red in 0.25f..16f && blue in 0.25f..16f)
            ((blue/red-1.10f)/1.1f).coerceIn(0f,1f) else 0f
        val dim=((iso.toFloat()-320f)/1280f).coerceIn(0f,1f)
        val target=(.58f*warm+.72f*dim).coerceIn(0f,1f)
        val first=time==0L || ns-time>2_000_000_000L
        val alpha=if(first) 1f else (1.0-exp(-(ns-time)/650_000_000.0)).toFloat()
        filtered+=alpha*(target-filtered)
        time=ns
        // Hysteresis limits regeneration of composite film LUTs.
        if(first || (ns-updated>=250_000_000L && abs(filtered-amount)>.078f)) {
            amount=(filtered*12).roundToInt()/12f
            updated=ns
        }
    }
}
