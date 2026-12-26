package com.example.procam

import android.content.Context
import android.Manifest
import android.content.pm.PackageManager
import android.hardware.camera2.*
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.media.MediaRecorder
import android.view.View
import android.widget.*
import java.util.*

// ---------- Aba Cinema ----------
internal fun MainActivity.mainsHz() = if (spMains.selectedItemPosition == 1) 50 else 60

internal fun MainActivity.angleDeg() = 45 + sbAngle.progress

// Shutter por ângulo: tempo = (ângulo / 360) / fps. Com anti-flicker vira múltiplo de 1/(2 x frequência da rede), sem passar de 1/fps.
internal fun MainActivity.angleExposureNs(): Long {
    val frame = 1e9 / fps
    var ns = angleDeg() / 360.0 * frame
    if (swFlicker.isChecked) {
        val period = 1e9 / (2.0 * mainsHz())
        var k = Math.round(ns / period).coerceAtLeast(1L)
        while (k > 1 && k * period > frame) k--
        ns = k * period
    }
    return ns.toLong().coerceIn(expMin, expMax)
}

internal fun MainActivity.angleSummary(): String {
    val ns = angleExposureNs()
    val eff = Math.round(ns / (1e9 / fps) * 360.0).toInt()
    val ang = if (eff == angleDeg()) "${angleDeg()}°" else "${angleDeg()}° → $eff°"
    return "$ang · 1/${Math.round(1e9 / ns)} s" + (if (swFlicker.isChecked) " · ${mainsHz()} Hz" else "")
}


// LUT de monitoramento: desfaz o preto levantado e o branco rebaixado do perfil plano (só na tela) e realça a saturação.
// É uma matriz de cor, não uma LUT 3D: corrige faixa e saturação, mas não a forma da curva.
internal fun MainActivity.applyMonitorLut() {
    if (!isSwMonLutReady) return
    if (isFilmReady) film.setLayerPaint(null)
    val fp = flatParams.getOrNull(spProfile.selectedItemPosition)
    if (!swMonLut.isChecked || fp == null || !sdrNow() || film.logLook != null) { texture.setLayerPaint(null); return }
    val range = (fp.white - fp.black).toFloat()
    val sc = 1f / range
    val tr = -fp.black.toFloat() / range * 255f
    val cm = ColorMatrix(floatArrayOf(
        sc, 0f, 0f, 0f, tr,
        0f, sc, 0f, 0f, tr,
        0f, 0f, sc, 0f, tr,
        0f, 0f, 0f, 1f, 0f))
    cm.postConcat(ColorMatrix().apply { setSaturation(1.2f) })
    val monitorPaint=Paint().apply { colorFilter = ColorMatrixColorFilter(cm) }
    texture.setLayerPaint(monitorPaint)
    if (isFilmReady && kncsActive) film.setLayerPaint(monitorPaint)
}

// Lupa: amplia só a imagem (visor e suas camadas técnicas, como peaking e zebra); gravação e foco não mudam.
internal fun MainActivity.applyLupa() {
    val z = if (swLupa.isChecked) (2 + spLupa.selectedItemPosition).toFloat() else 1f
    if(isFilmReady) {
        film.pivotX = if (lastTapX.isNaN()) film.width / 2f else lastTapX - film.left
        film.pivotY = if (lastTapY.isNaN()) film.height / 2f else lastTapY - film.top
        film.scaleX = if(kncsActive) z else 1f
        film.scaleY = if(kncsActive) z else 1f
    }
    for (id in intArrayOf(R.id.texture, R.id.zebra, R.id.peaking, R.id.grid)) {
        val v = findViewById<View>(id) ?: continue
        v.pivotX = if (lastTapX.isNaN()) v.width / 2f else (lastTapX - v.left).coerceIn(0f, v.width.toFloat())
        v.pivotY = if (lastTapY.isNaN()) v.height / 2f else (lastTapY - v.top).coerceIn(0f, v.height.toFloat())
        v.scaleX = z
        v.scaleY = z
    }
}

// ---------- Aba Áudio ----------
internal fun MainActivity.refreshMicList() {
    val devs = AudioTools.inputDevices(this)
    val keepId = AudioTools.preferredDevice?.id
    micDevices = devs
    spAudMic.adapter = LocalizedArrayAdapter(this, R.layout.spinner_item, listOf("Automático") + devs.map { AudioTools.deviceLabel(it) })
    val idx = devs.indexOfFirst { it.id == keepId }
    spAudMic.setSelection(if (idx >= 0) idx + 1 else 0)
    AudioTools.refreshHeadphones(this)
}

internal fun MainActivity.applyAudioSettings() {
    val am = getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
    val unproc = am.getProperty(android.media.AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
    AudioTools.source = when (spAudSource.selectedItemPosition) {
        1 -> if (unproc) MediaRecorder.AudioSource.UNPROCESSED else MediaRecorder.AudioSource.CAMCORDER
        2 -> MediaRecorder.AudioSource.MIC
        else -> MediaRecorder.AudioSource.CAMCORDER
    }
    AudioTools.channels = if (spAudChannels.selectedItemPosition == 1) 2 else 1
    AudioTools.sampleRate = if (spAudRate.selectedItemPosition == 1) 44100 else 48000
    AudioTools.bitrate = intArrayOf(128_000, 192_000, 256_000, 320_000).getOrElse(spAudBitrate.selectedItemPosition) { 192_000 }
    AudioTools.gainDb = (sbAudGain.progress - 12).toFloat()
    AudioTools.lowCutHz = intArrayOf(0, 80, 120, 160).getOrElse(spAudLowCut.selectedItemPosition) { 0 }
    AudioTools.limiter = swAudLimiter.isChecked
    AudioTools.monitor = swAudMonitor.isChecked
    val mi = spAudMic.selectedItemPosition
    AudioTools.preferredDevice = if (mi > 0) micDevices.getOrNull(mi - 1) else null
    tvAudGain.displayText = "Ganho de entrada: %+d dB".format(sbAudGain.progress - 12)
}

internal fun MainActivity.audioChanged() { applyAudioSettings(); restartAudioMeter() }

internal fun MainActivity.restartAudioMeter() {
    if (audioMeter != null) { audioMeter?.stop(); audioMeter = null; refreshAudioMeter() }
}

internal fun MainActivity.audioTabVisible() = dockShortcut != R.id.secKitsu && sectionDefs.getOrNull(selectedSection)?.second == R.id.secAudio &&
    (!sheetMode || sheetOpen) && !recording

internal fun MainActivity.refreshAudioMeter() {
    if (!isAudioMeterViewReady) return
    val granted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
    val idle = audioTabVisible() && granted && !clipSaving && steadyResumed
    if (idle) {
        if (audioMeter == null) { AudioTools.refreshHeadphones(this); audioMeter = AudioTools.Meter().also { it.start() } }
    } else {
        audioMeter?.stop(); audioMeter = null
    }
    // Gravando, a tela fica limpa; o medidor só aparece se for ligado em Ferramentas
    audioOverlay.visibility = if (recording && pro.audioMeter && granted && !cleanView) View.VISIBLE else View.GONE
    ui.removeCallbacks(meterRunnable)
    if (idle || recording) ui.post(meterRunnable)
}

internal fun MainActivity.onSeek(f: () -> Unit) = object : SeekBar.OnSeekBarChangeListener {
    override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) { f() }
    override fun onStartTrackingTouch(s: SeekBar?) {}
    override fun onStopTrackingTouch(s: SeekBar?) {}
}

internal fun MainActivity.onPick(f: (Int) -> Unit) = object : AdapterView.OnItemSelectedListener {
    override fun onItemSelected(p: AdapterView<*>?, v: android.view.View?, pos: Int, id: Long) { f(pos) }
    override fun onNothingSelected(p: AdapterView<*>?) {}
}

internal fun MainActivity.setupCinemaAudio() {
    // Cinema
    val angleChanged = { updateEnabled(); updateLabels(); updateRepeating() }
    swAngle.setOnCheckedChangeListener { _, c ->
        if (c && !swManual.isChecked && swManual.isEnabled) { swManual.isChecked = true; toast("Exposição manual ligada: o ângulo precisa dela") }
        angleChanged()
    }
    sbAngle.setOnSeekBarChangeListener(onSeek { angleChanged() })
    swFlicker.setOnCheckedChangeListener { _, _ -> angleChanged() }
    spMains.onItemSelectedListener = onPick { angleChanged() }
    swMonLut.setOnCheckedChangeListener { _, c ->
        if (kLogReady && klog.active) klog.sync()
        else if (c && flatParams.getOrNull(spProfile.selectedItemPosition) == null) toast("Escolha Flat ou K-Log para corrigir a prévia")
        applyMonitorLut()
    }
    swLupa.setOnCheckedChangeListener { _, _ -> applyLupa() }
    spLupa.onItemSelectedListener = onPick { applyLupa() }
    // Áudio
    spAudMic.onItemSelectedListener = onPick { audioChanged() }
    spAudSource.onItemSelectedListener = onPick { audioChanged() }
    spAudChannels.onItemSelectedListener = onPick { audioChanged() }
    spAudRate.onItemSelectedListener = onPick { audioChanged() }
    spAudBitrate.onItemSelectedListener = onPick { applyAudioSettings() }
    spAudLowCut.onItemSelectedListener = onPick { applyAudioSettings() }
    sbAudGain.setOnSeekBarChangeListener(onSeek { applyAudioSettings() })
    swAudLimiter.setOnCheckedChangeListener { _, _ -> applyAudioSettings() }
    swAudMonitor.setOnCheckedChangeListener { _, c ->
        applyAudioSettings()
        AudioTools.refreshHeadphones(this)
        if (c && !AudioTools.headphones) toast("Conecte um fone para ouvir o monitoramento")
    }
    refreshMicList()
    applyAudioSettings()
    updateEnabled(); updateLabels()
}
