package com.example.procam

import android.opengl.GLES20.*
import java.nio.ByteBuffer

/** Identical 64² blue-noise data, owned by DirectLut and reused by its specialized programs. */
internal object FilmBlueTable {
    fun upload():Int {
        val ids=IntArray(1)
        glActiveTexture(GL_TEXTURE5)
        try {
            glGetError() // isolate allocation errors from earlier passes (only on warmup)
            glGenTextures(1,ids,0)
            if(ids[0]==0)return 0
            glBindTexture(GL_TEXTURE_2D,ids[0])
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST)
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_NEAREST)
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_REPEAT)
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_REPEAT)
            val tile=ByteBuffer.allocateDirect(64*64*4)
            for(v in KBlue.bytes){tile.put(v);tile.put(v);tile.put(v);tile.put(255.toByte())}
            tile.rewind()
            glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA,64,64,0,GL_RGBA,GL_UNSIGNED_BYTE,tile)
            if(glGetError()==GL_NO_ERROR)return ids[0]
            glDeleteTextures(1,ids,0)
            return 0
        } finally {glActiveTexture(GL_TEXTURE0)}
    }
}
