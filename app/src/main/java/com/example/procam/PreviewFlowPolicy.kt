package com.example.procam

/** Independent of Android; the encoder is not an input to the size policy. */
internal object PreviewFlowPolicy {
    fun budget(effect: Boolean, modest: Boolean, legacy: Int, steady: Int): Int {
        var result = if (effect) (if (modest) 330_000 else 520_000) else 0
        if (legacy > 0) result = if (result == 0) legacy else minOf(result,legacy)
        if (steady > 0) result = if (result == 0) steady else minOf(result,steady)
        return result
    }

    fun size(w: Int, h: Int, budget: Int): Pair<Int, Int> {
        val scale = if (budget <= 0) 1.0 else kotlin.math.sqrt(budget.toDouble() / w / h).coerceAtMost(1.0)
        return (w * scale).toInt().coerceAtLeast(1) to (h * scale).toInt().coerceAtLeast(1)
    }
}
