package com.example.procam

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import kotlin.random.Random

/** Anel estático de compatibilidade, sem animação contínua. */
class OrbitRingView(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val dp = resources.displayMetrics.density
    private val iceSilver = 0x99BAC8CE.toInt()
    private val blueDot = 0xFFC6E3F8.toInt()
    private val iceDot = 0xFFDCE5E9.toInt()
    private var cache: Bitmap? = null

    // Desenho armazenado até o tamanho da view mudar.
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        cache?.recycle(); cache = null
        if (w <= 0 || h <= 0) return
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val dashed = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; color = iceSilver; strokeWidth = 1f * dp
            pathEffect = DashPathEffect(floatArrayOf(10f * dp, 4f * dp, 2f * dp, 4f * dp), 0f)
        }
        val iceRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xCCF0F5F7.toInt(); strokeWidth = 1.15f * dp }
        val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val r = minOf(w, h) / 2f; val cx = w / 2f; val cy = h / 2f
        c.drawCircle(cx, cy, r - 1f * dp, dashed)
        c.drawCircle(cx, cy, r - 4f * dp, iceRing)
        val d = 1.6f * dp; val e = 2.5f * dp
        dot.color = iceDot;  c.drawCircle(cx, e, d, dot)
        dot.color = blueDot; c.drawCircle(w - e, cy, d, dot)
        dot.color = iceDot;  c.drawCircle(cx, h - e, d, dot)
        dot.color = blueDot; c.drawCircle(e, cy, d, dot)
        cache = bmp
    }

    override fun onDraw(c: Canvas) { cache?.let { c.drawBitmap(it, 0f, 0f, null) } }
}

/**
 * Grão de filme leve sobre o visor: os 400 pontos (semente 42) são desenhados UMA vez num bitmap pequeno
 * e depois só é desenhado esse bitmap. Antes eram 400 círculos com mistura "overlay" redesenhados a cada quadro da câmera.
 * grain = 0.30 nos modos normais e 0.82 no Analógico.
 */
class GrainView(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val dp = resources.displayMetrics.density
    private val pts = Random(42).let { r -> FloatArray(800) { r.nextFloat() } }
    private val paint = Paint()
    private var tile: Bitmap? = null
    var grain = 0.30f
        set(v) { field = v; invalidate() }

    init { isClickable = false; isFocusable = false }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        tile?.recycle(); tile = null
        if (w <= 0 || h <= 0) return
        val sw = (w / 2).coerceAtLeast(1); val sh = (h / 2).coerceAtLeast(1)   // metade da resolução: grão é suave
        val bmp = Bitmap.createBitmap(sw, sh, Bitmap.Config.ALPHA_8)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
        var i = 0
        while (i < pts.size) { c.drawCircle(pts[i] * sw, pts[i + 1] * sh, 0.4f * dp, p); i += 2 }
        tile = bmp
    }

    override fun onDraw(c: Canvas) {
        val t = tile ?: return
        paint.color = 0xFFFFFFFF.toInt()
        paint.alpha = (grain * 0.12f * 255f * 1.6f).toInt().coerceIn(0, 255)   // sem "overlay": compensa o brilho
        c.drawBitmap(t, null, android.graphics.Rect(0, 0, width, height), paint)
    }
}
