package com.example.procam

import android.content.res.ColorStateList
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.view.View
import android.widget.ImageButton
import android.widget.SeekBar
import android.widget.TextView
import com.example.procam.MainActivity.Companion.FLOAT_ISO
import com.example.procam.MainActivity.Companion.FLOAT_SHUTTER

/** A consistent result from the currently active recording session, not from a previously opened lens. */
internal data class RecordingControlSample(
    val session: CameraCaptureSession,
    val iso: Int?,
    val exposureNs: Long?,
    val focus: Float?
)

internal fun MainActivity.recordingControlSample() = liveRecordingSample?.takeIf { it.session === session }

internal fun MainActivity.recordingControlsReady() =
    recording && shutterRecording && !clipSaving && pendingClipStop == null &&
        camera != null && session != null && !sessions.busy

/** Refresh actual sensor capability/ranges on both normal open and the live front/rear swap. */
internal fun MainActivity.refreshLensManualControls() {
    val sensitivity = chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
    val exposure = chars.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
    isoMin = sensitivity?.lower?.coerceAtLeast(1) ?: 100
    isoMax = sensitivity?.upper?.coerceAtLeast(isoMin) ?: isoMin
    expMin = exposure?.lower?.coerceAtLeast(1L) ?: 1L
    expMax = exposure?.upper?.coerceAtLeast(expMin) ?: expMin
    val caps = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf()
    val level = chars.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)
    val aeOff = (chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES) ?: intArrayOf())
        .contains(CameraMetadata.CONTROL_AE_MODE_OFF)
    val declared = caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR)
    val strong = level == CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_FULL ||
        level == CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_3
    // Preserve the existing FULL/LEVEL_3 and AE-off fallback, but never reuse another lens's ranges.
    swManual.isEnabled = sensitivity != null && exposure != null && isoMax > isoMin &&
        expMax > expMin && (declared || aeOff || strong)
    if (!swManual.isEnabled) {
        swManual.isChecked = false
        swAngle.isChecked = false
    }

    minFocusDist = (chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f)
        .takeIf { it.isFinite() && it > 0f && afModesAvail.contains(CameraMetadata.CONTROL_AF_MODE_OFF) } ?: 0f
    swManualFocus.isEnabled = minFocusDist > 0f
    btnPull.isEnabled = swManualFocus.isEnabled
    if (!swManualFocus.isEnabled) swManualFocus.isChecked = false
}

internal fun MainActivity.canAdjustRecordingExposure(): Boolean =
    swManual.isEnabled && !postProfile.active && expMin <= 1_000_000_000L / fps.coerceAtLeast(1)

private inline fun MainActivity.changeRecordingControls(change: () -> Unit) {
    // Several hidden controls share listeners. Apply one complete sensor request after setting all of them.
    recordingControlBatch = true
    try { change() } finally {
        recordingControlBatch = false
        updateEnabled()
        updateLabels()
        updateRepeating()
    }
}

/** Enter manual mode using current AE, including its EV, without restarting camera or encoder. */
internal fun MainActivity.enableRecordingExposure(target: Int): Boolean {
    if (!recordingControlsReady()) { toast(getString(R.string.rec_wait_camera)); return false }
    if (settingsLocked) { toast("Travado: toque no cadeado para liberar"); return false }
    if (postProfile.active) { toast(getString(R.string.rec_exposure_locked)); return false }
    if (!canAdjustRecordingExposure()) { toast(getString(R.string.rec_manual_unavailable)); return false }
    val angleWasOn = swAngle.isChecked && target == FLOAT_SHUTTER

    if (!swManual.isChecked) {
        val sample = recordingControlSample()
        val currentIso = sample?.iso ?: 0
        val currentExp = sample?.exposureNs ?: 0L
        if (currentIso <= 0 || currentExp <= 0L) {
            toast(getString(R.string.rec_wait_camera))
            return false
        }
        autoEvBeforeManual = sbEv.progress
        changeRecordingControls {
            sbIso.progress = RecordingControlMath.logarithmicProgress(
                currentIso.toDouble(), isoMin.toDouble(), isoMax.toDouble(), sliderMax, sbIso.progress)
            sbShutter.progress = RecordingControlMath.shutterProgress(
                currentExp, fps, shutterSlowest, shutterFastest, sliderMax, sbShutter.progress)
            // The measured exposure already includes compensation (including K-Log bias).
            // Reset the manual EV multiplier to avoid applying the compensation twice.
            sbEv.progress = (-evMin).coerceIn(0, sbEv.max)
            swAeLock.isChecked = false
            swAngle.isChecked = false
            swManual.isChecked = true
        }
    } else if (angleWasOn) {
        val baseExposure = angleExposureNs()
        changeRecordingControls {
            sbShutter.progress = RecordingControlMath.shutterProgress(
                baseExposure, fps, shutterSlowest, shutterFastest, sliderMax, sbShutter.progress)
            swAngle.isChecked = false
        }
    }
    if (angleWasOn) toast(getString(R.string.rec_angle_disabled))
    return true
}

internal fun MainActivity.returnRecordingAuto() {
    if (!recordingControlsReady() || settingsLocked || postProfile.active) return
    changeRecordingControls {
        swAngle.isChecked = false
        swManual.isChecked = false
        autoEvBeforeManual?.let { sbEv.progress = it.coerceIn(0, sbEv.max) }
        autoEvBeforeManual = null
        swAeLock.isChecked = false
    }
    closeFloat()
}

internal fun MainActivity.toggleRecordingFocus() {
    if (!recordingControlsReady()) { toast(getString(R.string.rec_wait_camera)); return }
    if (settingsLocked) { toast("Travado: toque no cadeado para liberar"); return }
    if (!swManualFocus.isEnabled) { toast(getString(R.string.rec_focus_unavailable)); return }
    closeFloat()
    pullAnimator?.cancel()
    val enable = !swManualFocus.isChecked
    changeRecordingControls {
        afLocked = false
        afRegion = null
        focusRing.visibility = View.GONE
        if (enable) sbFocus.progress = RecordingControlMath.focusProgress(
            recordingControlSample()?.focus, minFocusDist, sbFocus.max, sbFocus.progress)
        swManualFocus.isChecked = enable
    }
    if (!enable) restartAf()
}

internal fun MainActivity.setupRecordingFocus() {
    findViewById<View>(R.id.fabFocus).setOnClickListener { toggleRecordingFocus() }
    findViewById<View>(R.id.fabFlip).setOnClickListener { flipDuringRecording() }
    findViewById<View>(R.id.recExposureAuto).setOnClickListener { returnRecordingAuto() }
    findViewById<SeekBar>(R.id.recFocusSeek).setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(bar: SeekBar?, p: Int, fromUser: Boolean) {
            if (fromUser && recordingControlsReady() && !settingsLocked && swManualFocus.isChecked && swManualFocus.isEnabled)
                sbFocus.progress = p
        }
        override fun onStartTrackingTouch(bar: SeekBar?) { pullAnimator?.cancel() }
        override fun onStopTrackingTouch(bar: SeekBar?) {}
    })
}

internal fun MainActivity.refreshRecordingFocusUi() {
    val focusButton = findViewById<ImageButton>(R.id.fabFocus)
    val active = swManualFocus.isChecked && swManualFocus.isEnabled
    val ready = recordingControlsReady()
    val locked = settingsLocked
    focusButton.isSelected = active
    focusButton.alpha = if (ready && !locked && swManualFocus.isEnabled) 1f else .45f
    focusButton.imageTintList = ColorStateList.valueOf(getColor(if (active) R.color.ice_white else R.color.accent))
    focusButton.setContentDescription(getString(if (active) R.string.rec_focus_auto else R.string.rec_manual_focus))
    val show = ready && !locked && !cleanView && active
    findViewById<View>(R.id.recFocusPanel).visibility = if (show) View.VISIBLE else View.GONE
    val bar = findViewById<SeekBar>(R.id.recFocusSeek)
    if (show) {
        bar.max = sbFocus.max
        if (bar.progress != sbFocus.progress) bar.progress = sbFocus.progress
        findViewById<TextView>(R.id.recFocusValue).text = getString(R.string.rec_focus_value, uiText(focusLabel(sbFocus.progress)))
    }
    bar.isEnabled = show
}
