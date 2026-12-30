package com.example.procam

import com.example.procam.MainActivity.Companion.LOW_STACK
import android.hardware.camera2.*
import android.view.View
import android.os.SystemClock
import android.widget.*
import java.util.*
import com.example.procam.MainActivity.Companion.MODE_ANALOG
import com.example.procam.MainActivity.RawCapture

internal fun MainActivity.takePhoto() {
    if (selfie.processing) { toast("Finalizando a selfie…"); return }
    if (camera == null || session == null || imageReader == null) { toast("A câmera ainda não está pronta"); return }
    refreshLowLight()
    if (tryNightPhoto()) return
    photoBusy = true
    ui.removeCallbacks(busyGuard)
    ui.postDelayed(busyGuard, 8000) // rede de segurança: nunca deixa o botão travado
    val needFlash = flashOk && photoFlash != 0 && !swManual.isChecked
    if (needFlash) sendPrecapture() // pré-flash: o AE mede a cena com o flash antes do disparo
    val start = SystemClock.uptimeMillis()
    val poll = object : Runnable {
        override fun run() {
            val waited = SystemClock.uptimeMillis() - start
            val scanning = afState == CameraMetadata.CONTROL_AF_STATE_ACTIVE_SCAN ||
                afState == CameraMetadata.CONTROL_AF_STATE_PASSIVE_SCAN
            val pre = needFlash && aeState == CameraMetadata.CONTROL_AE_STATE_PRECAPTURE
            val limit = if (needFlash) 1500L else 600L
            if (waited >= limit || (!scanning && !pre)) captureStill() else ui.postDelayed(this, 40)
        }
    }
    val delay=if(needFlash) 250L else maxOf(selfie.lightDelay(),selfie.prepareHdr())
    ui.postDelayed(poll,delay)
}

internal fun MainActivity.sendPrecapture() {
    val cam = camera ?: return
    val s = session ?: return
    try {
        val b = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
        currentTargets.forEach { b.addTarget(it) }
        applyParams(b)
        applyStillFlash(b)
        b.set(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CameraMetadata.CONTROL_AE_PRECAPTURE_TRIGGER_START)
        s.capture(b.build(), captureCb, handler)
    } catch (e: Exception) { Unit }
}

// Flash no disparo: automático / ligado (AE com flash; se o aparelho não tiver, usa FLASH_MODE_SINGLE)
internal fun MainActivity.applyStillFlash(b: CaptureRequest.Builder) {
    if (!flashOk || photoFlash == 0) return
    if (swManual.isChecked) { // exposição manual: o AE não controla o flash
        if (photoFlash == 2) b.set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_SINGLE)
        return
    }
    val modes = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES) ?: intArrayOf()
    if (photoFlash == 2) {
        if (modes.contains(CameraMetadata.CONTROL_AE_MODE_ON_ALWAYS_FLASH)) b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON_ALWAYS_FLASH)
        else b.set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_SINGLE)
    } else if (modes.contains(CameraMetadata.CONTROL_AE_MODE_ON_AUTO_FLASH)) {
        b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON_AUTO_FLASH)
    }
}

// Orientação gravada no JPEG (EXIF) e no vídeo para a imagem sair em pé
// A tela fica sempre em retrato; o giro vem do sensor de orientação do aparelho (deviceOri, horário)
internal fun MainActivity.jpegOrientation(): Int {
    val sensor = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
    return if (isFrontCam()) (sensor - deviceOri + 360) % 360 else (sensor + deviceOri) % 360
}

internal fun MainActivity.rotateIcons(animate: Boolean) {
    val target = -deviceOri.toFloat()
    var delta = (target - iconAngle) % 360f
    if (delta > 180f) delta -= 360f else if (delta < -180f) delta += 360f
    iconAngle += delta // caminho mais curto: nunca dá a volta inteira
    for (id in rotatableIds) {
        val v = findViewById<View>(id) ?: continue
        val a = if (id == R.id.btnFlip) iconAngle + flipSpin else iconAngle
        if (animate) v.animate().rotation(a).setDuration(220).start() else v.rotation = a
    }
}

internal fun MainActivity.captureStill() {
    // Analógico: o look desta foto é o que estava no visor (inclui o vazamento de luz/poeira daquele fotograma)
    shotFilm = if (currentMode == MODE_ANALOG) filmPanel?.params() else null
    if (shotFilm != null) filmPanel?.nextFrame()
    lastShotFront = isFrontCam()
    val fmt = stillFormat()
    shotAspect = photoAspect
    shotOri = jpegOrientation()
    shotFmtLabel = if (fmt == FMT_YUV) "YUV" else "JPEG"
    shotMeta.clear()
    synchronized(rawLock) { rawImage?.close(); rawImage = null; rawResult = null }
    shotScale=if(lastShotFront && selfie.classic && fmt!=FMT_RAW)
        selfie.plan(classic=true,progress=sbUpscale.progress) else SelfiePlan()
    val autoBurst=shotScale.multi && canStackLowLight(fmt) && !(flashOk && photoFlash!=0) &&
        getSystemService(android.os.PowerManager::class.java).currentThermalStatus<android.os.PowerManager.THERMAL_STATUS_MODERATE
    val n=when {
        lowLight==LOW_STACK && canStackLowLight(fmt) -> STACK_N
        autoBurst -> 4
        else -> 1
    }
    synchronized(stackFrames) { stackFrames.clear(); stackExpected = n }
    feedbackDone = false
    val cam = camera
    val s = session
    val reader = imageReader
    if (cam == null || s == null || reader == null) { selfie.restoreCapture();photoBusy = false; return }
    try {
        val b = cam.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
        b.addTarget(reader.surface)
        applyParams(b, forStill = true)
        if (fmt == FMT_RAW) b.setTag(RawCapture(chars, shotOri, lastShotFront, reader))
        b.set(CaptureRequest.JPEG_QUALITY, 95.toByte())
        b.set(CaptureRequest.JPEG_ORIENTATION, shotOri)
        if (fmt == FMT_RAW &&
            (chars.get(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_LENS_SHADING_MAP_MODES) ?: intArrayOf())
                .contains(CameraMetadata.STATISTICS_LENS_SHADING_MAP_MODE_ON))
            b.set(CaptureRequest.STATISTICS_LENS_SHADING_MAP_MODE, CameraMetadata.STATISTICS_LENS_SHADING_MAP_MODE_ON)
        if (selfie.active() && selfie.capture(s, reader, b)) return
        if (n > 1) {
            toast("Segure firme: empilhando $n quadros…")
            try { s.captureBurst(List(n) { b.build() }, stillCb, handler) }
            catch (failure:Exception) {
                if (!autoBurst) throw failure
                synchronized(stackFrames) { stackExpected=1; stackFrames.clear() }
                s.capture(b.build(), stillCb, handler)
            }
        } else s.capture(b.build(), stillCb, handler)
    } catch (e: Exception) {
        Unit
        selfie.restoreCapture()
        photoBusy = false
        toast("Não foi possível tirar a foto: ${e.message}")
    }
}

internal fun MainActivity.shutterFeedback() {
    // sem som de obturador (só o pisca branco na tela)
    val f = findViewById<View>(R.id.shutterFlash) ?: return
    f.animate().cancel()
    f.alpha = 0.75f
    f.visibility = View.VISIBLE
    f.animate().alpha(0f).setDuration(180).withEndAction { f.visibility = View.GONE }.start()
}

// selfie: junta os quadros (1 ou N), reduz o ruído e só então salva/espelha
internal fun MainActivity.offerFrame(bytes: ByteArray) {
    var ready: List<ByteArray>? = null
    synchronized(stackFrames) {
        stackFrames.add(bytes)
        if (stackFrames.size >= stackExpected) { ready = ArrayList(stackFrames); stackFrames.clear() }
    }
    ready?.let { f -> runProcess(f) }
}

/**
 * Selfie: todos os quadros já foram capturados. Tira uma "fotografia" das opções do momento (a tela pode mudar enquanto processa),
 * libera o obturador na hora e deixa o filtro/grão/JPEG rodarem em segundo plano. No máximo 2 fotos na fila; a 2ª segura o obturador.
 */
internal fun MainActivity.runProcess(
    frames: List<ByteArray>,
    aspect: PhotoAspect = shotAspect,
    look: FilmParams? = shotFilm,
    mirror: Boolean = lastShotFront,
    formatLabel: String = shotFmtLabel,
    scale: SelfiePlan = shotScale
) {
    if (!selfie.classic || !mirror) {
        ui.removeCallbacks(busyGuard)
        processCaptured { savePhoto(frames.first(), aspect, look, mirror) }
        return
    }
    val st = denoiseStrength; val tx = textureAmount; val gr = grainAmount; val au = autoNoise
    val heavy = st > 0.01f || gr > 0.01f || frames.size > 1 || scale.active
    val job = pendingJobs.incrementAndGet()
    // A captura já terminou. O temporizador da câmera não pode reabrir a fila de ampliação.
    ui.removeCallbacks(busyGuard)
    val early = job < 2 && !scale.active
    runOnUiThread {
        if (early) photoBusy = false
        if (heavy) toast("Aprimorando a selfie…")
    }
    val accepted = processCaptured {
        try {
            // com filme analógico o espelho continua depois do "revelado" (a ordem importa); sem filme, vai junto no EXIF
            val out = SelfieDenoise.process(frames, st, tx, gr, au, formatLabel, mirror && look == null && mirrorPhotoFiles(), scale)
            val ok=savePhoto(out.bytes, aspect, look, mirror && !out.mirrored, unlock = false)
            if(ok && mirror) runOnUiThread { selfie.report("Clássica · ${out.info}") }
        } finally {
            pendingJobs.decrementAndGet()
            if (!early) runOnUiThread { photoBusy = false }
        }
    }
    if (!accepted) { pendingJobs.decrementAndGet(); photoBusy = false }
}
