package com.example.procam

import org.junit.Assert.*
import org.junit.Test

class TemplateModelTest {
    @Test fun modelsHaveValidGeometryAndUniqueIds(){
        assertEquals(23,TemplateCatalog.all.size)
        assertEquals(15,TemplateCatalog.photographic.size)
        assertEquals(23,TemplateCatalog.all.map{it.id}.distinct().size)
        for(s in TemplateCatalog.all){
            assertTrue(s.pages in 1..4)
            assertTrue(s.slots.size in 2..12)
            for(r in s.slots){
                assertTrue(r.x>=0&&r.y>=0&&r.w>0&&r.h>0)
                assertTrue(r.x+r.w<=s.pages+.001f&&r.y+r.h<=TEMPLATE_H+.001f)
                assertTrue((0 until s.pages).any{TemplateMath.intersects(r,it)})
            }
        }
        assertTrue(TemplateCatalog.photographic.any{it.slots.any{r->r.x<1&&r.x+r.w>1}})
    }
    @Test fun cropCoversAfterRotationAndPan(){
        for(turn in 0..3)for(x in listOf(-1f,0f,1f))for(y in listOf(-1f,0f,1f))for(z in listOf(1f,2f,3f)){
            val p=TemplatePhoto(zoom=z,x=x,y=y,turns=turn)
            val c=TemplateMath.cover(4000,3000,.7f,.9f,p)
            val w=if(turn%2==0)4000 else 3000;val h=if(turn%2==0)3000 else 4000
            assertTrue(w*c.scale/2-kotlin.math.abs(c.dx)>=.35f-.00001f)
            assertTrue(h*c.scale/2-kotlin.math.abs(c.dy)>=.45f-.00001f)
        }
    }
    @Test fun importAndGradeRules(){
        var d=TemplateDraft.new(TemplateCatalog.creative.first())
        d=d.createAt(2,"content://test/2").copy(grade=4)
        assertEquals(1,d.filled());assertEquals(4,d.effectiveGrade(2))
        d=d.edit(2,d.photos[2].copy(grade=-1));assertEquals(-1,d.effectiveGrade(2))
        assertEquals(listOf(3,0,1,4,5),TemplateMath.available(d,3))
        assertEquals(listOf(0,1,3,4,5),TemplateMath.available(d,2))
    }
    @Test fun rotatedHit(){
        val r=TemplateSlot(0f,0f,1f,.5f,90f)
        assertTrue(TemplateMath.hit(r,.5f,.7f))
        assertFalse(TemplateMath.hit(r,.95f,.25f))
    }
    @Test fun freeFramesSurviveMoveResizeAndLayerOrder(){
        var d=TemplateDraft.free().withPages(3)
        assertTrue(d.isFree&&d.photos.isEmpty())
        d=d.addSlot(TemplateSlot(.8f,.2f,.7f,.7f)).addSlot(TemplateSlot(0f,0f,3f,1.25f))
        d=d.createAt(0,"content://photo/1").createAt(1,"content://photo/2")
        val first=d.freeSlots[0]
        d=d.editSlot(0,TemplateMath.move(first,.3f,.1f,3))
        assertEquals(1.1f,d.freeSlots[0].x,.0001f)
        assertEquals("content://photo/1",d.photos[0].uri)
        d=d.editSlot(0,TemplateMath.size(d.freeSlots[0],.9f,.4f,3))
        assertEquals(.9f,d.freeSlots[0].w,.0001f)
        d=d.moveLayer(1,0)
        assertEquals(3f,d.freeSlots[0].w,.0001f)
        assertEquals("content://photo/2",d.photos[0].uri)
        d=d.removeSlot(0);assertEquals(1,d.spec.slots.size);assertEquals("content://photo/1",d.photos[0].uri)
    }
    @Test fun freeFrameBoundsAndLimits(){
        var d=TemplateDraft.free().withPages(2)
        repeat(15){d=d.addSlot(TemplateSlot(5f,-2f,4f,.01f))}
        assertEquals(TEMPLATE_MAX_SLOTS,d.photos.size)
        for(s in d.freeSlots){
            assertTrue(s.x>=0&&s.x+s.w<=2.001f)
            assertTrue(s.y>=0&&s.y+s.h<=TEMPLATE_H+.001f)
            assertTrue(s.w>=.12f&&s.h>=.12f)
        }
        d=d.withPages(1);assertTrue(d.freeSlots.all{it.x+it.w<=1.001f})
    }
    @Test fun frameCornerAndPageCrossing(){
        val s=TemplateSlot(.8f,.2f,.6f,.5f)
        assertTrue(TemplateMath.knobHit(s,1.4f,.7f,.01f))
        assertTrue(TemplateMath.intersects(s,0));assertTrue(TemplateMath.intersects(s,1))
        assertFalse(TemplateMath.intersects(s,2))
    }
}
