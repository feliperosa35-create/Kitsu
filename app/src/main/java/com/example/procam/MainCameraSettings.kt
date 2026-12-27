package com.example.procam

import android.Manifest
import android.content.pm.PackageManager
import android.hardware.camera2.*
import android.view.View
import android.widget.*
import java.util.*
import com.example.procam.MainActivity.Companion.FLOAT_NONE
import com.example.procam.MainActivity.Companion.FLOAT_ISO
import com.example.procam.MainActivity.Companion.FLOAT_SHUTTER
import com.example.procam.MainActivity.Companion.FLOAT_EV
import com.example.procam.MainActivity.CameraSettings

internal fun MainActivity.applyRecordingImmersive(on: Boolean) {
    fitCaptureArea()
    // sem barra de status nem de navegação
    val bars = androidx.core.view.WindowInsetsControllerCompat(window, window.decorView)
    if (on) {
        bars.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
    } else bars.show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
}

internal fun MainActivity.setRecordingUi(on: Boolean) {
    if (on) {
        closeCameraSettings()
        closeProPanel()
    }
    applyRecordingImmersive(on)
    controlsPane.visibility = if (on) View.GONE else View.VISIBLE // abas + conteúdo somem juntos
    refreshAudioMeter()
    refreshPro()
    tvRecTimer.visibility = if (on) View.VISIBLE else View.GONE
    findViewById<FrameLayout>(R.id.previewContainer).foreground = null // sem moldura: só o cronômetro indica que grava
    btnSun.visibility = if (on) View.GONE else View.VISIBLE
    btnLock.visibility = if (on) View.GONE else View.VISIBLE // gravando, a trava é o cadeado flutuante
    // Keep the camera switch visible during REC, even in clean-view mode.
    floatGroup.visibility = if (on) View.VISIBLE else View.GONE
    for (id in intArrayOf(R.id.fabIso, R.id.fabShutter, R.id.fabFocus)) {
        findViewById<View>(id).visibility = if (on && !cleanView) View.VISIBLE else View.GONE
    }
    if (!on) { closeFloat(); tvLive.visibility = View.GONE }
    refreshFlipButton(on)
    refreshFloat()
    refreshFilmUi()
    refreshChrome()
    // no layout horizontal a coluna lateral encolhe para o preview ocupar o espaço dos controles
    sidePane?.let { p ->
        val lp = p.layoutParams as LinearLayout.LayoutParams
        lp.weight = if (on) 1.2f else 2f
        p.layoutParams = lp
    }
}

internal fun MainActivity.closeCameraSettings() {
    if (cameraSettings == null) return
    cameraSettings = null
    findViewById<ScrollView>(R.id.settingsScroller).visibility = View.GONE
    cameraSettingsBack?.isEnabled = false
    findViewById<CameraSettingsPanel>(R.id.cameraSettingsPanel).apply {
        visibility = View.GONE
        removeAllViews()
    }
    refreshChrome()
}

/** Camera options now live in Ferramentas; retained preferences and camera paths. */
internal fun MainActivity.refreshCaptureTools() {
    val panel = findViewById<CameraSettingsPanel>(R.id.captureToolsPanel) ?: return
    val photo = isPhotoMode()
    val enabled = !recording && !settingsLocked
    val state = listOf(photo, enabled, selfieMirror, flipWhileRecordingEnabled)
    if (panel.tag == state) return
    panel.tag = state
    panel.removeAllViews()
    if (!photo) {
        panel.note("Frontal ↔ traseira durante o REC")
        panel.actions(panel.chip("Virar gravando", flipWhileRecordingEnabled, enabled = enabled) {
            if (!recording && !settingsLocked) {
                flipWhileRecordingEnabled = !flipWhileRecordingEnabled
                refreshFilmUi()
                reconfigureCapture(true)
                refreshCaptureTools()
            }
        }.apply { setHelpTip("Virar gravando", "Deixa trocar entre frontal e traseira sem parar o vídeo, pelo botão ⇆. A gravação passa pela GPU e não funciona com Steady, HDR ou K-Log.") })
    }
    panel.note("Selfie (câmera frontal)")
    panel.actions(*SelfieMirror.labels.mapIndexed { i, label ->
        panel.chip(label, selfieMirror == i, enabled = enabled) {
            if (!recording && !settingsLocked && selfieMirror != i) {
                selfieMirror = i
                if (countdownRunning) cancelCountdown()
                applyPreviewMirror()
                refreshFilmUi()
                if (useFront) reconfigureCapture(true)
                refreshCaptureTools()
            }
        }.apply { setHelpTip("Selfie: $label", SelfieMirror.help[i]) }
    }.toTypedArray())
}

internal fun MainActivity.openCameraSettings(page: CameraSettings, exposure: Int = FLOAT_ISO) {
    if (recording || cleanView) return
    if (postProfile.active && (page == CameraSettings.EXPOSURE || page == CameraSettings.ASPECT))
        return toast("Perfil Pós · exposição e proporção travadas")
    if (settingsLocked && page !in setOf(CameraSettings.GUIDES, CameraSettings.ASPECT)) {
        toast("Travado: toque no cadeado para liberar")
        return
    }

    if (sheetOpen) closeProPanel()
    showCameraOptions(false)
    val scroll = findViewById<ScrollView>(R.id.settingsScroller)
    scroll.visibility = View.VISIBLE
    if (page != cameraSettings) scroll.scrollTo(0, 0)
    cameraSettings = page
    cameraSettingsBack?.isEnabled = true
    val panel = findViewById<CameraSettingsPanel>(R.id.cameraSettingsPanel)
    panel.removeAllViews()
    panel.visibility = View.VISIBLE
    refreshChrome()

    when (page) {
        CameraSettings.EXPOSURE -> {
            panel.actions(
                panel.chip("ISO", exposure == FLOAT_ISO, opensControls = true) { openCameraSettings(page, FLOAT_ISO) },
                panel.chip("Obturador", exposure == FLOAT_SHUTTER, opensControls = true) { openCameraSettings(page, FLOAT_SHUTTER) },
                panel.chip("EV", exposure == FLOAT_EV, opensControls = true) { openCameraSettings(page, FLOAT_EV) }
            )
            bindExposureRuler(panel, exposure)
            return
        }
        CameraSettings.FOCUS -> {
            panel.actions(
                panel.chip("Automático", !swManualFocus.isChecked) {
                    swManualFocus.isChecked = false
                    openCameraSettings(page)
                },
                panel.chip("Manual", swManualFocus.isChecked, enabled = minFocusDist > 0f) {
                    swManualFocus.isChecked = true
                    openCameraSettings(page)
                }
            )
            if (minFocusDist > 0f) {
                panel.ruler("Distância de foco", sbFocus.max, sbFocus.progress, this::focusLabel,
                    enabled = swManualFocus.isChecked, showLimits = false) { sbFocus.progress = it }
                panel.actions(panel.chip("Executar A/B", helpId = R.id.btnPull) { pullFocus() })
            }
        }
        CameraSettings.AUDIO -> {
            val micAllowed = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            val advanced = usesAdvancedRecorder()
            panel.note(when {
                !micAllowed -> "Microfone sem permissão. O vídeo será salvo sem áudio."
                advanced -> "Ganho aplicado na gravação avançada"
                else -> "Para gravar com ganho, ative o codificador avançado"
            })
            if (micAllowed && !advanced) panel.actions(panel.chip("Abrir Avançado") {
                toggleSettingsSheet(R.id.secAdv)
            })
            panel.ruler("Ganho de entrada", sbAudGain.max, sbAudGain.progress,
                { "%+d dB".format(it - 12) }, enabled = micAllowed) { sbAudGain.progress = it }
        }
        CameraSettings.GUIDES -> {
            panel.note("Composição")
            CompositionGrid.entries.chunked(3).forEach { choices ->
                panel.actions(*choices.map { grid ->
                    panel.chip(grid.label, gridMode == grid.ordinal, helpId = R.id.helpCompositionGrid) {
                        gridMode = grid.ordinal
                        applyGrid()
                        openCameraSettings(page)
                    }
                }.toTypedArray())
            }
        }
        CameraSettings.ASPECT -> {
            val photo = isPhotoMode()
            val raw = photo && stillFormat() == FMT_RAW
            val enabled = if (photo) !raw else videoCropAllowed()
            val selected = if (photo) photoAspect else activeVideoAspect()
            panel.note(when {
                raw -> "O DNG usa o quadro do sensor"
                !photo && hdrMode != 0 -> "Use SDR para gravar em 4:3 ou 1:1"
                !photo && !enabled -> "O modo seguro usa 16:9"
                photo -> "Proporção da foto"
                else -> "Proporção do vídeo"
            })
            panel.actions(*PhotoAspect.entries.map { aspect ->
                panel.chip(aspect.label, !raw && selected == aspect,
                    enabled = enabled || (!photo && aspect == PhotoAspect.WIDE)) {
                    if (photoBusy) {
                        toast("Aguarde a captura para mudar a proporção")
                    } else if (selected != aspect) {
                        if (photo) photoAspect = aspect else videoAspect = aspect
                        if (countdownRunning) cancelCountdown()
                        refreshFilmUi()
                        reconfigureCapture(true)
                        openCameraSettings(page)
                    }
                }.apply { setHelpTip("Proporção ${aspect.label}", "Recorta a foto ou o vídeo SDR neste formato. O DNG usa o quadro do sensor.") }
            }.toTypedArray())
        }
    }
    panel.actions(cameraSettingsBackChip(panel))
}

internal fun MainActivity.cameraSettingsBackChip(panel: CameraSettingsPanel) =
    panel.chip("Voltar") { closeCameraSettings() }

internal fun MainActivity.bindExposureRuler(panel: CameraSettingsPanel, target: Int) {
    val manual = target != FLOAT_EV
    fun livePosition(value: Double, minimum: Double, maximum: Double, fallback: Int): Int {
        if (value <= 0 || maximum <= minimum || minimum <= 0) return fallback
        val position = kotlin.math.ln(value / minimum) / kotlin.math.ln(maximum / minimum)
        return (position * sliderMax).toInt().coerceIn(0, sliderMax)
    }
    val isoPosition = livePosition(liveIso.toDouble(), isoMin.toDouble(), isoMax.toDouble(), sbIso.progress)
    val shutterPosition = livePosition(1e9 / liveExpNs.coerceAtLeast(1), shutterSlowest.toDouble(),
        shutterFastest.toDouble(), sbShutter.progress).takeIf { liveExpNs > 0 } ?: sbShutter.progress
    val source = when (target) {
        FLOAT_ISO -> sbIso
        FLOAT_SHUTTER -> sbShutter
        else -> sbEv
    }
    val label = when (target) {
        FLOAT_ISO -> "ISO"
        FLOAT_SHUTTER -> "Obturador"
        else -> "Compensação EV"
    }
    val position = when {
        swManual.isChecked -> source.progress
        target == FLOAT_ISO -> isoPosition
        target == FLOAT_SHUTTER -> shutterPosition
        else -> source.progress
    }
    val enabled = when (target) {
        FLOAT_ISO -> swManual.isEnabled && isoMax > isoMin
        FLOAT_SHUTTER -> swManual.isEnabled && !swAngle.isChecked && shutterFastest > shutterSlowest
        else -> sbEv.isEnabled
    }
    val auto = if (manual) panel.chip("Auto", !swManual.isChecked) {
        swManual.isChecked = false
        openCameraSettings(CameraSettings.EXPOSURE, target)
    } else null
    panel.ruler(label, source.max, position, { progress ->
        when (target) {
            FLOAT_ISO -> Math.round(isoMin * Math.pow(isoMax.toDouble() / isoMin, progress.toDouble() / sliderMax)).toString()
            FLOAT_SHUTTER -> if (swAngle.isChecked) "Ângulo ativo" else
                "1/${Math.round(shutterSlowest * Math.pow(shutterFastest.toDouble() / shutterSlowest, progress.toDouble() / sliderMax))} s"
            else -> {
                val step=progress+evMin
                val effective=if (kLogReady && film.logLook!=null && !swManual.isChecked) klog.ev(step) else step
                "%+.1f".format(effective*evStep)
            }
        }
    }, enabled, showLimits = enabled) { progress ->
        if (manual && !swManual.isChecked) {
            sbIso.progress = isoPosition
            sbShutter.progress = shutterPosition
            swManual.isChecked = true
        }
        source.progress = progress
        auto?.isSelected = !swManual.isChecked
    }
    val back = cameraSettingsBackChip(panel)
    if (auto != null) panel.actions(back, auto) else panel.actions(back)
}

internal fun MainActivity.setupFloating() {
    // gravando ficam só ISO e shutter; EV, trava de exposição e cadeado saem da tela
    fabEv.visibility = View.GONE; fabAe.visibility = View.GONE; fabLock.visibility = View.GONE
    fabLock.setOnClickListener { setLocked(!settingsLocked) }
    setupRecordingFocus()
    fabIso.setOnClickListener {
        if (recording && enableRecordingExposure(FLOAT_ISO)) openFloat(FLOAT_ISO, true, "")
    }
    fabShutter.setOnClickListener {
        if (recording && enableRecordingExposure(FLOAT_SHUTTER)) openFloat(FLOAT_SHUTTER, true, "")
    }
    fabEv.setOnClickListener {
        openFloat(FLOAT_EV, evMax > evMin, "Este aparelho não tem compensação de exposição")
    }
    fabAe.setOnClickListener {
        when {
            settingsLocked -> toast("Travado: toque no cadeado para liberar")
            swManual.isChecked -> toast("Travar exposição só vale na exposição automática")
            else -> swAeLock.isChecked = !swAeLock.isChecked
        }
    }
    sbFloat.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) {
            if (!u || settingsLocked || !recordingControlsReady()) return
            if (floatTarget != FLOAT_EV && (!swManual.isChecked || !canAdjustRecordingExposure())) return
            // o valor vai para os mesmos sliders da aba Exposição, então a gravação e as abas ficam sempre iguais
            when (floatTarget) {
                FLOAT_ISO -> sbIso.progress = p
                FLOAT_SHUTTER -> sbShutter.progress = p
                FLOAT_EV -> sbEv.progress = p
            }
            ui.removeCallbacks(closeFloatRunnable); ui.postDelayed(closeFloatRunnable, 3500)
        }
        override fun onStartTrackingTouch(s: SeekBar?) { ui.removeCallbacks(closeFloatRunnable) }
        override fun onStopTrackingTouch(s: SeekBar?) { ui.postDelayed(closeFloatRunnable, 3500) }
    })
}

internal fun MainActivity.openFloat(target: Int, applicable: Boolean, why: String) {
    if (!recordingControlsReady()) return
    if (postProfile.active) return toast("Perfil Pós · ISO e obturador travados")
    if (settingsLocked) { toast("Travado: toque no cadeado para liberar"); return }
    if (!applicable) { toast(why); return }
    if (floatTarget == target) { closeFloat(); return }
    floatTarget = target
    sbFloat.max = if (target == FLOAT_EV) sbEv.max else sliderMax
    sbFloat.progress = when (target) { FLOAT_ISO -> sbIso.progress; FLOAT_SHUTTER -> sbShutter.progress; else -> sbEv.progress }
    tvFloat.displayText = floatLabel()
    findViewById<View>(R.id.recExposureAuto).visibility = if (target != FLOAT_EV) View.VISIBLE else View.GONE
    floatPanel.visibility = View.VISIBLE
    ui.removeCallbacks(closeFloatRunnable); ui.postDelayed(closeFloatRunnable, 3500)
}

internal fun MainActivity.closeFloat() {
    floatTarget = FLOAT_NONE
    ui.removeCallbacks(closeFloatRunnable)
    if (isFloatPanelReady) floatPanel.visibility = View.GONE
}

internal fun MainActivity.floatLabel(): String = when (floatTarget) {
    FLOAT_ISO -> "ISO: ${manualExposure().first}"
    FLOAT_SHUTTER -> "Shutter: 1/${Math.round(1e9 / manualExposure().second)}"
    FLOAT_EV -> "Compensação (EV): %+.1f".format(effectiveEv * evStep)
    else -> ""
}

// Valores atuais nos botões; o que não vale no modo atual (ou com tudo travado) fica apagado
internal fun MainActivity.refreshFloat() {
    if (!isFabIsoReady || !isSwManualReady) return
    val man = swManual.isChecked
    if (recording) {
        val ready = recordingControlsReady()
        val available = ready && canAdjustRecordingExposure()
        val sample = recordingControlSample()
        val requested = if (man && isCharsReady) manualExposure() else null
        val displayIso = requested?.first ?: sample?.iso
        val displayExp = requested?.second ?: sample?.exposureNs
        val isoText = displayIso?.takeIf { it > 0 }?.toString() ?: "—"
        val shutterText = displayExp?.takeIf { it > 0L }?.let { "1/${Math.round(1e9 / it)}" } ?: "—"
        val nextIso = "ISO\n$isoText"
        val nextShutter = "SHUTTER\n$shutterText"
        if (fabIso.text.toString() != nextIso) fabIso.displayText = nextIso
        if (fabShutter.text.toString() != nextShutter) fabShutter.displayText = nextShutter
        val exposureState = getString(if (man) R.string.rec_manual_active else R.string.rec_auto_active)
        fabIso.contentDescription = "ISO $isoText · $exposureState"
        fabShutter.contentDescription = "$shutterText · $exposureState"
        fabIso.isSelected = man
        fabShutter.isSelected = man
        val color = getColor(if (man) R.color.ice_white else R.color.accent)
        fabIso.setTextColor(color)
        fabShutter.setTextColor(color)
        fabIso.alpha = if (available && !settingsLocked) 1f else .45f
        fabShutter.alpha = fabIso.alpha
        fabLock.visibility = if (!cleanView && settingsLocked) View.VISIBLE else View.GONE
        fabLock.displayText = getString(R.string.rec_unlock_short)
        if (!ready || settingsLocked || (!available && floatTarget != FLOAT_EV)) closeFloat()
        if (floatTarget != FLOAT_NONE) tvFloat.displayText = floatLabel()
        refreshRecordingFocusUi()
        refreshRecordingFlipUi()
    } else {
        fabLock.visibility = View.GONE
        findViewById<View>(R.id.recFocusPanel).visibility = View.GONE
    }
}
