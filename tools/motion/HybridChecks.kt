package com.example.procam

import kotlin.math.*
import kotlin.random.Random

private fun gray(v: Int) = -0x1000000 or (v.coerceIn(0,255)*65793)

private fun checkSelectionAndProgress() {
    val w=240
    val h=320
    val sharp = IntArray(w*h) { gray(110+if ((it%w/7 + it/w/9)%2 == 0) 60 else -60) }
    val blur = IntArray(w*h) { i ->
        var s=0
        for (k in -4..4) s += sharp[(i+k).coerceIn(0,sharp.lastIndex)] and 255
        gray(s/9)
    }
    val white = IntArray(w*h) { -1 }
    check(MotionSelection.best(listOf(blur,sharp,white),w,h)==1)
    check(MotionSelection.best(listOf(white,blur,sharp),w,h)==2)
    check(MotionSelection.best(listOf(sharp,sharp,sharp),w,h)==0)
    val stack = MotionStack(w,h,sharp)
    while (stack.count<12 && !stack.enough(12)) check(stack.add(sharp))
    println("Static scene: "+stack.count+" of 12")
    check(stack.count==6)
    val progress = MotionProgress()
    val peak=ByteArray(w*h)
    val repeated=ByteArray(w*h)
    for (n in 2..11) {
        peak.fill(255.toByte(),0,w*h*n/14)
        progress.update(peak,repeated,w,h)
        check(!progress.enough(n,12))
    }
    repeated.fill(255.toByte())
    repeat(4) { progress.update(peak,repeated,w,h) }
    check(progress.enough(10,12))
    progress.rejected()
    check(!progress.enough(10,12))
}

private fun checkLightingAndLocalMotion() {
    val w=480
    val h=400
    val rand=Random(79)
    val source = IntArray(w*h) { gray(rand.nextInt(32,215)) }
    val stack = MotionStack(w,h,source)
    check(stack.add(IntArray(w*h) { gray((source[it] and 255)+18) }))
    val spike = source.copyOf()
    spike[w*160+111] = -1
    check(stack.add(spike))
    stack.buildMask()
    check(stack.render(stack.compose(MotionStyle.TRAILS),MotionStyle.TRAILS,100,true).contentEquals(source))
    val moved = source.copyOf()
    for (y in 0 until h) for (x in 0 until 155) moved[y*w+x+2]=source[y*w+x]
    val align = MotionAligner(w,h,source)
    val pose = align.estimate(moved)
    check(pose.error.isFinite())
    val field = MotionField.estimate(ByteArray(w*h){source[it].toByte()},ByteArray(w*h){moved[it].toByte()},w,h,pose)
    check(abs(field.offset(80,160,0)-2f)<.3f)
    check(abs(field.offset(400,160,0))<.1f)
    val registered = MotionStack(w,h,source)
    check(registered.add(moved))
    registered.buildMask()
    val masked = registered.render(registered.compose(MotionStyle.BLUR),MotionStyle.BLUR,100,true)
    var unchanged=0
    var n=0
    for (y in 60 until 340) for (x in 40 until 110) {
        val i = y*w+x
        if (masked[i] == source[i]) unchanged++
        n++
    }
    println("Parallax: corrected "+unchanged+" / "+n)
    check(unchanged > n*.94)
    val s = MotionStack(w,h,source)
    val changed = source.copyOf()
    for (y in 100..160) for(x in 120..170) changed[y*w+x] = -1
    check(s.add(changed))
    check(s.add(source))
    s.buildMask()
    check(s.render(s.compose(MotionStyle.TRAILS),MotionStyle.TRAILS,100,false)[130*w+140] == -1)
}

private fun checkFusion() {
    // Alta resolução e cor própria em área estática. Máscara totalmente ativa à direita.
    val ref=IntArray(16){gray(if(it%4<2) 30 else 220)}
    val effect=IntArray(16){gray(100)}
    val mask=ByteArray(16){if(it%4<2) 0 else -1}
    val protect=ByteArray(16)
    for (a in listOf(0,90,180,270)) {
        val w=if(a%180==0) 16 else 12
        val h=if(a%180==0) 12 else 16
        fun col(i:Int) = when(a){ 90-> i/w; 180->15-i%w; 270->15-i/w; else->i%w }
        val original=IntArray(w*h){gray(if(col(it)<8) 30+it%3 else 220)}
        val pixels=original.copyOf()
        val fusion=MotionFusion(4,4,ref,mask,protect,effect,MotionStyle.BLUR,100,16,12,a)
        for(row in 0 until h step 5) {
            val height=min(5,h-row)
            val strip=original.copyOfRange(row*w,(row+height)*w)
            fusion.blendStrip(strip,row,height)
            strip.copyInto(pixels,row*w)
        }
        for(i in pixels.indices) {
            if(col(i)<6) check(pixels[i]==original[i])
            if(col(i)==7) check((pixels[i] and 255)<36)
            if(col(i)>=10) check(pixels[i]==gray(100))
        }
        val safe=original.copyOf()
        MotionFusion(4,4,ref,mask,ByteArray(16){-1},effect,MotionStyle.BLUR,100,16,12,a).blendStrip(safe,0,h)
        check(safe.contentEquals(original))
    }
    val normal=MotionGeometry.corners(4000,3000,3000,4000,90,false,0)
    check(normal.contentEquals(floatArrayOf(3000f,0f,3000f,4000f,0f,0f)))
    val mirror=MotionGeometry.corners(4000,3000,3000,4000,90,true,0)
    check(mirror.contentEquals(floatArrayOf(0f,0f,0f,4000f,3000f,0f)))
    val frame=IntArray(3000*32) { gray(if(it%3000<1500) 30 else 220) }
    val fusion=MotionFusion(4,4,ref,mask,protect,effect,MotionStyle.BLUR,100,3000,4000,0)
    for(y in 0 until 4000 step 32) {
        fusion.blendStrip(frame,y,32)
        check(frame[0]==gray(30) && frame.last()==gray(100))
    }
}

fun main() {
    println("Native library loaded: "+NativeCore.available)
    checkSelectionAndProgress()
    checkLightingAndLocalMotion()
    checkFusion()
    println("Hybrid checks OK")
}
