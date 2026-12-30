package com.example.procam

import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class SettingsOrganizationTest {
    private fun descendants(v: View): Sequence<View> = sequence {
        yield(v)
        if (v is ViewGroup) for (i in 0 until v.childCount) yieldAll(descendants(v.getChildAt(i)))
    }
    private fun labels(v: View) = descendants(v).filterIsInstance<TextView>().map { it.text.toString() }.toList()

    @Test fun guidesOnlyCompositionAndToolsRetainControls() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        val a = controller.get()
        a.selectMode(MainActivity.MODE_VIDEO)
        a.openCameraSettings(MainActivity.CameraSettings.GUIDES)
        val guides = a.findViewById<View>(R.id.cameraSettingsPanel)
        val texts = labels(guides)
        assertTrue(texts.contains(uiText("Composição")))
        for (label in listOf("Virar gravando","Selfie (câmera frontal)","20 Mbps","100 Mbps","Painel","LUT ao vivo • vídeo"))
            assertFalse(texts.contains(uiText(label)))
        a.toggleSettingsSheet(R.id.secFerr)
        val tools = a.findViewById<View>(R.id.secFerr)
        assertTrue(descendants(tools).any { it.id == R.id.spLive })
        assertTrue(descendants(tools).any { it.id == R.id.tvLast })
        assertFalse(descendants(a.findViewById<View>(R.id.secVideo)).any { it.id == R.id.spLive })
        val panel = a.findViewById<View>(R.id.captureToolsPanel)
        val flip = descendants(panel).filterIsInstance<TextView>().single { it.text == uiText("Virar gravando") }
        val before = a.flipWhileRecordingEnabled
        flip.performClick()
        assertEquals(!before, a.flipWhileRecordingEnabled)
        val choice = if (a.selfieMirror == SelfieMirror.REAL) SelfieMirror.DEFAULT else SelfieMirror.REAL
        descendants(panel).filterIsInstance<TextView>().single { it.text == uiText(SelfieMirror.labels[choice]) }.performClick()
        assertEquals(choice,a.selfieMirror)
        a.setLocked(true)
        assertFalse(descendants(panel).filterIsInstance<TextView>().single { it.text == uiText("Virar gravando") }.isEnabled)
        a.setLocked(false)
        a.selectMode(MainActivity.MODE_PHOTO, keepSheet=true)
        assertFalse(labels(panel).contains(uiText("Virar gravando")))
        assertTrue(labels(panel).contains(uiText("Selfie (câmera frontal)")))
        controller.destroy()
        assertTrue(a.ioExec.isShutdown)
        assertTrue(a.procExec.isShutdown)
    }

    @Test fun lutQualityIsIndependentOfAnalogEffectSelection() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        val a = controller.get()
        a.toggleAnalogMode()
        val cats = a.findViewById<LinearLayout>(R.id.analogCats)
        val category = descendants(cats).filterIsInstance<TextView>().single { it.text == uiText("Qualidade LUT") }
        category.performClick()
        val items = a.findViewById<LinearLayout>(R.id.analogItems)
        assertEquals(2, items.childCount)
        val before = a.film.videoLutMode
        val next = a.film.videoLutModes.single { it != before }
        val card = items.getChildAt(a.film.videoLutModes.indexOf(next))
        card.performClick()
        assertEquals(next, a.film.videoLutMode)
        assertTrue(card.isSelected)
        assertSame(card,items.getChildAt(a.film.videoLutModes.indexOf(next)))
        assertEquals(next == VideoLutMode.LIGHT,a.getSharedPreferences("lut_live",0).getBoolean("fast",true))
        controller.destroy()
        assertTrue(a.ioExec.isShutdown)
        assertTrue(a.procExec.isShutdown)
    }
}
