package com.example.procam

import android.content.Context
import android.content.ContentValues
import android.provider.MediaStore
import android.hardware.camera2.*
import android.hardware.camera2.params.DynamicRangeProfiles
import android.media.CamcorderProfile
import android.media.MediaCodecList
import android.media.MediaRecorder
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.view.View
import android.os.SystemClock
import android.util.Size
import android.widget.*
import java.util.*

// ---------- Módulo avançado: dados para o painel, monitor ao vivo ----------
internal fun MainActivity.advInputs(): AdvInputs {
    val size = if (isVideoSizeReady) videoOutputSize() else Size(1920, 1080)
    val w = size.width
    val h = size.height
    val hint = if (isCharsReady) recordHint() else 0
    val rt = isCharsReady &&
        chars.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE) == CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME
    return AdvInputs(spCodec.selectedItemPosition == 0, w, h, effRecFps(), bitrate, hint, rt, hdrMode, codecMime(spCodec.selectedItemPosition))
}

internal inline fun panelReading(section: String, read: () -> String): String = try {
    read()
} catch (ex: RuntimeException) {

    "\n$section indisponível"
}

internal fun MainActivity.thermalInfo(): String {
    val names = arrayOf("nenhum", "leve", "moderado", "severo", "crítico", "emergência", "desligamento")
    val st = try { (getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus } catch (e: Exception) { -1 }
    val bat = try {
        registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
    } catch (_: RuntimeException) { -1 }
    return "térmico: ${names.getOrElse(st) { "?" }}, bateria: ${if (bat > 0) "%.1f°C".format(bat / 10.0) else "?"}"
}

internal fun MainActivity.focusText(): String {
    val dist = if (focusDist > 0.05f) "%.2f m".format(1f / focusDist) else "infinito"
    val faces = if (swFace.isChecked && faceMode >= 0) " | rostos: $faceCount" else ""
    if (swManualFocus.isChecked) return "Foco manual | $dist$faces"
    val st = when (afState) {
        CameraMetadata.CONTROL_AF_STATE_PASSIVE_SCAN -> "buscando"
        CameraMetadata.CONTROL_AF_STATE_PASSIVE_FOCUSED -> "focado"
        CameraMetadata.CONTROL_AF_STATE_ACTIVE_SCAN -> "buscando (toque)"
        CameraMetadata.CONTROL_AF_STATE_FOCUSED_LOCKED -> "travado"
        CameraMetadata.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED -> "travado, sem foco"
        CameraMetadata.CONTROL_AF_STATE_PASSIVE_UNFOCUSED -> "sem foco"
        else -> "inativo"
    }
    return "Foco: $st | $dist | buscas: $afScans$faces"
}

internal fun MainActivity.liveText(clock: String): String {
    val ar = advRec
    val size = recordedSize ?: videoSize
    if (ar != null) return ar.liveText(recBitrate, recFps, size.width, size.height) + "\n" + recordPathText()
    // MediaRecorder não informa quadros nem bytes: o tamanho vem do arquivo e o bitrate é a média até agora
    val sec = (SystemClock.elapsedRealtimeNanos() - recStartElapsedNs) / 1e9
    val bytes = try { outPfd?.statSize ?: 0L } catch (_: Exception) { 0L }
    val mbps = if (sec > 1.0 && bytes > 0) bytes * 8 / sec / 1e6 else 0.0
    return "MediaRecorder  ${size.width}x${size.height} $recCodec\n" +
        "FPS pedido %d\nBitrate pedido %d Mbps | medido ~%.1f\nArquivo ~%.1f MB  |  %s".format(
            recFps, recBitrate / 1_000_000, mbps, bytes / 1e6, clock) + "\n" + recordPathText()
}

/** Por onde os quadros desta gravação passam e o que tirou a câmera do caminho direto. */
internal fun MainActivity.recordPathText(): String {
    val gpu = if (film.encoderAttached) listOfNotNull(
        "Steady".takeIf { steadyActive() }, "filme/LUT".takeIf { film.showLook }, "KNCS".takeIf { kncsActive },
        "proporção".takeIf { videoCropActive() }, "selfie espelhada".takeIf { videoMirrorActive() }, "virar gravando".takeIf { flipArmed() }, "K-Log".takeIf { kLogReady && klog.active && !klog.direct },
    ) else emptyList()
    return when {
        film.encoderAttached -> "Caminho: GPU (${gpu.joinToString()})"
        advRec != null -> "Caminho: câmera direta no MediaCodec"
        else -> "Caminho: câmera direta no MediaRecorder"
    }
}

