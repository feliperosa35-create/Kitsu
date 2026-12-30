package com.example.procam

import org.junit.Assert.*
import org.junit.Test

class FilmBetaTest {
    @Test fun decodeNativeGraphAndRejectMalformed() {
        val flags=16 or 32 or 64 or 128 or 256
        val packed=flags.toLong() or (480L shl 10) or (270L shl 20)
        val plan=checkNotNull(FilmGraphPlan.decode(packed))
        assertTrue(plan.optical && plan.detail && plan.grain && plan.wide)
        assertEquals(480,plan.w);assertEquals(270,plan.h)
        assertNull(FilmGraphPlan.decode(-1))
        assertNull(FilmGraphPlan.decode(flags.toLong()))
        assertNull(FilmGraphPlan.decode(packed or (1L shl 30)))
        assertNull(FilmGraphPlan.decode(flags.toLong() or (481L shl 10) or (270L shl 20)))
    }
    @Test fun keepsLegacyModesAndSeparateBetaModes() {
        assertFalse(VideoLutMode.LIGHT.beta)
        assertFalse(VideoLutMode.QUALITY.beta)
        assertTrue(VideoLutMode.BETA_LIGHT.beta)
        assertTrue(VideoLutMode.BETA_QUALITY.beta)
        assertFalse(VideoLutMode.BETA_LIGHT.highQuality)
        assertTrue(VideoLutMode.BETA_QUALITY.highQuality)
        assertEquals(0,VideoLutMode.LIGHT.ordinal)
        assertEquals(1,VideoLutMode.QUALITY.ordinal)
    }
    @Test fun experimentalModesKeepReferenceQuality() {
        assertTrue(VideoLutMode.BETA_SHARED.shared && VideoLutMode.BETA_SHARED.highQuality)
        assertEquals(8,VideoLutMode.BETA_COMPUTE8.computeGroup)
        assertEquals(16,VideoLutMode.BETA_COMPUTE16.computeGroup)
        assertEquals(0,VideoLutMode.BETA_QUALITY.computeGroup)
        assertFalse(VideoLutMode.BETA_QUALITY.shared)
        val oes=FilmGlow.computeSource(false,true,16)
        assertTrue(oes.contains("samplerExternalOES"))
        assertTrue(oes.contains("local_size_x=16"))
        assertTrue(oes.contains("texture(s,p)"))
        assertFalse(oes.contains("textureLod"))
    }
    @Test fun computeSourceReusesOpticalEquations() {
        for(clarity in listOf(false,true)) {
            val s=FilmGlow.computeSource(clarity)
            assertTrue(s.startsWith("#version 310 es"))
            assertTrue(s.contains("imageStore(uOut,pixel,"))
            assertTrue(s.contains("greaterThanEqual(pixel,size)"))
            assertTrue(s.contains("textureLod(s,p,0.0)"))
            assertFalse(s.contains("gl_FragColor"))
        }
    }
}
