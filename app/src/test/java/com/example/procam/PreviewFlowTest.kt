package com.example.procam

import org.junit.Assert.*
import org.junit.Test

class PreviewFlowTest {
    @Test fun effectsWithoutLutUseTheBudget() {
        assertEquals(330_000, PreviewFlowPolicy.budget(true,true,0,0))
        assertEquals(520_000, PreviewFlowPolicy.budget(true,false,0,0))
        assertEquals(0, PreviewFlowPolicy.budget(false,true,0,0))
        assertEquals(230_400, PreviewFlowPolicy.budget(true,true,0,230_400))
        assertEquals(330_000, PreviewFlowPolicy.budget(true,true,520_000,0))
    }

    @Test fun maintainsAspectAndNeverEnlarges() {
        for ((w,h) in listOf(1080 to 1920,1920 to 1080,720 to 1600,360 to 640)) {
            val (a,b) = PreviewFlowPolicy.size(w,h,330_000)
            assertTrue(a*b <= 330_000)
            assertTrue(a<=w && b<=h)
            assertEquals(w.toDouble()/h,a.toDouble()/b,0.01)
        }
        assertEquals(1080 to 1920,PreviewFlowPolicy.size(1080,1920,0))
    }

    @Test fun pressureNeverReducesSavedEffects() {
        val g = FilmGovernor(startLevel=1,maxLevel=2)
        g.reset(0)
        repeat(300) { i -> g.onFrame(i*34L, 40f, 33.333f, 45f) }
        assertEquals(2,g.level)
        assertEquals(0f,g.fileLod,0f)
        assertFalse(g.everFileDegraded)
        assertTrue(g.displayLite)
    }

    @Test fun slowSourceNeverHalvedAgain() {
        assertTrue(VideoRates.previewDue(1_066_666_667L,1_000_000_000L,15))
        assertTrue(VideoRates.previewDue(1_066_666_667L,1_000_000_000L,30))
        assertFalse(VideoRates.previewDue(1_033_333_334L,1_000_000_000L,30))
    }
}
