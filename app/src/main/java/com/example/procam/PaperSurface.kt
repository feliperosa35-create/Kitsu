package com.example.procam

import android.graphics.*
import android.graphics.drawable.BitmapDrawable
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout

// A textura é uma única amostra estática repetida pelo Android, fora do fluxo de captura.
internal fun android.content.Context.paperTexture(): BitmapDrawable {
    val random = java.util.Random(730L)
    val pixels = IntArray(160 * 160) {
        val n = random.nextInt(12) - 6
        Color.rgb(248 + n, 244 + n, 238 + n)
    }
    val tile = Bitmap.createBitmap(pixels,160,160,Bitmap.Config.ARGB_8888)
    tile.density = resources.displayMetrics.densityDpi
    return BitmapDrawable(resources,tile).apply { setTileModeXY(Shader.TileMode.REPEAT,Shader.TileMode.REPEAT) }
}

internal fun MainActivity.installPaper() {
    val content = findViewById<FrameLayout>(android.R.id.content)
    content.background = paperTexture()
    content.getChildAt(0).background = null
    for (id in intArrayOf(R.id.texture, R.id.film)) findViewById<View>(id).paperCorners(dpPx(18))
}

internal fun View.paperCorners(radius: Int) {
    outlineProvider = object: ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            outline.setRoundRect(0,0,view.width,view.height,radius.toFloat())
        }
    }
    clipToOutline = true
}

internal class PaperFrame(context: android.content.Context, attrs: android.util.AttributeSet) : FrameLayout(context, attrs) {
    private val rounded = Path()
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w,h,oldw,oldh)
        val r = 19f * resources.displayMetrics.density
        rounded.reset()
        rounded.addRoundRect(0f,0f,w.toFloat(),h.toFloat(),r,r,Path.Direction.CW)
    }
    override fun dispatchDraw(canvas: Canvas) {
        if (canvas.isHardwareAccelerated) return super.dispatchDraw(canvas)
        val saved = canvas.save()
        canvas.clipPath(rounded)
        super.dispatchDraw(canvas)
        canvas.restoreToCount(saved)
    }
}

internal class PaperThumb @JvmOverloads constructor(
    context: android.content.Context, attrs: android.util.AttributeSet? = null
) : androidx.appcompat.widget.AppCompatImageView(context, attrs) {
    private val radius = (if (attrs == null) 8f else 11f) * resources.displayMetrics.density
    init { paperCorners(radius.toInt()) }
    override fun draw(canvas: Canvas) {
        if (canvas.isHardwareAccelerated) return super.draw(canvas)
        val saved = canvas.save()
        val w = width.toFloat()
        val h = height.toFloat()
        canvas.clipPath(Path().apply { addRoundRect(0f,0f,w,h,radius,radius,Path.Direction.CW) })
        super.draw(canvas)
        canvas.restoreToCount(saved)
    }
}
