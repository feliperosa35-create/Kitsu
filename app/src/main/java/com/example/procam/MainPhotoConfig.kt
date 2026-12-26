package com.example.procam

import android.graphics.SurfaceTexture
import android.hardware.camera2.*
import android.hardware.camera2.params.StreamConfigurationMap
import android.util.Size
import android.widget.*
import java.util.*
import android.graphics.ImageFormat
import android.media.ImageReader
import com.example.procam.MainActivity.Companion.MODE_ANALOG

// Os tamanhos nativos preservam o campo de visão. Se necessário, o JPEG é recortado depois da captura.
internal fun MainActivity.pickPreview(map: StreamConfigurationMap): Size {
    val captureSize = if (isPhotoMode()) jpegSize else videoSize
    val targetRatio = captureSize?.let { it.width.toDouble() / it.height } ?: 16.0 / 9.0
    val sizes = map.getOutputSizes(SurfaceTexture::class.java) ?: emptyArray()
    return sizes.filter { it.width <= 1920 }.minWithOrNull(compareBy<Size>(
        { kotlin.math.abs(it.width.toDouble() / it.height - targetRatio) }, { -it.width }
    )) ?: videoSize
}

internal fun MainActivity.stillFormat(): Int {
    if (!isPhotoMode() || currentMode == MODE_ANALOG) return FMT_JPEG
    if (selfie.active()) return if (selfie.useRaw()) FMT_RAW else FMT_YUV
    return when (spStillFmt.selectedItemPosition) {
        FMT_RAW -> if (rawAvail) FMT_RAW else if (isFrontCam()) FMT_YUV else FMT_JPEG
        FMT_YUV -> if (isFrontCam()) FMT_YUV else FMT_JPEG
        else -> FMT_JPEG
    }
}

internal fun MainActivity.pickStill(map: StreamConfigurationMap, format: Int): Size? {
    val all = map.getOutputSizes(format) ?: return null
    val sizes = if (format == ImageFormat.YUV_420_888 && selfie.active())
        all.filter { selfie.fits(it) }.toTypedArray() else all
    if (format == ImageFormat.RAW_SENSOR) return sizes.maxByOrNull { it.width.toLong() * it.height }
    val aw = photoAspect.width
    val ah = photoAspect.height
    return sizes.filter { it.width * ah == it.height * aw }.maxByOrNull { it.width.toLong() * it.height }
        ?: sizes.maxByOrNull {
            val units = minOf(it.width / aw, it.height / ah)
            units.toLong() * units
        }
}

internal fun MainActivity.setupJpeg(map: StreamConfigurationMap) {
    if (!isPhotoMode()) {
        imageReader?.close(); imageReader = null; jpegSize = null
        return
    }
    selfie.activeReader = selfie.active()
    val fmt = stillFormat()
    selfie.rawReader = null
    val imgFormat = when (fmt) { FMT_YUV -> ImageFormat.YUV_420_888; FMT_RAW -> ImageFormat.RAW_SENSOR; else -> ImageFormat.JPEG }
    val size = pickStill(map, imgFormat) ?: return
    if (imageReader != null && jpegSize == size && imageReader?.imageFormat == imgFormat) {
        if (selfie.useRaw()) selfie.rawReader=imageReader
        return
    }
    imageReader?.close()
    jpegSize = size
    val maxImages = when (fmt) { FMT_YUV -> 4; FMT_RAW -> 2; else -> 3 }
    imageReader = ImageReader.newInstance(size.width, size.height, imgFormat, maxImages).also {
        if (selfie.useRaw()) selfie.rawReader=it
        it.setOnImageAvailableListener(imageListener, handler)
    }
}

// Refaz tamanho do preview, leitor de JPEG e sessão depois de trocar modo ou proporção
internal fun MainActivity.reconfigureCapture(restart: Boolean) {
    if (!isCharsReady) return
    val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return
    selfie.cancel()
    cancelNightPhoto?.invoke()
    photoBusy = false
    // Wait for onClosed before resizing or releasing any previous camera output.
    if (restart && camera!=null) {
        if (!recording) startPreview()
        return
    }
    setupJpeg(map)
    previewSize = pickPreview(map)
    fitPreview()
}
