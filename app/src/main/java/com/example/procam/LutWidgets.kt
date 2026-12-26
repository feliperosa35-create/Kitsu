package com.example.procam

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.*
import android.os.SystemClock
import android.view.*
import android.widget.SeekBar
import kotlin.math.*

internal const val EDITOR_BLUE = 0xff214e76.toInt()
internal const val MINT = 0xff94e1bb.toInt()
internal const val INK = 0xff10161d.toInt()
internal const val PALE = 0xfff0f5f9.toInt()
internal const val MUTED = 0xff40576d.toInt()
internal fun View.px(v:Int) = v * resources.displayMetrics.density
internal fun View.blockParent() { parent?.requestDisallowInterceptTouchEvent(true) }

@SuppressLint("AppCompatCustomView", "ClickableViewAccessibility")
internal class ColorSlider(ctx:Context,private val dial:Dial,initial:Int,private val palette:IntArray,
    private val begin:()->Unit,private val edit:(Int)->Unit,private val end:()->Unit):SeekBar(ctx) {
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private val pad=px(20)
    private var gradient:Shader?=null
    private var start=0f
    private var origin=initial
    private var fine=false
    private var dragging=false
    private var lastUp=0L
    private var lastX=0f
    private val slop=ViewConfiguration.get(ctx).scaledTouchSlop
    private val precision=Runnable {
        if(isPressed && !dragging) {
            fine=true
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            invalidate()
        }
    }
    init {
        thumb=null
        progressDrawable=null
        background=null
        displayDescription=dial.title
        max=dial.high-dial.low
        progress=initial-dial.low
        keyProgressIncrement=if(dial.key=="ev") 1 else 10
        setOnSeekBarChangeListener(object:OnSeekBarChangeListener {
            override fun onStartTrackingTouch(s:SeekBar) {}
            override fun onStopTrackingTouch(s:SeekBar) {}
            override fun onProgressChanged(s:SeekBar,p:Int,fromUser:Boolean) {
                if(fromUser) { begin(); edit(dial.low+p); end() }
            }
        })
    }
    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int) {
        super.onSizeChanged(w,h,oldw,oldh)
        if(w>2*pad) gradient=LinearGradient(pad,0f,w-pad,0f,palette,null,Shader.TileMode.CLAMP)
    }
    override fun onDraw(c:Canvas) {
        val cy=height*.5f
        val span=width-2*pad
        val x=pad+span*progress/max
        val zero=pad+span*(dial.initial-dial.low)/max
        paint.shader=gradient
        c.drawRoundRect(pad,cy-px(3),width-pad,cy+px(3),px(3),px(3),paint)
        paint.shader=null
        paint.color=PALE
        paint.strokeWidth=px(1)
        c.drawLine(zero,cy-px(9),zero,cy+px(9),paint)
        paint.color=if(fine) EDITOR_BLUE else PALE
        c.drawCircle(x,cy,px(if(isPressed) 12 else 10),paint)
        paint.color=INK
        c.drawCircle(x,cy,px(if(fine) 3 else 6),paint)
    }
    private fun move(v:Int) {
        val n=v.coerceIn(dial.low,dial.high)
        val old=progress+dial.low
        if(n==old) return
        if(old!=dial.initial && ((old<dial.initial && n>=dial.initial)||(old>dial.initial && n<=dial.initial)))
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        progress=n-dial.low
        edit(n)
        invalidate()
    }
    override fun onTouchEvent(e:MotionEvent):Boolean {
        val span=(width-2*pad).coerceAtLeast(1f)
        when(e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                blockParent()
                start=e.x; origin=progress+dial.low
                fine=false; dragging=false; isPressed=true
                begin()
                postDelayed(precision,380)
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                if(!isPressed) return true
                val delta=e.x-start
                if(abs(delta)>slop || fine) {
                    removeCallbacks(precision)
                    dragging=true
                    move(origin+(delta*max/span*(if(fine) .1f else 1f)).roundToInt())
                }
            }
            MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(precision)
                if(!isPressed) return true
                if(e.actionMasked==MotionEvent.ACTION_UP && !dragging && !fine) {
                    val now=SystemClock.uptimeMillis()
                    if(now-lastUp<300 && abs(lastX-e.x)<px(32)) {
                        move(dial.initial); lastUp=0L
                    } else {
                        move(dial.low+((e.x-pad)/span*max).roundToInt())
                        lastUp=now; lastX=e.x
                    }
                    performClick()
                } else lastUp=0L
                isPressed=false
                fine=false
                invalidate()
                end()
            }
        }
        return true
    }
    override fun onDetachedFromWindow() { removeCallbacks(precision); super.onDetachedFromWindow() }
}

@SuppressLint("ClickableViewAccessibility")
internal class ColorWheel(ctx:Context,var hue:Int,var power:Int,private val begin:()->Unit,
    private val changed:(Int,Int)->Unit,private val end:()->Unit):View(ctx) {
    private val p=Paint(Paint.ANTI_ALIAS_FLAG)
    private val hues=IntArray(49){LutColor.swatch(it*7.5f,.72f,.19f)}
    private var ring:Shader?=null
    private var center:Shader?=null
    private var radius=0f
    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int) {
        radius=(min(w,h)/2f-px(11)).coerceAtLeast(1f)
        ring=SweepGradient(w*.5f,h*.5f,hues,null)
        center=RadialGradient(w*.5f,h*.5f,radius,0xffa7a7a7.toInt(),0x00a7a7a7,Shader.TileMode.CLAMP)
    }
    override fun onDraw(canvas:Canvas) {
        val x=width*.5f; val y=height*.5f
        p.shader=ring
        canvas.drawCircle(x,y,radius,p)
        p.shader=center
        canvas.drawCircle(x,y,radius,p)
        p.shader=null
        p.color=0x68000000
        p.strokeWidth=px(1)
        canvas.drawLine(x-radius,y,x+radius,y,p)
        canvas.drawLine(x,y-radius,x,y+radius,p)
        val a=hue*.0017453293f
        val dx=x+radius*power*.001f*cos(a)
        val dy=y+radius*power*.001f*sin(a)
        p.style=Paint.Style.STROKE
        p.strokeWidth=px(4)
        p.color=INK
        canvas.drawCircle(dx,dy,px(8),p)
        p.strokeWidth=px(2)
        p.color=Color.WHITE
        canvas.drawCircle(dx,dy,px(8),p)
        p.style=Paint.Style.FILL
    }
    override fun onTouchEvent(e:MotionEvent):Boolean {
        val x=e.x-width*.5f; val y=e.y-height*.5f
        val r=hypot(x,y)
        if(e.actionMasked==MotionEvent.ACTION_DOWN) {
            if(r>radius+px(10)) return false
            blockParent()
            begin()
        }
        when(e.actionMasked) {
            MotionEvent.ACTION_DOWN,MotionEvent.ACTION_MOVE -> {
                power=if(r<px(4)) 0 else (r*1000/radius).roundToInt().coerceIn(0,1000)
                if(power>0) hue=(atan2(y,x)*572.9578f+3600).roundToInt()%3600
                changed(hue,power); invalidate()
            }
            MotionEvent.ACTION_CANCEL,MotionEvent.ACTION_UP -> end()
        }
        return true
    }
}

@SuppressLint("ClickableViewAccessibility")
internal class CurvePad(ctx:Context,private val channel:Int,initial:List<Knot>,
    private val begin:()->Unit, private val change:(List<Knot>)->Unit,private val end:()->Unit):View(ctx) {
    private var points=initial
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private val path=Path()
    private val pad=px(13)
    private val spanX get()=max(1f,width-2*pad)
    private val spanY get()=max(1f,height-2*pad)
    private fun x(pt:Knot)=pad+pt.x*spanX*.001f
    private fun y(pt:Knot)=height-pad-pt.y*spanY*.001f
    private var index=-1
    private var previous=-1
    private var time=0L
    private val hue=if(channel in 5..7) IntArray(37){LutColor.swatch(it*10f)} else null
    private val ink=when(channel) {2->0xffff817b.toInt();3->MINT;4->0xff83abff.toInt();else->PALE}
    override fun onDraw(c:Canvas) {
        paint.color=0xff151517.toInt()
        c.drawRect(pad,pad,width-pad,height-pad,paint)
        paint.color=0x405d5d60
        paint.strokeWidth=px(1)
        for(i in 0..4) {
            val u=pad+i*spanX/4f; val v=pad+i*spanY/4f
            c.drawLine(u,pad,u,height-pad,paint)
            c.drawLine(pad,v,width-pad,v,paint)
        }
        paint.color=0x708c8885
        c.drawLine(pad,if(channel>=5) height*.5f else height-pad,width-pad,if(channel>=5) height*.5f else pad,paint)
        hue?.let {
            paint.shader=LinearGradient(pad,0f,width-pad,0f,it,null,Shader.TileMode.CLAMP)
            c.drawRect(pad,height-px(7),width-pad,height-px(3),paint)
            paint.shader=null
        }
        path.reset()
        val curve=LutCurve(points)
        for(i in 0..128) {
            val f=i/128f
            val h=height-pad-curve.at(f)*spanY
            if(i==0) path.moveTo(pad,h) else path.lineTo(pad+f*spanX,h)
        }
        paint.style=Paint.Style.STROKE; paint.strokeWidth=px(2); paint.color=ink
        c.drawPath(path,paint)
        paint.style=Paint.Style.FILL
        points.forEachIndexed { i,k ->
            paint.color=if(index==i) 0xffaedaff.toInt() else ink
            c.drawCircle(x(k),y(k),px(if(index==i) 7 else 5),paint)
        }
    }
    override fun onTouchEvent(e:MotionEvent):Boolean {
        val u=((e.x-pad)*1000/spanX).roundToInt().coerceIn(0,1000)
        val v=((height-pad-e.y)*1000/spanY).roundToInt().coerceIn(0,1000)
        if(e.actionMasked==MotionEvent.ACTION_DOWN) {
            blockParent()
            begin()
            val now=SystemClock.uptimeMillis()
            fun dist(i:Int)=hypot(e.x-x(points[i]),e.y-y(points[i]))
            val nearest=points.indices.minByOrNull { dist(it) } ?: 0
            index=nearest
            if(dist(nearest)>px(20)) {
                if(points.size>=16 || points.any { abs(it.x-u)<12 }) { index=-1; return true }
                points=(points+Knot(u,v)).sortedBy { it.x }
                index=points.indexOfFirst { it.x==u }
                change(points)
            } else if(previous==index && now-time<300 && index in 1 until points.lastIndex) {
                points=points.filterIndexed { i,_-> i!=index }
                index=-1
                change(points)
            }
            previous=index; time=now
            invalidate()
        }
        if(e.actionMasked==MotionEvent.ACTION_MOVE && index>=0) {
            val updated=points.toMutableList()
            val xx=when(index) {
                0->0
                points.lastIndex->1000
                else->u.coerceIn(points[index-1].x+12,points[index+1].x-12)
            }
            updated[index]=Knot(xx,v)
            if(channel in 5..7 && (index==0 || index==points.lastIndex)) {
                updated[0]=Knot(0,v); updated[points.lastIndex]=Knot(1000,v)
            }
            points=updated
            change(points); invalidate()
        }
        if(e.actionMasked==MotionEvent.ACTION_UP || e.actionMasked==MotionEvent.ACTION_CANCEL) {
            index=-1; end(); invalidate()
        }
        return true
    }
}
