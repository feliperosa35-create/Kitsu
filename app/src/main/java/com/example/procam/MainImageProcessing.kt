package com.example.procam

import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import android.hardware.camera2.*
import android.os.Build
import android.widget.*
import java.text.SimpleDateFormat
import java.util.*
import android.graphics.ImageFormat
import android.graphics.Rect
import android.media.Image
import android.graphics.YuvImage
import androidx.exifinterface.media.ExifInterface
import com.example.procam.MainActivity.RawCapture

// ---------- Formatos YUV e RAW ----------
internal fun MainActivity.yuvToNv21(img: Image, reuse: ByteArray? = null): ByteArray {
    val w = img.width
    val h = img.height
    val bytes = w * h * 3 / 2
    val nv = reuse?.takeIf { it.size == bytes } ?: ByteArray(bytes)
    val yP = img.planes[0]
    val uP = img.planes[1]
    val vP = img.planes[2]
    var pos = 0
    val yb = yP.buffer
    for (row in 0 until h) { yb.position(row * yP.rowStride); yb.get(nv, pos, w); pos += w }
    val ub = uP.buffer
    val vb = vP.buffer
    // lê cada linha de croma de uma vez (antes: 2 chamadas get(i) por pixel) e intercala V/U em array
    val ps = uP.pixelStride
    val vps = vP.pixelStride
    val cw = w / 2
    val uRow = ByteArray((cw - 1) * ps + 1)
    val vRow = ByteArray((cw - 1) * vps + 1)
    for (row in 0 until h / 2) {
        ub.position(row * uP.rowStride); ub.get(uRow, 0, uRow.size)
        vb.position(row * vP.rowStride); vb.get(vRow, 0, vRow.size)
        for (col in 0 until cw) {
            nv[pos++] = vRow[col * vps]
            nv[pos++] = uRow[col * ps]
        }
    }
    return nv
}

internal fun MainActivity.exifOri(deg: Int) = when (deg) { 90 -> 6; 180 -> 3; 270 -> 8; else -> 1 }

internal fun MainActivity.mirrorOri(o: Int) = when (o) { 1 -> 2; 2 -> 1; 3 -> 4; 4 -> 3; 5 -> 6; 6 -> 5; 7 -> 8; 8 -> 7; else -> o }

internal fun MainActivity.awaitMeta(ts: Long): LongArray? {
    repeat(40) { shotMeta.remove(ts)?.let { m -> return m }; Thread.sleep(25) } // até ~1 s pelo resultado da captura
    return null
}

// YUV -> JPEG (qualidade 97) com EXIF de orientação, ISO e exposição, para seguir o mesmo caminho do JPEG da câmera
internal fun MainActivity.nv21ToJpeg(nv: ByteArray, w: Int, h: Int, ts: Long, ori: Int, metadata: LongArray? = null, description: String? = null): ByteArray {
    val out = java.io.ByteArrayOutputStream(w * h / 3)
    YuvImage(nv, ImageFormat.NV21, w, h, null).compressToJpeg(Rect(0, 0, w, h), 97, out)
    val jpeg = out.toByteArray()
    val meta = metadata ?: awaitMeta(ts)
    val tmp = java.io.File(cacheDir, "yuv_${System.nanoTime()}.jpg")
    return try {
        tmp.writeBytes(jpeg)
        val ex = ExifInterface(tmp.absolutePath)
        if (description != null) {
            ex.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, description.replace("·", "|"))
            ex.setAttribute(ExifInterface.TAG_SOFTWARE, "Kitsu Selfie")
        }
        ex.setAttribute(ExifInterface.TAG_ORIENTATION, exifOri(ori).toString())
        ex.setAttribute(ExifInterface.TAG_DATETIME, SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(Date()))
        ex.setAttribute(ExifInterface.TAG_MAKE, Build.MANUFACTURER)
        ex.setAttribute(ExifInterface.TAG_MODEL, Build.MODEL)
        if (meta != null) {
            if (meta[0] > 0) ex.setAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, meta[0].toString())
            if (meta[1] > 0) ex.setAttribute(ExifInterface.TAG_EXPOSURE_TIME, (meta[1] / 1e9).toString())
        }
        ex.saveAttributes()
        tmp.readBytes()
    } catch (e: Exception) { jpeg } finally { tmp.delete() }
}

internal fun MainActivity.tryWriteRaw() {
    val (image, result, capture) = synchronized(rawLock) {
        val image = rawImage ?: return
        val result = rawResult ?: return
        val capture = result.request.tag as? RawCapture ?: return
        if (image.timestamp != result.get(CaptureResult.SENSOR_TIMESTAMP)) return
        rawImage = null
        rawResult = null
        Triple(image, result, capture)
    }
    if (!ioExec.trySubmit { saveDng(image, result, capture) }) image.close()
}

internal fun MainActivity.saveDng(img: Image, res: TotalCaptureResult, capture: RawCapture) {
    var uri: Uri? = null
    try {
        val dng = DngCreator(capture.characteristics, res)
        val eo = exifOri(capture.orientation)
        dng.setOrientation(if (capture.mirror && mirrorPhotoFiles()) mirrorOri(eo) else eo)
        val name = "FOXYCAM_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".dng"
        val v = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/x-adobe-dng")
            put(MediaStore.Images.Media.RELATIVE_PATH, "DCIM/Camera")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v)
            ?: throw IllegalStateException("o sistema recusou criar o arquivo")
        contentResolver.openOutputStream(uri)!!.use { dng.writeImage(it, img) }
        dng.close()
        val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
        contentResolver.update(uri, done, null, null)
        val saved = uri
        runOnUiThread { photoBusy = false; setGalleryThumb(saved); toast("RAW salvo (.dng)") }
    } catch (e: Exception) {
        val bad = uri
        if (bad != null) try { contentResolver.delete(bad, null, null) } catch (_: Exception) {}
        runOnUiThread { photoBusy = false; toast("Erro ao salvar o RAW: ${e.message}") }
    } finally { try { img.close() } catch (_: Exception) {} }
}

// Selfie espelhada como o preview: espelha na horizontal pela etiqueta EXIF de orientação (sem recomprimir
// o JPEG, então não perde qualidade nem os metadados). Espelho horizontal na tela troca os pares 1<->2, 3<->4, 5<->6, 7<->8.
internal fun MainActivity.mirrorJpeg(src: ByteArray): ByteArray {
    val tmp = java.io.File(cacheDir, "mirror_${System.nanoTime()}.jpg")
    return try {
        tmp.writeBytes(src)
        val exif = ExifInterface(tmp.absolutePath)
        val cur = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        val flipped = when (cur) {
            1, 0 -> 2; 2 -> 1; 3 -> 4; 4 -> 3; 5 -> 6; 6 -> 5; 7 -> 8; 8 -> 7
            else -> cur
        }
        exif.setAttribute(ExifInterface.TAG_ORIENTATION, flipped.toString())
        exif.saveAttributes()
        tmp.readBytes()
    } catch (e: Exception) { src } finally { tmp.delete() }
}

internal fun MainActivity.savePhoto(raw: ByteArray, aspect: PhotoAspect, look: FilmParams?, mirror: Boolean, unlock: Boolean = true, suffix: String = ""): Boolean {
    var uri: Uri? = null
    try {
        var base = aspect.cropJpeg(raw, cacheDir)
        val color=if(kncs.enabled && !DeviceProfile.safeMode && !suffix.endsWith("_REF")) film.naturalSnapshot(kncs) else Kncs.OFF
        if (look != null || color.enabled) {
            val developed = if(look!=null) FilmProcessor.develop(base,look,cacheDir,kncs=color)
                else KncsJpeg.render(base,color,cacheDir)
            if (developed != null) base = developed
            else runOnUiThread { toast("Não consegui aplicar a cor. Salvei a foto sem efeito.") }
        }
        val bytes = if (mirror && mirrorPhotoFiles()) mirrorJpeg(base) else base
        val name = "FOXYCAM_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + suffix + ".jpg"
        val v = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "DCIM/Camera")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v)
            ?: throw IllegalStateException("o sistema recusou criar o arquivo")
        contentResolver.openOutputStream(uri)!!.use { it.write(bytes) }
        val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
        contentResolver.update(uri, done, null, null)
        val saved = uri
        runOnUiThread { if (unlock) photoBusy = false; setGalleryThumb(saved); offerTemplatePhoto(saved,suffix) }
        return true
    } catch (e: Exception) {
        val bad = uri
        if (bad != null) try { contentResolver.delete(bad, null, null) } catch (_: Exception) {}
        runOnUiThread { if (unlock) photoBusy = false; toast("Erro ao salvar a foto: ${e.message}") }
        return false
    }
}
