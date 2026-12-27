package com.example.procam

import com.example.procam.MainActivity.Companion.LOW_OFF
import android.hardware.camera2.*
import android.animation.ValueAnimator
import android.hardware.camera2.params.DynamicRangeProfiles
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.os.Build
import android.view.View
import android.widget.*
import java.util.*

// ---------- Focus pull ----------
internal fun MainActivity.pullSeconds() = 0.5f + sbPullDur.progress * 0.1f

internal fun MainActivity.focusLabel(p: Int): String {
    val d = minFocusDist * p / 1000f
    return if (d < 0.05f) "infinito" else "%.2f D (%.2f m)".format(d, 1f / d)
}

// Move o foco do ponto atual até o mais distante entre A e B, em tempo fixo. Liga o foco manual se preciso.
internal fun MainActivity.pullFocus() {
    if (settingsLocked) { toast("Destrave os controles para mudar o foco"); return }
    if (minFocusDist <= 0f) { localizedToast(this, "Este aparelho não tem foco manual", Toast.LENGTH_SHORT).show(); return }
    if (!swManualFocus.isChecked) swManualFocus.isChecked = true
    pullAnimator?.cancel()
    val cur = sbFocus.progress
    val target = if (Math.abs(cur - focusB) > Math.abs(cur - focusA)) focusB else focusA
    if (target == cur) { toast("Marque dois pontos de foco diferentes"); return }
    pullAnimator = ValueAnimator.ofInt(cur, target).apply {
        duration = (pullSeconds() * 1000).toLong()
        interpolator = if (swEase.isChecked) AccelerateDecelerateInterpolator() else LinearInterpolator()
        addUpdateListener { sbFocus.progress = it.animatedValue as Int }
        start()
    }
}

// ---------- HDR (10 bits) ----------
internal fun MainActivity.activeHdrProfile(): Long = if (Build.VERSION.SDK_INT >= 33) when (hdrMode) {
    HdrSupport.HLG -> DynamicRangeProfiles.HLG10
    HdrSupport.HDR10 -> DynamicRangeProfiles.HDR10
    else -> 0L
} else 0L

internal fun MainActivity.setupHdrSpinner() {
    val h = hdr ?: return
    hdrModes = buildList { add(0); if (h.hlg10) add(HdrSupport.HLG); if (h.hdr10) add(HdrSupport.HDR10) }
    spHdr.adapter = LocalizedArrayAdapter(this, R.layout.spinner_item,
        hdrModes.map { when (it) { HdrSupport.HLG -> "HLG10"; HdrSupport.HDR10 -> "HDR10"; else -> "SDR (padrão)" } })
    spHdr.isEnabled = hdrModes.size > 1
    tvHdr.displayText = if (h.any) "HDR disponível. Ao usar HDR, a gravação passa pelo codificador avançado (HEVC 10 bits); perfis flat/Sol ficam desativados."
        else "HDR indisponível neste aparelho (motivo em Informações). Gravação em SDR."
    val idx = hdrModes.indexOf(pendingHdr).coerceAtLeast(0)
    pendingHdr = 0
    spHdr.setSelection(idx)
    hdrMode = hdrModes[idx]
}

internal fun MainActivity.onHdrModeChanged() {
    if (hdrMode != 0) {
        spCodec.setSelection(0)
        spProfile.setSelection(0)
    }
    spProfile.isEnabled = hdrMode == 0 && tonemapOk
    refreshFilmUi()
    refreshChrome()
    if (camera != null && !recording && isPreviewSizeReady) reconfigureCapture(true)
}

// Trava as seções (fora da gravação) e os botões flutuantes de exposição (durante a gravação)
internal fun MainActivity.setLocked(on: Boolean) {
    settingsLocked = on
    lockSections.forEach { (findViewById<View>(it) as? LockableLinearLayout)?.locked = on }
    btnLock.displayDescription = if (on) "Controles travados. Toque para liberar" else "Travar controles"
    btnLock.isSelected = on
    btnLock.setImageResource(if (on) R.drawable.ic_lock_closed_dark else R.drawable.ic_lock_open)
    if (on) closeFloat()
    refreshFloat()
    if (sheetOpen && findViewById<View>(R.id.secFerr).visibility == View.VISIBLE) refreshCaptureTools()
    refreshFilmPanel()
}

// Configuração para sol forte: -1 EV com curva que comprime as luzes, 100 Mbps HEVC, balanço de branco luz do dia,
// foco automático, sem o codificador avançado. Trava no final.
internal fun MainActivity.applySunMode() {
    if (postProfile.active) return toast("Desligue o Perfil Pós para mudar a exposição.")
    if (recording) { localizedToast(this, "Pare a gravação para aplicar o modo Sol", Toast.LENGTH_SHORT).show(); return }
    if (hdrMode != 0) spHdr.setSelection(0) // o modo Sol é SDR
    spCodec.setSelection(0)
    sbBitrate.progress = 18 // 10 + 5*18 = 100 Mbps
    swManual.isChecked = false
    swAeLock.isChecked = false
    if (evStep > 0f) {
        val bias=if (kLogReady && klog.active) klog.ev(0) else 0
        sbEv.progress = (Math.round(-1.0f / evStep) - bias - evMin).coerceIn(0, sbEv.max)
    }
    swManualFocus.isChecked = false
    spWb.setSelection(1)
    spProfile.setSelection(3)
    spNr.setSelection(1)
    spEdge.setSelection(1)
    lowLight = LOW_OFF
    refreshLowLight()
    sbDenoise.progress = 0
    sbTexture.progress = 30
    swAutoNr.isChecked = false
    sbGrain.progress = 10
    spStillFmt.setSelection(0)
    swMonLut.isChecked = false
    adv.disable()
    setLocked(true)
    localizedToast(this,
        if (tonemapOk) "Modo Sol aplicado e travado: -1 EV, luzes protegidas, 100 Mbps"
        else "Curva de tom indisponível: só EV e bitrate foram aplicados. Controles travados",
        Toast.LENGTH_LONG).show()
}

internal fun MainActivity.toast(s: String) {
    val tv = findViewById<TextView>(R.id.tvToast)
    if (tv == null) { localizedToast(this, s, Toast.LENGTH_SHORT).show(); return }
    tv.removeCallbacks(toastHide)
    tv.animate().cancel()
    tv.displayText = s
    tv.visibility = View.VISIBLE
    tv.alpha = 0f
    tv.translationY = -dpPx(8).toFloat()
    tv.animate().alpha(1f).translationY(0f).setDuration(180).start()
    tv.postDelayed(toastHide, 1700)
}
