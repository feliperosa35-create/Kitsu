package com.example.procam

import android.graphics.*
import android.widget.*
import android.view.*
import android.util.Size
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@Config(sdk=[35], qualifiers="w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class IceTest {
    @Test fun viewfinder() {
        val app=org.robolectric.RuntimeEnvironment.getApplication()
        // Preferências antigas não devem reativar os modos em uma nova sessão.
        app.getSharedPreferences("steady",0).edit().putInt("mode",3).commit()
        app.getSharedPreferences("selfie1",0).edit().putInt("mode",3).commit()
        app.getSharedPreferences("video-native",0).edit().putString("mode","FULL").commit()
        val c=Robolectric.buildActivity(MainActivity::class.java).create()
        val a=c.get()
        val root=a.findViewById<FrameLayout>(android.R.id.content)
        fun v(id:Int) = a.findViewById<View>(id)
        val frame = a.findViewById<FrameLayout>(R.id.previewContainer)
        val dir=File(System.getenv("ICE_CHECKS") ?: "build/reports/kitsu-ice").also { it.mkdirs() }
        val sample=File(dir,"design.png")
        val img=if (sample.isFile) requireNotNull(BitmapFactory.decodeFile(sample.path)) else
            Bitmap.createBitmap(720,1120,Bitmap.Config.ARGB_8888).also { b ->
                val paint=Paint().apply {
                    shader=LinearGradient(0f,0f,720f,960f,Color.rgb(36,53,71),Color.rgb(242,204,186),Shader.TileMode.CLAMP)
                }
                Canvas(b).drawPaint(paint)
            }
        // Sample input for inspecting the layout without camera hardware.
        val picture=ImageView(a)
        picture.setImageBitmap(Bitmap.createBitmap(img,52,132,650,962))
        picture.scaleType=ImageView.ScaleType.CENTER_CROP
        frame.addView(picture,2,FrameLayout.LayoutParams(-1,-1))
        var w=720
        var h=1600
        val comparison=Bitmap.createBitmap(1536,1664,Bitmap.Config.ARGB_8888)
        comparison.eraseColor(Color.rgb(232,222,212))
        val board=Canvas(comparison)
        fun layout() {
            repeat(3) {
                root.forceLayout()
                root.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY))
                root.layout(0,0,w,h)
            }
        }
        fun render(key:String) {
            layout()
            val b=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
            root.draw(Canvas(b))
            if (key == "foto" || key == "filme") {
                board.save()
                board.translate(if(key=="foto") 32f else 784f,32f)
                board.clipPath(Path().apply { addRoundRect(0f,0f,w.toFloat(),h.toFloat(),46f,46f,Path.Direction.CW) })
                root.draw(board)
                board.restore()
                if (key == "filme") File(dir,"Kitsu_Paper_Simulacao.png").outputStream().use {
                    comparison.compress(Bitmap.CompressFormat.PNG,100,it)
                }
            }
            val reserve = when {
                a.recording || a.cleanView -> 0
                v(R.id.analogPanel).visibility == View.VISIBLE -> 582
                else -> 404
            }
            assertEquals(key,h-reserve-(if(reserve>0)120 else 0),frame.height)
            File(dir,"$key.png").outputStream().use {b.compress(Bitmap.CompressFormat.PNG,100,it)}
            println("Render $key: preview ${frame.width} x ${frame.height}, bottom ${v(R.id.bottomStack).height}")
        }
        render("foto")
        assertEquals("video/avc", a.codecMime(a.spCodec.selectedItemPosition))
        assertEquals(30, a.selectedFps)
        assertEquals(1920, a.pendingRes)
        assertEquals(25_000_000, a.bitrate)
        assertFalse(a.swAutoNr.isChecked || a.swOis.isChecked || a.swManual.isChecked)
        assertFalse(a.klog.selected || a.steadyActive() || a.filmPreviewActive() || a.adv.enabled)
        assertEquals(0,a.sbGrain.progress)
        assertEquals(0,a.effectiveSteady())
        assertFalse(a.selfie.enabled || a.selfie.active() || a.selfie.useRaw())
        val power=org.robolectric.Shadows.shadowOf(requireNotNull(a.getSystemService(android.os.PowerManager::class.java)))
        power.setCurrentThermalStatus(android.os.PowerManager.THERMAL_STATUS_SEVERE)
        assertTrue(a.thermalSevere() && !a.thermalCritical())
        power.setCurrentThermalStatus(android.os.PowerManager.THERMAL_STATUS_CRITICAL)
        assertTrue(a.thermalSevere() && a.thermalCritical())
        power.setCurrentThermalStatus(android.os.PowerManager.THERMAL_STATUS_NONE)
        assertFalse(a.thermalSevere() || a.thermalCritical())
        assertSame(v(R.id.topBar),v(R.id.btnHelp).parent)
        v(R.id.btnHelp).performClick()
        assertTrue(v(R.id.btnHelp).isSelected)
        v(R.id.btnHelp).performClick()
        assertFalse(v(R.id.btnHelp).isSelected)
        v(R.id.tvToast).visibility=View.GONE
        assertEquals(View.GONE, v(R.id.secKitsu).visibility)
        assertEquals(View.GONE,v(R.id.btnAudio).visibility)
        v(R.id.btnOptions).performClick()
        render("menu")
        v(R.id.btnTimer).performClick()
        v(R.id.btnClean).performClick()
        render("clean")
        assertTrue(a.dismissViewfinderPanel())
        assertEquals(3,a.timerSecs)
        v(R.id.btnTimer).performClick()
        assertEquals(10,a.timerSecs)
        v(R.id.btnTimer).performClick()
        assertEquals(0,a.timerSecs)
        v(R.id.tvToast).visibility=View.GONE
        v(R.id.btnLight).performClick()
        render("exposure")
        a.dismissViewfinderPanel()
        v(R.id.btnGuides).performClick()
        render("guides")
        a.dismissViewfinderPanel()
        v(R.id.modeVideo).performClick()
        a.videoSize=Size(1920,1080)
        a.spRes.adapter=CaptureOptionAdapter(a,listOf("1080p (1920x1080)"))
        a.updateLabels()
        assertEquals(0,a.effectiveSteady())
        assertFalse(a.steadyActive() || a.selfie.enabled)
        render("video")
        assertEquals(View.VISIBLE,v(R.id.btnAudio).visibility)
        assertFalse(a.steadyEnabled)
        a.recording=true
        a.shutterRecording=true
        a.setRecordingUi(true)
        render("recording")
        assertEquals(View.GONE,v(R.id.btnGallery).visibility)
        assertEquals(View.VISIBLE,v(R.id.tvRecTimer).visibility)
        assertEquals("Parar gravação",v(R.id.btnRec).contentDescription)
        a.recording=false
        a.shutterRecording=false
        a.setRecordingUi(false)
        assertEquals(View.VISIBLE,v(R.id.btnGallery).visibility)
        assertEquals(View.GONE,v(R.id.tvRecTimer).visibility)
        v(R.id.modeManual).performClick()
        render("ajustes")
        assertTrue(a.sheetOpen)
        for ((tab,section) in a.sectionDefs) {
            if(v(section).visibility!=View.VISIBLE)v(tab).performClick()
            layout()
            assertEquals(View.VISIBLE,v(section).visibility)
            assertFalse(a.selfie.enabled)
            assertEquals(0,a.effectiveSteady())
            render("settings-"+a.resources.getResourceEntryName(tab))
        }
        v(R.id.closeSheet).performClick()
        assertFalse(a.sheetOpen)
        v(R.id.modeFoto).performClick()
        v(R.id.modeAnalog).performClick()
        layout()
        val panel=a.filmPanel!!
        val deadline=System.nanoTime()+4_000_000_000L
        val analog=v(R.id.analogItems) as LinearLayout
        do {
            Thread.sleep(40)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        } while ((0..5).any { ((analog.getChildAt(it) as LinearLayout).getChildAt(0) as ImageView).drawable==null }
            && System.nanoTime()<deadline)
        v(R.id.tvToast).visibility=View.GONE
        v(R.id.btnRec).jumpDrawablesToCurrentState()
        render("filme")
        val categories=v(R.id.analogCats) as LinearLayout
        val films=v(R.id.analogItems) as LinearLayout
        assertTrue(films.childCount > 30)
        val first=(films.getChildAt(0) as LinearLayout).getChildAt(0) as ImageView
        assertNotNull(first.drawable)
        films.getChildAt(1).performClick()
        assertTrue(films.getChildAt(1).isSelected)
        films.getChildAt(0).performClick()
        assertTrue(films.getChildAt(0).isSelected)
        assertTrue(a.dismissViewfinderPanel())
        layout()
        assertEquals(View.GONE,v(R.id.analogPanel).visibility)
        v(R.id.modeAnalog).performClick()
        assertEquals(View.VISIBLE,v(R.id.analogPanel).visibility)
        categories.getChildAt(1).performClick()
        render("lente")
        categories.getChildAt(3).performClick()
        render("meulut")
        assertFalse(a.filmPreviewActive())
        assertTrue(a.lutBrowsing)
        assertFalse(a.film.showLook)
        assertEquals(View.GONE, v(R.id.btnFilmOff).visibility)
        categories.getChildAt(2).performClick()
        assertEquals(View.VISIBLE,v(R.id.secCor).visibility)
        v(R.id.closeSheet).performClick()
        categories.getChildAt(0).performClick()
        v(R.id.modeAnalog).performClick()
        assertFalse(a.filmPreviewActive())
        v(R.id.modeAnalog).performClick()
        assertTrue(a.filmPreviewActive())
        assertEquals(View.VISIBLE,v(R.id.btnFilmOff).visibility)
        v(R.id.btnFilmOff).performClick()
        assertFalse(a.filmPreviewActive())
        v(R.id.modeAnalog).performClick()
        categories.getChildAt(3).performClick()
        films.getChildAt(0).performClick()
        assertTrue(a.sheetOpen && !a.isPhotoMode() && !a.lutBrowsing)
        assertEquals(View.VISIBLE,v(R.id.secCor).visibility)
        val log=v(R.id.spKLog) as Spinner
        fun chooseLog(index: Int) {
            log.setSelection(index)
            log.onItemSelectedListener!!.onItemSelected(log,null,index,index.toLong())
        }
        chooseLog(1)
        assertTrue(a.klog.active)
        v(R.id.closeSheet).performClick()
        v(R.id.modeAnalog).performClick()
        assertFalse(a.klog.selected)
        categories.getChildAt(2).performClick()
        chooseLog(2)
        assertTrue(a.klog.active && !a.filmPreviewActive() && a.sheetOpen)
        chooseLog(0)
        v(R.id.closeSheet).performClick()
        v(R.id.modeFoto).performClick()
        w=640;h=1200
        render("compact")
        v(R.id.modeManual).performClick()
        render("smallsheet")
        assertTrue(a.dismissViewfinderPanel())
        v(R.id.btnGuides).performClick()
        render("compact-guides")
        assertTrue(v(R.id.bottomStack).height < h)
        assertTrue(a.dismissViewfinderPanel())
        c.destroy()
    }
}
