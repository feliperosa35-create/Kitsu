package com.example.procam

import android.hardware.camera2.*
import android.view.View
import android.widget.*
import androidx.core.content.ContextCompat
import java.util.*

internal fun MainActivity.setupControls() {
    spWb.adapter = whiteBalanceAdapter()
    spFps.adapter = CaptureOptionAdapter(this,
        fpsOptions.map { "$it fps" })
    spCodec.adapter = CaptureOptionAdapter(this, codecOptions.toList())
    spCodec.setSelection(1)
    spFps.setSelection(fpsOptions.indexOf(30))
    setupMoreCodecs()
    spProfile.adapter = LocalizedArrayAdapter(this, R.layout.spinner_item, profileNames)
    spNr.adapter = LocalizedArrayAdapter(this, R.layout.spinner_item, nrNames)
    spPeakColor.adapter = LocalizedArrayAdapter(this, R.layout.spinner_item, listOf("Peaking vermelho", "Peaking verde", "Peaking amarelo", "Peaking branco"))
    spEdge.adapter = LocalizedArrayAdapter(this, R.layout.spinner_item, edgeNames)
    spNr.setSelection(1)   // Redução de ruído: começa em "Desligado"
    spEdge.setSelection(1) // Nitidez: começa em "Desligado"

    sbIso.max = sliderMax
    sbShutter.max = sliderMax
    // padrão: 1/48 (regra dos 180° para 24 fps)
    sbShutter.progress = (sliderMax * Math.log(48.0 / shutterSlowest) / Math.log(shutterFastest / shutterSlowest)).toInt()
    sbBitrate.max = 58 // 10..300 Mbps, passo de 5
    sbBitrate.progress = 3 // 25 Mbps
    sbIso.progress = 0

    val live = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) { updateLabels(); updateRepeating() }
        override fun onStartTrackingTouch(s: SeekBar?) {}
        override fun onStopTrackingTouch(s: SeekBar?) {}
    }
    listOf(sbIso, sbShutter, sbEv, sbFocus, sbBitrate, sbWbShift, sbZebra, sbPeak, sbPullDur).forEach { it.setOnSeekBarChangeListener(live) }

    val sw = CompoundButton.OnCheckedChangeListener { _, _ -> updateEnabled(); updateRepeating(); startAnalysis() }
    swManual.setOnCheckedChangeListener { button, checked ->
        sw.onCheckedChanged(button, checked)
        if (kLogReady && klog.active) updateLabels()
        refreshLowLight()
    }
    swOis.setOnCheckedChangeListener(sw)
    swFace.setOnCheckedChangeListener(sw)
    swManualFocus.setOnCheckedChangeListener(sw)
    swAeLock.setOnCheckedChangeListener(sw)
    swPortraitMeter.setOnCheckedChangeListener { _, _ ->
        startAnalysis()
        updateRepeating()
    }
    swPortraitMeter.setOnClickListener {
        // Também vale para a chave no painel manual. Restaurar o estado não muda o modo.
        if (swPortraitMeter.isChecked && !isPhotoMode()) {
            togglePortraitGuide()
            if (!isPhotoMode()) swPortraitMeter.isChecked = false
        }
    }
    swHist.setOnCheckedChangeListener(sw)
    swZebra.setOnCheckedChangeListener(sw)
    swPeaking.setOnCheckedChangeListener(sw)

    val sel = object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(p: AdapterView<*>?, v: android.view.View?, pos: Int, id: Long) {
            updateRepeating()
        }
        override fun onNothingSelected(p: AdapterView<*>?) {}
    }
    spWb.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(p: AdapterView<*>?, v: android.view.View?, pos: Int, id: Long) {
            if (!postProfile.active) { lockedGains = null; lockedTransform = null }
            updateEnabled(); updateRepeating()
        }
        override fun onNothingSelected(p: AdapterView<*>?) {}
    }
    spFps.onItemSelectedListener = onPick {
        if (kLogReady && klog.active && !recording) klog.sync()
        updateFilmFps(); updateLabels()
        updateRepeating()
    }
    spProfile.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(p: AdapterView<*>?, v: android.view.View?, pos: Int, id: Long) { updateRepeating(); applyMonitorLut() }
        override fun onNothingSelected(p: AdapterView<*>?) {}
    }
    spNr.onItemSelectedListener = sel
    spHdr.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(p: AdapterView<*>?, v: android.view.View?, pos: Int, id: Long) {
            val m = hdrModes.getOrElse(pos) { 0 }
            if (m != 0 && (postProfile.active || calibration.running)) {
                spHdr.setSelection(0)
                toast("HDR indisponível durante o Perfil Pós ou a calibração.")
                return
            }
            if (m != hdrMode) { hdrMode = m; onHdrModeChanged() }
        }
        override fun onNothingSelected(p: AdapterView<*>?) {}
    }
    btnMarkA.setOnClickListener { focusA = sbFocus.progress; updateLabels() }
    btnMarkB.setOnClickListener { focusB = sbFocus.progress; updateLabels() }
    btnPull.setOnClickListener { pullFocus() }
    findViewById<View>(R.id.fabPull).setOnClickListener { pullFocus() }
    spCodec.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(p: AdapterView<*>?, v: android.view.View?, pos: Int, id: Long) {
            if (pos >= 2 && hdrMode != 0) { // HDR só grava em HEVC
                spHdr.setSelection(0)
                localizedToast(this@setupControls, "HDR só grava em HEVC: voltei para SDR", Toast.LENGTH_SHORT).show()
            }
            if (isAdvReady) { adv.refreshMime(codecMime(pos)); adv.updateRecommendation(advInputs()) }
            rebuildFps() // o encoder de cada codec aceita fps diferentes na mesma resolução
        }
        override fun onNothingSelected(p: AdapterView<*>?) {}
    }
    spEdge.onItemSelectedListener = sel
    spLens.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(p: AdapterView<*>?, v: android.view.View?, pos: Int, id: Long) {
            val l = lenses.getOrNull(pos) ?: return
            if (l.key != lensKey && !recording) { postProfile.leave(); lensKey = l.key; userZoom = 1f; switchLens() }
        }
        override fun onNothingSelected(p: AdapterView<*>?) {}
    }
    spRes.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(p: AdapterView<*>?, v: android.view.View?, pos: Int, id: Long) {
            syncVideoSelection()
        }
        override fun onNothingSelected(p: AdapterView<*>?) {}
    }

    btnRec.setOnClickListener { onShutter() }
    updateEnabled()
    updateLabels()
}

// ISO/shutter só funcionam com exposição manual; EV vale nos dois modos; foco só no manual
internal fun MainActivity.updateEnabled() {
    sbIso.isEnabled = !postProfile.active && swManual.isChecked
    sbShutter.isEnabled = !postProfile.active && swManual.isChecked && !swAngle.isChecked // com o ângulo ligado, o shutter vem da aba Exposição
    sbEv.isEnabled = !postProfile.active && evMax > evMin // vale no automático (compensação) e no manual (soma ao ISO/shutter)
    sbFocus.isEnabled = swManualFocus.isChecked
    swAeLock.isEnabled = !swManual.isChecked && support.aeLock
    sbWbShift.isEnabled = !postProfile.active && spWb.selectedItemPosition == WB_LOCK
    sbZebra.isEnabled = swZebra.isChecked
    refreshFloat()
}

internal fun MainActivity.updateLabels() {
    tvIso.displayText = "ISO $iso"
    tvShutter.displayText = if (swAngle.isChecked) "Shutter por ângulo: " + angleSummary() else "Shutter 1/$shutterDenom"
    tvAngle.displayText = angleSummary()
    tvWbShift.displayText = "Quente/frio (WB travado) %+d".format(sbWbShift.progress - 100)
    tvZebra.displayText = "Zebra acima de ${zebraPercent()}%"
    tvPeak.displayText = "Sensibilidade ${sbPeak.progress}%"
    tvPullDur.displayText = "Duração %.1f s".format(pullSeconds())
    tvPull.displayText = "A: ${focusLabel(focusA)}  |  B: ${focusLabel(focusB)}"
    if (isAdvReady) adv.updateRecommendation(advInputs())
    tvEv.displayText = if (swManual.isChecked) {
        val (iE, eE) = manualExposure()
        "EV %+.1f  →  ISO %d · 1/%d".format(evValue * evStep, iE, Math.round(1_000_000_000.0 / eE)) +
            if (kLogReady && film.logLook!=null) " · cinza 42%" else ""
    } else if (effectiveEv!=evValue) "EV %+.1f · K-Log %+.1f".format(evValue*evStep,effectiveEv*evStep)
    else "EV %+.1f".format(effectiveEv * evStep)
    tvFocus.displayText = "Foco %.2f dioptrias".format(focusDiopters)
    val floor=if (kLogReady && klog.active && isVideoSizeReady) {
        val size=videoOutputSize()
        KLog.floorBps(size.width,size.height,fps,spCodec.selectedItemPosition==0)
    } else 0
    tvBitrate.displayText = "${bitrate / 1_000_000} Mbps" +
        if (floor>bitrate) " · alvo K-Log ${floor/1_000_000} Mbps" else ""
    updateStatus()
    updateCaptureReadout()
    refreshFloat()
}

// Resumo do que será gravado (retrato, folha fechada): valores em areia, separados por espaço.
internal fun MainActivity.updateStatus() {
    val tv = findViewById<TextView>(R.id.tvStatus) ?: return
    if (!isSpResReady || !isSpFpsReady || !isSpCodecReady ||
        !isSpHdrReady || !isSwManualReady) return
    fun short(sp: Spinner) = (sp.selectedItem?.toString() ?: "").substringBefore(" (").trim()
    val parts = mutableListOf<String>()
    if (isVideoSizeReady) parts += resLabel(videoOutputSize()).substringBefore(" (")
    else short(spRes).takeIf { it.isNotEmpty() }?.let { parts += it }
    if (postProfile.active) parts += "Pós"
    parts += "${effRecFps()} fps"
    short(spCodec).takeIf { it.isNotEmpty() }?.let { parts += it }
    short(spHdr).takeIf { it.isNotEmpty() }?.let { parts += it }
    parts += if (swManual.isChecked) "ISO $iso · 1/$shutterDenom" else "AUTO"
    val sand = ContextCompat.getColor(this, R.color.accent)
    val dim = ContextCompat.getColor(this, R.color.text_hint)
    val sb = android.text.SpannableStringBuilder()
    fun add(t: String, color: Int) {
        val st = sb.length
        sb.append(t)
        sb.setSpan(android.text.style.ForegroundColorSpan(color), st, sb.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
    parts.forEachIndexed { i, p -> if (i > 0) add("    ", dim); add(uiText(p), sand) }
    tv.displayText = sb
}
