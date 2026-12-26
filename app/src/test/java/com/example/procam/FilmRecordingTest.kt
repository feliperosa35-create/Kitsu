package com.example.procam

import android.util.Size
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class FilmRecordingTest {
    @Test fun filmRatesAndSizes() {
        for (rate in listOf(24,25,30,60)) {
            for ((w, h) in listOf(1280 to 720,1920 to 1080,2560 to 1440,1920 to 1440,1440 to 1440)) {
                assertNull("$w x $h at $rate",filmRestriction(w,h,rate,false,true))
            }
        }
        assertNotNull(filmRestriction(1920,1080,30,true,true))
        assertNotNull(filmRestriction(1920,1080,120,false,true))
        assertNotNull(filmRestriction(3840,2160,30,false,true))
        assertNull(filmRestriction(3840,2160,30,false,false))
        assertNotNull(filmRestriction(3840,2160,60,false,false))
    }

    @Test fun matchRecorderToSelection() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        val a = controller.get()
        a.findViewById<android.view.View>(R.id.modeVideo).performClick()
        a.toggleAnalogMode()
        assertTrue(a.filmPreviewActive() && a.film.showLook && !a.isPhotoMode())
        a.resOptions = listOf(Size(1920,1080),Size(2560,1440))
        a.spRes.adapter = CaptureOptionAdapter(a,a.resOptions.map { a.resLabel(it) })
        a.videoSize = a.resOptions[1]
        a.spRes.setSelection(0)
        a.syncVideoSelection()
        assertEquals(Size(1920,1080),a.videoOutputSize())
        assertEquals(30,a.effRecFps())
        assertNull(a.filmVideoBlockReason())
        a.spRes.setSelection(1)
        a.syncVideoSelection()
        assertEquals(Size(2560,1440),a.videoOutputSize())
        assertNull(a.filmVideoBlockReason())
        assertEquals(30,a.effRecFps())
        a.videoAspect=PhotoAspect.STANDARD
        assertEquals(Size(1920,1440),a.videoOutputSize())
        assertEquals("1920x1440",a.resLabel(a.videoOutputSize()))
        assertNull(a.filmVideoBlockReason())
        a.videoAspect=PhotoAspect.WIDE
        a.forcedFps=48
        a.updateStatus()
        assertTrue(a.findViewById<TextView>(R.id.tvStatus).text.toString().contains("48 fps"))
        a.forcedFps=0
        a.hdrMode=1
        assertNotNull(a.filmVideoBlockReason())
        controller.destroy()
    }
}
