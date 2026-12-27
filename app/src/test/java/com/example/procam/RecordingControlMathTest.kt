package com.example.procam

import org.junit.Assert.*
import org.junit.Test

class RecordingControlMathTest {
    @Test fun isoEndpointsAndMidpoint() {
        assertEquals(0, RecordingControlMath.logarithmicProgress(100.0,100.0,1600.0,1000,421))
        assertEquals(500, RecordingControlMath.logarithmicProgress(400.0,100.0,1600.0,1000,421))
        assertEquals(1000, RecordingControlMath.logarithmicProgress(2000.0,100.0,1600.0,1000,421))
    }
    @Test fun rejectsInvalidAndFixedMetadataWithoutJumpOrException() {
        assertEquals(421, RecordingControlMath.logarithmicProgress(0.0,100.0,1600.0,1000,421))
        assertEquals(421, RecordingControlMath.logarithmicProgress(800.0,100.0,100.0,1000,421))
        assertEquals(421, RecordingControlMath.logarithmicProgress(Double.NaN,100.0,1600.0,1000,421))
        assertEquals(421, RecordingControlMath.shutterProgress(0,30,24.0,1000.0,1000,421))
    }
    @Test fun shutterIsNotSlowerThanSensorCadence() {
        val long = RecordingControlMath.shutterProgress(100_000_000L,60,24.0,1000.0,1000,0)
        val atFrame = RecordingControlMath.logarithmicProgress(60.0,24.0,1000.0,1000,0)
        assertEquals(atFrame,long)
        assertTrue(RecordingControlMath.shutterProgress(8_333_333L,60,24.0,1000.0,1000,0)>atFrame)
        assertEquals(1000,RecordingControlMath.shutterProgress(100_000L,30,24.0,1000.0,1000,0))
    }
    @Test fun focusIsLinearInDioptersAndBounded() {
        assertEquals(0,RecordingControlMath.focusProgress(0f,10f,1000,500))
        assertEquals(500,RecordingControlMath.focusProgress(5f,10f,1000,0))
        assertEquals(1000,RecordingControlMath.focusProgress(12f,10f,1000,0))
        assertEquals(222,RecordingControlMath.focusProgress(null,10f,1000,222))
        assertEquals(222,RecordingControlMath.focusProgress(0f,0f,1000,222))
    }
}
