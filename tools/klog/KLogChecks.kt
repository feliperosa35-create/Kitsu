package com.example.procam

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.*

private fun checkNear(a: Double,b: Double,t: Double=1e-8) = check(abs(a-b)<t) { "$a != $b" }
private fun u(b: Byte) = b.toInt() and 255

private fun checkRaw() {
    check(NativeCore.available)
    val table = ByteBuffer.allocateDirect(KLog.RAW_BYTES).apply { put(KLog.rawTable(1.0)); rewind() }
    val src=ByteBuffer.allocateDirect(32*26).order(ByteOrder.LITTLE_ENDIAN)
    val dst=ByteBuffer.allocateDirect(8*18*4)
    val g=intArrayOf(12,26,32,2,2,8,20,8,18,0,2,0,0,12,26,0,0)
    val c=floatArrayOf(64f,64f,64f,64f,4064f, 1f,1f,1f,1f, 1f,0f,0f, 0f,1f,0f, 0f,0f,1f,1f)
    for (x in listOf(0.0,.0055,.02,.09,.18,.45,.72,1.0)) {
        for (y in 0 until 26) for (i in 0 until 12) src.putShort(y*32+2*i,(64+x*4000).roundToInt().toShort())
        for (cfa in 0..3) {
            g[9]=cfa
            check(NativeCore.klogRaw(src,dst,table,g,c))
            for (i in 0 until dst.capacity()) {
                val expected=if(i%4==3)255 else (KLog.encode(x)*255).roundToInt()
                check(abs(u(dst.get(i))-expected)<=1)
            }
        }
    }
    check(!NativeCore.klogRaw(src,src,table,g,c))
    for (y in 0 until 26) for (i in 0 until 12) src.putShort(y*32+2*i,244)
    g[15]=2; g[16]=2
    val shaded=c+FloatArray(16) { 2f }
    check(!NativeCore.klogRaw(src,dst,table,g,c))
    for (boost in listOf(1f,2f,1f)) {
        shaded[18]=boost
        check(NativeCore.klogRaw(src,dst,table,g,shaded))
        val expected=(KLog.encode(.09*boost)*255).roundToInt()
        for (i in 0 until dst.capacity()) if(i%4!=3) check(abs(u(dst.get(i))-expected)<=1)
    }
    g[15]=0; g[16]=0
    check(NativeCore.klogRaw(src,dst,table,g,c))
    check(abs(u(dst.get(0))-KLog.encode(.045)*255)<1.1)
    check(!NativeCore.klogRaw(src,dst,table,g.copyOf(7),c))
    g[2]=5
    check(!NativeCore.klogRaw(src,dst,table,g,c))
    println("RAW JNI: OK")
}

private fun benchRaw() {
    val w=1280
    val h=720
    val input=ByteBuffer.allocateDirect(2*w*h).order(ByteOrder.LITTLE_ENDIAN)
    for (i in 0 until w*h) input.putShort((64+i%3800).toShort())
    input.rewind()
    val out=ByteBuffer.allocateDirect(4*w*h)
    val lut=ByteBuffer.allocateDirect(KLog.RAW_BYTES).apply { put(KLog.rawTable(1.0)); rewind() }
    val geometry=intArrayOf(w,h,w*2,0,0,w,h,w,h,0,4,0,0,w,h,0,0)
    val base=floatArrayOf(64f,64f,64f,64f,4064f, 1.5f,1f,1f,1.8f, 1.4f,-.2f,-.2f, -.1f,1.2f,-.1f, 0f,-.5f,1.5f,1.25f)
    val grid=base+FloatArray(17*13*4) { 1f+.15f*((it/4%17-8)/8f).let { v-> v*v } }
    val times=List(2) { mutableListOf<Double>() }
    repeat(50) { step ->
        val m=step%2
        geometry[15]=m*17
        geometry[16]=m*13
        val start=System.nanoTime()
        check(NativeCore.klogRaw(input,out,lut,geometry,if(m==0) base else grid))
        if (step>=10) times[m].add((System.nanoTime()-start)/1e6)
    }
    times.forEachIndexed { i,t ->
        t.sort()
        println("720p CPU grid=$i median=${(t[9]+t[10])/2} ms p95=${t[18]} ms")
    }
}

private fun luts(dir: File) {
    dir.mkdirs()
    fun value(v: Double)="%.8f".format(Locale.US,v)
    for (size in listOf(33,65)) {
    val file=if (size==33) "Kitsu_KLog_Rec709_33.cube" else "Kitsu_KLog_Rec709.cube"
    val axis=List(size){ value(KLog.display(it.toDouble()/(size-1))) }
    File(dir,file).bufferedWriter().use { w->
        w.appendLine("TITLE \"Kitsu K-Log v1 to Rec709\"")
        w.appendLine("LUT_3D_SIZE $size")
        w.appendLine("DOMAIN_MIN 0 0 0")
        w.appendLine("DOMAIN_MAX 1 1 1")
        for (b in axis) for (g in axis) for (r in axis) w.appendLine("$r $g $b")
    }
    check(File(dir,file).useLines { it.count() }==size*size*size+4)
    }
    File(dir,"KLog_stops.csv").bufferedWriter().use { w->
        w.appendLine("EV,linear,Y,instantaneous_codes_per_EV")
        for (i in -600..347) {
            val ev=i/100.0
            val x=.09*2.0.pow(ev)
            w.appendLine(listOf(ev,x,16+219*KLog.encode(x),KLog.density(x)).joinToString(",") { value(it) })
        }
    }
    File(dir,"Kitsu_KLog_Linear.cube").bufferedWriter().use { w->
        w.appendLine("TITLE \"Kitsu K-Log v1 to normalized linear RGB\"")
        w.appendLine("LUT_1D_SIZE 4096")
        for (i in 0..4095) {
            val v=value(KLog.decode(i/4095.0))
            w.appendLine("$v $v $v")
        }
    }
    File(dir,"KLog_referencias.csv").bufferedWriter().use { w->
        w.appendLine("linear,EV_relative_to_gray,log_percent,Y8_limited,Y8_full,display_percent")
        for (x in listOf(0.0,.0028125,.005625,.01125,.02,.0225,.045,.09,.18,.36,.45,.72,1.0)) {
            val y=KLog.encode(x)
            val ev=if(x>0) value(log2(x/.09)) else ""
            w.appendLine("${value(x)},$ev,${value(100*y)},${(16+219*y).roundToInt()},${(255*y).roundToInt()},${value(100*KLog.display(y))}")
        }
    }
}

fun main(args:Array<String>) {
    checkNear(KLog.encode(0.0),0.0)
    checkNear(KLog.encode(1.0),1.0)
    checkNear(KLog.encode(.09),.4198193654371986)
    checkNear(KLog.encode(.45),.7999204385013353)
    val h=1e-7
    checkNear((KLog.encode(.02+h)-KLog.encode(.02))/h, KLog.encode(.02)/.02, .00002)
    for (x in listOf(.05,.09,.15)) checkNear(KLog.trim(x,KLog.grayGain(x)),.09)
    var maxError=0.0
    var previous=-1.0
    for (i in 0..1000000) {
        val x=i/1e6
        val y=KLog.encode(x)
        check(y>previous)
        previous=y
        maxError=max(maxError,abs(KLog.decode(y)-x))
    }
    check(maxError<1e-12)
    println("Round trip worst error $maxError")
    for (n in listOf(16,32,64,101,128,256)) {
        val curve=KLog.points(n)
        var worst=0.0
        var j=2
        for (i in 0..1000000) {
            val x=i/1e6
            while (x>curve[j]) j+=2
            val y=curve[j-1]+(x-curve[j-2])/(curve[j]-curve[j-2])*(curve[j+1]-curve[j-1])
            worst=max(worst,219*abs(y-KLog.encode(x)))
            checkNear(KLog.unpack(y,curve),x,0.000001)
        }
        println("$n points max error $worst nominal Y8 intervals")
        check(worst<.401)
    }
    for (n in listOf(0,16,32,64,101,128,256)) for (k in listOf(.5,1.0,2.0)) {
        val a=KLogLook(n,k,false).table()
        val b=KLogLook(n,k,true).table()
        check(a.contentEquals(b))
        for (off in listOf(0,1024)) {
            val white=KLog.encode(minOf(1.0,k))
            check(a[off]==0f)
            checkNear(a[off+1023].toDouble(),if (off==0) white else KLog.display(white),1e-6)
            for (i in 1..1023) check(a[i+off]>=a[i+off-1])
        }
    }
    check(KLog.reserve(0,.33333334f,-6,6)==-3)
    check(KLog.reserve(-5,.33333334f,-6,6)==-6)
    check(KLog.reserve(2,.5f,-4,4)==0)
    check(KLog.reserve(0,0f,0,0)==0)
    check(KLog.reserve(1,.5f,0,4)==0)
    checkNear(KLog.grayEv(.045),1.0)
    checkNear(KLog.grayEv(.18),-1.0)
    for (x in listOf(.07,.09,.10,.12)) {
        val old=.09*(1-x)/(.91*x)
        checkNear(KLog.linearFromLegacy(old),KLog.grayGain(x))
    }
    for (gain in listOf(.7071068,.8,1.0,1.25,1.4142135))
        for (i in 0..1000) {
            val x=i/1000.0
            checkNear(KLog.decode(KLog.encode(KLog.trim(x,gain))),minOf(1.0,gain*x))
        }
    check(KLog.floorBps(1920,1080,30,false)==20000000)
    check(KLog.floorBps(1280,720,30,true)==8000000)
    check(KLog.safeGain(1.0) && !KLog.safeGain(1.45) && !KLog.safeGain(Double.NaN))
    check(KLog.stable(listOf(.09,.09,.09,.091,.089,.09,.095))==.09)
    check(KLog.stable(listOf(.09,.11,.10,.09,.11,.12,.08))==null)
    val ts=listOf(100L,200L,400L,800L,1600L)
    val samples=listOf(.021,.043,.09,.19,.41)
    val profile=KResponse.fit(samples,ts)
    check(KResponse.parse(profile.serialize())==profile)
    check(KResponse.parse("0.5,NaN")==null)
    check(runCatching { KResponse.fit(samples.reversed(),ts) }.isFailure)
    for (i in 0..4) checkNear(profile.map(samples[i]),.09*ts[i]/400)
    check(profile.map(0.0)==0.0 && profile.map(1.0)==1.0)
    for (i in -300..300) check(KLog.density(.09*2.0.pow(i/100.0))>=12)
    check(KLog.density(.09/16)<12)
    check(KBlue.bytes.size==4096 && (0..255).all { k -> KBlue.bytes.count { u(it)==k }==16 })
    println("Calibration, GPU LUT, blue noise, EV, bitrate and response checks OK")
    if ("--mp4" in args) {
        val folder=File(System.getProperty("klog.samples"))
        for ((name,want) in listOf("avc" to KLogTags(true,true,true),"hevc" to KLogTags(true,true,true),
                "full" to KLogTags(false,true,true),"other" to KLogTags(true,false,true),
                "hdr" to KLogTags(true,false,false),"absent" to null,"broken" to null)) {
            val found=File(folder,"$name.mp4").inputStream().use { KLogMp4.read(it.channel) }
            check(found==want) { "$name $found != $want" }
            println("$name · $found")
        }
    }
    if ("--native" in args) checkRaw()
    if ("--bench" in args) benchRaw()
    args.firstOrNull { !it.startsWith("--") }?.let { luts(File(it)) }
    println("K-Log checks OK")
}
