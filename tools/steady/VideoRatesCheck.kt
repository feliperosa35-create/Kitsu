// Teste de JVM junto a VideoRates.kt, sem Android nem acesso a disco.
package com.example.procam
import java.util.Locale

fun main() {
    Locale.setDefault(Locale.forLanguageTag("pt-BR"))
    fun displayCount(fps: Int, actual: Int): Int {
        var last = 0L
        var frames = 0
        repeat(actual * 10) {
            val now = 1_000_000_000L + it * 1_000_000_000L / actual
            if (VideoRates.previewDue(now,last,fps)) {
                frames++
                last = now
            }
        }
        return frames
    }
    check(displayCount(24,24)==120)
    check(displayCount(30,30)==150)
    check(displayCount(24,7)==70)
    check(displayCount(12,12)==120)
    check(VideoRates.previewDue(5L,100L,24))
    val m = VideoRates()
    m.reset()
    m.mode = "LUT Leve"
    fun read(seconds: Int, out: Long, start: Long = 10L) =
        m.panel(start,start+seconds*1_000_000_000L,out)
    check(read(0,0)=="\nLUT Leve")
    m.inputs = 48
    m.captured.set(48)
    m.sent = 46
    m.previews = 24
    check("Saída 7,0" in read(2,14))
    m.mode = "LUT Qualidade · FP16"
    m.inputs += 48
    m.captured.addAndGet(48)
    m.sent += 48
    m.previews += 48
    check("Saída 24,0" in read(4,62))
    m.reset()
    check(read(0,0,100L)=="\nFilme")
    check("Saída 0,0" in read(2,0,100L))
    println("PASS cadence, counter deltas, reset, pt-BR")
}