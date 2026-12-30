package com.example.procam

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import java.util.concurrent.Executors
import kotlin.math.pow

/**
 * Miniaturas dos visuais: uma cartela de cores fixa (pele, matizes e cinzas) passada por cada LUT.
 * Não usa a câmera. Só os cartões visíveis e vizinhos são calculados.
 */
internal class FilmStrip(
    private val scroll: HorizontalScrollView?,
    private val row: LinearLayout?
) {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { job ->
        Thread(job, "kitsu-thumbnails").apply { priority = Thread.MIN_PRIORITY }
    }
    private val cache = object : android.util.LruCache<String, Bitmap>(
        if (DeviceProfile.modestGpu) 2 * 1024 * 1024 else 4 * 1024 * 1024) {
        override fun sizeOf(key:String, value:Bitmap) = value.allocationByteCount
    }
    private val waiting = HashSet<String>()
    private val source: IntArray = chart()
    @Volatile private var visit = 0
    private var open = false
    private class Target(val key: String, val image: ImageView, val render: (IntArray) -> IntArray)

    init {
        scroll?.setOnScrollChangeListener { _, _, _, _, _ -> populate() }
        row?.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> populate() }
    }

    fun bind(view: View, key: String, image: ImageView, render: (IntArray) -> IntArray) {
        view.tag = Target(key, image, render)
    }

    fun show(on: Boolean) {
        if (on == open) return
        open = on
        visit++
        waiting.clear()
        if (on) main.post { populate() }
        else clearImages()
    }

    private fun clearImages() {
        val children = row ?: return
        for (i in 0 until children.childCount) {
            (children.getChildAt(i).tag as? Target)?.image?.setImageDrawable(null)
        }
    }

    fun populate() {
        val container = scroll ?: return
        val children = row ?: return
        val pixels = source
        if (!open || container.width < 1) return
        val token = visit
        for (i in 0 until children.childCount) {
            val cell = children.getChildAt(i)
            val target = cell.tag as? Target ?: continue
            if (cell.width == 0) continue
            if (cell.right < container.scrollX - cell.width ||
                cell.left > container.scrollX + container.width + cell.width) {
                target.image.setImageDrawable(null)
                continue
            }
            val cached = cache.get(target.key)
            if (cached != null) {
                if (target.image.drawable == null) target.image.setImageBitmap(cached)
                continue
            }
            if (!waiting.add(target.key)) continue
            worker.execute {
                if (token != visit) return@execute
                val tile = runCatching {
                    Bitmap.createBitmap(target.render(pixels), SIDE, SIDE, Bitmap.Config.ARGB_8888)
                }.getOrNull()
                main.post {
                    if (token == visit) {
                        waiting.remove(target.key)
                        if (tile != null) {
                            cache.put(target.key, tile)
                            if (cell.parent === children) target.image.setImageBitmap(tile)
                            else populate()
                        }
                    }
                }
            }
        }
    }

    fun dispose() {
        show(false)
        cache.evictAll()
        worker.shutdownNow()
    }

    companion object {
        private const val SIDE = 80

        /** 3 fileiras de 4 cores e uma rampa de cinzas embaixo. */
        internal fun chart(): IntArray {
            val colors = intArrayOf(
                0xe8b896, 0x8d5a42, 0xd03a32, 0xf08a2c,
                0xf2d23c, 0x4f9a46, 0x1f9e9a, 0x7ab4e8,
                0x2f55b8, 0x7d4fb0, 0xe4709c, 0x8a8440)
            return IntArray(SIDE * SIDE) { i ->
                val x = i % SIDE
                val y = i / SIDE
                val color = if (y < 66) colors[y / 22 * 4 + x / 20]
                    else (x / 10 * 255 / 7) * 0x010101
                color or -0x1000000
            }
        }

        fun stock(s: FilmStock, pixels: IntArray): IntArray {
            val grade = s.grade
            if (grade != null) {
                val lut = FilmGrades.ready(grade,49) ?: FilmGrades.ready(grade) ?: FilmGrades.build(grade, 9)
                return LutSampler.mapKotlin(lut, pixels)
            }
            // Approximate the legacy non-LUT films with their matrix and tonal controls.
            val exposure = 2f.pow(s.exp)
            val rgb = FloatArray(3)
            return IntArray(pixels.size) { i ->
                val pixel = pixels[i]
                val r = (pixel shr 16 and 255) / 255f
                val g = (pixel shr 8 and 255) / 255f
                val b = (pixel and 255) / 255f
                for (c in 0..2) {
                    val m = if (s.bw) s.bwWeights else s.mix
                    val j = if (s.bw) 0 else 3*c
                    rgb[c] = (r*m[j]+g*m[j+1]+b*m[j+2])*exposure
                }
                val y = .2126f*rgb[0]+.7152f*rgb[1]+.0722f*rgb[2]
                var result = -0x1000000
                for (c in 0..2) {
                    val tone = ((y+(rgb[c]-y)*s.sat-.5f)*s.contrast*s.contrastRgb[c]+.5f)
                    val v = tone*(s.white-s.fade)+s.fade+s.shadowTint[c]*(1-y)+s.hiTint[c]*y
                    result = result or ((v.coerceIn(0f,1f)*255f).toInt() shl (16-c*8))
                }
                result
            }
        }
    }
}
