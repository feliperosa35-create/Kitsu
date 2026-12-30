package com.example.procam

import java.io.*
import org.junit.Assert.*
import org.junit.Test

class ClipRateTest {
    private fun bytes(block: DataOutputStream.()->Unit):ByteArray {
        val stream=ByteArrayOutputStream()
        DataOutputStream(stream).use(block)
        return stream.toByteArray()
    }
    private fun box(name:String,body:ByteArray,large:Boolean=false)=bytes {
        writeInt(if(large) 1 else body.size+8)
        writeBytes(name)
        if(large) writeLong(body.size+16L)
        write(body)
    }
    private fun track(type:String,version:Int,frames:Int,scale:Int,ticks:Long):ByteArray {
        val mdhd=box("mdhd",bytes {
            writeInt(version shl 24)
            write(ByteArray(if(version==1)16 else 8))
            writeInt(scale)
            if(version==1) writeLong(ticks) else writeInt(ticks.toInt())
            writeInt(0)
        })
        val hdlr=box("hdlr",ByteArray(8)+type.toByteArray())
        val sz=box("stsz",bytes { writeInt(0);writeInt(0);writeInt(frames);repeat(frames){ writeInt(80) } })
        return box("trak",box("mdia",mdhd+hdlr+box("minf",box("stbl",sz))))
    }
    private fun read(data:ByteArray):ClipRate? {
        val f=File.createTempFile("kitsu-index",".mp4")
        return try {
            f.writeBytes(data)
            f.inputStream().use { ClipIndex(it.channel).read() }
        } finally { f.delete() }
    }
    @Test fun selectsVideoEvenIfAudioIsFirstAndLonger() {
        val audio=track("soun",0,400,48000,540000)
        val video=track("vide",0,287,90000,900000)
        val rate=checkNotNull(read(box("mdat",ByteArray(1024),true)+box("moov",audio+video)))
        assertEquals(287L,rate.frames)
        assertEquals(28.7,rate.fps,.0001)
    }
    @Test fun supports64BitDurationsAndFractionalRates() {
        val rate=checkNotNull(read(box("moov",track("vide",1,300,600_000_000,6_006_000_000))))
        assertEquals(30000.0/1001,rate.fps,.00001)
    }
    @Test fun noGuessForTruncatedFragmentedOrInvalidData() {
        val video = track("vide",0,48,3000,6000)
        val valid = box("moov",video)
        for (bad in listOf(ByteArray(0),valid.copyOf(valid.size-1), ByteArray(40),
            box("moov",box("mvex",ByteArray(0))+video),box("moov",track("soun",0,120,100,1000)),
            box("moov",track("vide",0,60,30,0)),box("moov",track("vide",0,60,0,1000)),
            box("moov",track("vide",0,60,30000,0xffffffffL)),bytes { writeInt(1);writeBytes("moov");writeLong(Long.MAX_VALUE) }))
            assertNull(read(bad))
        assertNull(ClipRate.fromTrack(0,60,1))
        assertNull(ClipRate.fromTrack(1,30,1))
    }
}
