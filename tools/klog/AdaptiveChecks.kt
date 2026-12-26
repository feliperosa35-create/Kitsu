package com.example.procam

import java.nio.ByteBuffer
import java.nio.ByteOrder

private fun selection() {
    val s=RawStream(16,1920,1080,33_333_333,0,1920,1080,1023)
    val packed=s.copy(bits=10)
    val limits=RawLimits(1280,720,30,4_300_000,100_000_000)
    check(limits.rank(listOf(packed,s,s)).first()==s)
    check(limits.rank(listOf(packed,s),packed.id).first()==packed)
    val unknown=packed.copy(minNs=0,stallNs=-1)
    val delay=s.copy(stallNs=100_000_000)
    check(limits.rank(listOf(delay,unknown))==listOf(unknown,delay))
    check(limits.rank(listOf(delay))==listOf(delay))
    check(limits.rank(listOf(s.copy(minNs=40_000_000))).isEmpty())
    check(limits.copy(fps=24).problem(s.copy(minNs=40_000_000))==null)
    check(limits.copy(previewMinNs=45_000_000).problem(packed)!=null)
    check(limits.copy(free=1).rank(listOf(s,packed),s.id).isEmpty())
    check(s.memory(921600)>packed.memory(921600))
    val bad=listOf(s.copy(activeWidth=0),s.copy(activeHeight=400),s.copy(bits=14),
        s.copy(width=4000,height=3000),packed.copy(white=4095),packed.copy(width=1918))
    check(limits.rank(bad).isEmpty())
    check(!KLogPolicy.cooling(1,0))
    check(!KLogPolicy.cooling(5,6))
    check(KLogPolicy.cooling(600000,1))
    check(!KLogPolicy.cooling(600001,1))
    check(KLogPolicy.optionalRates(listOf(15,24,30))==listOf(15))
    check(KLogPolicy.optionalRates(listOf(15,20,30,20))==listOf(20,15))
    check(KLogPolicy.points(false,101)==0)
    check(KLogPolicy.points(true,15)==0)
    check(KLogPolicy.points(true,1024)==256)
    check(KLogPolicy.points(true,101,64)==64)
    check(generateSequence(101,KLogPolicy::lower).take(4).toList()==listOf(101,64,16,0))
    for (n in listOf(16,32,64,101,128,256)) {
        check(KLogPolicy.points(true,n)==n)
        val curve=KLog.points(n)
        check(curve.size==2*n && curve[0]==0f && curve.last()==1f)
        for (i in 2 until curve.size) check(curve[i]>curve[i-2])
    }
}

private fun cadence() {
    fun trial(fps:Int,rate:Int=fps,cost:Long=9_000_000,skip:Int=0,wall:Int=rate):Boolean {
        val probe=RawProbe(fps)
        for(i in 1L..13L) {
            val time=(i+if (i>=9) skip else 0)*1_000_000_000/rate
            val start=i*1_000_000_000/wall
            val result=probe.add(time,start,start+if (i<=3) 120_000_000 else cost)
            if (i==13L) return checkNotNull(result).accepted
            check(result==null)
            check(probe.add(time,start,start+cost)==null)
        }
        error("Resultado ausente")
    }
    for (fps in listOf(15,20,24,25,30)) check(trial(fps))
    check(!trial(30,24))
    check(!trial(30,cost=34_000_000))
    check(!trial(30,skip=1))
    check(!trial(30,wall=18))
    check(trial(20,cost=40_000_000))
}

private fun unpack() {
    check(NativeCore.available)
    val lut=ByteBuffer.allocateDirect(KLog.RAW_BYTES).apply { put(KLog.rawTable(1.0)); rewind() }
    for(bits in listOf(10,12)) {
        val stride=24
        val low=bits-8
        val mask=(1 shl low)-1
        val group=8/low
        val white=(1 shl bits)-1
        val c=floatArrayOf(16f,16f,16f,16f,white.toFloat(),1f,1f,1f,1f,
            1f,0f,0f,0f,1f,0f,0f,0f,1f,1f)
        val raw=ByteBuffer.allocateDirect(12*2*8).order(ByteOrder.LITTLE_ENDIAN)
        val packed=ByteBuffer.allocateDirect(7*stride+12*bits/8)
        for(y in 0 until 8) for (x in 0 until 12 step group) {
            val base=y*stride+x/group*(group+1)
            var tail=0
            for (j in 0 until group) {
                val sample=((x+j)*151+y*73+21) and white
                raw.putShort((y*12+x+j)*2,sample.toShort())
                packed.put(base+j,(sample shr low).toByte())
                tail=tail or ((sample and mask) shl (j*low))
            }
            packed.put(base+group,tail.toByte())
        }
        for(cfa in 0..3) {
            val geo=intArrayOf(12,8,stride,2,2,8,6,8,6,cfa,2,0,0,12,8,0,0,bits)
            val out=ByteBuffer.allocateDirect(8*6*4)
            val ref=ByteBuffer.allocateDirect(out.capacity())
            check(NativeCore.klogRaw(raw,ref,lut,geo.copyOf(17),c))
            check(NativeCore.klogRaw(packed,out,lut,geo,c))
            check(out==ref)
            check(!NativeCore.klogRaw(packed,out,lut,geo.copyOf().apply { this[2]=4 },c))
            check(!NativeCore.klogRaw(packed,out,lut,geo.copyOf().apply { this[17]=8 },c))
        }
    }
}

fun main(args:Array<String>) {
    selection()
    cadence()
    println("Selection, curves and cadence OK")
    if ("--native" in args) {
        unpack()
        println("RAW10 and RAW12 JNI OK")
    }
}
