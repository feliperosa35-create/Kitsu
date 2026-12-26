package com.example.procam

import android.content.Context
import android.hardware.camera2.*
import android.view.View
import android.widget.*
import java.util.*
import com.example.procam.MainActivity.Lens

// ---------- Virar câmera (traseira / frontal) ----------
internal fun MainActivity.onFlipClick() {
    if (recording) { flipDuringRecording(); return }
    val mgr = getSystemService(Context.CAMERA_SERVICE) as CameraManager
    val other = if (useFront) CameraCharacteristics.LENS_FACING_BACK else CameraCharacteristics.LENS_FACING_FRONT
    if (mgr.cameraIdList.none { mgr.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == other }) {
        toast("Este aparelho não tem a outra câmera"); return
    }
    if (countdownRunning) cancelCountdown()
    postProfile.leave()
    filmPanel?.pauseStrip()
    useFront = !useFront
    lensKey = null
    userZoom = 1f
    torchOn = false
    flipSpin += 180f
    findViewById<View>(R.id.btnFlip)?.animate()?.rotation(iconAngle + flipSpin)?.setDuration(300)?.start()
    updateFlashUi()
    switchLens()
    filmPanel?.resumeStrip()
}

internal fun MainActivity.isFrontCam() = isCharsReady &&
    chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT

// ---------- Zoom (pinça + botões 0.6x / 1x / 2x) ----------
internal fun MainActivity.mainLens(): Lens? = lenses.firstOrNull { it.key == defaultLensKey } ?: lenses.firstOrNull()

internal fun MainActivity.wideLens(): Lens? = lenses.filter { it.rel < 0.9f }.minByOrNull { it.rel }

internal fun MainActivity.curLens(): Lens? = lenses.firstOrNull { it.key == lensKey }

internal fun MainActivity.overallRatio(): Float = (curLens()?.rel ?: 1f) * userZoom

internal fun MainActivity.zoomText(r: Float) =
    if (Math.abs(r - Math.round(r)) < 0.05f) "${Math.round(r)}x" else "%.1fx".format(Locale.US, r)

// Zoom total pedido à câmera: lente escolhida × zoom do usuário, dentro do que a câmera aceita
internal fun MainActivity.effectiveZoom(): Float {
    val z = if (postProfile.active) lensZoom else lensZoom * userZoom
    return z.coerceIn(zoomMin, zoomMax.coerceAtLeast(zoomMin))
}

internal fun MainActivity.setUserZoom(v: Float) {
    if (postProfile.active || film.logWriter?.raw == true) return
    val lz = if (lensZoom > 0f) lensZoom else 1f
    // Depois de ir a 0.6x gravando, a pinça não pode saltar de volta para 1x.
    val floor = if (recording || userZoom < 1f) minOf(1f, zoomMin / lz) else 1f
    val nv = v.coerceIn(floor, (zoomMax / lz).coerceAtLeast(1f))
    if (nv == userZoom) return
    userZoom = nv
    refreshLowLight()
    updateRepeating()
    updateZoomPill()
}

internal fun MainActivity.selectZoomPreset(idx: Int) {
    if (postProfile.active) return
    val target = if (idx == 0) wideLens() else mainLens()
    if (target == null) { toast("Este aparelho não tem lente ultra-wide"); return }
    val newUser = if (idx == 2) 2f else 1f
    if (target.key != lensKey) {
        if (recording) { zoomWhileRecording(target, newUser); return }
        lensKey = target.key
        userZoom = newUser
        switchLens()
    } else {
        setUserZoom(newUser)
    }
}

/**
 * Troca de lente sem fechar a câmera, para não encerrar o arquivo: só muda a razão de zoom, e o aparelho escolhe
 * a lente física quando a câmera aberta cobre essa razão. Fora dessa faixa, a troca continua exigindo parar.
 */
internal fun MainActivity.zoomWhileRecording(target: Lens, newUser: Float) {
    if (postProfile.active || film.logWriter?.raw == true) { toast("O perfil atual não permite trocar de lente gravando"); return }
    val cur = curLens() ?: return
    val base = cur.rel / cur.zoom // campo de visão desta câmera com zoom 1, em relação à principal
    val wanted = if (target.id == cur.id) target.zoom * newUser else target.rel * newUser / base
    if (wanted < zoomMin - 0.01f || wanted > zoomMax + 0.01f) {
        toast("Neste aparelho essa lente é outra câmera: pare a gravação para trocar")
        return
    }
    userZoom = wanted / (if (lensZoom > 0f) lensZoom else 1f)
    refreshLowLight()
    updateRepeating()
    updateZoomPill()
}

// O botão ativo mostra o zoom atual (ex.: 2.7x); os outros mostram seus valores fixos
internal fun MainActivity.updateZoomPill() {
    val zs = zoomViews()
    if (zs.all { it == null }) return
    val r = overallRatio()
    val idx = if (r < 0.8f) 0 else if (r < 1.5f) 1 else 2
    val presets = listOf("0.6x", "1x", "2x")
    zs.forEachIndexed { i, tv ->
        if (tv == null) return@forEachIndexed
        tv.isSelected = i == idx
        if (i == idx) {
            tv.setTextColor(getColor(R.color.ice_white))
            tv.alpha = 1f
            tv.typeface = android.graphics.Typeface.create(tv.typeface, android.graphics.Typeface.BOLD)
            tv.displayText = zoomText(r).replace("x","×")
        } else {
            tv.setTextColor(getColor(R.color.ice_white))
            tv.alpha = .85f
            tv.typeface = android.graphics.Typeface.create(tv.typeface, android.graphics.Typeface.NORMAL)
            tv.displayText = presets[i].replace("x","×")
        }
    }
    zs[0]?.visibility = if (wideLens() != null || idx == 0) View.VISIBLE else View.GONE
}
