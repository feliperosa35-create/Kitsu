package com.example.procam

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import java.io.ByteArrayOutputStream
import java.io.File

internal enum class PhotoAspect(val width: Int, val height: Int, val label: String) {
    STANDARD(4, 3, "4:3"),
    WIDE(16, 9, "16:9"),
    SQUARE(1, 1, "1:1");

    @Suppress("DEPRECATION")
    fun cropJpeg(jpeg: ByteArray, cacheDir: File): ByteArray {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        val sourceW = bounds.outWidth
        val sourceH = bounds.outHeight
        val (ratioW, ratioH) = if (sourceW >= sourceH) width to height else height to width
        val units = minOf(sourceW / ratioW, sourceH / ratioH)
        check(units > 0) { "Imagem inválida para recorte" }
        val cropW = units * ratioW
        val cropH = units * ratioH
        if (cropW == sourceW && cropH == sourceH) return jpeg
        val left = (sourceW - cropW) / 2
        val top = (sourceH - cropH) / 2
        val decoder = BitmapRegionDecoder.newInstance(jpeg, 0, jpeg.size, false)
            ?: error("Não foi possível ler a foto")
        val cropped = try {
            decoder.decodeRegion(Rect(left, top, left + cropW, top + cropH), BitmapFactory.Options())
                ?: error("Não foi possível recortar a foto")
        } finally {
            decoder.recycle()
        }
        val encoded = try {
            ByteArrayOutputStream().use { out ->
                check(cropped.compress(Bitmap.CompressFormat.JPEG, 95, out)) { "Falha ao salvar o recorte" }
                out.toByteArray()
            }
        } finally {
            cropped.recycle()
        }
        return FilmProcessor.copyExif(jpeg, encoded, cacheDir, preserveOrientation = true)
    }
}
