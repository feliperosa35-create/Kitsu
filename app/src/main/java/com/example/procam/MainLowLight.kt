package com.example.procam

import android.annotation.TargetApi
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.*
import android.hardware.camera2.params.ExtensionSessionConfiguration
import android.hardware.camera2.params.OutputConfiguration
import android.media.ImageReader
import android.os.Build
import android.os.Handler

import android.util.Size
import android.view.Surface
import android.widget.ArrayAdapter
import com.example.procam.MainActivity.Companion.LOW_NIGHT
import com.example.procam.MainActivity.Companion.LOW_OFF
import com.example.procam.MainActivity.Companion.LOW_STACK
import com.example.procam.MainActivity.Companion.MODE_PHOTO
import java.util.concurrent.Executor
import kotlin.math.abs

internal data class NightPhotoConfig(
    val jpegSize: Size,
    val previewSizes: List<Size>,
    val zoomSupported: Boolean
)

internal fun MainActivity.readNightPhotoConfig(): NightPhotoConfig? {
    if (Build.VERSION.SDK_INT < 31 || !isFrontCam()) return null
    return try {
        val mgr = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val ext = mgr.getCameraExtensionCharacteristics(cameraId)
        val mode = CameraExtensionCharacteristics.EXTENSION_NIGHT
        if (mode !in ext.supportedExtensions) return null

        val jpegSize = ext.getExtensionSupportedSizes(mode, ImageFormat.JPEG)
            .maxByOrNull { it.width.toLong() * it.height } ?: return null
        val previews = ext.getExtensionSupportedSizes(mode, SurfaceTexture::class.java)
        if (previews.isEmpty()) return null

        val zoomSupported = Build.VERSION.SDK_INT >= 33 &&
            CaptureRequest.CONTROL_ZOOM_RATIO in ext.getAvailableCaptureRequestKeys(mode)
        NightPhotoConfig(jpegSize, previews, zoomSupported)
    } catch (e: Exception) {

        null
    }
}

internal fun MainActivity.canStackLowLight(format: Int): Boolean =
    selfie.classic && isFrontCam() && isPhotoMode() && format != FMT_RAW && DeviceProfile.allowStack &&
        chars.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL) != CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY

private fun MainActivity.availableNightPhoto(): NightPhotoConfig? =
    nightPhotoConfig?.takeIf {
        selfie.classic && currentMode == MODE_PHOTO && stillFormat() == FMT_JPEG &&
            !(flashOk && photoFlash != 0) && !swManual.isChecked &&
            (it.zoomSupported || effectiveZoom() == 1f)
    }

internal fun MainActivity.refreshLowLight() {
    if (!selfie.classic) lowLight = LOW_OFF
    if (!isCharsReady) return
    val modes = buildList {
        add(LOW_OFF)
        if (availableNightPhoto() != null) add(LOW_NIGHT)
    }
    if (lowLight !in modes) lowLight = LOW_OFF
    if (lowLightModes != modes || spLowLight.adapter == null) {
        val names = arrayOf("Desligado", "Empilhar 6 quadros", "Modo noturno do Android")
        lowLightModes = modes
        spLowLight.adapter = LocalizedArrayAdapter(this, R.layout.spinner_item, modes.map { names[it] })
    }
    val position = modes.indexOf(lowLight)
    if (spLowLight.selectedItemPosition != position) spLowLight.setSelection(position)
    spLowLight.isEnabled = modes.size > 1
}

internal fun MainActivity.tryNightPhoto(): Boolean {
    if (Build.VERSION.SDK_INT < 31 || lowLight != LOW_NIGHT) return false
    val config = availableNightPhoto() ?: return false
    val cam = camera ?: return false
    val tex = texture.surfaceTexture ?: return false
    val imageHandler = handler ?: return false
    takeNightPhoto(config, cam, tex, imageHandler)
    return true
}

/** A sessão e seus callbacks pertencem a um único disparo. O cancelamento não recria o visor. */
@TargetApi(31)
private fun MainActivity.takeNightPhoto(
    config: NightPhotoConfig,
    cam: CameraDevice,
    tex: SurfaceTexture,
    imageHandler: Handler
) {
    val aspect = photoAspect
    val orientation = jpegOrientation()
    val zoom = effectiveZoom()
    val mode = CameraExtensionCharacteristics.EXTENSION_NIGHT
    photoBusy = true
    ui.removeCallbacks(busyGuard)

    var night: CameraExtensionSession? = null
    var reader: ImageReader? = null
    var surface: Surface? = null
    var done = false
    var timeout: Runnable? = null
    var delayedShot: Runnable? = null

    // Executado na thread principal, inclusive pelos callbacks da extensão.
    fun finish(restorePreview: Boolean, bytes: ByteArray? = null) {
        if (done) return
        done = true
        cancelNightPhoto = null
        timeout?.let(ui::removeCallbacks)
        delayedShot?.let(ui::removeCallbacks)
        night?.close()
        surface?.release()
        reader?.let { jpeg ->
            // Fecha depois de qualquer leitura do buffer já em execução.
            if (!imageHandler.post { jpeg.close() }) jpeg.close()
        }

        if (restorePreview && camera === cam && texture.isAvailable) {
            try {
                startPreview()
            } catch (e: CameraAccessException) {

                toast("Não foi possível restaurar o visor.")
            } catch (e: IllegalStateException) {

            }
        }
        if (bytes != null) {
            shutterFeedback()
            runProcess(listOf(bytes), aspect, look = null, mirror = true, formatLabel = "JPEG", scale=selfie.plan(classic=true,progress=sbUpscale.progress))
        } else {
            photoBusy = false
            if (restorePreview && camera === cam) {
                if (lowLight == LOW_NIGHT) {
                    lowLight = if (!selfie.active() && canStackLowLight(stillFormat())) LOW_STACK else LOW_OFF
                    refreshLowLight()
                }
                val fallback = if (lowLight == LOW_STACK) "empilhamento" else "modo normal"
                toast("O modo noturno falhou. Tente de novo para usar o $fallback.")
            }
        }
    }

    cancelNightPhoto = { finish(restorePreview = false) }
    try {
        val ratio = previewSize.width.toFloat() / previewSize.height
        val pv = config.previewSizes.minWithOrNull(compareBy<Size>(
            { abs(it.width.toFloat() / it.height - ratio) },
            { abs(it.width.toLong() * it.height - previewSize.width.toLong() * previewSize.height) }
        )) ?: error("A extensão não oferece tamanho de prévia")
        val jpeg = ImageReader.newInstance(config.jpegSize.width, config.jpegSize.height, ImageFormat.JPEG, 2)
        reader = jpeg
        textureBuffer = pv
        tex.setDefaultBufferSize(pv.width, pv.height)
        val preview = Surface(tex).also { surface = it }
        jpeg.setOnImageAvailableListener({ r ->
            try {
                val bytes = r.acquireNextImage()?.use { img ->
                    val buffer = img.planes[0].buffer
                    ByteArray(buffer.remaining()).also { buffer.get(it) }
                }
                if (bytes != null) ui.post { finish(restorePreview = true, bytes = bytes) }
            } catch (e: IllegalStateException) {

                ui.post { finish(restorePreview = true) }
            }
        }, imageHandler)

        val exec = Executor { ui.post(it) }
        val captureCallback = object : CameraExtensionSession.ExtensionCaptureCallback() {
            override fun onCaptureFailed(s: CameraExtensionSession, request: CaptureRequest) =
                finish(restorePreview = true)
        }
        val state = object : CameraExtensionSession.StateCallback() {
            override fun onConfigured(s: CameraExtensionSession) {
                if (done) {
                    s.close()
                    return
                }
                if (camera !== cam) {
                    s.close()
                    finish(restorePreview = false)
                    return
                }
                night = s
                try {
                    val p = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                        addTarget(preview)
                        if (config.zoomSupported) set(CaptureRequest.CONTROL_ZOOM_RATIO, zoom)
                    }
                    s.setRepeatingRequest(p.build(), exec, object : CameraExtensionSession.ExtensionCaptureCallback() {})
                    val shot = cam.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                        addTarget(jpeg.surface)
                        set(CaptureRequest.JPEG_ORIENTATION, orientation)
                        set(CaptureRequest.JPEG_QUALITY, 95.toByte())
                        if (config.zoomSupported) set(CaptureRequest.CONTROL_ZOOM_RATIO, zoom)
                    }.build()
                    delayedShot = Runnable {
                        if (!done) {
                            runCatching { s.capture(shot, exec, captureCallback) }
                                .onFailure { finish(restorePreview = true) }
                        }
                    }.also { ui.postDelayed(it, 500) }
                } catch (e: Exception) {

                    finish(restorePreview = true)
                }
            }

            override fun onConfigureFailed(s: CameraExtensionSession) {
                s.close()
                finish(restorePreview = true)
            }

            override fun onClosed(s: CameraExtensionSession) = finish(restorePreview = true)
        }
        session = null
        timeout = Runnable { finish(restorePreview = true) }.also { ui.postDelayed(it, 20_000) }
        toast("Modo noturno: segure firme.")
        cam.createExtensionSession(ExtensionSessionConfiguration(
            mode, listOf(OutputConfiguration(preview), OutputConfiguration(jpeg.surface)), exec, state
        ))
    } catch (e: Exception) {

        finish(restorePreview = true)
    }
}
