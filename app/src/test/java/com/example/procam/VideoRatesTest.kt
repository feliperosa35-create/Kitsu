package com.example.procam

import org.junit.Assert.*
import org.junit.Test

class VideoRatesTest {
    private val start=123_000_000_000L
    private val second=1_000_000_000L

    @Test fun standardRecorderShowsPreviewAndCameraButNeverInventsFileFps() {
        val v=VideoRates()
        v.begin(start,false,null)
        assertNull(v.poll(start+second,null))
        repeat(60) { v.captured.incrementAndGet() }
        repeat(56) { v.previewUpdated(false,start+(it+1)*second/28) }
        v.previewUpdated(true,start+2*second) // inactive surface
        val s=checkNotNull(v.poll(start+2*second,null))
        assertEquals(30.0,s.camera,.00001)
        assertEquals(28.0,s.preview,.00001)
        assertNull(s.encoded)
        assertNull(s.gl)
        assertNull(s.sent)
        assertFalse(s.panel().contains("Saída"))
    }

    @Test fun glSwapsAreIndependentOfPreviewTextureUpdatesAndOfMuxerOutput() {
        val v=VideoRates()
        v.inputs=10; v.sent=9
        v.begin(start,true,7)
        v.inputs+=58; v.sent+=56; v.previews+=56
        repeat(60) { v.captured.incrementAndGet() }
        repeat(48) {
            v.previewUpdated(true,start+(it+1)*second/24)
            v.previewUpdated(false,start+(it+1)*second/24+1)
        }
        val s=checkNotNull(v.poll(start+second*2,61))
        assertEquals(30.0,s.camera,1e-6)
        assertEquals(29.0,s.gl!!,1e-6)
        assertEquals(28.0,s.sent!!,1e-6)
        assertEquals(27.0,s.encoded!!,1e-6)
        assertEquals(24.0,s.preview,1e-6)
    }

    @Test fun cadenceWithFractionalFpsAndUnevenUiPolling() {
        val v=VideoRates()
        v.begin(start,true,0L)
        var frame=1
        for(i in 1..6) {
            val now=start+i*2_033_000_000L
            while(start+frame*10*second/293 <= now) {
                v.previewUpdated(true,start+frame*10*second/293)
                frame++
            }
            assertEquals(29.3,checkNotNull(v.poll(now,0L)).preview,.001)
        }
    }

    @Test fun pauseAndNextTakeDoNotReusePreviousMeasurement() {
        val v=VideoRates()
        v.begin(start,true,0)
        repeat(60) { v.previewUpdated(true,start+(it+1)*second/30) }
        assertEquals(30.0,checkNotNull(v.poll(start+second*2,59)).preview,1e-6)
        assertEquals(0.0,checkNotNull(v.poll(start+second*4,59)).preview,0.0)
        v.end()
        assertNull(v.sample)
        assertNull(v.poll(start+second*7,59))
        v.begin(start+second*8,false,0L)
        repeat(54) { v.previewUpdated(false,start+second*8+(it+1)*second/27) }
        val s=checkNotNull(v.poll(start+second*10,52))
        assertEquals(27.0,s.preview,1e-6)
        assertEquals(26.0,s.encoded!!,1e-6)
        assertNull(s.gl)
    }

    @Test fun longStallCountsMissingTime() {
        val v=VideoRates()
        v.begin(start,false,null)
        repeat(30) { v.previewUpdated(false,start+(it+1)*second/30) }
        assertEquals(15.0,checkNotNull(v.poll(start+second*2,null)).preview,0.51)
    }
}
