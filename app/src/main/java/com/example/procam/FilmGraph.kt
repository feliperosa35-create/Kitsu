package com.example.procam

import android.opengl.GLES20.*
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Immutable per-recipe graph. Rust plans topology and optical resolution; Kotlin owns GL resources. */
internal data class FilmGraphPlan(val flags:Int,val w:Int,val h:Int) {
    val optical get()=flags and 16 !=0
    val detail get()=flags and 32 !=0
    val grain get()=flags and 64 !=0
    val wide get()=flags and 256 !=0
    companion object {
        fun decode(packed:Long):FilmGraphPlan? {
            if(packed<0 || packed ushr 30 !=0L) return null
            val w=((packed ushr 10) and 1023).toInt()
            val h=((packed ushr 20) and 1023).toInt()
            if(w !in 2..640 || h !in 2..640 || w%2!=0 || h%2!=0) return null
            return FilmGraphPlan((packed and 1023).toInt(),w,h)
        }
    }
}
internal class FilmGraphController {
    private var last:FilmParams?=null
    private var lastFlags=-1
    private var lastW=0
    private var lastH=0
    private var lastDetail=Float.NaN
    private var plan:FilmGraphPlan?=null
    fun get(p:FilmParams,flags:Int,w:Int,h:Int):FilmGraphPlan? {
        if(last===p && lastFlags==flags && lastW==w && lastH==h && lastDetail==p.apply.detail) return plan
        last=p;lastFlags=flags;lastW=w;lastH=h;lastDetail=p.apply.detail
        plan=if(NativeCore.available) try {
            FilmGraphPlan.decode(NativeCore.filmPlan(flags,w,h,p.glow,p.hal,p.clarity+p.apply.clarityBoost,
                1.15f*p.texture+1.6f*p.sharp,p.intensity,p.grain))
        } catch (_:UnsatisfiedLinkError) {null} else null
        return plan
    }
    fun reset(){last=null;plan=null;lastFlags=-1;lastDetail=Float.NaN}
}

/**
 * Fixed reusable JNI buffer; unchanged float uniforms are not resent. Native submission happens
 * synchronously on film-gl with the current linked GLES program; no pixel or context crosses JNI.
 */
internal class FilmUniformBatch {
    private val buffer=ByteBuffer.allocateDirect(64*24).order(ByteOrder.nativeOrder())
    private val previous=IntArray(512*5)
    private var count=0
    private var native=NativeCore.available
    fun set(loc:Int,n:Int,x:Float,y:Float=0f,z:Float=0f,w:Float=0f) {
        if(loc<0) return
        val at=loc*5
        val a=x.toRawBits();val b=y.toRawBits();val c=z.toRawBits();val d=w.toRawBits()
        if(loc<512) {
            if(previous[at]==n && previous[at+1]==a && previous[at+2]==b && previous[at+3]==c && previous[at+4]==d) return
            previous[at]=n;previous[at+1]=a;previous[at+2]=b;previous[at+3]=c;previous[at+4]=d
        }
        if(count==64) flush()
        buffer.putInt(loc).putInt(n).putFloat(x).putFloat(y).putFloat(z).putFloat(w);count++
    }
    fun flush() {
        if(count==0)return
        val ok=if(native) try {NativeCore.filmUniforms(buffer,count)} catch(_:UnsatisfiedLinkError){false} else false
        if(!ok) {
            native=false
            buffer.flip()
            repeat(count) {
                val loc=buffer.int;val n=buffer.int;val x=buffer.float;val y=buffer.float;val z=buffer.float;val w=buffer.float
                when(n){1->glUniform1f(loc,x);2->glUniform2f(loc,x,y);3->glUniform3f(loc,x,y,z);4->glUniform4f(loc,x,y,z,w)}
            }
        }
        count=0;buffer.clear()
    }
}

/** Keeps the exact baked atlas as fallback and copies slices GPU-to-GPU at recipe change. */
internal class FilmVolume {
    var texture=0
        private set
    var current=false
        private set
    private var disabled=false
    private var format=0
    private var edge=0
    fun invalidate(){current=false}
    fun update(atlasFbo:Int,n:Int,half:Boolean):Boolean {
        if(disabled)return false
        current=false
        val internalFormat=if(half) android.opengl.GLES30.GL_RGBA16F else android.opengl.GLES30.GL_RGBA8
        return try {
            glGetError()
            glActiveTexture(GL_TEXTURE3)
            val target=android.opengl.GLES30.GL_TEXTURE_3D
            if(texture==0 || format!=internalFormat || edge!=n) {
                if(texture!=0)glDeleteTextures(1,intArrayOf(texture),0)
                val ids=IntArray(1);glGenTextures(1,ids,0);texture=ids[0];check(texture!=0)
                glBindTexture(target,texture)
                glTexParameteri(target,GL_TEXTURE_MIN_FILTER,GL_LINEAR);glTexParameteri(target,GL_TEXTURE_MAG_FILTER,GL_LINEAR)
                glTexParameteri(target,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);glTexParameteri(target,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE)
                glTexParameteri(target,android.opengl.GLES30.GL_TEXTURE_WRAP_R,GL_CLAMP_TO_EDGE)
                android.opengl.GLES30.glTexStorage3D(target,1,internalFormat,n,n,n)
                check(glGetError()==GL_NO_ERROR)
                format=internalFormat;edge=n
            } else glBindTexture(target,texture)
            glBindFramebuffer(GL_FRAMEBUFFER,atlasFbo)
            check(glCheckFramebufferStatus(GL_FRAMEBUFFER)==GL_FRAMEBUFFER_COMPLETE)
            check(NativeCore.filmCopySlices(n))
            current=true
            true
        } catch(_:RuntimeException) { disabled=true;false }
          catch(_:UnsatisfiedLinkError) { disabled=true;false }
        finally { glBindFramebuffer(GL_FRAMEBUFFER,0);glActiveTexture(GL_TEXTURE0) }
    }
    fun bind() {
        glActiveTexture(GL_TEXTURE3);glBindTexture(android.opengl.GLES30.GL_TEXTURE_3D,texture);glActiveTexture(GL_TEXTURE0)
    }
    fun release() {if(texture!=0)glDeleteTextures(1,intArrayOf(texture),0);texture=0;current=false;disabled=false;format=0;edge=0}
}

/** std140 block: two vec4s, 32 bytes, bound only by the 3D shader. */
internal class FilmParameterBlock(program:Int) {
    private val data=ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder())
    private val values=FloatArray(6){Float.NaN}
    private var id=0
    init {
        val index=android.opengl.GLES30.glGetUniformBlockIndex(program,"FilmBlock")
        check(index!=-1)
        glGetError()
        val ids=IntArray(1);glGenBuffers(1,ids,0);id=ids[0];check(id!=0)
        try {
            glBindBuffer(android.opengl.GLES30.GL_UNIFORM_BUFFER,id)
            glBufferData(android.opengl.GLES30.GL_UNIFORM_BUFFER,32,null,GL_DYNAMIC_DRAW)
            android.opengl.GLES30.glUniformBlockBinding(program,index,0)
            check(glGetError()==GL_NO_ERROR)
        } catch(ex:RuntimeException) {release();throw ex}
        finally {glBindBuffer(android.opengl.GLES30.GL_UNIFORM_BUFFER,0)}
    }
    fun bind(aspect:Float,intensity:Float,seed:Float,grain:Float,size:Float,density:Float) {
        val changed=values[0]!=aspect || values[1]!=intensity || values[2]!=seed ||
            values[3]!=grain || values[4]!=size || values[5]!=density
        if(changed) {
            values[0]=aspect;values[1]=intensity;values[2]=seed;values[3]=grain;values[4]=size;values[5]=density
            data.clear();data.putFloat(aspect).putFloat(intensity).putFloat(seed).putFloat(grain)
                .putFloat(size).putFloat(density).putFloat(0f).putFloat(0f)
            data.flip()
            glBindBuffer(android.opengl.GLES30.GL_UNIFORM_BUFFER,id)
            glBufferSubData(android.opengl.GLES30.GL_UNIFORM_BUFFER,0,32,data)
            glBindBuffer(android.opengl.GLES30.GL_UNIFORM_BUFFER,0)
        }
        android.opengl.GLES30.glBindBufferBase(android.opengl.GLES30.GL_UNIFORM_BUFFER,0,id)
    }
    fun release(){if(id!=0)glDeleteBuffers(1,intArrayOf(id),0);id=0}
}
