package com.example.procam

import android.content.Context
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.os.Build
import android.util.Size
import android.view.View

/*
 * Virar entre frontal e traseira sem encerrar o arquivo. O gravador fica ligado à GPU; só a câmera que alimenta a
 * GPU é trocada. Enquanto a nova abre, o arquivo não recebe quadros (a imagem para por um instante) e o áudio segue.
 */

internal var MainActivity.flipWhileRecordingEnabled: Boolean
    get() = getSharedPreferences("flip_recording", 0).getBoolean("on", true)
    set(value) = getSharedPreferences("flip_recording", 0).edit().putBoolean("on", value).apply()

/** Preparado para virar: a gravação precisa nascer no caminho da GPU. */
internal fun MainActivity.flipCompatible() = !isPhotoMode() && videoCropAllowed() &&
    !postProfile.active && !(kLogReady && klog.active) && !steadyActive()
internal fun MainActivity.flipArmed() = alternateCameraPresent && flipWhileRecordingEnabled && flipCompatible()

internal fun MainActivity.videoNeedsGpu() = videoMirrorActive() || flipArmed()

/** Orientação gravada para uma câmera, com o aparelho na posição do início do REC. */
private fun hintFor(c: CameraCharacteristics, deviceDegrees: Int): Int {
    val sensor = c.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
    return if (c.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT)
        (sensor - deviceDegrees + 360) % 360 else (sensor + deviceDegrees) % 360
}

internal fun MainActivity.flipDuringRecording() {
    if (!recordingControlsReady()) { toast(getString(R.string.rec_flip_busy)); return }
    if (!alternateCameraPresent) { toast(getString(R.string.rec_flip_missing)); return }
    if (!flipCompatible()) { toast(getString(R.string.rec_flip_incompatible)); return }
    if (!flipWhileRecordingEnabled || advRec == null || !film.encoderAttached) {
        toast(getString(R.string.rec_flip_disabled))
        return
    }
    val manager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
    try {
        val facing = if (useFront) CameraCharacteristics.LENS_FACING_BACK else CameraCharacteristics.LENS_FACING_FRONT
        val id = manager.cameraIdList.firstOrNull {
            manager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == facing
        } ?: return toast("Este aparelho não tem a outra câmera")
        val next = manager.getCameraCharacteristics(id)
        // Relógios diferentes quebrariam os carimbos do arquivo.
        if (next.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE) !=
            chars.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE))
            return toast("As duas câmeras usam relógios diferentes: pare a gravação para virar")
        val turn = (hintFor(next, recordOrientation) - recordStartHint + 360) % 360
        if (turn % 180 != 0) return toast("A orientação das câmeras não permite virar gravando neste aparelho")
        val sizes = next.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?.getOutputSizes(SurfaceTexture::class.java).orEmpty()
        val wide = sizes.filter { it.width * 9 == it.height * 16 && it.width <= videoSize.width }
        val input = wide.firstOrNull { it == videoSize } ?: wide.maxByOrNull { it.width }
            ?: return toast("A outra câmera não oferece 16:9 nesta resolução")
        closeFloat()
        pullAnimator?.cancel()
        liveRecordingSample = null
        sessions.swapWhileRecording(manager, id, opened = { device -> feedRecorderFrom(device, manager, input, turn) },
            failed = {
                stopRecording()
                toast("Não foi possível abrir a outra câmera. O vídeo até aqui foi salvo.")
                switchLens()
            })
        refreshFloat()
    } catch (e: Exception) {
        android.util.Log.e("KitsuFlip", "virar gravando", e)
        toast("Não foi possível virar a câmera")
    }
}

/** Atualiza o que depende da câmera, sem tocar em resolução, FPS ou codec da gravação em curso. */
private fun MainActivity.feedRecorderFrom(device: CameraDevice, manager: CameraManager, input: Size, turn: Int) {
    useFront = !useFront
    buildLenses(manager)
    val lens = lenses.firstOrNull { it.id == device.id && it.zoom == 1f } ?: lenses.first()
    lensKey = lens.key
    cameraId = device.id
    lensZoom = 1f
    userZoom = 1f
    chars = manager.getCameraCharacteristics(device.id)
    afRegion = null
    aeRegion = null
    afLocked = false
    focusRing.visibility = View.GONE
    // A new lens has independent exposure/AF capabilities and measurements.
    liveRecordingSample = null
    liveIso = 0
    liveExpNs = 0L
    autoEvBeforeManual = null
    swAngle.isChecked = false
    swManual.isChecked = false
    swManualFocus.isChecked = false
    swAeLock.isChecked = false
    maxAfRegions = chars.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0
    maxAeRegions = chars.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0
    afModesAvail = chars.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: intArrayOf()
    afAutoOk = afModesAvail.contains(CameraMetadata.CONTROL_AF_MODE_AUTO) && maxAfRegions > 0
    val faces = chars.get(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES) ?: intArrayOf()
    faceMode = if (faces.contains(CameraMetadata.STATISTICS_FACE_DETECT_MODE_SIMPLE))
        CameraMetadata.STATISTICS_FACE_DETECT_MODE_SIMPLE else -1
    flashOk = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
    torchOn = false
    if (Build.VERSION.SDK_INT >= 30) {
        val range = chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
        zoomMin = range?.lower ?: 1f
        zoomMax = minOf(range?.upper ?: 1f, 20f)
    } else {
        zoomMin = 1f
        zoomMax = minOf(chars.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f, 20f)
    }
    refreshLensManualControls()
    chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)?.let { evMin = it.lower; evMax = it.upper }
    evStep = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat() ?: 0f
    sbEv.max = (evMax - evMin).coerceAtLeast(1)
    sbEv.progress = -evMin
    manualPost = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
        ?.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING) == true
    applyCameraSupport()
    updateEnabled()
    updateLabels()

    film.turnOutput = turn == 180
    film.mirrorFile = if (!videoMirrorActive()) 0 else if (recordOrientation % 180 != 0) 2 else 1
    val surface = film.cameraSurface(input.width, input.height)
    if (surface == null) {
        stopRecording()
        toast("A GPU não recebeu a outra câmera. O vídeo até aqui foi salvo.")
        return
    }
    cameraFlipped = true
    applyPreviewMirror()
    updateFlashUi()
    updateZoomPill()
    createSession(device, listOf(surface), onRejected = {
        stopRecording()
        toast("A outra câmera recusou a gravação. O vídeo até aqui foi salvo.")
    }) { refreshFloat() }
}

/** Botão flutuante durante o REC (a barra de cima fica escondida). */
internal fun MainActivity.refreshFlipButton(recordingNow: Boolean) {
    findViewById<View>(R.id.fabFlip).visibility = if (recordingNow) View.VISIBLE else View.GONE
    // Depois de parar, reconfigura tudo para a câmera que ficou aberta.
    if (!recordingNow && cameraFlipped) {
        cameraFlipped = false
        ui.post { switchLens() }
    }
}

internal fun MainActivity.refreshRecordingFlipUi() {
    val button = findViewById<View>(R.id.fabFlip)
    val able = recordingControlsReady() && flipArmed() && advRec != null && film.encoderAttached
    // Keep it discoverable even when a profile/hardware limitation prevents switching.
    button.alpha = if (able) 1f else .45f
    button.contentDescription = getString(when {
        !alternateCameraPresent -> R.string.rec_flip_missing
        !flipCompatible() -> R.string.rec_flip_incompatible
        !flipWhileRecordingEnabled -> R.string.rec_flip_disabled
        !recordingControlsReady() -> R.string.rec_flip_busy
        else -> R.string.rec_flip_camera
    })
}
