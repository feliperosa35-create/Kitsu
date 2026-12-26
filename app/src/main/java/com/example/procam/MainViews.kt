package com.example.procam

import android.hardware.camera2.*
import android.view.View
import android.widget.*
import java.util.*
import android.graphics.ImageFormat

internal fun MainActivity.bindViews() {
    texture = findViewById(R.id.texture)
    film = findViewById(R.id.film)
    filmPanel = FilmPanel(this, film) { lens -> applyFilmLensHardware(lens) }.also {
        it.attach()
        it.onImportLut = { launchLutPicker() }
        it.onPushed = { updateFilmFps() }
    }
    film.onAvailable = { sessions.filmReady() }
    btnRec = findViewById(R.id.btnRec)
    tvRecTimer = findViewById(R.id.tvRecTimer)
    btnSun = findViewById(R.id.btnSun)
    btnLock = findViewById(R.id.btnLock)
    tvLive = findViewById(R.id.tvLive)
    spLive = findViewById(R.id.spLive)
    spLive.adapter = LocalizedArrayAdapter(this, R.layout.spinner_item,
        listOf("Desligado", "Só no início", "Durante a gravação"))
    tvLast = findViewById(R.id.tvLast)
    controlsPane = findViewById(R.id.controlsPane)
    sidePane = findViewById(R.id.sidePane) // só existe no layout horizontal
    floatGroup = findViewById(R.id.floatGroup)
    fabIso = findViewById(R.id.fabIso)
    fabShutter = findViewById(R.id.fabShutter)
    fabEv = findViewById(R.id.fabEv)
    fabAe = findViewById(R.id.fabAe)
    fabLock = findViewById(R.id.fabLock)
    floatPanel = findViewById(R.id.floatPanel)
    tvFloat = findViewById(R.id.tvFloat)
    sbFloat = findViewById(R.id.sbFloat)
    swManual = findViewById(R.id.swManual)
    swManualFocus = findViewById(R.id.swManualFocus)
    spNr = findViewById(R.id.spNr)
    spEdge = findViewById(R.id.spEdge)
    sbWbShift = findViewById(R.id.sbWbShift)
    tvWbShift = findViewById(R.id.tvWbShift)
    swAeLock = findViewById(R.id.swAeLock)
    swPortraitMeter = findViewById(R.id.swPortraitMeter)
    portraitGuide = findViewById(R.id.portraitGuide)
    portraitLabel = findViewById(R.id.portraitLabel)
    swHist = findViewById(R.id.swHist)
    swZebra = findViewById(R.id.swZebra)
    sbZebra = findViewById(R.id.sbZebra)
    tvZebra = findViewById(R.id.tvZebra)
    histView = findViewById(R.id.histogram)
    swPeaking = findViewById(R.id.swPeaking)
    spPeakColor = findViewById(R.id.spPeakColor)
    tvPeak = findViewById(R.id.tvPeak)
    sbPeak = findViewById(R.id.sbPeak)
    peakView = findViewById(R.id.peaking)
    spHdr = findViewById(R.id.spHdr)
    tvHdr = findViewById(R.id.tvHdr)
    btnPull = findViewById(R.id.btnPull)
    btnMarkA = findViewById(R.id.btnMarkA)
    btnMarkB = findViewById(R.id.btnMarkB)
    tvPull = findViewById(R.id.tvPull)
    tvPullDur = findViewById(R.id.tvPullDur)
    sbPullDur = findViewById(R.id.sbPullDur)
    swEase = findViewById(R.id.swEase)
    zebraView = findViewById(R.id.zebra)
    sbIso = findViewById(R.id.sbIso)
    sbEv = findViewById(R.id.sbEv)
    tvEv = findViewById(R.id.tvEv)
    sbShutter = findViewById(R.id.sbShutter)
    sbFocus = findViewById(R.id.sbFocus)
    sbBitrate = findViewById(R.id.sbBitrate)
    tvIso = findViewById(R.id.tvIso)
    tvShutter = findViewById(R.id.tvShutter)
    tvFocus = findViewById(R.id.tvFocus)
    tvBitrate = findViewById(R.id.tvBitrate)
    tvInfo = findViewById(R.id.tvInfo)
    spWb = findViewById(R.id.spWb)
    spProfile = findViewById(R.id.spProfile)
    spFps = findViewById(R.id.spFps)
    spRes = findViewById(R.id.spRes)
    spLens = findViewById(R.id.spLens)
    swTapLock = findViewById(R.id.swTapLock)
    setupVoiceSwitch()
    findViewById<View>(R.id.videoReadout).setOnClickListener {
        if (!isPhotoMode() && !recording && !settingsLocked) pickVideoQuality(it)
    }
    swFace = findViewById(R.id.swFace)
    focusRing = findViewById(R.id.focusRing)
    swOis = findViewById(R.id.swOis)
    spLowLight = findViewById(R.id.spLowLight)
    spLowLight.onItemSelectedListener = onPick { pos ->
        lowLightModes.getOrNull(pos)?.let { lowLight = it }
    }
    swAngle = findViewById(R.id.swAngle); sbAngle = findViewById(R.id.sbAngle); tvAngle = findViewById(R.id.tvAngle)
    swFlicker = findViewById(R.id.swFlicker); spMains = findViewById(R.id.spMains)
    swMonLut = findViewById(R.id.swMonLut)
    swLupa = findViewById(R.id.swLupa); spLupa = findViewById(R.id.spLupa)
    audioMeterView = findViewById(R.id.audioMeter); audioOverlay = findViewById(R.id.audioOverlay)
    tvAudMeter = findViewById(R.id.tvAudMeter); spAudMic = findViewById(R.id.spAudMic)
    spAudSource = findViewById(R.id.spAudSource); spAudChannels = findViewById(R.id.spAudChannels)
    spAudRate = findViewById(R.id.spAudRate); spAudBitrate = findViewById(R.id.spAudBitrate)
    spAudLowCut = findViewById(R.id.spAudLowCut); sbAudGain = findViewById(R.id.sbAudGain)
    tvAudGain = findViewById(R.id.tvAudGain); swAudLimiter = findViewById(R.id.swAudLimiter)
    swAudMonitor = findViewById(R.id.swAudMonitor)
    spForceRes = findViewById(R.id.spForceRes); spForceFps = findViewById(R.id.spForceFps); tvForceInfo = findViewById(R.id.tvForceInfo)
    spForceRes.adapter = LocalizedArrayAdapter(this, R.layout.spinner_item, listOf("Automática (lista normal)", "4K UHD  3840×2160", "4K DCI  4096×2160"))
    spForceFps.adapter = LocalizedArrayAdapter(this, R.layout.spinner_item, listOf("Automático (lista normal)", "48 fps", "50 fps", "60 fps", "90 fps", "100 fps", "120 fps", "240 fps"))
    spMains.adapter = LocalizedArrayAdapter(this, R.layout.spinner_item, listOf("60 Hz (Brasil)", "50 Hz"))
    spLupa.adapter = LocalizedArrayAdapter(this, R.layout.spinner_item, listOf("2×", "3×", "4×")); spLupa.setSelection(1)
    spAudSource.adapter = LocalizedArrayAdapter(this, R.layout.spinner_item, listOf("Câmera (CAMCORDER)", "Bruto, sem AGC (UNPROCESSED)", "Microfone (MIC)"))
    spAudChannels.adapter = LocalizedArrayAdapter(this, R.layout.spinner_item, listOf("Mono", "Estéreo"))
    spAudRate.adapter = LocalizedArrayAdapter(this, R.layout.spinner_item, listOf("48 kHz", "44,1 kHz"))
    spAudBitrate.adapter = LocalizedArrayAdapter(this, R.layout.spinner_item, listOf("128 kbps", "192 kbps", "256 kbps", "320 kbps")); spAudBitrate.setSelection(1)
    spAudLowCut.adapter = LocalizedArrayAdapter(this, R.layout.spinner_item, listOf("Desligado", "80 Hz", "120 Hz", "160 Hz"))
    sbDenoise = findViewById(R.id.sbDenoise)
    tvDenoise = findViewById(R.id.tvDenoise)
    sbDenoise.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) { updateDenoiseLabel() }
        override fun onStartTrackingTouch(s: SeekBar?) {}
        override fun onStopTrackingTouch(s: SeekBar?) {}
    })
    updateDenoiseLabel()
    sbTexture = findViewById(R.id.sbTexture)
    tvTexture = findViewById(R.id.tvTexture)
    sbTexture.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) { updateTextureLabel() }
        override fun onStartTrackingTouch(s: SeekBar?) {}
        override fun onStopTrackingTouch(s: SeekBar?) {}
    })
    updateTextureLabel()
    swAutoNr = findViewById(R.id.swAutoNr)
    swAutoNr.setOnCheckedChangeListener { _, c -> autoNoise = c }
    swAutoNr.isChecked = false
    sbGrain = findViewById(R.id.sbGrain)
    tvGrain = findViewById(R.id.tvGrain)
    sbGrain.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) { updateGrainLabel() }
        override fun onStartTrackingTouch(s: SeekBar?) {}
        override fun onStopTrackingTouch(s: SeekBar?) {}
    })
    updateGrainLabel()
    sbUpscale = findViewById(R.id.sbUpscale)
    tvUpscale = findViewById(R.id.tvUpscale)
    sbUpscale.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) { updateUpscaleLabel() }
        override fun onStartTrackingTouch(s: SeekBar?) {}
        override fun onStopTrackingTouch(s: SeekBar?) {}
    })
    updateUpscaleLabel()
    spStillFmt = findViewById(R.id.spStillFmt)
    tvFmtHint = findViewById(R.id.tvFmtHint)
    spStillFmt.adapter = LocalizedArrayAdapter(this, R.layout.spinner_item, listOf("JPEG (processado pela câmera)", "YUV (o app processa)", "RAW (DNG, sem processamento)"))
    spStillFmt.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(p: AdapterView<*>?, v: android.view.View?, pos: Int, id: Long) {
            updateFmtHint()
            refreshLowLight()
            if (isPhotoMode() && isCharsReady) {
                val expected = when (stillFormat()) {
                    FMT_RAW -> ImageFormat.RAW_SENSOR
                    FMT_YUV -> ImageFormat.YUV_420_888
                    else -> ImageFormat.JPEG
                }
                // RAW used for a processed selfie and RAW saved as DNG share the pixel format.
                if (imageReader?.imageFormat != expected || selfie.activeReader != selfie.active() ||
                    (selfie.rawReader != null) != selfie.useRaw()) reconfigureCapture(true)
                refreshChrome()
            }
        }
        override fun onNothingSelected(p: AdapterView<*>?) {}
    }
    spCodec = findViewById(R.id.spCodec)
    swMoreCodecs = findViewById(R.id.swMoreCodecs)
    tvMoreCodecs = findViewById(R.id.tvMoreCodecs)
}
