package com.example.procam

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View
import kotlin.math.*

/** A amostra é lida antes da LUT. A luminância usada no recorte é a mesma do compilador. */
@SuppressLint("ClickableViewAccessibility")
internal class TargetImage(ctx:Context,private val photo:Bitmap,private val start:LutRecipe,
    private val dial:Dial,private val select:(LutRecipe)->Unit):View(ctx) {
    private val w=photo.width
    private val h=photo.height
    val pixels=IntArray(w*h).also { photo.getPixels(it,0,w,0,0,w,h) }
    private val adjusted=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
    private var ready=false
    private val mask=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
    private val dst=RectF()
    private val p=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var x=-1f
    private var y=-1f
    private var working=start
    private var base=start
    private var masked=false
    private var picked=start["picked"]
    private var down=0f
    private val overlay=IntArray(w*h)
    private val polar=FloatArray(w*h*3)
    init {
        val out=FloatArray(3)
        for(i in pixels.indices) {
            LutColor.lab(pixels[i],out)
            out.copyInto(polar,i*3)
        }
        updateMask()
    }
    private fun updateMask() {
        val range=LutSelection(working)
        for(i in pixels.indices) {
            val w=range.weight(polar[3*i],polar[3*i+1],polar[3*i+2])
            val dim=(polar[3*i]*75).toInt()
            overlay[i]=-0x1000000 or ((dim+((255-dim)*w).toInt()) shl 16) or
                ((dim+((183-dim)*w).toInt()) shl 8) or (dim+((85-dim)*w).toInt())
        }
        mask.setPixels(overlay,0,w,0,0,w,h)
    }
    fun toggle() { masked=!masked; invalidate() }
    fun result()=working
    fun update(colors:IntArray) {
        adjusted.setPixels(colors,0,w,0,0,w,h)
        ready=true
        invalidate()
    }
    override fun onDraw(canvas:Canvas) {
        val f=min(width.toFloat()/w,height.toFloat()/h)
        dst.set((width-w*f)/2f,(height-h*f)/2f,(width+w*f)/2f,(height+h*f)/2f)
        canvas.drawBitmap(if(masked) mask else if(ready) adjusted else photo,null,dst,p)
        if(x>=0f) {
            p.color=Color.WHITE
            canvas.drawCircle(x,y,px(13),p)
            p.color=picked or -0x1000000
            canvas.drawCircle(x,y,px(10),p)
        }
    }
    override fun onTouchEvent(e:MotionEvent):Boolean {
        when(e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if(!dst.contains(e.x,e.y)) return false
                blockParent()
                x=e.x; y=e.y; down=y
                val u=((x-dst.left)*w/dst.width()).toInt().coerceIn(0,w-1)
                val v=((y-dst.top)*h/dst.height()).toInt().coerceIn(0,h-1)
                var red=0; var green=0; var blue=0; var n=0
                for(j in max(v-1,0)..min(h-1,v+1)) for(i in max(u-1,0)..min(w-1,u+1)) {
                    val rgb=pixels[j*w+i]
                    red+=rgb shr 16 and 255; green+=rgb shr 8 and 255; blue+=rgb and 255; n++
                }
                picked=((red/n) shl 16) or ((green/n) shl 8) or (blue/n)
                base=working.set("picked",picked)
                working=base
                updateMask()
                select(working)
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                if(dial.key=="pointh" || dial.key=="points" || dial.key=="pointl") {
                    working=base.set(dial.key,base[dial.key]+((down-e.y)*1500f/height.coerceAtLeast(1)).roundToInt())
                    select(working)
                    invalidate()
                }
            }
        }
        return true
    }
}

internal class LutScope(ctx:Context,private val type:Int):View(ctx) {
    private val p=Paint(Paint.ANTI_ALIAS_FLAG)
    private val bins=Array(3){IntArray(256)}
    private val path=Path()
    private val grid=IntArray(192*128)
    private val image=Bitmap.createBitmap(192,128,Bitmap.Config.ARGB_8888)
    private var samples=IntArray(0)
    private var peak=1
    private val colors=intArrayOf(0xfffa827a.toInt(),MINT,0xff74aafb.toInt())
    fun update(frame:Bitmap) {
        val w=frame.width
        val h=frame.height
        if(samples.size!=w*h) samples=IntArray(w*h)
        frame.getPixels(samples,0,w,0,0,w,h)
        frame.recycle()
        bins.forEach { it.fill(0) }
        grid.fill(0)
        for(i in samples.indices) {
            val rgb=samples[i]
            val r=rgb shr 16 and 255
            val g=rgb shr 8 and 255
            val b=rgb and 255
            if(type==0) {
                bins[0][r]++; bins[1][g]++; bins[2][b]++
            } else {
                val y=(54*r+183*g+19*b) shr 8
                val x=if(type==1) (i%w)*192/w else 96+(b-y)*95/236
                val v=if(type==1) 127-y/2 else 64-(r-y)*63/201
                grid[v.coerceIn(0,127)*192+x.coerceIn(0,191)]++
            }
        }
        if(type==0) peak=bins.maxOf { it.maxOrNull() ?: 0 }.coerceAtLeast(1)
        else {
            for(i in grid.indices) {
                val k=(sqrt(grid[i].toFloat())*90f).toInt().coerceAtMost(255)
                grid[i]=(k shl 24) or 0xc6e3f8
            }
            image.setPixels(grid,0,192,0,0,192,128)
        }
        invalidate()
    }
    override fun onDraw(c:Canvas) {
        c.drawColor(0xff101011.toInt())
        val w=width.toFloat(); val h=height.toFloat()
        p.strokeWidth=px(1); p.style=Paint.Style.STROKE; p.color=0x488e8a85
        for(i in 1..3) {
            c.drawLine(0f,i*h/4f,w,i*h/4f,p)
            c.drawLine(i*w/4f,0f,i*w/4f,h,p)
        }
        if(type==0) {
            for(k in 0..2) {
                p.color=colors[k]; path.reset()
                for(i in 0..255) {
                    val y=h-2f-(h-5f)*sqrt(bins[k][i].toFloat()/peak)
                    if(i==0) path.moveTo(0f,y) else path.lineTo(w*i/255f,y)
                }
                c.drawPath(path,p)
            }
        } else {
            val r=min(w,h)*.5f
            val bounds=if(type==1) RectF(0f,0f,w,h) else RectF(w/2-r,h/2-r,w/2+r,h/2+r)
            if(type==2) {
                c.drawCircle(w/2,h/2,r-1f,p)
                c.drawCircle(w/2,h/2,r*.5f,p)
            }
            p.color=Color.WHITE
            c.drawBitmap(image,null,bounds,p)
        }
    }
}
