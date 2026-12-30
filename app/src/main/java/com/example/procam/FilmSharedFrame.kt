package com.example.procam

import android.opengl.GLES20.*

/** Conservative experimental path. One RGBA8 target on the GL thread; never reads pixels on the CPU. */
internal class FilmSharedFrame {
    private var tex=0
    private var fbo=0
    private var copy: FilmProgram?=null
    private var w=0
    private var h=0
    private var checkedDraw=false
    private var checkedCopy=false
    var valid=false
        private set
    val ready get() = tex!=0 && fbo!=0 && copy!=null
    private val matrix=FloatArray(16)
    fun prepare(width:Int,height:Int):Boolean {
        release()
        if (width<=0 || height<=0 || width.toLong()*height>2_100_000L) return false
        return try {
            val ids=IntArray(1)
            glGenTextures(1,ids,0); tex=ids[0]
            glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D,tex)
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR)
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR)
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE)
            glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE)
            glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA,width,height,0,GL_RGBA,GL_UNSIGNED_BYTE,null)
            glGenFramebuffers(1,ids,0); fbo=ids[0]
            glBindFramebuffer(GL_FRAMEBUFFER,fbo)
            glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,tex,0)
            check(tex!=0 && fbo!=0 && glCheckFramebufferStatus(GL_FRAMEBUFFER)==GL_FRAMEBUFFER_COMPLETE && glGetError()==GL_NO_ERROR)
            copy=FilmProgram(false,0,customFragment=FRAGMENT)
            w=width; h=height
            true
        } catch (_: RuntimeException) {
            release(); false
        } finally {
            glBindFramebuffer(GL_FRAMEBUFFER,0)
            glBindTexture(GL_TEXTURE_2D,0)
        }
    }
    fun invalidate() { valid=false }
    fun render(draw:()->Unit):Boolean {
        valid=false
        if (!ready) return false
        return try {
            glBindFramebuffer(GL_FRAMEBUFFER,fbo)
            glViewport(0,0,w,h)
            draw()
            if (!checkedDraw) { check(glGetError()==GL_NO_ERROR); checkedDraw=true }
            valid=true
            true
        } catch (_: RuntimeException) {
            false
        } finally {
            glBindFramebuffer(GL_FRAMEBUFFER,0)
            glViewport(0,0,w,h)
        }
    }
    /** For the display, sample the encoded orientation at A * position; for the encoder, A=I. */
    fun present(width:Int,height:Int,a:FloatArray=FilmProgram.IDENT2):Boolean {
        if (!valid) return false
        FilmSharePolicy.sampleMatrix(a,matrix)
        glViewport(0,0,width,height)
        glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D,tex)
        return try {
            checkNotNull(copy).drawCopy(matrix)
            if (!checkedCopy) { check(glGetError()==GL_NO_ERROR); checkedCopy=true }
            true
        }
        catch (_:RuntimeException) { valid=false; false }
        finally { glBindTexture(GL_TEXTURE_2D,0) }
    }
    fun release() {
        valid=false
        copy?.release(); copy=null
        if (fbo!=0) glDeleteFramebuffers(1,intArrayOf(fbo),0)
        if (tex!=0) glDeleteTextures(1,intArrayOf(tex),0)
        tex=0; fbo=0; w=0; h=0; checkedDraw=false; checkedCopy=false
    }
    companion object {
        const val FRAGMENT = """
precision highp float;
varying vec2 vUv;
uniform highp sampler2D uTex;
uniform mat4 uTexMat;
void main() {
    gl_FragColor=texture2D(uTex,(uTexMat*vec4(vUv,0.0,1.0)).xy);
}
"""
    }
}

/** Pure, conservative selection. Excludes crop, mirrors, steady, frames and tiny preview. */
internal object FilmSharePolicy {
    // OpenGL column-major. Vertex A maps centred display coordinates into the encoded target.
    fun sampleMatrix(a:FloatArray,m:FloatArray) {
        m.fill(0f); m[10]=1f; m[15]=1f
        m[0]=a[0]; m[1]=a[1]; m[4]=a[2]; m[5]=a[3]
        m[12]=(1f-a[0]-a[2])*0.5f
        m[13]=(1f-a[1]-a[3])*0.5f
    }
    fun eligible(pw:Int,ph:Int,ew:Int,eh:Int,iw:Int,ih:Int,rotated:Boolean):Boolean {
        if (minOf(pw,ph,ew,eh,iw,ih)<=0) return false
        val file=ew.toLong()*eh
        val preview=pw.toLong()*ph
        if (file>2_100_000L || preview*5<file) return false
        val ea=if(rotated) eh.toDouble()/ew else ew.toDouble()/eh
        val ia=if(rotated) ih.toDouble()/iw else iw.toDouble()/ih
        val pa=pw.toDouble()/ph
        return kotlin.math.abs(pa/ea-1)<0.005 && kotlin.math.abs(ia/ea-1)<0.005
    }
}
