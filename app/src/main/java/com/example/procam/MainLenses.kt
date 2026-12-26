package com.example.procam

import android.hardware.camera2.*
import android.hardware.camera2.params.MeteringRectangle
import android.media.MediaRecorder
import android.os.Build
import android.view.View
import android.view.GestureDetector
import android.view.MotionEvent
import android.widget.*
import java.util.*
import android.view.ScaleGestureDetector
import com.example.procam.MainActivity.Lens

// ---------- Lentes ----------
// Equivalente em mm de um sensor full-frame (43,27 = diagonal de 35 mm), para saber se é ultra-wide, principal ou tele
internal fun MainActivity.equivMm(c: CameraCharacteristics): Float? {
    val fl = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: return null
    val ps = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: return null
    val diag = Math.hypot(ps.width.toDouble(), ps.height.toDouble()).toFloat()
    return if (diag > 0f) fl * 43.27f / diag else null
}

// Só entram câmeras traseiras coloridas que gravam em 16:9. Se o aparelho anuncia zoom abaixo de 1.0x numa câmera
// lógica, isso vira uma lente "ultra-wide via zoom".
internal fun MainActivity.buildLenses(mgr: CameraManager) {
    fun idsFor(front: Boolean) = mgr.cameraIdList.filter {
        mgr.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) ==
            if (front) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
    }
    var ids = idsFor(useFront)
    if (ids.isEmpty()) { useFront = !useFront; ids = idsFor(useFront) } // aparelho sem esse lado: usa o outro
    defaultLensKey = "${ids.first()}|1.0"
    val mainEq = equivMm(mgr.getCameraCharacteristics(ids.first()))
    // razão da lente em relação à principal (ex.: ultra-wide ≈ 0.6): usada nos botões 0.6x / 1x / 2x
    fun relOf(eq: Float?, zl: Float) = if (eq != null && mainEq != null && mainEq > 0f) eq / mainEq * zl else zl
    val found = ArrayList<Pair<Float, Lens>>()
    for (id in ids) {
        val c = mgr.getCameraCharacteristics(id)
        val caps = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf()
        val color = caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE) &&
            !caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MONOCHROME)
        val sizes = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(MediaRecorder::class.java)
        if (!color || sizes == null || sizes.none { it.width >= 1280 && it.width * 9 == it.height * 16 }) continue
        val eq = equivMm(c)
        val kind = when {
            eq == null -> ""
            eq < 20f -> " ultra-wide"
            eq <= 35f -> " principal"
            else -> " tele"
        }
        val label = if (eq != null) "Câmera $id · ${Math.round(eq)} mm$kind" else "Câmera $id"
        found.add((eq ?: 1000f) to Lens(id, 1.0f, label, relOf(eq, 1.0f)))
        if (Build.VERSION.SDK_INT >= 30) {
            val zl = c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.lower
            if (zl != null && zl < 0.95f) {
                found.add((eq ?: 1000f) * zl to Lens(id, zl, "Ultra-wide via zoom %.1fx (câmera $id)".format(zl), relOf(eq, zl)))
            }
        }
    }
    var list = found.sortedBy { it.first }.map { it.second }
    if (list.isEmpty()) list = listOf(Lens(ids.first(), 1.0f, "Câmera ${ids.first()}"))
    lenses = list
}

// Fecha a câmera atual e reabre com a lente escolhida (openCamera é chamado em onClosed)
internal fun MainActivity.switchLens() {
    if (!recording) { calibration.cancel(false); postProfile.leave() }
    pullAnimator?.cancel()
    if (recording) return
    cancelNightPhoto?.invoke()
    afRegion = null
    aeRegion = null
    afLocked = false
    focusRing.visibility = View.GONE
    sessions.changeLens()
}

// ---------- Toque para focar ----------
// Toque: o foco contínuo passa a priorizar aquele ponto. Toque longo: volta ao foco automático normal.
internal fun MainActivity.setupFocusTap() {
    val gd = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            if (!dismissViewfinderPanel()) tapFocus(e.x, e.y)
            return true
        }
        override fun onLongPress(e: MotionEvent) {
            if (afRegion != null || afLocked || aeRegion != null) {
                val wasExposure = aeRegion != null
                afRegion = null; aeRegion = null; afLocked = false
                updateRepeating(); restartAf()
                toast(if (wasExposure) "Exposição automática normal" else "Foco automático normal")
            }
        }
    })
    // desligar a chave solta o foco que estava travado
    swTapLock.setOnCheckedChangeListener { _, on ->
        if (!on && afLocked) { afLocked = false; updateRepeating(); restartAf() }
    }
    // zoom com dois dedos (pinça): aproxima / afasta em tempo real
    val sgd = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean { setUserZoom(userZoom * d.scaleFactor); return true }
    })
    var pinched = false
    findViewById<FrameLayout>(R.id.previewContainer).setOnTouchListener { _, ev ->
        sgd.onTouchEvent(ev)
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) pinched = false
        if (!pinched && (ev.pointerCount > 1 || sgd.isInProgress)) {
            pinched = true // o primeiro dedo já foi para o detector de toque: cancela para não focar nem disparar toque longo
            val c = MotionEvent.obtain(ev)
            c.action = MotionEvent.ACTION_CANCEL
            gd.onTouchEvent(c)
            c.recycle()
        }
        if (!pinched) gd.onTouchEvent(ev)
        true
    }
}

internal fun MainActivity.tapFocus(x: Float, y: Float) {
    lastTapX = x; lastTapY = y
    if (!isPreviewSizeReady || camera == null) return
    val front = isFrontCam()
    if (front) { // selfie: o toque mede a exposição, não o foco
        if (swManual.isChecked) { toast("Exposição manual ligada: desligue para ajustar pelo toque"); return }
        if (swAeLock.isChecked) { toast("Exposição travada: destrave para ajustar pelo toque"); return }
        if (maxAeRegions <= 0) { toast("Esta câmera não aceita toque para ajustar a exposição"); return }
    } else {
        if (swManualFocus.isChecked) { toast("Foco manual ligado: desligue para tocar e focar"); return }
        if (maxAfRegions <= 0) { toast("Este aparelho não aceita toque para focar"); return }
    }
    val w = texture.width
    val h = texture.height
    if (x < texture.left || x >= texture.right || y < texture.top || y >= texture.bottom || w == 0 || h == 0) return
    val iw = if (previewImgW > 0f) previewImgW else w.toFloat()
    val ih = if (previewImgH > 0f) previewImgH else h.toFloat()
    val u = ((x - texture.left) - (w - iw) / 2f) / iw
    val v = ((y - texture.top) - (h - ih) / 2f) / ih
    if (u < 0f || u > 1f || v < 0f || v > 1f) return // toque fora da imagem

    // posição na tela -> posição no sensor: desfaz a rotação entre o sensor e a tela
    val sensor = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
    // frontal: o preview é espelhado (desfaz o espelho) e o giro sensor->tela tem o sentido oposto ao da traseira
    val rot = if (front) (sensor + displayDegrees()) % 360 else (sensor - displayDegrees() + 360) % 360
    val uu = if (front && selfieMirror != SelfieMirror.REAL) 1f - u else u
    val sx: Float
    val sy: Float
    when (rot) {
        90 -> { sx = v; sy = 1f - uu }
        180 -> { sx = 1f - uu; sy = 1f - v }
        270 -> { sx = 1f - v; sy = uu }
        else -> { sx = uu; sy = v }
    }
    // o vídeo 16:9 é um recorte centralizado da área ativa do sensor
    val act = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return
    val aw = act.width().toFloat()
    val ah = act.height().toFloat()
    val streamAr = previewSize.width.toFloat() / previewSize.height
    var cw = aw
    var ch = aw / streamAr
    if (ch > ah) { ch = ah; cw = ah * streamAr }
    // com zoom, a imagem mostra só o centro do recorte
    val z = maxOf(effectiveZoom(), 1f)
    cw /= z
    ch /= z
    val cx = (act.left + (aw - cw) / 2f + sx * cw).toInt()
    val cy = (act.top + (ah - ch) / 2f + sy * ch).toInt()
    val half = (maxOf(cw, ch) * 0.07f).toInt()
    val left = (cx - half).coerceIn(act.left, act.right - 2 * half - 1)
    val top = (cy - half).coerceIn(act.top, act.bottom - 2 * half - 1)
    val rect = MeteringRectangle(left, top, 2 * half, 2 * half, MeteringRectangle.METERING_WEIGHT_MAX)
    if (front) {
        aeRegion = rect
        updateRepeating() // a nova região de medição já faz o AE reconverger no ponto tocado
        showFocusRing(x, y)
        return
    }
    afRegion = rect
    val wasLocked = afLocked
    afLocked = swTapLock.isChecked && afAutoOk
    updateRepeating()
    if (afLocked) {
        sendAfTrigger(CameraMetadata.CONTROL_AF_TRIGGER_START)
        if (!wasLocked) toast("Foco travado: toque longo para liberar")
    } else {
        restartAf()
    }
    showFocusRing(x, y)
}

// Um único pedido "cancelar AF" faz o foco contínuo recomeçar a busca já na nova região
internal fun MainActivity.restartAf() = sendAfTrigger(CameraMetadata.CONTROL_AF_TRIGGER_CANCEL)

// Disparo único (não repetido): START foca e trava no modo AUTO; CANCEL reinicia o foco contínuo
internal fun MainActivity.sendAfTrigger(trigger: Int) {
    val cam = camera ?: return
    val s = session ?: return
    if (currentTargets.isEmpty()) return
    try {
        val b = frameBuilder(cam)
        currentTargets.forEach { b.addTarget(it) }
        applyParams(b)
        b.set(CaptureRequest.CONTROL_AF_TRIGGER, trigger)
        s.capture(b.build(), null, handler)
    } catch (e: Exception) { Unit }
}

internal fun MainActivity.showFocusRing(x: Float, y: Float) {
    val half = focusRing.layoutParams.width / 2f
    focusRing.animate().cancel()
    focusRing.translationX = x - half
    focusRing.translationY = y - half
    focusRing.scaleX = 1.4f
    focusRing.scaleY = 1.4f
    focusRing.alpha = 1f
    focusRing.visibility = View.VISIBLE
    focusRing.animate().scaleX(1f).scaleY(1f).setStartDelay(0).setDuration(180).withEndAction {
        focusRing.animate().alpha(0f).setStartDelay(900).setDuration(300).withEndAction { focusRing.visibility = View.GONE }.start()
    }.start()
}
