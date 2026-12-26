package com.example.procam

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorSpace
import android.opengl.GLES20.*
import android.opengl.GLUtils
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Pointwise SDR path. One mutable photo plus a fixed tile, without full-size render targets. */
internal object KncsJpeg {
    private const val EDGE=768
    private val identity=FloatArray(16).also { android.opengl.Matrix.setIdentityM(it,0) }
    private val fragment=FilmShader.COPY_EXTERNAL
        .replace("#extension GL_OES_EGL_image_external : require","")
        .replace("samplerExternalOES","sampler2D")

    fun render(src:ByteArray, settings:Kncs, dir:File):ByteArray? {
        if(!settings.enabled) return src
        var egl:EglCore?=null
        var photo:Bitmap?=null
        var tile:Bitmap?=null
        try {
            val opts=BitmapFactory.Options().apply {
                inMutable=true
                inPreferredConfig=Bitmap.Config.ARGB_8888
                inPreferredColorSpace=ColorSpace.get(ColorSpace.Named.SRGB)
            }
            photo=BitmapFactory.decodeByteArray(src,0,src.size,opts) ?: return null
            val w=photo.width
            val h=photo.height
            val tw=minOf(EDGE,w)
            val th=minOf(EDGE,h)
            egl=EglCore(null,tw,th)
            val program=FilmProgram(false,0,customFragment=fragment)
            val tex=IntArray(1)
            glGenTextures(1,tex,0)
            glActiveTexture(GL_TEXTURE0)
            glBindTexture(GL_TEXTURE_2D,tex[0])
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_NEAREST)
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST)
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE)
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE)
            glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA,tw,th,0,GL_RGBA,GL_UNSIGNED_BYTE,null)
            glViewport(0,0,tw,th)
            tile=Bitmap.createBitmap(tw,th,Bitmap.Config.ARGB_8888)
            tile.density=photo.density
            val from=Canvas(tile)
            val to=Canvas(photo)
            val buf=ByteBuffer.allocateDirect(tw*th*4).order(ByteOrder.nativeOrder())
            // Source row 0 maps to framebuffer row 0. Keep the original EXIF orientation.
            for(y in 0 until h step th) for(x in 0 until w step tw) {
                from.drawBitmap(photo,-x.toFloat(),-y.toFloat(),null)
                GLUtils.texSubImage2D(GL_TEXTURE_2D,0,0,0,tile)
                program.drawCopy(identity,kncs=settings)
                buf.clear()
                glReadPixels(0,0,tw,th,GL_RGBA,GL_UNSIGNED_BYTE,buf)
                if(glGetError()!=GL_NO_ERROR) return null
                buf.rewind()
                tile.copyPixelsFromBuffer(buf)
                to.drawBitmap(tile,x.toFloat(),y.toFloat(),null)
            }
            glDeleteTextures(1,tex,0)
            program.release()
            val bytes=ByteArrayOutputStream(src.size)
            if(!photo.compress(Bitmap.CompressFormat.JPEG,96,bytes)) return null
            return FilmProcessor.copyExif(src,bytes.toByteArray(),dir,preserveOrientation=true)
        } catch (_:Exception) { return null }
          catch (_:OutOfMemoryError) { return null }
        finally {
            tile?.recycle()
            photo?.recycle()
            egl?.release()
        }
    }
}
