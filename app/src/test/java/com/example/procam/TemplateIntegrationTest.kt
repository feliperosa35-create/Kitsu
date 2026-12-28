package com.example.procam

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.widget.LinearLayout
import android.widget.TextView
import org.robolectric.RuntimeEnvironment
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class TemplateIntegrationTest {
    @Test fun draftRoundTripAndCaptureSlot(){
        val c=RuntimeEnvironment.getApplication()
        val d=TemplateDraft.new(TemplateCatalog.creative.first()).copy(palette=2,grade=3)
            .edit(2,TemplatePhoto("content://test/2",2f,.3f,-.7f,1,-1))
        TemplateDraftStore.save(c,d)
        assertEquals(d,TemplateDraftStore.load(c))
        assertFalse(TemplateDraftStore.captured(c,"other",0,Uri.parse("content://test/9")))
        assertTrue(TemplateDraftStore.captured(c,d.id,0,Uri.parse("content://test/9")))
        assertEquals("content://test/9",TemplateDraftStore.load(c)!!.photos[0].uri)
        assertEquals(d.photos[2],TemplateDraftStore.load(c)!!.photos[2])
    }
    @Test fun templateTabOpensEditorNotLiveEffect(){
        val controller=Robolectric.buildActivity(MainActivity::class.java).create()
        val a=controller.get()
        a.toggleAnalogMode()
        val cats=a.findViewById<LinearLayout>(R.id.analogCats)
        val tab=cats.getChildAt(7) as TextView
        assertEquals("Template",tab.text.toString())
        tab.performClick()
        val items=a.findViewById<LinearLayout>(R.id.analogItems)
        assertTrue(items.childCount>=17)
        items.getChildAt(items.childCount-TemplateCatalog.photographic.size).performClick()
        val intent=shadowOf(a).nextStartedActivity
        assertEquals(TemplateActivity::class.java.name,intent.component!!.className)
        assertEquals("columns2",intent.getStringExtra("template"))
        controller.destroy()
    }
    @Test fun freeAndPresetDraftsRemainIndependent(){
        val c=RuntimeEnvironment.getApplication()
        val preset=TemplateDraft.new(TemplateCatalog.photographic.first()).createAt(0,"content://test/preset")
        val free=TemplateDraft.free().withPages(2).addSlot(TemplateSlot(.8f,.2f,.5f,.5f)).createAt(0,"content://test/free")
        TemplateDraftStore.save(c,preset);TemplateDraftStore.save(c,free)
        assertEquals(preset,TemplateDraftStore.load(c,"preset"))
        assertEquals(free,TemplateDraftStore.load(c,FREE_TEMPLATE))
        assertEquals(free,TemplateDraftStore.load(c))
        assertTrue(TemplateDraftStore.captured(c,FREE_TEMPLATE,0,Uri.parse("content://test/new")))
        assertEquals(preset,TemplateDraftStore.load(c,"preset"))
    }
}
