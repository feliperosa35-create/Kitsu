package com.example.procam

import android.hardware.camera2.*
import android.view.View
import android.os.Bundle
import android.widget.*
import java.util.*
import com.example.procam.MainActivity.Companion.MODE_PHOTO
import com.example.procam.MainActivity.Companion.MODE_VIDEO
import com.example.procam.MainActivity.Companion.LEGACY_MODE_MANUAL
import com.example.procam.MainActivity.Companion.MODE_ANALOG
import com.example.procam.MainActivity.CameraSettings

// =====================================================================================
// UX moderna: modos (Foto / Vídeo / Manual), barra superior, zoom, galeria, temporizador
// =====================================================================================
internal fun MainActivity.zoomViews(): List<TextView?> =
    listOf(R.id.zoom06, R.id.zoom1x, R.id.zoom2x).map { findViewById<TextView>(it) }

internal fun MainActivity.setupCameraShortcuts() {
    findViewById<View>(R.id.btnClean).setOnClickListener {
        cleanView = !cleanView
        if (swPortraitMeter.isChecked) {
            startAnalysis()
            updateRepeating()
        }
        closeCameraSettings()
        if (cleanView) {
            closeFloat()
            closeProPanel()
        }
        showCameraOptions(false)
        refreshChrome()
        applyGrid()
    }
    fun quick(page: CameraSettings) {
        if (cameraSettings == page) closeCameraSettings() else openCameraSettings(page)
    }
    findViewById<View>(R.id.btnLight).setOnClickListener {
        quick(CameraSettings.EXPOSURE)
    }
    findViewById<View>(R.id.btnAudio).setOnClickListener { quick(CameraSettings.AUDIO) }
    findViewById<View>(R.id.btnFocus).setOnClickListener { quick(CameraSettings.FOCUS) }
    findViewById<View>(R.id.modeManual).setOnClickListener { toggleSettingsSheet(if (isPhotoMode()) R.id.secExp else R.id.secVideo) }
    findViewById<View>(R.id.btnFilmOff).setOnClickListener { disableAnalog() }
    findViewById<View>(R.id.modeAnalog).setOnClickListener { toggleAnalogMode() }
    findViewById<View>(R.id.btnGuides).setOnClickListener { quick(CameraSettings.GUIDES) }
    findViewById<View>(R.id.btnAspect).setOnClickListener { quick(CameraSettings.ASPECT) }
    findViewById<View>(R.id.btnOptions).setOnClickListener {
        closeCameraSettings()
        showCameraOptions(findViewById<View>(R.id.optionsRow).visibility != View.VISIBLE)
    }
}

internal fun MainActivity.showCameraOptions(open: Boolean) {
    findViewById<View>(R.id.optionsRow).visibility = if (open) View.VISIBLE else View.GONE
    findViewById<View>(R.id.btnOptions).isSelected = open
    syncViewfinderBack()
}

internal fun MainActivity.chooseCaptureKind(video: Boolean) {
    if (recording || isPhotoMode() != video) return
    if (currentMode == MODE_ANALOG) selectMode(MODE_ANALOG, analogVideo = video)
    else selectMode(if (video) MODE_VIDEO else MODE_PHOTO)
}

// A biblioteca pode ficar aberta sem ativar o processamento de imagem.
internal fun MainActivity.disableAnalog(toVideo: Boolean = !isPhotoMode(), keepSheet: Boolean = false, browse: Boolean = false) {
    if (recording) return
    val legacy = currentMode == MODE_VIDEO && filmPanel?.videoOn == true
    if (filmPanel?.videoOn == true) filmPanel?.toggleVideo()
    lutBrowsing = browse
    filmPanelCollapsed = false
    if (!browse) filmPanel?.resetCategory()
    selectMode(if (toVideo) MODE_VIDEO else MODE_PHOTO, keepSheet = keepSheet)
    if (legacy && toVideo) reconfigureCapture(true)
}

internal fun MainActivity.toggleAnalogMode() {
    if (recording) return
    when {
        lutBrowsing -> disableAnalog()
        filmPreviewActive() && filmPanelCollapsed -> {
            filmPanelCollapsed = false
            refreshFilmPanel()
            syncViewfinderBack()
        }
        filmPreviewActive() -> disableAnalog()
        else -> selectMode(MODE_ANALOG, analogVideo = !isPhotoMode())
    }
}

internal fun MainActivity.setupModernUx(saved: Bundle?) {
    setupCameraShortcuts()
    useFront = saved?.getBoolean("front") ?: false
    currentMode = saved?.getInt("uxMode", MODE_PHOTO) ?: MODE_PHOTO
    if (currentMode == LEGACY_MODE_MANUAL) currentMode = if (useFront) MODE_PHOTO else MODE_VIDEO
    if (DeviceProfile.safeMode && currentMode == MODE_ANALOG) currentMode = MODE_PHOTO
    photoAspect = PhotoAspect.entries.getOrElse(saved?.getInt("aspect") ?: 0) { PhotoAspect.STANDARD }
    videoAspect = PhotoAspect.entries.getOrElse(saved?.getInt("videoAspect") ?: PhotoAspect.WIDE.ordinal) { PhotoAspect.WIDE }
    gridMode = saved?.getInt("grid") ?: 0
    timerSecs = saved?.getInt("timer") ?: 0
    photoFlash = saved?.getInt("pflash") ?: 0
    userZoom = saved?.getFloat("uzoom", 1f) ?: 1f

    findViewById<View>(R.id.modeFoto).setOnClickListener { chooseCaptureKind(false) }
    findViewById<View>(R.id.modeVideo).setOnClickListener { chooseCaptureKind(true) }
    zoomViews().forEachIndexed { i, tv -> tv?.setOnClickListener { selectZoomPreset(i) } }
    findViewById<View>(R.id.btnFlash)?.setOnClickListener { onFlashClick() }
    findViewById<View>(R.id.btnTimer).setOnClickListener { onTimerClick() }
    findViewById<View>(R.id.btnFlip)?.setOnClickListener { onFlipClick() }
    findViewById<ImageView>(R.id.btnGallery)?.let { g ->
        g.setOnClickListener { openGallery() }
    }
    applyGrid()
    selectMode(currentMode)
    updateTimerUi()
    updateZoomPill()
    rotateIcons(false)
}

internal fun MainActivity.selectMode(idx: Int, analogVideo: Boolean? = null, keepSheet: Boolean = false) {
    closeCameraSettings()
    if (recording && idx != currentMode) { toast("Pare a gravação para trocar de modo"); return }
    if (DeviceProfile.safeMode && idx == MODE_ANALOG) { toast("Modo seguro: o Analógico volta nas próximas aberturas"); return }
    if (countdownRunning && (idx != currentMode || analogVideo != null)) cancelCountdown()
    val nightInProgress = cancelNightPhoto != null && (idx != currentMode || analogVideo != null)
    calibration.cancel(false)
    val wasPhoto = isPhotoMode()
    val wasFilm = filmPreviewActive()
    if (idx == MODE_ANALOG) {
        lutBrowsing = false
        if (kLogReady) klog.leaveForFilm()
    }
    analogVideo?.let { filmPanel?.setKind(it) }
    if (idx != currentMode) filmPanelCollapsed = false
    currentMode = idx
    if (isPhotoMode()) postProfile.leave()
    if (swPortraitMeter.isChecked) startAnalysis()
    refreshLowLight()
    updateFmtHint()
    findViewById<GrainView>(R.id.grainOverlay)?.grain = if (idx == MODE_ANALOG) 0.82f else 0.30f
    if (sheetOpen && !keepSheet) closeProPanel()
    refreshFilmUi()
    refreshChrome()
    if (filmPreviewActive()) filmPanel?.let { applyFilmLensHardware(it.lens) }
    if (isPhotoMode()) torchOn = false
    updateFlashUi()
    // foto e vídeo usam sessões diferentes (foto leva o JPEG junto): remonta quando muda de um para o outro
    if (nightInProgress || wasPhoto != isPhotoMode() || wasFilm != filmPreviewActive()) reconfigureCapture(true)
    updateLabels()
}
