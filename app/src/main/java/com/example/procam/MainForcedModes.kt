package com.example.procam

import android.hardware.camera2.*
import android.util.Size
import android.widget.*
import java.util.*

// ---------- Forçar resolução e fps (com volta automática) ----------
internal fun MainActivity.forcedActive() = forcedRes != null || forcedFps > 0

// Troca o tamanho de gravação pelo forçado e guarda o original para devolver depois
internal fun MainActivity.applyForcedRes() {
    if (!isVideoSizeReady) return
    val f = forcedRes
    if (f != null) {
        if (origVideoSize == null) origVideoSize = videoSize
        videoSize = f
    } else {
        origVideoSize?.let { videoSize = it; origVideoSize = null }
    }
}

internal fun MainActivity.setupForceSelectors() {
    val changed = onPick { onForceChanged() }
    spForceRes.onItemSelectedListener = changed
    spForceFps.onItemSelectedListener = changed
}

internal fun MainActivity.onForceChanged() {
    forcedRes = when (spForceRes.selectedItemPosition) { 1 -> Size(3840, 2160); 2 -> Size(4096, 2160); else -> null }
    forcedFps = forceFpsValues.getOrElse(spForceFps.selectedItemPosition) { 0 }
    applyForcedRes()
    tvForceInfo.displayText = if (forcedActive())
        "Forçado: " + listOfNotNull(forcedRes?.let { "${it.width}×${it.height}" }, if (forcedFps > 0) "$forcedFps fps" else null).joinToString(" · ") +
            ". Se a câmera ou o codificador recusarem, volta sozinho ao normal."
    else "Usando as listas normais acima."
    updateLabels()
    updateRepeating()
    if (forcedFps > 0 && !isPhotoMode() && !recording) startFpsProbe(false) else cancelFpsProbe()
}

// Callback de verificação: mede o fps entregue pela câmera (resultados do preview). Abaixo de 80% do pedido = não funciona.
internal fun MainActivity.startFpsProbe(forRecording: Boolean) {
    val token = ++probeToken
    probeActive = false
    ui.postDelayed({ if (token == probeToken) { probeCount = 0; probeFirst = 0L; probeLast = 0L; probeActive = true } }, 600)
    ui.postDelayed({ if (token == probeToken) evaluateFpsProbe(forRecording) }, 2800)
}

internal fun MainActivity.cancelFpsProbe() { probeToken++; probeActive = false }

internal fun MainActivity.evaluateFpsProbe(forRecording: Boolean) {
    probeActive = false
    if (forcedFps <= 0) return
    val want = fps
    val n = probeCount
    val span = (probeLast - probeFirst) / 1e9
    val got = if (n >= 3 && span > 0.0) (n - 1) / span else 0.0
    if (got >= 0.8 * want) return
    val msg = if (n < 3) "a câmera não entregou quadros em $want fps" else "a câmera entregou só %.0f fps (pedido: %d)".format(got, want)
    if (forRecording && recording) { // não mexe na gravação em curso: desfaz ao parar
        pendingRevert = msg
        toast("Atenção: $msg. Volta ao normal ao parar.")
        return
    }
    revertForced(msg)
}

// Volta tudo para o que estava antes de forçar
internal fun MainActivity.revertForced(reason: String) {
    cancelFpsProbe()
    val had = forcedActive()
    forcedRes = null
    forcedFps = 0
    applyForcedRes()
    if (isSpForceResReady) { spForceRes.setSelection(0); spForceFps.setSelection(0) }
    if (isTvForceInfoReady) tvForceInfo.displayText = "Usando as listas normais acima."
    updateLabels()
    updateRepeating()
    if (had) localizedToast(this, "Forçar desfeito: $reason. Voltei para a configuração original.", Toast.LENGTH_LONG).show()
}
