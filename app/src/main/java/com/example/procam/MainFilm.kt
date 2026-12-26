package com.example.procam

import android.hardware.camera2.*
import android.content.Intent
import android.view.View
import android.util.Size
import android.widget.*
import java.util.*
import com.example.procam.MainActivity.Companion.MODE_VIDEO
import com.example.procam.MainActivity.Companion.MODE_ANALOG
import com.example.procam.MainActivity.Companion.REQ_LUT

// A lente simulada pode pedir a câmera ultra-wide (olho de peixe); as demais voltam para a câmera principal
// O filme vale na aba Analógico (foto ou vídeo) e na aba Vídeo quando o botão FILME está ligado
internal fun MainActivity.filmPreviewActive() = !DeviceProfile.safeMode && (currentMode == MODE_ANALOG || (currentMode == MODE_VIDEO && filmPanel?.videoOn == true))

internal fun MainActivity.videoCropAllowed() = hdrMode == 0 && !DeviceProfile.safeMode

internal fun MainActivity.activeVideoAspect() = if (!postProfile.active && videoCropAllowed()) videoAspect else PhotoAspect.WIDE

internal fun MainActivity.videoCropActive() = !isPhotoMode() && activeVideoAspect() != PhotoAspect.WIDE

internal fun MainActivity.videoOutputSize(): Size {
    val aspect = activeVideoAspect()
    if (aspect == PhotoAspect.WIDE) return videoSize
    val alignment = if (aspect == PhotoAspect.SQUARE) 16 else 4
    val units = minOf(videoSize.width / aspect.width, videoSize.height / aspect.height)
    val aligned = (units / alignment * alignment).coerceAtLeast(alignment)
    return Size(aligned * aspect.width, aligned * aspect.height)
}

// O perfil da GPU limita apenas os formatos maiores que QHD. Abaixo disso,
// o FilmGovernor adapta o custo de renderização com base nos quadros reais.
internal fun filmRestriction(width: Int, height: Int, rate: Int, hdr: Boolean, modest: Boolean): String? {
    if (hdr) return "Desligue o HDR para usar Filme."
    val pixels = width.toLong() * height
    if (rate > 60 || pixels * rate > 3840L * 2160 * 30)
        return "Reduza a taxa ou a resolução para usar Filme."
    if (modest && pixels > 2560L * 1440)
        return "Para usar Filme, escolha até 1440p."
    return null
}

internal fun MainActivity.filmVideoBlockReason(): String? {
    if (!isVideoSizeReady) return null
    val size = videoOutputSize()
    return filmRestriction(size.width, size.height, fps, hdrMode != 0, DeviceProfile.modestGpu)
}

// Taxa de quadros do filme no vídeo (0 = sem descarte). A câmera continua no fps do app; abaixo dele o GPU descarta quadros.
internal fun MainActivity.filmDecimateFps(): Int {
    if (!filmPreviewActive()) return 0
    // foto no Analógico: a prévia do filme roda a 20 quadros/s (a GPU fraca não precisa de 30/60); a foto salva não muda
    if (isPhotoMode()) return if (fps > 20) 20 else 0
    if (filmVideoBlockReason() != null) return 0
    val t = filmPanel?.targetFps() ?: 0
    return if (t in 1 until fps) t else 0
}

// fps que o arquivo declara ao codificador
internal fun MainActivity.effRecFps(): Int = filmDecimateFps().let { if (it > 0) it else fps }

internal fun MainActivity.updateFilmFps() {
    if (isFilmReady) {
        film.fpsLimit = filmDecimateFps()
        film.nominalFps = effRecFps()   // orçamento por quadro do governador de custo
    }
}

// Mostra/esconde o visor de filme, o painel e a pílula FILME conforme o modo
internal fun MainActivity.refreshFilmUi() {
    if (!isFilmReady) return
    film.kncs=if(kncsActive) kncs else Kncs.OFF
    if (kLogReady) klog.sync()
    syncSteady()
    film.showLook = filmPreviewActive()
    film.visibility = if (kncsActive || film.showLook || steadyActive() || videoCropActive() || videoNeedsGpu() || (film.logLook != null && !klog.direct)) View.VISIBLE else View.GONE
    film.animateDust = !isPhotoMode()
    refreshFilmPanel()
    updateFilmFps()
}

internal fun MainActivity.refreshFilmPanel() {
    val open = (filmPreviewActive() || lutBrowsing) && !filmPanelCollapsed && !recording &&
        !cleanView && !sheetOpen && cameraSettings == null
    filmPanel?.show(visible = open, fpsTab = !isPhotoMode())
    arrangeCapture(open)
}

// Importar LUT (.cube) pelo seletor de arquivos do sistema
internal fun MainActivity.launchLutPicker() {
    val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE)
        type = "*/*"
    }
    try { startActivityForResult(i, REQ_LUT) } catch (e: Exception) { toast("Não encontrei um seletor de arquivos") }
}

// Aba Analógico: o obturador faz foto ou grava vídeo
internal fun MainActivity.applyFilmLensHardware(lens: FilmLens) {
    if (!filmPreviewActive() || recording) return
    val wide = wideLens()
    if (lens.ultrawide) {
        if (wide != null && curLens()?.key != wide.key) selectZoomPreset(0)
    } else if ((curLens()?.rel ?: 1f) < 0.9f) {
        selectZoomPreset(1)
    }
}
