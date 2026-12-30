package com.example.procam

import java.util.concurrent.atomic.AtomicLong

/** A null value means that the current route does not provide that counter. */
internal data class RateSample(
    val camera: Double, val preview: Double, val gl: Double?, val sent: Double?, val encoded: Double?
) {
    fun panel(): String = buildString {
        append("\nCâm %.1f · Visor %.1f fps".format(camera,preview))
        if (gl != null && sent != null) append("\nGL %.1f · Envio %.1f fps".format(gl,sent))
        if (encoded != null) append("\nSaída %.1f fps".format(encoded))
    }
}

/** Camera2 counts completed requests. The GL thread counts distinct OES inputs,
 * successful swaps to the encoder, and submissions to the display surface.
 * Preview FPS instead measures updates consumed by the active TextureView.
 * The preview callbacks and the sampling state below belong to the UI thread. */
internal class VideoRates {
    val captured = AtomicLong()
    @Volatile var inputs = 0L
    @Volatile var sent = 0L
    @Volatile var previews = 0L
    @Volatile var mode = "Filme"

    fun resetGl() {
        inputs = 0L
        sent = 0L
        previews = 0L
        mode = "Filme"
    }

    fun totals() = "modo=$mode cam=$captured gl=$inputs env=$sent visor=$previews"

    @Volatile var probe: ClipProbe? = null
        private set
    private var active = false
    private var gpu = false
    private var last = 0L
    private var displayCount = 0L
    private var lastUpdate = 0L
    private var anchor = 0L
    private var baseCamera = 0L
    private var baseInputs = 0L
    private var baseSent = 0L
    private var baseEncoded: Long? = null
    var sample: RateSample? = null
        private set

    /** Start at recorder start, excluding any GL pre-roll before the session was ready. */
    fun begin(now: Long, viaGl: Boolean, encoded: Long?) {
        active = true
        gpu = viaGl
        last = now
        displayCount = 0L
        lastUpdate = 0L
        anchor = 0L
        captured.set(0L)
        baseCamera = 0L
        baseInputs = inputs
        baseSent = sent
        baseEncoded = encoded
        probe = ClipProbe(now,viaGl,baseInputs,baseSent,encoded)
        sample = null
    }

    fun summary(now: Long, encoded: Long?, film: Boolean, limit: Int, level: Int): String {
        val route = if (!gpu) "Camera2" else if (film) mode else "GPU"
        return probe?.report(now,captured.get(),inputs,sent,encoded,route,limit,level.takeIf { film }).orEmpty()
    }

    fun end() {
        probe = null
        active = false
        sample = null
    }

    fun previewUpdated(fromGl: Boolean, now: Long) {
        if (!active || fromGl != gpu || now < last || now <= lastUpdate) return
        probe?.let { it.displayed++ }
        if (anchor == 0L) anchor = now else displayCount++
        lastUpdate = now
    }

    /** Measure intervals between updates to avoid quantizing the result to a half FPS.
     * During a stall account for the missing time instead of repeating the previous rate. */
    fun poll(now: Long, encoded: Long?): RateSample? {
        if (!active) return null
        val elapsed = now - last
        if (elapsed < 1_900_000_000L) return sample
        val camera = captured.get()
        val input = inputs
        val delivered = sent
        val scale = 1e9 / elapsed
        val oldEncoded = baseEncoded
        val current = lastUpdate > 0L && now - lastUpdate < 150_000_000L
        val preview = if (anchor > 0L && lastUpdate > anchor && current &&
            (lastUpdate - anchor) >= elapsed / 2) {
            displayCount * 1e9 / (lastUpdate - anchor)
        } else displayCount * scale
        sample = RateSample(
            (camera - baseCamera).coerceAtLeast(0L) * scale, preview,
            if (gpu) (input - baseInputs).coerceAtLeast(0L) * scale else null,
            if (gpu) (delivered - baseSent).coerceAtLeast(0L) * scale else null,
            if (encoded != null && oldEncoded != null) (encoded - oldEncoded).coerceAtLeast(0L) * scale else null
        )
        baseCamera = camera
        baseInputs = input
        baseSent = delivered
        baseEncoded = encoded
        anchor = if (current) lastUpdate else now
        displayCount = 0L
        last = now
        return sample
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
