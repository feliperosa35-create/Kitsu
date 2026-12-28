package com.example.procam

import org.junit.Assert.*
import org.junit.Test

class SelfieHdrPolicyTest {
    private val ample=SelfieHdrPolicy.Budget(12,12,12)
    private val mb=1024L*1024
    private fun decision(mode:Int=3,iso:Int=100,exp:Long=10_000_000,moving:Boolean=false,backlit:Boolean=false,
        stack:Boolean=true,flash:Boolean=false,thermal:Int=0,budget:SelfieHdrPolicy.Budget=ample,manual:Int=12)=
        SelfieHdrPolicy.decision(mode,iso,exp,moving,backlit,stack,flash,thermal,budget,manual)
    @Test fun sceneProfiles() {
        assertEquals(3,decision(mode=1,manual=0).count)
        assertEquals(5,decision(mode=1,backlit=true,manual=0).count)
        assertEquals(6,decision(mode=1,iso=1800,manual=0).count)
        assertEquals(8,decision(mode=3,iso=1800,manual=0).count)
        for(n in 2..12) assertEquals(n,decision(manual=n).count)
        assertEquals(0,SelfieHdrPolicy.selection(1))
        assertEquals(0,SelfieHdrPolicy.selection(13))
    }
    @Test fun guardsAndReasons() {
        assertEquals(12,decision(thermal=1).count)
        assertEquals(8,decision(thermal=2).count)
        assertEquals(6,decision(thermal=2,exp=50_000_000).count)
        assertEquals(1,decision(thermal=3).count)
        assertEquals(listOf(SelfieHdrPolicy.Reason.THERMAL_MODERATE),decision(thermal=2).reasons)
        assertEquals(2,decision(moving=true).count)
        assertEquals(1,decision(mode=2,moving=true).count)
        assertEquals(1,decision(stack=false).count)
        assertEquals(1,decision(flash=true).count)
        assertEquals(2,decision(exp=100_000_000).count)
        assertEquals(listOf(SelfieHdrPolicy.Reason.HEAP,SelfieHdrPolicy.Reason.SYSTEM_MEMORY),
            decision(budget=SelfieHdrPolicy.Budget(1,1,12)).reasons)
        assertTrue(SelfieHdrPolicy.similarExposure(100.0,110.0))
        assertFalse(SelfieHdrPolicy.similarExposure(100.0,150.0))
    }
    @Test fun capacityLimits() {
        // Old policy: (75-48)/5-2 == 3 despite ample system RAM.
        val b=SelfieHdrPolicy.memoryBudget(5*mb,75*mb,700*mb,128*mb,false,true)
        assertEquals(12,b.count)
        assertEquals(12,decision(budget=b).count)
        assertEquals(1,SelfieHdrPolicy.memoryBudget(5*mb,16*mb,700*mb,128*mb,false,true).heap)
        assertEquals(1,SelfieHdrPolicy.memoryBudget(5*mb,75*mb,700*mb,128*mb,true,true).count)
        assertTrue(SelfieHdrPolicy.memoryBudget(12*mb,256*mb,1024*mb,128*mb,false,true).native<12)
        assertEquals(12,SelfieHdrPolicy.memoryBudget(12*mb,256*mb,1024*mb,128*mb,false,false).count)
        assertTrue(SelfieHdrPolicy.memoryBudget(5*mb,75*mb,200*mb,128*mb,false,true).system<12)
    }
    @Test fun ispDenoiseDependsOnBurstNotIso() {
        val all=intArrayOf(0,1,3)
        assertEquals(1,SelfieHdrPolicy.noiseReduction(1,all,1,3,0))
        assertEquals(1,SelfieHdrPolicy.noiseReduction(2,all,1,3,0))
        assertEquals(3,SelfieHdrPolicy.noiseReduction(3,all,1,3,0))
        assertEquals(3,SelfieHdrPolicy.noiseReduction(12,all,1,3,0))
        assertEquals(0,SelfieHdrPolicy.noiseReduction(12,intArrayOf(0,1),1,3,0))
        assertEquals(0,SelfieHdrPolicy.noiseReduction(12,all,1,3,0,true))
        assertEquals(1,SelfieHdrPolicy.noiseReduction(2,all,1,3,0,true))
        assertNull(SelfieHdrPolicy.noiseReduction(12,intArrayOf(1),1,3,0))
        assertEquals(3,SelfieHdrPolicy.noiseReduction(1,intArrayOf(3,0),1,3,0))
    }
}
