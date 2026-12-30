package com.example.procam

import org.junit.Assert.*
import org.junit.Test

class ClipProbeTest {
    private val second=1_000_000_000L
    @Test fun sensorAtThirtyAndSlowerGlAreDistinguishable() {
        val rates=VideoRates()
        rates.inputs=5; rates.sent=4
        rates.begin(second,true,3)
        repeat(300) { i ->
            rates.captured.incrementAndGet()
            rates.probe!!.capture(this,second+i*second/30,10_000_000L,30,30)
        }
        repeat(236) { i -> rates.previewUpdated(true,second+i*second*10/236) }
        rates.inputs+=236; rates.sent+=235; rates.mode="LUT Beta 3D"
        rates.poll(11*second,237L)
        val s=rates.summary(11*second,237L,true,0,2).replace(',','.')
        assertTrue(s,s.contains("Sensor 30.0 · Câm 30.0"))
        assertTrue(s,s.contains("GL 23.6 · Envio 23.5"))
        assertTrue(s,s.contains("Visor 23.6 · Saída 23.4"))
        assertTrue(s,s.contains("LUT Beta 3D · FPS livre · L2"))
        assertTrue(s,s.contains("AE 30–30 · Exp 10.0 ms"))
        rates.end()
        assertNull(rates.probe)
        assertEquals("",rates.summary(12*second,null,false,0,0))
    }
    @Test fun directOmitsUnavailableReadings() {
        val p=ClipProbe(0,false,0,0,null)
        p.capture(this,null,null,null,null)
        val s=p.report(2*second,60,0,0,null,"Camera2",0,null)
        assertTrue(s.contains("Sensor —"))
        assertFalse(s.contains("GL "))
        assertFalse(s.contains("Saída"))
        assertFalse(s.contains("Exp "))
    }
    @Test fun distinctSensorClocks() {
        val p=ClipProbe(0,true,0,0,null)
        for (key in listOf(this,Any())) {
            val offset=if (key===this) second else 10*second
            repeat(25) { i->p.capture(key,offset+i*second/24,null,null,null) }
        }
        val s=p.report(2*second,50,49,48,null,"GPU",0,null).replace(',','.')
        assertTrue(s,s.contains("Sensor 24.0"))
        assertTrue(s,s.contains("⇆ 1"))
        assertTrue(s,s.contains("Δ máx sensor 41.7 ms"))
    }
}
