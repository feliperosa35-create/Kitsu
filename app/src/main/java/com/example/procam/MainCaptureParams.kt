package com.example.procam

import android.hardware.camera2.*
import android.hardware.camera2.params.RggbChannelVector
import android.hardware.camera2.params.TonemapCurve
import android.os.Build
import android.util.Range
import android.widget.*
import java.util.*
import android.graphics.Rect
import com.example.procam.MainActivity.FlatParams

internal fun MainActivity.frameBuilder(cam: CameraDevice): CaptureRequest.Builder {
    if (recording && !isPhotoMode() && !(kLogReady && klog.rawSelected)) {
        try { return cam.createCaptureRequest(CameraDevice.TEMPLATE_RECORD) }
        catch (_: IllegalArgumentException) { /* Alguns drivers limitam os modelos de pedido. */ }
    }
    return cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
}

internal fun MainActivity.updateRepeating() {
    if (recordingControlBatch || pendingClipStop != null || detachingClip || postProfile.changing) return
    val cam = camera ?: return
    val s = session ?: return
    if (currentTargets.isEmpty()) return
    try {
        while (true) {
            try {
                val b = frameBuilder(cam)
                currentTargets.forEach { b.addTarget(it) }
                applyParams(b)
                repeatingSequence = s.setRepeatingRequest(b.build(), captureCb, handler)
                break
            } catch (bad: IllegalArgumentException) {
                if (!videoStab.rejected(s)) throw bad
            }
        }
    } catch (e: Exception) {
        if (e is CameraAccessException && (e.reason==CameraAccessException.CAMERA_ERROR ||
                e.reason==CameraAccessException.CAMERA_DISCONNECTED)) {
            runOnUiThread {
                if (session===s) sessions.recover(cam,"Falha ao iniciar os quadros da câmera.",e)
            }
            return
        }
        if (kLogReady && film.logLook!=null) klog.requestFailed(s)
        Unit
    }
}

// Curva: saída = preto + (branco - preto) * log(1 + k*x) / log(1 + k)   (x = luz linear, 0..1)
internal fun MainActivity.flatCurve(p: FlatParams, points: Int): TonemapCurve {
    val arr = FloatArray(points * 2)
    for (i in 0 until points) {
        val t = i.toDouble() / (points - 1)
        val x = t * t // mais pontos nas sombras
        val base = Math.log(1.0 + p.k * x) / Math.log(1.0 + p.k)
        arr[2 * i] = x.toFloat()
        arr[2 * i + 1] = (p.black + (p.white - p.black) * base).toFloat()
    }
    return TonemapCurve(arr, arr, arr)
}

// Perfil Sol: pensado para -1 EV. Dobra o ganho linear e comprime as luzes com um ombro suave (tanh),
// então o que estouraria vira degradê. O branco final fica em 95% para as luzes não chegarem ao branco puro.
internal fun MainActivity.sunCurve(points: Int): TonemapCurve {
    val arr = FloatArray(points * 2)
    val knee = 0.55
    for (i in 0 until points) {
        val t = i.toDouble() / (points - 1)
        val x = t * t
        val v = 2.0 * x
        val y = if (v <= knee) v else knee + (1 - knee) * Math.tanh((v - knee) / (1 - knee))
        val enc = if (y <= 0.0031308) 12.92 * y else 1.055 * Math.pow(y, 1 / 2.4) - 0.055
        arr[2 * i] = x.toFloat()
        arr[2 * i + 1] = (0.012 + (0.95 - 0.012) * enc).toFloat()
    }
    return TonemapCurve(arr, arr, arr)
}

internal fun MainActivity.applyParams(b: CaptureRequest.Builder, forStill: Boolean = false) {
    // Zoom explícito = lente escolhida (ex.: "ultra-wide via zoom" 0.6x) × zoom da pinça
    val zoom = effectiveZoom()
    if (Build.VERSION.SDK_INT >= 30) {
        if (chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) != null) b.set(CaptureRequest.CONTROL_ZOOM_RATIO, zoom)
    } else {
        chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)?.let { b.set(CaptureRequest.SCALER_CROP_REGION, zoomCrop(it, zoom)) }
    }
    b.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
    // foto: faixa de fps larga (o AE pode usar exposições mais longas no escuro); a captura em si não fixa fps
    if (!forStill) b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, if (isPhotoMode()) photoAeRange() else aeRange(fps))

    if (swManual.isChecked || postProfile.active) {
        b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
        val (isoE, expE) = manualExposure()
        b.set(CaptureRequest.SENSOR_SENSITIVITY, isoE)
        b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, expE)
        if (!forStill && !isPhotoMode()) b.set(CaptureRequest.SENSOR_FRAME_DURATION, 1_000_000_000L / fps)
    } else {
        b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON)
        b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, effectiveEv)
        b.set(CaptureRequest.CONTROL_AE_LOCK, swAeLock.isChecked && support.aeLock)
        aeRegion?.let { if (maxAeRegions > 0) b.set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(it)) }
    }
    if (forStill) applyStillFlash(b)
    // lanterna do modo vídeo (a foto usa o flash no disparo, não a lanterna)
    if (torchOn && flashOk && !isPhotoMode()) b.set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_TORCH)

    if (swManualFocus.isChecked) {
        b.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
        b.set(CaptureRequest.LENS_FOCUS_DISTANCE, focusDiopters)
        afLocked = false // foco manual solta a trava do toque; ao desligar o manual volta ao foco contínuo
    } else {
        // foco travado pelo toque usa o modo AUTO (foca uma vez e segura); senão, foco contínuo
        b.set(CaptureRequest.CONTROL_AF_MODE,
            if (afLocked && afAutoOk) CameraMetadata.CONTROL_AF_MODE_AUTO else continuousAf())
        afRegion?.let { if (maxAfRegions > 0) b.set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(it)) }
    }
    if (faceMode >= 0 && (swFace.isChecked || meterEnabled || selfie.active())) b.set(CaptureRequest.STATISTICS_FACE_DETECT_MODE, faceMode)

    val logActive = film.logLook != null
    if (!logActive && spProfile.selectedItemPosition == 3 && tonemapOk && sdrNow()) {
        b.set(CaptureRequest.TONEMAP_MODE, CameraMetadata.TONEMAP_MODE_CONTRAST_CURVE)
        b.set(CaptureRequest.TONEMAP_CURVE, sunCurve(curvePoints))
    }
    val wbPos = if (postProfile.active) WB_LOCK else spWb.selectedItemPosition
    if (applyKelvin(b)) {
        // ganhos definidos em Kelvin (MainPro.kt)
    } else if (wbPos == WB_LOCK) {
        if (lockedGains == null) { lockedGains = lastGains; lockedTransform = lastTransform }
        val g = lockedGains
        val t = lockedTransform
        if (g != null && t != null && manualPost) {
            val k = if (postProfile.active) 0f else (sbWbShift.progress - 100) / 100f * 0.35f
            b.set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_OFF)
            b.set(CaptureRequest.COLOR_CORRECTION_MODE, CameraMetadata.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX)
            b.set(CaptureRequest.COLOR_CORRECTION_GAINS, RggbChannelVector(g.red * (1 + k), g.greenEven, g.greenOdd, g.blue * (1 - k)))
            b.set(CaptureRequest.COLOR_CORRECTION_TRANSFORM, t)
        } else {
            b.set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_AUTO)
            b.set(CaptureRequest.CONTROL_AWB_LOCK, support.awbLock)
        }
    } else {
        b.set(CaptureRequest.CONTROL_AWB_MODE, wbModes[wbPos].takeIf { support.awb(it) } ?: CameraSupport.AWB_FALLBACK)
    }

    if (logActive) klog.apply(b)
    else flatParams.getOrNull(spProfile.selectedItemPosition)?.let { fp ->
        if (tonemapOk && sdrNow()) {
            b.set(CaptureRequest.TONEMAP_MODE, CameraMetadata.TONEMAP_MODE_CONTRAST_CURVE)
            b.set(CaptureRequest.TONEMAP_CURVE, flatCurve(fp, curvePoints))
        }
    }

    // Ruído e nitidez começam em "Desligado", na foto e no vídeo. A escolha na aba Cor é respeitada como está.
    // "Padrão do driver" na traseira não define nada (o driver decide).
    val nrSel = spNr.selectedItemPosition
    val nrBase: Int? = nrModes[nrSel] ?: if (nrSel == 0 && selfie.classic && isPhotoMode() && isFrontCam()) CameraMetadata.NOISE_REDUCTION_MODE_OFF else null
    nrBase?.let { m0 ->
        val avail = chars.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES) ?: intArrayOf()
        val hq = CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY
        val fast = CameraMetadata.NOISE_REDUCTION_MODE_FAST
        val front = selfie.classic && isPhotoMode() && isFrontCam()
        val s = if (front) denoiseStrength else 0f // força do slider da selfie: 0 .. 2
        // "Desligado" é desligado. Só o slider da selfie, se o usuário subir, pede filtro à câmera.
        val quiet = m0 == CameraMetadata.NOISE_REDUCTION_MODE_OFF || m0 == CameraMetadata.NOISE_REDUCTION_MODE_MINIMAL
        val mode = when {
            !front || !quiet || s < 0.3f -> m0
            forStill && s >= 1.2f && avail.contains(hq) -> hq
            avail.contains(fast) -> fast
            else -> m0
        }
        if (avail.contains(mode)) b.set(CaptureRequest.NOISE_REDUCTION_MODE, mode)
    }
    edgeModes[spEdge.selectedItemPosition]?.let { m0 ->
        val avail = chars.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES) ?: intArrayOf()
        val mode = m0
        if (avail.contains(mode)) b.set(CaptureRequest.EDGE_MODE, mode)
    }
    // No perfil técnico só reduzimos o tratamento automático. Uma escolha explícita
    // de ruído/nitidez na aba Cor continua tendo prioridade no caminho híbrido.
    if (logActive) {
        if (nrSel == 0) {
            val choices=chars.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES)
            val minimal=CameraMetadata.NOISE_REDUCTION_MODE_MINIMAL
            val off=CameraMetadata.NOISE_REDUCTION_MODE_OFF
            if (choices?.contains(minimal)==true) b.set(CaptureRequest.NOISE_REDUCTION_MODE,minimal)
            else if (choices?.contains(off)==true) b.set(CaptureRequest.NOISE_REDUCTION_MODE,off)
        }
        if (spEdge.selectedItemPosition==0 &&
            chars.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES)?.contains(CameraMetadata.EDGE_MODE_OFF)==true)
            b.set(CaptureRequest.EDGE_MODE,CameraMetadata.EDGE_MODE_OFF)
    }
    if (forStill) { // demais etapas de qualidade do JPEG no máximo, quando o aparelho oferece
        if ((chars.get(CameraCharacteristics.COLOR_CORRECTION_AVAILABLE_ABERRATION_MODES) ?: intArrayOf())
                .contains(CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_HIGH_QUALITY))
            b.set(CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE, CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_HIGH_QUALITY)
        if ((chars.get(CameraCharacteristics.HOT_PIXEL_AVAILABLE_HOT_PIXEL_MODES) ?: intArrayOf())
                .contains(CameraMetadata.HOT_PIXEL_MODE_HIGH_QUALITY))
            b.set(CaptureRequest.HOT_PIXEL_MODE, CameraMetadata.HOT_PIXEL_MODE_HIGH_QUALITY)
    }
    // Antibanding explícito (AUTO): evita o brilho "pulsando" sob luz de lâmpada (50/60 Hz), comum em sensores frontais
    val abModes = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_ANTIBANDING_MODES) ?: intArrayOf()
    val abWanted = if (swFlicker.isChecked || postProfile.active)
        (if (mainsHz() == 50) CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_50HZ else CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_60HZ)
    else CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_AUTO
    if (abModes.contains(abWanted)) b.set(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE, abWanted)
    else if (abModes.contains(CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_AUTO))
        b.set(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE, CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_AUTO)
    videoStab.apply(b, forStill)
}

// Foco contínuo adequado ao modo (imagem parada x vídeo), respeitando o que a câmera anuncia (frontais costumam ter foco fixo)
internal fun MainActivity.continuousAf(): Int {
    val want = if (isPhotoMode()) CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE else CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO
    val other = if (isPhotoMode()) CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO else CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE
    return when {
        afModesAvail.contains(want) -> want
        afModesAvail.contains(other) -> other
        else -> CameraMetadata.CONTROL_AF_MODE_OFF
    }
}

// Preview de foto: a faixa que vai até 30 fps com o menor mínimo (melhor no escuro)
internal fun MainActivity.photoAeRange(): Range<Int> {
    val ranges = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES) ?: return Range(30, 30)
    return ranges.filter { it.upper in 24..30 }.minByOrNull { it.lower } ?: Range(30, 30)
}

// API 29 (sem CONTROL_ZOOM_RATIO): recorte central da área ativa
internal fun MainActivity.zoomCrop(a: Rect, z: Float): Rect {
    val w = (a.width() / z).toInt()
    val h = (a.height() / z).toInt()
    val l = a.centerX() - w / 2
    val t = a.centerY() - h / 2
    return Rect(l, t, l + w, t + h)
}

// Até 30 fps mantém o pedido exato de antes. Acima disso usa uma faixa que o aparelho realmente anuncia (ex.: 30–60).
internal fun MainActivity.aeRange(f: Int): Range<Int> {
    val ranges = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES) ?: return Range(f, f)
    if (f <= 30) {
        if (ranges.any { it.lower == f && it.upper == f }) return Range(f, f) // caso normal: igual ao de antes
        // a câmera não anuncia essa faixa exata (acontece em frontais): pedir uma faixa inexistente faz o AE oscilar
        return ranges.filter { it.lower <= f && it.upper >= f }
            .minWithOrNull(compareBy<Range<Int>>({ it.upper - it.lower }, { -it.lower })) ?: Range(f, f)
    }
    return ranges.firstOrNull { it.lower == f && it.upper == f }
        ?: ranges.filter { it.lower <= f && it.upper >= f }.maxByOrNull { it.lower }
        ?: Range(f, f)
}

/**
 * Preset de captura "Cine Safe" (guia do C65): EV -0,3 (protege realces) e balanço de branco travado (cor não anda no take).
 * Não liga o bloqueio de exposição: travar o AE antes de a cena assentar congela uma exposição ruim.
 * Não mexe em ISO, obturador, perfil nem beleza; esses seguem como o usuário deixou. Devolve o texto para o aviso.
 */
internal fun MainActivity.applyCineSafe(): String {
    if (evStep <= 0f) return "Cine Safe: esta câmera não tem compensação de exposição."
    val target = Math.round(-0.3f / evStep)
    val idx = (target - evMin).coerceIn(0, sbEv.max)
    val ev = (idx + evMin) * evStep
    if (swManual.isChecked) { spWb.setSelection(WB_LOCK); return "Cine Safe: balanço de branco travado (exposição manual não usa EV)." }
    sbEv.progress = idx
    spWb.setSelection(WB_LOCK)
    return "Cine Safe: EV %+.1f e balanço de branco travado.".format(ev)
}
