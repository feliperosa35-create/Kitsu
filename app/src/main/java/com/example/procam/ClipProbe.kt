package com.example.procam

/** One measurement per recording. No images, no extra GL calls. Only format at stop. */
internal class ClipProbe(private val start: Long, private val gpu: Boolean,
    private val firstInput: Long, private val firstSent: Long, private val firstEncoded: Long?) {
    private var previous = 0L
    private var span = 0L
    private var intervals = 0L
    private var maxGap = 0L
    private var exposure = 0L
    private var exposures = 0L
    private var aeLow = 0
    private var aeHigh = 0
    private var source: Any? = null
    private var changes = 0
    var displayed = 0L // UI only

    // Session change restarts the sensor clock. Do not compare timestamps across cameras.
    @Synchronized fun capture(session: Any, stamp: Long?, exposureNs: Long?, low: Int?, high: Int?) {
        if (source !== session) {
            if (source != null) changes++
            source = session
            previous = 0
            aeLow = 0
            aeHigh = 0
        }
        if (stamp != null && stamp > 0) {
            if (previous > 0 && stamp > previous) {
                val gap = stamp - previous
                span += gap
                intervals++
                maxGap = maxOf(maxGap, gap)
            }
            previous = stamp
        } else previous = 0L
        if (exposureNs != null && exposureNs > 0) {
            exposure += exposureNs
            exposures++
        }
        if (low != null && high != null) { aeLow = low; aeHigh = high }
    }

    @Synchronized fun report(now: Long, camera: Long, input: Long, sent: Long, encoded: Long?,
                             route: String, limit: Int, maxLevel: Int?): String {
        val elapsed = now - start
        if (elapsed < 1_000_000_000L) return ""
        val scale = 1e9 / elapsed
        fun number(x: Double) = "%.1f".format(x)
        fun rate(n: Long) = if (n < 0) "—" else number(n * scale)
        return buildString {
            append("\nB13 · ").append(route)
            if (gpu && maxLevel != null) {
                append(" · ").append(if (limit > 0) "FPS ≤ $limit" else "FPS livre")
                append(" · L").append(maxLevel)
            }
            append("\nSensor ").append(if (intervals > 0) number(intervals * 1e9 / span) else "—")
            append(" · Câm ").append(rate(camera)).append(" fps")
            if (gpu) append("\nGL ").append(rate(input-firstInput)).append(" · Envio ").append(rate(sent-firstSent))
            append("\nVisor ").append(rate(displayed))
            if (encoded != null && firstEncoded != null) append(" · Saída ").append(rate(encoded-firstEncoded))
            append(" fps")
            if (aeHigh > 0) append("\nAE ").append(aeLow).append("–").append(aeHigh)
            if (exposures > 0) append(" · Exp ").append(number(exposure / 1e6 / exposures)).append(" ms")
            if (intervals > 0) append("\nΔ máx sensor ").append(number(maxGap / 1e6)).append(" ms")
            if (changes > 0) append(" · ⇆ ").append(changes)
        }
    }
}
