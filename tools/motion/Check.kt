package com.example.procam
import kotlin.math.*
fun main() {
    println("Native library loaded: " + NativeCore.available)
    if(NativeCore.available) {
        val size = 128 * 128
        check(NativeCore.motionEstimate(ByteArray(size),ByteArray(size),128,128,FloatArray(4)))
        check(!NativeCore.motionWarpV2(IntArray(2),IntArray(size),128,128,FloatArray(5),ByteArray(1),ByteArray(size),ByteArray(size)))
        check(!NativeCore.motionCompose(IntArray(size), arrayOf(ByteArray(3)), ByteArray(size),128,128,0,IntArray(size)))
    }
    val w = 360
    val h = 480
    val base = IntArray(w*h) {
        val x = it%w
        val y = it/w
        val v = (110 + 46*sin(.16*x) + 35*cos(.091*y) + 28*sin(.23*(x+y)) + 14*cos(.13*(x-y))).toInt()
        -0x1000000 or (v * 65793)
    }
    fun shifted(dx: Int, dy: Int, angle: Double): IntArray {
        return IntArray(w*h) {
            val x = it%w - dx - w/2
            val y = it/w - dy - h/2
            val u = (x*cos(angle)+y*sin(angle)+w/2).roundToInt()
            val v = (y*cos(angle)-x*sin(angle)+h/2).roundToInt()
            if(u in 0 until w && v in 0 until h) base[v*w+u] else -0x1000000
        }
    }
    val aligner = MotionAligner(w,h,base)
    for (a in listOf(.0,.013,-.014)) {
        val pose = aligner.estimate(shifted(7,-5,a))
        println(pose)
        check(abs(pose.dx-7)<=1 && abs(pose.dy+5)<=1 && abs(pose.radians-a)<.005)
    }
    fun objectAt(x: Int): IntArray = base.copyOf().apply {
        for (j in 180..220) for(i in x until x+30) this[j*w+i] = -1
    }
    val first = objectAt(90)
    val stack = MotionStack(w,h,first)
    for (x in listOf(140,190,240,280)) check(stack.add(objectAt(x)))
    check(!stack.add(IntArray(w*h){ -1 }))
    stack.buildMask()
    val i = 200*w+100
    val j = 200*w+200
    for (style in MotionStyle.entries) {
        val effect = stack.compose(style)
        val out = stack.render(effect,style,100,false)
        check(out[20*w+30] == first[20*w+30])
        check(stack.render(effect,style,0,false).contentEquals(first))
        println("$style ${base[i] and 255} ${out[i] and 255} ${out[j] and 255}")
        if (style == MotionStyle.WATER) check(out[i] == base[i])
        if (style == MotionStyle.GHOST) check(out[i] != first[i])
        if (style == MotionStyle.CROWD) check(out[i]==base[i])
        if (style == MotionStyle.TRAILS) check(out[j]==-1)
        if (style == MotionStyle.BLUR) check((out[i] and 255) in ((base[i] and 255)+1)..254)
        stack.paint(100,200,20,false)
        check(stack.render(effect,style,100,false)[i]==first[i])
        stack.paint(100,200,20,true)
        check(stack.render(effect,style,100,false)[i]==out[i])
    }
    check(!stack.add(IntArray(w*h){ -1 }))
    val flat = MotionStack(w,h,IntArray(w*h) { -0xaaaaab })
    check(!flat.add(IntArray(w*h) { -1 }))
    check(flat.add(IntArray(w*h) { -0xaaaaab }))
    val static = MotionStack(w,h,base)
    check(static.add(base.copyOf()))
    static.buildMask()
    check(static.render(static.compose(MotionStyle.BLUR),MotionStyle.BLUR,100,true).contentEquals(base))
    val narrow=73
    val tall=101
    val reference=IntArray(narrow*tall) { -0x1000000 or ((it*2579) and 0xffffff) }
    val odd=MotionStack(narrow,tall,reference)
    check(odd.add(reference.copyOf()))
    val other=reference.copyOf()
    for(y in 50..66) for(x in 20..32) other[y*narrow+x]=-1
    check(odd.add(other))
    odd.buildMask()
    val trail=odd.compose(MotionStyle.TRAILS)
    val rendered=odd.render(trail,MotionStyle.TRAILS,100,false)
    val preview=odd.render(trail,MotionStyle.TRAILS,100,false,IntArray(37*51),2)
    for (index in preview.indices) check(preview[index] == rendered[(index/37*narrow + index%37)*2])
    for(angle in listOf(0,90,180,270)) {
        val ow=if(angle%180==0) narrow else tall
        val oh=if(angle%180==0) tall else narrow
        val rotated=IntArray(ow*oh)
        for(y in 0 until oh step 32) {
            val strip=IntArray(ow*min(32,oh-y))
            odd.renderStrip(trail,MotionStyle.TRAILS,100,angle,y,min(32,oh-y),strip)
            strip.copyInto(rotated,y*ow)
        }
        for (index in rendered.indices) {
            var x=index%narrow
            var y=index/narrow
            var rh=tall
            var rw=narrow
            repeat(angle/90) {
                val oldX=x
                x=rh-1-y
                y=oldX
                val tmp=rh
                rh=rw
                rw=tmp
            }
            check(rotated[y*ow+x]==rendered[index])
        }
    }
    val nv = ByteArray(24){if(it<16) (it*10).toByte() else 128.toByte()}
    val yuv=MotionYuv(4,4,nv)
    val output=IntArray(16)
    yuv.toArgb(4,4,90,true,output)
    check(output[0] and 255==0 && output[1] and 255==40 && output[15] and 255==150)
    println("Motion checks OK")
}
