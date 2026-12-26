package com.example.procam

import android.content.Context
import android.hardware.camera2.*
import android.os.BatteryManager
import android.view.View
import android.view.ViewGroup
import android.widget.*
import java.util.*
import com.example.procam.MainActivity.Companion.MODE_ANALOG

// ---------- Disparo: foto ou vídeo, com temporizador ----------
internal fun MainActivity.onShutter() {
    if (clipSaving || pendingClipStop != null) return
    if (countdownRunning) { cancelCountdown(); toast("Temporizador cancelado"); return }
    if (recording) { requestClipStop(); return }
    if (photoBusy) return
    if (timerSecs > 0) startCountdown(timerSecs) { performCapture() } else performCapture()
}

/** Ouviu a palavra: espera 1 s (o tempo de a pessoa se ajeitar) e tira a foto ou começa a gravar. */
internal fun MainActivity.onVoiceCommand() {
    if (recording || clipSaving || photoBusy || countdownRunning) return
    startCountdown(1) { performCapture() }
}

internal fun MainActivity.setupVoiceSwitch() {
    val prefs = getSharedPreferences("voice", Context.MODE_PRIVATE)
    val sw = Switch(this)
    sw.setHelpTip("Comando de voz", "Com o microfone autorizado, dizer foto aciona o obturador após cerca de um segundo. No modo Vídeo, inicia a gravação.")
    sw.displayText = "Comando de voz: diga “foto”"
    sw.textSize = 13f
    sw.minHeight = (44 * resources.displayMetrics.density).toInt()
    sw.setTextColor(swTapLock.textColors)
    sw.thumbTintList = swTapLock.thumbTintList
    sw.trackTintList = swTapLock.trackTintList
    voiceOn = prefs.getBoolean("on", false)
    sw.isChecked = voiceOn
    sw.setOnCheckedChangeListener { _, on ->
        voiceOn = on
        prefs.edit().putBoolean("on", on).apply()
        if (on) { voice.start(); toast("Diga “foto”: 1 segundo depois a foto sai (ou a gravação começa)") } else voice.stop()
    }
    val parent = findViewById<android.view.ViewGroup>(R.id.secFerr).getChildAt(1) as android.view.ViewGroup // Ferramentas
    parent.addView(sw)
}

internal fun MainActivity.performCapture() { if (isPhotoMode()) takePhoto() else startRecording() }

internal fun MainActivity.startCountdown(n: Int, action: () -> Unit) {
    countdownLeft = n
    countdownAction = action
    countdownRunning = true
    ui.post(countdownTick)
}

internal fun MainActivity.cancelCountdown() {
    ui.removeCallbacks(countdownTick)
    countdownRunning = false
    countdownAction = null
    findViewById<TextView>(R.id.tvCountdown)?.visibility = View.GONE
}

internal fun MainActivity.onTimerClick() {
    timerSecs = when (timerSecs) { 0 -> 3; 3 -> 10; else -> 0 }
    updateTimerUi()
    toast(if (timerSecs == 0) "Temporizador desligado" else "Temporizador: $timerSecs s")
}

internal fun MainActivity.updateTimerUi() {
    val timer = findViewById<TextView>(R.id.btnTimer)
    timer.isSelected = timerSecs != 0
    timer.displayDescription = if (timerSecs == 0) "Temporizador desligado" else "Temporizador: $timerSecs segundos"
    val icon = getDrawable(R.drawable.ic_timer)?.mutate()
    icon?.setTint(getColor(R.color.ice_ink))
    updateCaptureReadout()
    if (timerSecs == 0) {
        timer.setCompoundDrawablesWithIntrinsicBounds(null, icon, null, null)
        timer.setPadding(0, dpPx(10), 0, 0)
        timer.displayText = ""
    } else {
        icon?.setBounds(0, 0, dpPx(16), dpPx(16))
        timer.setCompoundDrawables(null, icon, null, null)
        timer.setPadding(0, dpPx(5), 0, dpPx(3))
        timer.displayText = "${timerSecs}s"
    }
}

// ---------- Flash (foto: desligado/automático/ligado; vídeo: lanterna) ----------
internal fun MainActivity.onFlashClick() {
    if (!flashOk) { toast(if (useFront) "A câmera frontal não tem flash" else "Esta câmera não tem flash"); return }
    if (isPhotoMode()) {
        photoFlash = (photoFlash + 1) % 3
        refreshLowLight()
        toast(listOf("Flash desligado", "Flash automático", "Flash ligado")[photoFlash])
    } else {
        torchOn = !torchOn
        toast(if (torchOn) "Lanterna ligada" else "Lanterna desligada")
        updateRepeating()
    }
    updateFlashUi()
}

internal fun MainActivity.updateHud() {
    try {
        val st = android.os.StatFs(android.os.Environment.getExternalStorageDirectory().path)
        val gb = st.availableBytes / 1e9
        findViewById<TextView>(R.id.tvStorage)?.displayText =
            (if (gb >= 100) String.format(Locale.US, "%.0f GB", gb) else String.format(Locale.US, "%.1f GB", gb))
    } catch (_: Exception) {}
    try {
        val bm = getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager
        findViewById<TextView>(R.id.tvBattery)?.displayText = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY).toString() + "%"
    } catch (_: Exception) {}
}

// 0..100 na barra; 50 = força padrão (1.0x); 100 = 2.0x; 0 = sem filtro
internal fun MainActivity.updateDenoiseLabel() {
    denoiseStrength = sbDenoise.progress / 50f
    tvDenoise.displayText = when (sbDenoise.progress) {
        0 -> "Redução de ruído da selfie: desligada"
        50 -> "Redução de ruído da selfie: 50%"
        else -> "Redução de ruído da selfie: ${sbDenoise.progress}%"
    }
}

internal fun MainActivity.updateTextureLabel() {
    textureAmount = sbTexture.progress / 100f
    tvTexture.displayText = "Textura da selfie (detalhe devolvido): ${sbTexture.progress}%"
}

internal fun MainActivity.updateGrainLabel() {
    grainAmount = sbGrain.progress / 100f
    tvGrain.displayText = "Grão fino no final: ${sbGrain.progress}%"
}

internal fun MainActivity.updateUpscaleLabel() {
    val f = SelfieUpscale.factorFor(sbUpscale.progress)
    tvUpscale.displayText = if (f <= 1.01f) "Resolução da selfie: original" else
        "Resolução clássica · Lanczos %.2f×".format(f)
}

internal fun MainActivity.updateFmtHint() {
    val selected = spStillFmt.selectedItemPosition
    tvFmtHint.displayText = when {
        !isPhotoMode() -> "Formato aplicado no modo Foto"
        currentMode == MODE_ANALOG -> "O Analógico salva a foto revelada em JPEG"
        selfie.useRaw() -> "Kitsu Selfie revela o RAW frontal e salva em JPEG"
        selfie.active() -> "Kitsu Selfie usa YUV e salva a foto em JPEG"
        selected == FMT_RAW && !rawAvail && isFrontCam() -> "RAW indisponível nesta câmera: usando YUV"
        selected == FMT_RAW && !rawAvail -> "RAW indisponível nesta câmera: usando JPEG"
        selected == FMT_RAW -> "RAW salva um DNG no formato do sensor, sem filtro ou empilhamento"
        selected == FMT_YUV && isFrontCam() -> "YUV convertido em JPEG"
        selected == FMT_YUV -> "YUV disponível na câmera frontal. Usando JPEG."
        else -> "JPEG processado pela câmera"
    }
}

internal fun MainActivity.updateShutterIcon() {
    val photo = isPhotoMode()
    val background = when {
        shutterRecording -> R.drawable.camera_shutter_stop
        photo -> R.drawable.camera_shutter_photo
        else -> R.drawable.camera_shutter_video
    }
    if (shutterBackground != background) {
        shutterBackground = background
        btnRec.setBackgroundResource(background)
        btnRec.setColorFilter(getColor(R.color.ice_white))
    }
    btnRec.isActivated = shutterRecording
    btnRec.displayDescription = when {
        clipSaving || pendingClipStop != null -> "Salvando vídeo"
        recording -> "Parar gravação"
        photo -> "Tirar foto"
        else -> "Gravar vídeo"
    }
}

internal fun MainActivity.updateFlashUi() {
    val btn = findViewById<ImageView>(R.id.btnFlash) ?: return
    val res = if (isPhotoMode()) when (photoFlash) {
        1 -> R.drawable.ic_flash_auto
        2 -> R.drawable.ic_flash_on
        else -> R.drawable.ic_flash_off
    } else if (torchOn) R.drawable.ic_flash_on else R.drawable.ic_flash_off
    btn.setImageResource(res)
    btn.isSelected = flashOk && (if (isPhotoMode()) photoFlash != 0 else torchOn)
    btn.alpha = if (flashOk) 1f else 0.65f
}

// ---------- Grade ----------
internal fun MainActivity.applyGrid() {
    if (pro.isReady) refreshPro()
    findViewById<GridOverlayView>(R.id.grid)?.mode =
        if (cleanView) CompositionGrid.OFF else CompositionGrid.entries.getOrElse(gridMode) { CompositionGrid.OFF }
}
