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
    m.resetGl()
    m.begin(10L,true,0)
    check(m.poll(10L,0)==null)
    m.inputs = 48
    m.captured.set(48)
    m.sent = 46
    m.previews = 48
    repeat(24) { m.previewUpdated(true,10L+(it+1)*1_000_000_000L/12) }
    val first = checkNotNull(m.poll(2_000_000_010L,14)).panel()
    check("Saída 7,0" in first && "Visor 12,0" in first && "Envio 23,0" in first)
    m.inputs += 48
    m.captured.addAndGet(48)
    m.sent += 48
    m.previews += 48
    check("Saída 24,0" in checkNotNull(m.poll(4_000_000_010L,62)).panel())
    m.end()
    m.resetGl()
    m.begin(100L,false,null)
    check(m.poll(100L,null)==null)
    repeat(58) { m.previewUpdated(false,100L+(it+1)*1_000_000_000L/29) }
    val direct = checkNotNull(m.poll(2_000_000_100L,null)).panel()
    check("Visor 29,0" in direct && "Saída" !in direct && "GL" !in direct)
    println("PASS cadence, direct and GPU counters, reset, pt-BR")
}
