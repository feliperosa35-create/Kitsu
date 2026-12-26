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
class KitsuPanelTest {
    @Test fun independentGates() {
        val c=Robolectric.buildActivity(MainActivity::class.java).create()
        val a=c.get()
        fun v(id:Int) = a.findViewById<View>(id)
        val ss=v(R.id.switchSelfie) as Switch
        val st=v(R.id.switchSteady) as Switch
        val name=v(R.id.btnKitsu)
        fun checkPanel(open:Boolean, selfie:Boolean, steady:Boolean) {
            assertEquals(open,a.kitsuOpen())
            assertEquals(open,v(R.id.secKitsu).visibility==View.VISIBLE)
            assertEquals(selfie,a.selfie.enabled)
            assertEquals(steady,a.steadyEnabled)
            assertEquals(selfie,ss.isChecked)
            assertEquals(steady,st.isChecked)
            assertEquals(open && selfie,v(R.id.selfieCard).visibility==View.VISIBLE)
            assertEquals(open && steady,v(R.id.steadyCard).visibility==View.VISIBLE)
            if (!selfie) {
                assertFalse(a.selfie.active() || a.selfie.useRaw() || a.selfie.plan(true,10).active)
                assertEquals(View.GONE,v(R.id.selfieLegacy).visibility)
            }
            if (!steady) {
                assertFalse(a.steadyActive() || a.swOis.isChecked || a.videoStab.automaticNatural())
                assertEquals(0,a.effectiveSteady())
                assertNull(a.videoStab.hint(true))
            }
        }
        val root=a.findViewById<FrameLayout>(android.R.id.content)
        val frame=v(R.id.previewContainer) as FrameLayout
        val image=View(a)
        image.background=android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
            intArrayOf(0xff233046.toInt(),0xffad9694.toInt(),0xfff4dbbf.toInt()))
        frame.addView(image,2,FrameLayout.LayoutParams(-1,-1))
        val bitmap=Bitmap.createBitmap(1536,1664,Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.rgb(232,222,212))
        val board=Canvas(bitmap)
        fun render(x:Float) {
            repeat(3) {
                root.forceLayout()
                root.measure(View.MeasureSpec.makeMeasureSpec(720,View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1600,View.MeasureSpec.EXACTLY))
                root.layout(0,0,720,1600)
            }
            assertTrue(ss.height>0 && st.height>0)
            board.save()
            board.translate(x,32f)
            board.clipPath(Path().apply { addRoundRect(0f,0f,720f,1600f,44f,44f,Path.Direction.CW) })
            root.draw(board)
            board.restore()
        }
        checkPanel(false,false,false)
        name.performClick()
        checkPanel(true,false,false)
        render(32f)
        (ss.parent as View).performClick()
        checkPanel(true,true,false)
        st.performClick()
        checkPanel(true,true,true)
        assertEquals(1,a.effectiveSteady())
        st.performClick()
        checkPanel(true,true,false)
        st.performClick()
        ss.performClick()
        checkPanel(true,false,true)
        ss.performClick()
        checkPanel(true,true,true)
        render(784f)
        val scroll = v(R.id.contentScroll) as ScrollView
        assertTrue(scroll.canScrollVertically(1))
        scroll.scrollTo(0,scroll.getChildAt(0).height)
        assertTrue(scroll.scrollY > 0)
        val dir=File(System.getenv("ICE_CHECKS") ?: "build/reports/kitsu-ice").also { it.mkdirs() }
        File(dir,"Kitsu_Painel.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
        name.performClick()
        checkPanel(false,true,true)
        a.toggleSettingsSheet()
        checkPanel(false,true,true)
        name.performClick()
        checkPanel(true,true,true)
        assertEquals(0,scroll.scrollY)
        ss.performClick()
        checkPanel(true,false,true)
        a.clipSaving=true
        st.performClick()
        checkPanel(true,false,true)
        a.clipSaving=false
        a.swOis.isChecked=true
        st.performClick()
        a.steadyMode=3
        checkPanel(true,false,false)
        assertTrue(a.dismissViewfinderPanel())
        checkPanel(false,false,false)
        c.destroy()
    }
}
