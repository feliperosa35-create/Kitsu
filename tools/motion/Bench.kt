package com.example.procam

import kotlin.math.*
import kotlin.random.Random

private fun allocated(): Long {
    repeat(2) { System.gc(); Thread.sleep(70) }
    return Runtime.getRuntime().run { totalMemory() - freeMemory() }
}

private fun image(w: Int, h: Int): IntArray {
    val random = Random(27)
    val tiles = IntArray(((w+20)/20)*((h+20)/20)) { random.nextInt(-24,25) }
    return IntArray(w*h) {
        val x = it % w
        val y = it / w
        val v = (117 + 38*sin(.039*x) + 26*cos(.08*y) + 20*sin(.09*(x+y)) + 8*cos(.26*(x-y)) + tiles[(y/20)*((w+20)/20)+x/20]).toInt()
        -0x1000000 or (v * 65793)
    }
}
private fun translate(src:IntArray, w:Int, h:Int, dx:Double, dy:Double, angle:Double, exposure:Int = 0):IntArray {
    val c = cos(angle)
    val s = sin(angle)
    return IntArray(src.size) {
        val x = it%w-dx-(w-1)/2.0
        val y = it/w-dy-(h-1)/2.0
        val u = (x*c+y*s+(w-1)/2.0).coerceIn(0.0,w-1.001)
        val v = (y*c-x*s+(h-1)/2.0).coerceIn(0.0,h-1.001)
        val i = u.toInt()+v.toInt()*w
        val fx = u-u.toInt()
        val fy = v-v.toInt()
        val a = (src[i] and 255)*(1-fx)+(src[i+1] and 255)*fx
        val b = (src[i+w] and 255)*(1-fx)+(src[i+1+w] and 255)*fx
        val p = ((a*(1-fy)+b*fy).roundToInt()+exposure).coerceIn(0,255)
        -0x1000000 or p*65793
    }
}
private fun run(w:Int,h:Int,total:Int) {
    val base = image(w,h)
    val mem = allocated()
    val stack = MotionStack(w,h,base.copyOf())
    var nanos = 0L
    repeat(total-1) { k ->
        val frame = translate(base,w,h,k*.68+1.3,k*-.71-2.4,k*.0017-.009)
        for (y in h/3 until h/2) for (x in w/5+k*w/23 until w/5+k*w/23+w/8) frame[y*w+x] = -1
        val start = System.nanoTime()
        stack.add(frame)
        nanos += System.nanoTime()-start
    }
    val start = System.nanoTime()
    stack.buildMask()
    val maskMs = (System.nanoTime()-start)/1000000
    val size = (allocated()-mem)/1048576.0
    val composeStart = System.nanoTime()
    var hash = 0
    for(style in MotionStyle.entries) hash = hash xor stack.compose(style).contentHashCode()
    println("w=$w h=$h accepted=${stack.count} retained=%.2f MiB add=%d ms mask=%d ms compose=%d ms hash=$hash".format(size,nanos/1000000,maskMs,(System.nanoTime()-composeStart)/1000000))
    java.lang.ref.Reference.reachabilityFence(stack)
    java.lang.ref.Reference.reachabilityFence(base)
}
fun main() {
    run(240,320,4)
    val w=360
    val h=480
    val base=image(w,h)
    val flat=MotionStack(w,h,IntArray(w*h){-0xaaaaab})
    println("flat white accepted="+flat.add(IntArray(w*h){-1}))
    val bad=MotionStack(w,h,base)
    val noise=Random(18)
    println("noise accepted="+bad.add(IntArray(w*h){-0x1000000 or (noise.nextInt(256)*65793)}))
    val reg = MotionAligner(w,h,base)
    var error = 0.0
    for (k in 0..9) {
        val dx=k*1.43+0.40
        val dy= -k*1.13-.54
        val rot=(k-5)*.006
        val p=reg.estimate(translate(base,w,h,dx,dy,rot))
        error+=hypot(dx-p.dx,dy-p.dy)
        println("pose $k $p")
    }
    println("meanShiftError="+error/10)
    run(720,960,9)
    run(1440,1440,12)
}
