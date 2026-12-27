package com.example.procam

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout

/** Histograma de luminância (escala logarítmica) com porcentagem de sombras e altas luzes estouradas. */
class HistogramView(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val bins = IntArray(256)
    private var maxLog = 1.0
    private var clipHi = 0f
    private var clipLo = 0f
    private val bg = Paint().apply { color = 0x00000000 } // o fundo vem da pílula do layout
    private val bar = Paint().apply { color = 0xCCDCEEFF.toInt(); strokeWidth = 2f } // branco gelo
    private val hi = Paint().apply { color = 0xFFE38E8E.toInt(); strokeWidth = 2f } // luzes estouradas
    private val lo = Paint().apply { color = 0xFF8AB2D5.toInt(); strokeWidth = 2f } // sombras: azul médio
    private val txt = Paint().apply { color = 0xFFDCE5E9.toInt(); textSize = 24f; isAntiAlias = true; typeface = android.graphics.Typeface.MONOSPACE }

    fun clearSample() { bins.fill(0); maxLog=1.0; clipHi=0f; clipLo=0f; invalidate() }

    fun update(h: IntArray, total: Int) {
        var mx = 1
        for (i in 0 until 256) { bins[i] = h[i]; if (h[i] > mx) mx = h[i] }
        maxLog = Math.log(1.0 + mx)
        var a = 0; var b = 0
        for (i in 0..5) a += h[i]
        for (i in 250..255) b += h[i]
        clipLo = 100f * a / total
        clipHi = 100f * b / total
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val hgt = height.toFloat()
        c.drawRect(0f, 0f, w, hgt, bg)
        val plotH = hgt - 30f
        for (x in 0 until width) {
            val bin = (x * 256 / width).coerceIn(0, 255)
            val v = (Math.log(1.0 + bins[bin]) / maxLog * plotH).toFloat()
            val p = if (bin >= 250) hi else if (bin <= 5) lo else bar
            c.drawLine(x.toFloat(), plotH, x.toFloat(), plotH - v, p)
        }
        c.drawText(uiText("sombras %.1f%%  luzes %.1f%%".format(clipLo, clipHi)), 6f, hgt - 6f, txt)
    }
}

/** Zebra: listras sobre as áreas cuja luminância passa do limite escolhido. */
class ZebraView(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private var bmp: Bitmap? = null
    private val paint = Paint().apply { isFilterBitmap = false }
    private val dst = Rect()

    fun clearSample() { bmp?.eraseColor(0); invalidate() }

    fun update(mask: BooleanArray, w: Int, h: Int) {
        var b = bmp
        if (b == null || b.width != w || b.height != h) {
            b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bmp = b
        }
        val px = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            if (mask[i]) px[i] = if (((x + y) shr 1) % 2 == 0) 0xCCFF1744.toInt() else 0x00000000
        }
        b.setPixels(px, 0, w, 0, 0, w, h)
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val b = bmp ?: return
        dst.set(0, 0, width, height)
        c.drawBitmap(b, null, dst, paint)
    }
}

/** Seção de controles que pode ser travada: ignora toques nos filhos, mas deixa a rolagem da lista funcionar. */
class LockableLinearLayout(context: Context, attrs: AttributeSet? = null) : LinearLayout(context, attrs) {
    var locked: Boolean = false
        set(v) { field = v; alpha = if (v) 0.45f else 1f }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean = locked || super.onInterceptTouchEvent(ev)
    override fun onTouchEvent(event: MotionEvent): Boolean = if (locked) false else super.onTouchEvent(event)
}

/** Focus peaking: marca no preview as bordas nítidas (onde o foco está). */
class PeakingView(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private var bmp: Bitmap? = null
    private val paint = Paint().apply { isFilterBitmap = false }
    private val dst = Rect()

    fun clearSample() { bmp?.eraseColor(0); invalidate() }

    fun update(mask: BooleanArray, w: Int, h: Int, color: Int) {
        var b = bmp
        if (b == null || b.width != w || b.height != h) {
            b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bmp = b
        }
        val px = IntArray(w * h)
        for (i in px.indices) if (mask[i]) px[i] = color
        b.setPixels(px, 0, w, 0, 0, w, h)
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val b = bmp ?: return
        dst.set(0, 0, width, height)
        c.drawBitmap(b, null, dst, paint)
    }
}

/**
 * Grade de composição sobre o preview. Modos: 0 = desligada, 1 = terços (3x3), 2 = 4x4, 3 = proporção áurea.
 * Não consome toques (o toque para focar e o zoom por pinça continuam funcionando por baixo).
 */
enum class CompositionGrid(val label: String, val guides: FloatArray) {
    OFF("Desligada", floatArrayOf()),
    THIRDS("Terços", divisions(3)),
    FOUR("4×4", divisions(4)),
    GOLDEN("Proporção áurea", floatArrayOf(0.382f, 0.618f)),
    FIVE("5×5", divisions(5)),
    SIX("6×6", divisions(6)),
    DIAGONAL("Diagonais", floatArrayOf())
}

private fun divisions(cells: Int) = FloatArray(cells - 1) { (it + 1f) / cells }

class GridOverlayView(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    var mode = CompositionGrid.OFF
        set(value) { field = value; invalidate() }
    private val dp = resources.displayMetrics.density
    private val line = Paint().apply { color = 0x66DCE5E9; strokeWidth = 0.8f * dp; isAntiAlias = true }
    private val shade = Paint().apply { color = 0x1F070A0D; strokeWidth = 1.6f * dp; isAntiAlias = true }

    override fun onDraw(c: Canvas) {
        if (mode == CompositionGrid.OFF) return
        drawGuides(c, shade)
        drawGuides(c, line)
    }

    private fun drawGuides(canvas: Canvas, paint: Paint) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (mode == CompositionGrid.DIAGONAL) {
            canvas.drawLine(0f, 0f, w, h, paint)
            canvas.drawLine(w, 0f, 0f, h, paint)
            return
        }
        for (fraction in mode.guides) {
            canvas.drawLine(w * fraction, 0f, w * fraction, h, paint)
            canvas.drawLine(0f, h * fraction, w, h * fraction, paint)
        }
    }
}


/** Medidor de áudio em dBFS (-60..0): verde até -18, amarelo até -6, vermelho acima; traço de pico retido. */
class AudioMeterView(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val dp = resources.displayMetrics.density
    private val bgP = Paint().apply { color = 0x33DCE5E9 }
    private val fillP = Paint()
    private val tickP = Paint().apply { color = 0x6611171A; strokeWidth = 1f * dp }
    private val peakP = Paint().apply { color = 0xFFF0F5F7.toInt(); strokeWidth = 2f * dp }
    private var level = -90f
    private var hold = -90f
    private var holdAge = 0

    fun setLevel(db: Float) {
        level = db
        if (db >= hold) { hold = db; holdAge = 0 }
        else if (++holdAge > 20) hold = Math.max(db, hold - 1.5f)
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        c.drawRect(0f, 0f, w, h, bgP)
        fun x(db: Float) = ((Math.max(-60f, Math.min(0f, db)) + 60f) / 60f) * w
        val xl = x(level)
        val x18 = x(-18f)
        val x6 = x(-6f)
        fillP.color = 0xFFACD7FA.toInt()
        c.drawRect(0f, 0f, Math.min(xl, x18), h, fillP)
        if (xl > x18) { fillP.color = 0xFFDCE5E9.toInt(); c.drawRect(x18, 0f, Math.min(xl, x6), h, fillP) }
        if (xl > x6) { fillP.color = 0xFFD46A6A.toInt(); c.drawRect(x6, 0f, xl, h, fillP) }
        c.drawLine(x18, 0f, x18, h, tickP)
        c.drawLine(x6, 0f, x6, h, tickP)
        val xp = x(hold)
        c.drawLine(xp, 0f, xp, h, peakP)
    }
}
