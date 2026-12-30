package com.example.procam

import android.opengl.GLES20.*
import android.opengl.GLES30
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/** Optional ES3 program binary cache; source + actual renderer/driver + schema are part of the key. */
internal object FilmProgramCache {
    private const val LIMIT = 2 * 1024 * 1024
    private const val MAX_FILES = 64
    private const val MAX_BYTES = 32L * 1024 * 1024
    fun key(dir: File?, vertex: String, fragment: String): File? {
        if (dir == null || !((glGetString(GL_VERSION) ?: "").startsWith("OpenGL ES 3"))) return null
        return runCatching {
            val count = IntArray(1)
            glGetIntegerv(GLES30.GL_NUM_PROGRAM_BINARY_FORMATS, count, 0)
            if (count[0] <= 0) return null
            val key = listOf("film-cache-v1", glGetString(GL_VENDOR), glGetString(GL_RENDERER),
                glGetString(GL_VERSION), glGetString(GL_SHADING_LANGUAGE_VERSION), vertex, fragment).joinToString("\u0000")
            val hash = MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it.toInt() and 255) }
            File(dir, "$hash.bin")
        }.getOrNull()
    }
    fun load(file: File?): Int {
        if (file == null || !file.isFile) return 0
        var id = 0
        return try {
            val length = file.length()
            require(length in 5L..(LIMIT+4L))
            val bytes = file.readBytes()
            val format = ByteBuffer.wrap(bytes).int
            val data = ByteBuffer.allocateDirect(bytes.size-4).order(ByteOrder.nativeOrder()).apply { put(bytes,4,bytes.size-4); rewind() }
            id=glCreateProgram()
            GLES30.glProgramBinary(id, format, data, data.remaining())
            val ok=IntArray(1)
            glGetProgramiv(id,GL_LINK_STATUS,ok,0)
            if (glGetError()!=GL_NO_ERROR || ok[0]==0 || glGetAttribLocation(id,"aPos")!=0) error("binary rejected")
            file.setLastModified(System.currentTimeMillis())
            id
        } catch (_: Exception) {
            if (id!=0) glDeleteProgram(id)
            file.delete()
            0
        }
    }
    fun hint(program: Int, file: File?) {
        if (file!=null) GLES30.glProgramParameteri(program,GLES30.GL_PROGRAM_BINARY_RETRIEVABLE_HINT,GL_TRUE)
    }
    fun store(program: Int, file: File?) {
        if (file==null) return
        runCatching {
            val size=IntArray(1)
            glGetProgramiv(program,GLES30.GL_PROGRAM_BINARY_LENGTH,size,0)
            if (size[0] !in 1..LIMIT) return
            val data=ByteBuffer.allocateDirect(size[0])
            val written=IntArray(1); val format=IntArray(1)
            GLES30.glGetProgramBinary(program,size[0],written,0,format,0,data)
            if (glGetError()!=GL_NO_ERROR || written[0] !in 1..size[0]) return
            val bytes=ByteArray(written[0])
            data.position(0); data.get(bytes)
            val parent=file.parentFile ?: return
            parent.mkdirs()
            val temp=File.createTempFile("film-", ".tmp",parent)
            try {
                temp.outputStream().use { stream ->
                    stream.write(ByteBuffer.allocate(4).putInt(format[0]).array()); stream.write(bytes)
                }
                if(!temp.renameTo(file)) return
            } finally {temp.delete()}
            var used=0L
            parent.listFiles { f -> f.extension=="bin" }
                ?.sortedByDescending { it.lastModified() }?.forEachIndexed { i,f ->
                    used+=f.length()
                    if(i>=MAX_FILES || used>MAX_BYTES) f.delete()
                }
        }
    }
}
