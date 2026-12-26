package com.example.procam

import android.hardware.camera2.*
import android.hardware.camera2.params.StreamConfigurationMap
import android.media.MediaCodecList
import android.media.MediaRecorder
import android.os.Build
import android.util.Size
import android.view.Surface
import android.widget.*
import java.util.*

// ---------- Resolução e fps disponíveis ----------
internal fun MainActivity.resLabel(s: Size): String {
    val dimensions = "${s.width}x${s.height}"
    if (s.width * 9 != s.height * 16) return dimensions
    val label = when (s.width) {
        3840 -> "4K"
        2560 -> "1440p"
        1920 -> "1080p"
        1280 -> "720p"
        else -> return dimensions
    }
    return "$label ($dimensions)"
}

// O seletor pode mudar antes da entrega de onItemSelected. Ler a posição
// atual também no início do REC evita reutilizar a resolução anterior.
internal fun MainActivity.syncVideoSelection() {
    if (recording || !isSpResReady) return
    val selected = resOptions.getOrNull(spRes.selectedItemPosition) ?: return
    if (isVideoSizeReady && videoSize == (forcedRes ?: selected) &&
        (forcedRes == null || origVideoSize == selected)) return
    videoSize = selected
    origVideoSize = null
    applyForcedRes()
    rebuildFps()
    updateFilmFps()
    updateLabels()
}

internal fun MainActivity.encoderOk(mime: String, w: Int, h: Int, f: Int): Boolean = try {
    MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { ci ->
        ci.isEncoder && ci.supportedTypes.any { it.equals(mime, true) } &&
            ci.getCapabilitiesForType(mime).videoCapabilities?.let { vc ->
                if (mime == "video/hevc" || mime == "video/avc") vc.areSizeAndRateSupported(w, h, f.toDouble())
                else vc.isSizeSupported(w, h) // AV1/VP9/APV: a taxa anunciada costuma ser baixa demais; o teste real é a gravação
            } == true
    }
} catch (e: Exception) { f!=15 && f!=20 }

// fps possíveis nessa resolução: a câmera entrega os quadros (duração mínima de quadro e faixas de AE) E o encoder aceita
internal fun MainActivity.fpsSupported(map: StreamConfigurationMap, size: Size, f: Int, mime: String?): Boolean {
    val minDur = runCatching { map.getOutputMinFrameDuration(MediaRecorder::class.java, size) }.getOrDefault(0L)
    if (minDur > 0 && minDur > 1_000_000_000L / f * 1.02) return false
    val ranges = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES) ?: emptyArray()
    if (ranges.isNotEmpty() && ranges.none { it.lower <= f && it.upper >= f }) return false
    val mimes = if (mime != null) listOf(mime) else listOf("video/hevc", "video/avc")
    return mimes.any { encoderOk(it, size.width, size.height, f) }
}

internal fun MainActivity.setupResolutionSpinner(map: StreamConfigurationMap):Boolean {
    val all = map.getOutputSizes(MediaRecorder::class.java) ?: emptyArray()
    val wanted = setOf(1280, 1920, 2560, 3840)
    var list = all.filter { it.width * 9 == it.height * 16 && it.width in wanted }.sortedBy { it.width }
        .filter { s -> fpsCandidates.take(3).any { fpsSupported(map, s, it, null) } }
    if (list.isEmpty()) { // se a checagem falhar por algum motivo, volta ao comportamento antigo: só 1080p
        list = listOf(all.firstOrNull { it.width == 1920 && it.height == 1080 }
            ?: all.filter { it.width <= 1920 }.maxByOrNull { it.width * it.height }
            ?: all.minByOrNull { it.width.toLong() * it.height }
            ?: return false)
    }
    val wantW = pendingRes.takeIf { it > 0 } ?: resOptions.getOrNull(spRes.selectedItemPosition)?.width ?: 1920
    resOptions = list
    pendingRes = 0
    val idx = list.indexOfFirst { it.width == wantW }.takeIf { it >= 0 } ?: list.indexOfFirst { it.width == 1920 }.takeIf { it >= 0 } ?: 0
    videoSize = list[idx]
    spRes.adapter = CaptureOptionAdapter(this, list.map { resLabel(it) })
    spRes.setSelection(idx)
    origVideoSize = null; applyForcedRes() // a lista normal foi refeita: reaplica a resolução forçada, se houver
    rebuildFps()
    return true
}

internal fun MainActivity.codecMime(pos: Int): String = when (pos) {
    0 -> "video/hevc"
    1 -> "video/avc"
    else -> extraCodecs.getOrNull(pos - 2)?.first ?: "video/avc"
}

internal fun MainActivity.codecLabel(pos: Int): String = when (codecMime(pos)) {
    "video/hevc" -> "HEVC"
    "video/avc" -> "H.264"
    EncoderScanner.AV1 -> "AV1"
    EncoderScanner.VP9 -> "VP9"
    EncoderScanner.APV -> "APV"
    else -> "H.264"
}

internal fun MainActivity.setupMoreCodecs() {
    swMoreCodecs.isEnabled = false
    tvMoreCodecs.displayText = "Verificando os codecs do aparelho…"
    swMoreCodecs.setOnCheckedChangeListener { _, on -> applyCodecList(on) }
    Thread {
        val types = runCatching {
            android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS).codecInfos
                .filter { it.isEncoder }.flatMap { it.supportedTypes.asList() }.toSet()
        }.getOrDefault(emptySet())
        val avail = extraDefs.filter { (mime, _, api) ->
            android.os.Build.VERSION.SDK_INT >= api && mime in types
        }.map { it.first to it.second }
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            extraAvail = avail
            moreCodecsAvailable = avail.isNotEmpty()
            swMoreCodecs.isEnabled = moreCodecsAvailable && !recording
            tvMoreCodecs.displayText = if (avail.isEmpty()) "Nenhum codificador extra informado pelo Android."
                else "Neste aparelho: " + avail.joinToString { it.second.substringBefore(" (") }

            if (pendingMoreCodecs && moreCodecsAvailable) { // restaura o estado salvo
                swMoreCodecs.isChecked = true
                spCodec.setSelection(pendingCodecPos.takeIf { it in 0 until (spCodec.adapter?.count ?: 0) } ?: 0)
            }
            pendingMoreCodecs = false
        }
    }.start()
}

internal fun MainActivity.applyCodecList(on: Boolean) {
    val keep = spCodec.selectedItemPosition
    extraCodecs = if (on) extraAvail else emptyList()
    val labels = codecOptions.toList() + extraCodecs.map { it.second }
    spCodec.adapter = CaptureOptionAdapter(this, labels)
    spCodec.setSelection(if (keep in labels.indices) keep else 0)
}

internal fun MainActivity.rebuildFps() {
    if (!isCharsReady || !isVideoSizeReady) return
    val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return
    val mime = codecMime(spCodec.selectedItemPosition)
    val extra=if (kLogReady && klog.active) {
        val ranges=chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES).orEmpty()
        KLogPolicy.optionalRates(ranges.filter { it.lower==it.upper }.map { it.lower })
    } else emptyList()
    val candidates=fpsCandidates+extra
    var opts = candidates.filter { fpsSupported(map, videoSize, it, mime) }
    if (opts.isEmpty()) {
        // essa resolução não grava com o codec escolhido (ex.: 1440p só em H.264): troca de codec em vez de oferecer o que falharia
        val other = if (mime == "video/hevc") "video/avc" else "video/hevc"
        if (candidates.any { fpsSupported(map, videoSize, it, other) }) {
            localizedToast(this, "${resLabel(videoSize)} só grava em ${if (other == "video/avc") "H.264" else "HEVC"} neste aparelho: codec trocado", Toast.LENGTH_LONG).show()
            spCodec.setSelection(if (other == "video/hevc") 0 else 1) // o seletor de codec chama rebuildFps de novo
            return
        }
        opts = listOf(24, 25, 30)
    }
    // usa o fps do seletor normal (não o forçado), para a escolha original não se perder ao refazer a lista
    val want = pendingFps.takeIf { it > 0 } ?: fpsOptions.getOrElse(spFps.selectedItemPosition) { 30 }
    pendingFps = 0
    fpsOptions = opts
    spFps.adapter = CaptureOptionAdapter(this, opts.map { "$it fps" })
    spFps.setSelection(opts.indexOf(want).takeIf { it >= 0 } ?: opts.indexOf(30).takeIf { it >= 0 } ?: 0)
    updateLabels()
}
