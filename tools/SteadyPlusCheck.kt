package com.example.procam

import kotlin.math.*
import java.nio.ByteBuffer

/** Ensaio local da matemática e das duas funções JNI usadas pelo assistente. */
fun main() {
    val dt = 1f/30f
    check(PlusMath.EXP_NS == 8_333_333L)
    check(PlusMath.isoNeeded(200, 16_666_667L) == 400)
    check(PlusMath.isoNeeded(100, 2_000_000L).coerceIn(100,800) == 100)
    check(PlusMath.isoNeeded(800, 33_333_333L).coerceIn(100,800) == 800)
    val progress = PlusMath.progress(120,24.0,1000.0,1000)
    check((24 * (1000.0/24).pow(progress/1000.0)).roundToInt() == 120)
    for (f in listOf(24,25,30,50,60,120)) {
        for (on in listOf(false,true)) for (steady in listOf(false,true)) for (full in listOf(false,true))
            check(PlusMath.fps(f,on,steady,full) == if (on && steady && !full) min(f,30) else f)
    }
    println("Pós, ISO, slider 1/120 = $progress, FPS OK")
    check(!PlusMath.gate(false,0.45f) && PlusMath.gate(false,0.44f))
    check(PlusMath.gate(true,0.80f) && !PlusMath.gate(true,0.81f))
    var value = 0f
    repeat(12) { value = PlusMath.blend(value,true,dt) }
    check(abs(value-(1f-exp(-1f))) < 1e-5f)
    repeat(120) { value = PlusMath.blend(value,false,dt) }
    check(value < 0.001f)
    check(PlusMath.roll(0.1f,0.1f,1f)==0f)
    var count = 0
    for (aspect in listOf(9f/16,16f/9,3f/4,1f)) for (zoom in listOf(1.06f,1.11f,1.16f)) {
        for (deg in -10..10) for (dx in listOf(-0.028f,0f,0.028f)) for (dy in listOf(-0.028f,0f,0.028f)) {
            val a = PlusMath.roll(deg.toFloat()*PI.toFloat()/180f,0f,1f)
            check(abs(a) <= PlusMath.MAX_ROLL)
            val r = FloatArray(16)
            PlusMath.rotation(r,a,aspect)
            val u = r[0]*dx + r[4]*dy
            val v = r[1]*dx + r[5]*dy
            for (i in listOf(0,1,4,5)) r[i] /= zoom
            r[12] = 0.5f + u - (r[0]+r[4])*0.5f
            r[13] = 0.5f + v - (r[1]+r[5])*0.5f
            val extra = PlusMath.fit(r)
            check(extra >= 1f)
            for (x in 0..1) for (y in 0..1) {
                check(r[0]*x + r[4]*y + r[12] in -0.00001f..1.00001f)
                check(r[1]*x + r[5]*y + r[13] in -0.00001f..1.00001f)
            }
            count++
        }
    }
    println("Horizonte, rampa e $count recortes OK")
    check(NativeCore.available && NativeCore.steadyVersion() == 4)
    fun edge(center: Int, tilt: Int) = ByteArray(45*80) { index ->
        val row = index/45
        val shift = (tilt*(row-3.5)/72).roundToInt()
        val x = index % 45 - center - shift
        // Uma transição amostrada em 3 colunas e textura vertical para medir deslocamento.
        val value = when { x < -1 -> 25; x == -1 -> 85; x == 0 -> 165; else -> 225 }
        (value + row % 11 * 2).toByte()
    }
    check(RollingSamples.tilt(ByteArray(45*80)).isNaN())
    // Uma borda perfeitamente lisa e sem textura pode não oferecer pontos para o tracker.
    val noDetail = RollingSamples()
    val beforeFlat=ByteArray(45*80) { if (it%45 >= 18) 225.toByte() else 25 }
    val afterFlat=ByteArray(45*80) { if (it%45 >= 22) 225.toByte() else 25 }
    val flatPose=FloatArray(4)
    check(NativeCore.motionEstimate(beforeFlat,afterFlat,45,80,flatPose))
    noDetail.add(dt,RollingSamples.tilt(afterFlat),flatPose[0],flatPose[1],flatPose[3])
    check(noDetail.count==0)
    val stats = RollingSamples()
    repeat(60) { n ->
        val sign = if(n%2==0) 1 else -1
        val before = edge(18,3*sign)
        val after = edge(18+4*sign,3*sign)
        val pose=FloatArray(4)
        check(NativeCore.motionEstimate(before,after,45,80,pose))
        check(pose[0] == sign*4f && pose[1] == 0f) { pose.contentToString() }
        stats.add(dt,RollingSamples.tilt(after),pose[0],pose[1],pose[3])
        if(n==18) check(stats.rho() == null)
    }
    check(stats.count == 60)
    val rho = checkNotNull(stats.rho())
    check(abs(rho-0.75f)<0.01f)
    println("Pan bidirecional sintético · ${stats.readoutSeconds()*1000} ms · rho=$rho")
    for (tilt in listOf(0f,10f,13f,Float.NaN)) {
        val invalid = RollingSamples()
        repeat(60) { invalid.add(dt,tilt,2f,0f,0f) }
        check(invalid.rho()==null)
    }
    val invalidSamples = RollingSamples()
    for (d in listOf(0.001f,0.019f,0.051f,0.1f)) invalidSamples.add(d,3f,4f,0f,0f)
    invalidSamples.add(dt,3f,0f,3f,0f)
    invalidSamples.add(dt,3f,1f,0f,16f)
    invalidSamples.add(dt,3f,1f,0f,Float.POSITIVE_INFINITY)
    check(invalidSamples.count==0)
    val a=ByteBuffer.allocateDirect(90*160*4)
    val b=ByteBuffer.allocateDirect(90*160*4)
    for(i in 0 until 90*160) {
        val x = i%90
        val y = i/90
        fun tone(u:Int) = (120+40*sin(0.33*u)+35*sin(y*0.49)+23*cos(0.13*u-0.23*y)).roundToInt().toByte()
        repeat(3) { a.put(tone(x)); b.put(tone(x-2)) }
        a.put(255.toByte()); b.put(255.toByte())
    }
    for(axis in 0..1) for(sign in listOf(1f,-1f)) {
        check(NativeCore.steadyTune(rho,axis,sign,1f))
        val st=FloatArray(16)
        check(NativeCore.steadyStep(a,b,st,0.5625f,dt,1,0f,0f))
        check(hypot(st[14],st[15]).isFinite())
    }
    check(NativeCore.steadyTune(0f,0,1f,1f))
    println("v4 · motionEstimate, steadyTune e steadyStep OK")
}