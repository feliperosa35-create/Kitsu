package com.example.procam

import org.junit.Assert.*
import org.junit.Test

class SelfieHdrPolicyTest {
    @Test fun sceneProfiles() {
        assertEquals(3,SelfieHdrPolicy.count(1,100,10_000_000,false,false,false,false))
        assertEquals(5,SelfieHdrPolicy.count(1,100,10_000_000,false,true,false,false))
        assertEquals(6,SelfieHdrPolicy.count(1,1800,40_000_000,false,false,false,false))
        assertEquals(8,SelfieHdrPolicy.count(3,1800,40_000_000,false,false,false,false))
    }
    @Test fun guards() {
        assertEquals(1,SelfieHdrPolicy.count(3,1600,30_000_000,false,true,true,false))
        assertEquals(2,SelfieHdrPolicy.count(3,1600,30_000_000,true,true,false,false))
        assertEquals(3,SelfieHdrPolicy.count(3,1600,30_000_000,false,true,false,true))
        assertEquals(1,SelfieHdrPolicy.count(2,1600,30_000_000,true,true,false,false))
        assertTrue(SelfieHdrPolicy.similarExposure(100.0,110.0))
        assertFalse(SelfieHdrPolicy.similarExposure(100.0,150.0))
    }
    @Test fun manualSelectionAndLimits() {
        for(n in 2..12) {
            assertEquals(n,SelfieHdrPolicy.selection(n))
            assertEquals(n,SelfieHdrPolicy.count(1,100,10_000_000,false,false,false,false,n))
        }
        assertEquals(0,SelfieHdrPolicy.selection(1))
        assertEquals(0,SelfieHdrPolicy.selection(13))
        assertEquals(3,SelfieHdrPolicy.count(3,1600,30_000_000,false,true,false,true,12))
        assertEquals(2,SelfieHdrPolicy.count(3,1600,30_000_000,true,true,false,false,12))
        assertEquals(1,SelfieHdrPolicy.count(3,1600,30_000_000,false,true,true,false,12))
    }

    @Test fun capacityLimits() {
        val mb=1024L*1024
        assertEquals(12,SelfieHdrPolicy.memoryCap(12*mb,256*mb,1024*mb,128*mb,false))
        assertTrue(SelfieHdrPolicy.memoryCap(12*mb,96*mb,200*mb,100*mb,false)<12)
        assertEquals(1,SelfieHdrPolicy.memoryCap(12*mb,256*mb,1024*mb,128*mb,true))
    }
}
