package com.example.procam

import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/** Contadores independentes. Apenas film-gl reinicia o clipe e escreve inputs, sent e previews.
 * A interface tira uma amostra a cada ~2 s, quando o painel está ativo. */
internal class VideoRates {
    val captured = AtomicLong()
    @Volatile var inputs = 0L
    @Volatile var sent = 0L
    @Volatile var previews = 0L
    @Volatile var mode = "Filme"
    // Campos da amostragem, acessados somente pela interface.
    private var clip = Long.MIN_VALUE
    private var last = 0L
    private val base = LongArray(5)
    private var text = ""

    fun reset() {
        captured.set(0)
        inputs = 0L
        sent = 0L
        previews = 0L
        mode = "Filme"
    }

    fun totals() = "modo=$mode cam=$captured gl=$inputs env=$sent visor=$previews"

    fun panel(start: Long, now: Long, out: Long): String {
        if (clip != start) {
            clip = start
            base.fill(0L)
            last = start
            text = ""
        }
        val ns = now - last
        if (ns >= 1_900_000_000L) {
            val counts = longArrayOf(captured.get(), inputs, sent, out, previews)
            val rates = DoubleArray(5) { (counts[it] - base[it]).coerceAtLeast(0L) * 1e9 / ns }
            counts.copyInto(base)
            last = now
            text = "\nCâm %.1f · GL %.1f · Envio %.1f\nSaída %.1f · Visor %.1f fps".format(
                rates[0], rates[1], rates[2], rates[3], rates[4])
        }
        return "\n" + mode + text
    }

    companion object {
        // Reduz só a segunda passada sob pressão. Usa carimbos da câmera, não
        // a paridade dos callbacks, para não dividir de novo um fluxo já lento.
        fun previewDue(time: Long, last: Long, fps: Int): Boolean {
            if (last <= 0 || time <= last || fps <= 15) return true
            val target = (fps / 2).coerceIn(12, 15)
            return time - last >= 1_000_000_000L / target - 3_000_000L
        }
    }
}
