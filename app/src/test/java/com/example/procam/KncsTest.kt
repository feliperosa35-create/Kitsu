package com.example.procam

import android.view.View
import android.widget.Switch
import android.graphics.Bitmap
import android.graphics.Canvas
import java.io.File
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.nio.ByteBuffer
import java.nio.ByteOrder

@Config(sdk=[35],qualifiers="w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class KncsTest {
    @Test fun nameAndLiveComparison() {
        val c=Robolectric.buildActivity(MainActivity::class.java).create()
        val a=c.get()
        assertEquals("Kitsu",a.applicationInfo.loadLabel(a.packageManager).toString())
        val top=a.findViewById<View>(R.id.btnKitsu)
        top.performClick()
        val sw=a.findViewById<Switch>(R.id.switchKncs)
        sw.performClick()
        val before=a.film.kncs
        val compare=a.findViewById<Switch>(R.id.kncsCompare)
        compare.performClick()
        assertTrue(compare.isChecked && a.film.compareKncs)
        assertEquals(before,a.film.kncs)
        assertEquals(View.VISIBLE,a.film.visibility)
        top.performClick()
        assertFalse(a.film.compareKncs || compare.isChecked)
        assertEquals(before,a.film.kncs)
        top.performClick()
        compare.performClick()
        sw.performClick()
        assertFalse(a.film.compareKncs || compare.isChecked || a.kncsActive)
        c.destroy()
    }
    @Test fun panelsAndSwitches() {
        val c=Robolectric.buildActivity(MainActivity::class.java).create()
        val a=c.get()
        fun v(id:Int)=a.findViewById<View>(id)
        val sw=v(R.id.switchKncs) as Switch
        val card=v(R.id.kncsCard)
        assertFalse(a.kncsActive)
        assertEquals(View.GONE,card.visibility)
        v(R.id.btnKitsu).performClick()
        sw.performClick()
        assertTrue(a.kncsActive && a.wantsFilmSurface() && a.film.kncs.enabled)
        assertEquals(View.VISIBLE,card.visibility)
        assertFalse(a.steadyEnabled || a.selfie.enabled)
        val root=v(android.R.id.content)
        repeat(3) {
            root.forceLayout()
            root.measure(View.MeasureSpec.makeMeasureSpec(720,View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1600,View.MeasureSpec.EXACTLY))
            root.layout(0,0,720,1600)
        }
        assertTrue(card.height>0 && sw.height>0)
        val bmp=Bitmap.createBitmap(720,1600,Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        val out=File("build/reports/KNCS.png")
        out.parentFile?.mkdirs()
        out.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG,100,it) }
        v(R.id.kncsFaith).performClick()
        assertTrue(a.film.kncs.faithful)
        fun select(id:Int, index:Int) {
            v(id).performClick()
            val dlg=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
            val list=dlg.listView
            list.performItemClick(list.adapter.getView(index,null,list),index,index.toLong())
        }
        select(R.id.kncsLog,1)
        select(R.id.kncsTone,3)
        select(R.id.kncsInput,5)
        assertEquals(Kncs(true,3,5,true,true),a.film.kncs)
        v(R.id.switchSteady).performClick()
        v(R.id.switchSelfie).performClick()
        assertTrue(a.kncsActive && a.selfie.enabled && a.steadyEnabled)
        v(R.id.btnKitsu).performClick()
        assertEquals(View.GONE,card.visibility)
        assertTrue(a.kncsActive)
        v(R.id.btnKitsu).performClick()
        a.clipSaving=true
        sw.performClick()
        assertTrue(sw.isChecked && a.kncsActive)
        a.clipSaving=false
        sw.performClick()
        assertFalse(a.kncsActive || a.film.kncs.enabled)
        assertTrue(a.selfie.enabled && a.steadyEnabled)
        c.destroy()
    }
    @Test fun hdrPausesKncsAndSdrResumes() {
        val c=Robolectric.buildActivity(MainActivity::class.java).create()
        val a=c.get()
        a.currentMode=MainActivity.MODE_VIDEO
        a.kncs=Kncs(enabled=true,log2=true)
        a.hdrMode=HdrSupport.HLG
        a.refreshFilmUi()
        assertTrue(a.kncs.enabled)
        assertFalse(a.kncsActive || a.film.kncs.enabled)
        a.hdrMode=0
        a.refreshFilmUi()
        assertTrue(a.kncsActive && a.film.kncs.log2 && a.wantsFilmSurface())
        c.destroy()
    }
    @Test fun naturalAdaptsSmoothly() {
        val m=KncsLight()
        val start=1_000_000_000L
        m.observe(start,100,1f,1f)
        assertEquals(0f,m.amount,0f)
        m.observe(start+30_000_000L,2400,1f,3f)
        assertEquals(0f,m.amount,0f)
        for(i in 2..80) m.observe(start+40_000_000L*i,2000,1f,3f)
        assertTrue(m.amount in .90f..1f)
        m.reset()
        m.observe(start,0,Float.NaN,0f)
        assertEquals(0f,m.amount,0f)
        m.reset()
        m.observe(start,80,1f,2.35f)
        assertTrue(m.amount in .5f..0.66f)
    }
    @Test fun logTables() {
        val k=Kncs(enabled=true,log2=true)
        val raw=ByteBuffer.wrap(KLog.rawTable(1.0,true)).order(ByteOrder.LITTLE_ENDIAN)
        var prev = -1.0
        for(i in 0 until KLog.TABLE) {
            val x=i.toDouble()/(KLog.TABLE-1)
            val y=Kncs.encode2(x)
            assertTrue(y>prev)
            assertEquals(x,Kncs.decode2(y),1e-12)
            assertEquals(y,(raw.short.toInt() and 65535)/65535.0,0.000008)
            prev=y
        }
        val linear=KLogLook(0,1.0,false,color=k).table()
        val old=KLogLook(0,1.0,false).table()
        for(i in 0..1023){
            val x=KLog.srgbToLinear(i/1023.0)
            assertEquals(x,linear[i].toDouble(),1e-6)
            assertEquals(KLog.encode(x),old[i].toDouble(),1e-6)
            assertEquals(KLog.display(KLog.encode(x)),old[i+1024].toDouble(),1e-6)
        }
        val c=floatArrayOf(1f,0f,0f,0f,1f,0f,0f,0f,1f)
        val d=c.clone()
        Kncs.OFF.compose(d,0)
        assertArrayEquals(c,d,0f)
        k.compose(d,0)
        for(i in 0..2) assertEquals(1f,d[i*3]+d[i*3+1]+d[i*3+2],1e-6f)
        assertEquals(0.42,Kncs.encode2(0.09),0.002)
    }
}
