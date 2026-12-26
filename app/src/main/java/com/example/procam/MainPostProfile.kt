package com.example.procam

import android.hardware.camera2.*
import android.os.Bundle

internal fun MainActivity.progressForShutterDenom(d: Int) =
    PlusMath.progress(d, shutterSlowest, shutterFastest, sliderMax)

/** Perfil temporário de vídeo SDR. Somente a preferência de uso sobrevive à atividade.
 * O ISO e o balanço de branco voltam a ser medidos ao reabrir a câmera. */
internal class PostProfile(private val a: MainActivity) {
    private val prefs by lazy { a.getSharedPreferences("post", 0) }
    @Volatile var active = false
        private set
    @Volatile var requested = false
        private set
    var changing = false
        private set
    var isoUsed = 0
        private set
    private var prior: Prior? = null

    private class Prior(a: MainActivity) {
        val manual = a.swManual.isChecked
        val iso = a.sbIso.progress
        val shutter = a.sbShutter.progress
        val ev = a.sbEv.progress
        val angle = a.swAngle.isChecked
        val wb = a.spWb.selectedItemPosition
        val shift = a.sbWbShift.progress
        val flicker = a.swFlicker.isChecked
        val zoom = a.userZoom
        val aspect = a.videoAspect
        val controls = listOf(a.swManual, a.swAngle, a.spWb, a.swFlicker)
        val enabled = controls.map { it.isEnabled }
    }

    fun load() { requested = a.steadyEnabled && prefs.getBoolean("on", false) }

    fun previewReady(s: CameraCaptureSession) {
        if (!requested || active || a.isPhotoMode() || a.recording || a.session !== s) return
        a.ui.postDelayed({
            if (a.session === s && a.steadyResumed && requested && !active && !a.recording &&
                !a.isPhotoMode() && !a.calibration.running) enable()
        }, 450L)
    }

    private fun reason(): String? = when {
        a.isPhotoMode() -> "Ative o Perfil Pós no modo vídeo."
        a.hdrMode != 0 -> "Desligue o HDR antes de usar o Perfil Pós."
        a.kLogReady && a.klog.selected -> "Desligue o K-Log antes de usar o Perfil Pós."
        a.calibration.running -> "Conclua a calibração primeiro."
        a.camera == null || a.session == null || !a.isCharsReady -> "Aguarde a câmera."
        !a.swManual.isEnabled && !active -> "Esta câmera não oferece exposição manual."
        PlusMath.EXP_NS !in a.expMin..a.expMax || a.selectedFps > PlusMath.DENOM ->
            "Esta configuração não aceita obturador de 1/120 s."
        else -> null
    }

    fun ready(): Boolean {
        if (!active && !requested) return true
        val reason = reason()
        if (reason != null || !active || a.videoCropActive() || a.videoNeedsGpu() || a.steadyActive()) {
            a.toast(reason ?: "Aguarde a preparação do Perfil Pós.")
            return false
        }
        return true
    }

    fun enable() {
        if (!a.steadyEnabled) return
        if (a.recording || active) return
        val invalid = reason() ?: if (a.liveIso <= 0 || a.liveExpNs <= 0L)
            "Sem medição de exposição. Aguarde o visor e tente novamente." else null
        if (invalid != null) {
            if (requested) {
                requested = false
                prefs.edit().putBoolean("on", false).apply()
            }
            a.toast(invalid)
            return
        }
        val needed = PlusMath.isoNeeded(a.liveIso.coerceAtLeast(a.isoMin), a.liveExpNs)
        isoUsed = needed.coerceIn(a.isoMin, a.isoMax)
        val prev = Prior(a)
        prior = prev
        changing = true
        active = true
        requested = true
        try {
            a.closeFloat()
            a.swAngle.isChecked = false
            a.swFlicker.isChecked = true
            a.spWb.setSelection(a.WB_LOCK)
            a.sbWbShift.progress = 100
            a.lockedGains = a.lastGains
            a.lockedTransform = a.lastTransform
            a.swManual.isChecked = true
            a.sbIso.progress = PlusMath.progress(isoUsed, a.isoMin.toDouble(), a.isoMax.toDouble(), a.sliderMax)
            a.sbShutter.progress = a.progressForShutterDenom(PlusMath.DENOM)
            a.sbEv.progress = (-a.evMin).coerceIn(0, a.sbEv.max)
            a.userZoom = 1f
            a.videoAspect = PhotoAspect.WIDE
            prev.controls.forEach { it.isEnabled = false }
            prefs.edit().putBoolean("on", true).apply()
        } finally { changing = false }
        refresh(true)
        a.toast(if (needed > a.isoMax)
            "Pós · a cena pede ISO $needed. Limite $isoUsed. A imagem pode ficar escura."
            else "Pós · 1/120 s · ISO $isoUsed · sem estabilização")
    }

    private fun refresh(restart: Boolean) {
        a.updateEnabled()
        a.updateLabels()
        a.updateZoomPill()
        a.refreshFilmUi()
        if (restart) a.reconfigureCapture(true)
    }

    fun clearForSteady() {
        requested = false
        prefs.edit().putBoolean("on", false).apply()
        leave(false)
    }

    fun disable() {
        if (a.recording) return
        requested = false
        prefs.edit().putBoolean("on", false).apply()
        leave(true)
        a.toast("Perfil Pós desligado.")
    }

    fun leave(restart: Boolean = false) {
        val prev = prior ?: return
        prior = null
        changing = true
        active = false
        try {
            prev.controls.forEachIndexed { i, view -> view.isEnabled = prev.enabled[i] }
            a.swAngle.isChecked = prev.angle
            a.swManual.isChecked = prev.manual
            a.sbShutter.progress = prev.shutter
            a.sbIso.progress = prev.iso
            a.sbEv.progress = prev.ev
            a.spWb.setSelection(prev.wb)
            a.sbWbShift.progress = prev.shift
            a.swFlicker.isChecked = prev.flicker
            a.userZoom = prev.zoom
            a.videoAspect = prev.aspect
        } finally { changing = false }
        refresh(restart)
    }

    fun saveOriginal(out: Bundle) {
        val p = prior ?: return
        out.putBoolean("manual", p.manual)
        out.putBoolean("angleOn", p.angle)
        out.putInt("iso", p.iso)
        out.putInt("shutter", p.shutter)
        out.putInt("ev", p.ev)
        out.putInt("wb", p.wb)
        out.putInt("wbshift", p.shift)
        out.putBoolean("flicker", p.flicker)
        out.putFloat("uzoom", p.zoom)
        out.putInt("videoAspect", p.aspect.ordinal)
    }

}
