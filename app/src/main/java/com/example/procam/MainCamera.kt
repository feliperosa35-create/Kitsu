package com.example.procam

import android.view.ViewGroup
import android.graphics.drawable.GradientDrawable
import android.content.Context
import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.hardware.camera2.*
import android.os.Build
import android.view.View
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.widget.*
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.util.*
import android.graphics.ImageFormat

// ---------- Permissões ----------
internal fun MainActivity.ensurePermissions() {
    // só a CÂMERA é obrigatória; o microfone é opcional (sem ele o vídeo sai sem som)
    val needed = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
    if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
        prepareTexture()
    } else {
        ActivityCompat.requestPermissions(this, needed, 1)
    }
}

internal fun MainActivity.prepareTexture() {
    // Também observe uma recriação da superfície quando a câmera já está aberta.
    texture.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(s: SurfaceTexture, w: Int, h: Int) {
            if (handler == null) return
            if (camera == null) openCamera()
            else if (!recording && !photoBusy && !film.cameraAttached) reconfigureCapture(true)
        }
        override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, w: Int, h: Int) {
            // o TextureView acabou de trocar o tamanho padrão do buffer pelo da view: restaura o da câmera
            textureBuffer?.let { runCatching { s.setDefaultBufferSize(it.width, it.height) } }
        }
        override fun onSurfaceTextureDestroyed(s: SurfaceTexture): Boolean {
            cancelNightPhoto?.invoke()
            return true
        }
        override fun onSurfaceTextureUpdated(s: SurfaceTexture) {}
    }
    if (texture.isAvailable && handler != null && camera == null) openCamera()
}

// ---------- Câmera ----------
internal fun MainActivity.openCamera() {
    if (!sessions.canOpen) return
    val mgr = getSystemService(Context.CAMERA_SERVICE) as CameraManager
    val usable = try {
        mgr.cameraIdList.filter {
            val f = mgr.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING)
            f == CameraCharacteristics.LENS_FACING_BACK || f == CameraCharacteristics.LENS_FACING_FRONT
        }
    } catch (e: Exception) { emptyList() }
    if (usable.isEmpty()) { localizedToast(this, "Nenhuma câmera disponível neste aparelho", Toast.LENGTH_LONG).show(); return }
    postProfile.leave()
    buildLenses(mgr)
    val lens = lenses.firstOrNull { it.key == lensKey } ?: lenses.firstOrNull { it.key == defaultLensKey } ?: lenses.first()
    lensKey = lens.key
    cameraId = lens.id
    if(isFilmReady) film.naturalLight.reset()
    lensZoom = lens.zoom
    if (postProfile.requested) { liveIso = 0; liveExpNs = 0L }
    chars = mgr.getCameraCharacteristics(cameraId)
    maxAfRegions = chars.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0
    maxAeRegions = chars.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0
    val afModes = chars.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: intArrayOf()
    afModesAvail = afModes
    flashOk = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
    if (!flashOk) torchOn = false
    // faixa de zoom da câmera aberta: razão de zoom (API 30+) ou zoom digital máximo (API 29)
    if (Build.VERSION.SDK_INT >= 30) {
        val zr = chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
        zoomMin = zr?.lower ?: 1f
        zoomMax = minOf(zr?.upper ?: 1f, 20f)
    } else {
        zoomMin = 1f
        zoomMax = minOf(chars.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f, 20f)
    }
    userZoom = userZoom.coerceIn(1f, (zoomMax / (if (lensZoom > 0f) lensZoom else 1f)).coerceAtLeast(1f))
    afAutoOk = afModes.contains(CameraMetadata.CONTROL_AF_MODE_AUTO) && maxAfRegions > 0
    val faceModes = chars.get(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES) ?: intArrayOf()
    faceMode = when {
        faceModes.contains(CameraMetadata.STATISTICS_FACE_DETECT_MODE_SIMPLE) -> CameraMetadata.STATISTICS_FACE_DETECT_MODE_SIMPLE
        faceModes.contains(CameraMetadata.STATISTICS_FACE_DETECT_MODE_FULL) -> CameraMetadata.STATISTICS_FACE_DETECT_MODE_FULL
        else -> -1
    }
    afLocked = false
    swTapLock.isEnabled = afAutoOk
    swTapLock.displayText = if (afAutoOk) "Toque trava o foco" else "Toque trava o foco — indisponível neste aparelho"
    swFace.isEnabled = faceMode >= 0
    swFace.displayText = if (faceMode >= 0) "Detectar rostos" else "Detectar rostos — indisponível nesta câmera"
    spLens.adapter = LocalizedArrayAdapter(this, R.layout.spinner_item, lenses.map { it.label })
    spLens.setSelection(lenses.indexOf(lens))

    chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)?.let { isoMin = it.lower; isoMax = it.upper }
    minFocusDist = chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
    btnPull.isEnabled = minFocusDist > 0f
    chars.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)?.let { expMin = it.lower; expMax = it.upper }
    chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)?.let { evMin = it.lower; evMax = it.upper }
    evStep = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat() ?: 0f
    sbEv.max = (evMax - evMin).coerceAtLeast(1)
    sbEv.progress = pendingEv ?: -evMin
    pendingEv = null

    val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        ?: return toast("Esta câmera não informou os formatos disponíveis.")
    val caps = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf()
    rawAvail = caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW) &&
        runCatching { map.getOutputSizes(ImageFormat.RAW_SENSOR)?.isNotEmpty() == true }.getOrDefault(false)
    if (!setupResolutionSpinner(map)) return toast("Sem resolução de vídeo nesta câmera.")
    selfie.lens()
    setupJpeg(map)
    previewSize = pickPreview(map)
    fitPreview()
    updateFlashUi()
    updateZoomPill()

    val level = chars.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)
    val levelName = when (level) {
        CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
        CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
        CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
        CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
        else -> "EXTERNAL"
    }
    val manual = caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR)
    updateFmtHint()
    tvInfo.displayText = "Hardware: $levelName | Manual sensor: $manual | RAW: $rawAvail\nVídeo: ${videoSize.width}x${videoSize.height}\n" +
        "ISO $isoMin–$isoMax | Foco mín: %.1f D".format(minFocusDist)
    val aeOff = (chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES) ?: intArrayOf())
        .contains(CameraMetadata.CONTROL_AE_MODE_OFF)
    // FULL e LEVEL_3 garantem controle manual do sensor (ISO/shutter) mesmo que a lista de capacidades não o declare
    val strongHw = level == CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_FULL || level == CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_3
    swManual.isEnabled = manual || aeOff || strongHw
    if (!swManual.isEnabled) swManual.isChecked = false
    val legacyHw = level == CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY
    nightPhotoConfig = if (selfie.classic) readNightPhotoConfig() else null
    refreshLowLight()
    if (legacyHw && !legacyToastShown) { legacyToastShown = true; toast("Câmera de nível básico (LEGACY): sem controles manuais, RAW ou empilhamento") }
    val tmModes = chars.get(CameraCharacteristics.TONEMAP_AVAILABLE_TONE_MAP_MODES) ?: intArrayOf()
    val maxPts = chars.get(CameraCharacteristics.TONEMAP_MAX_CURVE_POINTS) ?: 0
    tonemapOk = tmModes.contains(CameraMetadata.TONEMAP_MODE_CONTRAST_CURVE) && maxPts >= 16
    curvePoints = minOf(maxPts, 64)
    spProfile.isEnabled = tonemapOk && sdrNow()
    val oisModes = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION) ?: intArrayOf()
    oisOk = oisModes.contains(CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON)
    swOis.isEnabled = oisOk
    swOis.displayText = if (oisOk) "OIS para fotos" else "OIS para fotos · indisponível nesta lente"
    tvInfo.append("\nPerfil: ${DeviceProfile.describe()}")
    tvInfo.append("\nEstabilização óptica: modos ${oisModes.joinToString()} | ON suportado: $oisOk")
    val vsm = chars.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES) ?: intArrayOf()
    videoStab.lens(chars, vsm, oisOk)
    tvInfo.append("\nEstabilização eletrônica nativa (EIS): modos ${vsm.joinToString()} | ON suportado: ${vsm.contains(CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON)}")
    tvInfo.append("\nFoco: modos AF ${afModes.joinToString()} | regiões de AF: $maxAfRegions | detecção de rostos: ${faceModes.joinToString().ifEmpty { "nenhuma" }}")
    tvInfo.append("\nCurva de tom manual: $tonemapOk (pontos: $maxPts)")
    manualPost = caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING)
    tvInfo.append("\nPós-processamento manual: $manualPost")
    applyCameraSupport()
    tvInfo.append("\nTrava AE: ${support.aeLock} | trava de branco: ${support.awbLock}")
    tvInfo.append("\nEncoder HEVC: ${encoderBitrateInfo("video/hevc")}")
    tvInfo.append("\nEncoder H.264: ${encoderBitrateInfo("video/avc")}")
    hdr = HdrSupport.detect(chars, EncoderScanner.scan())
    tvInfo.append("\n" + hdr!!.report)
    setupHdrSpinner()
    if (kLogReady) refreshFilmUi()
    tvInfo.append("\nModos de ruído: ${(chars.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES) ?: intArrayOf()).joinToString()}")
    tvInfo.append("\nFaixas de fps do AE: ${(chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES) ?: emptyArray()).joinToString()}")
    tvInfo.append("\nAntibanding: ${(chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_ANTIBANDING_MODES) ?: intArrayOf()).joinToString()}")
    tvInfo.append("\nFoto (JPEG): ${jpegSize?.let { "${it.width}x${it.height}" } ?: "só no modo Foto"}")
    tvInfo.append("\nModos de nitidez: ${(chars.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES) ?: intArrayOf()).joinToString()}")
    tvInfo.append("\nAE manual permitido: $aeOff")
    if (!manual) tvInfo.append("\n⚠ Este aparelho não declara controle manual de sensor: ISO/shutter podem ser ignorados. Use a compensação EV.")
    updateEnabled()
    swManualFocus.isEnabled = minFocusDist > 0f
    if (minFocusDist <= 0f) swManualFocus.isChecked = false

    sessions.connect(mgr)
}

internal fun MainActivity.displayDegrees(): Int = when (windowManager.defaultDisplay.rotation) {
    Surface.ROTATION_90 -> 90
    Surface.ROTATION_180 -> 180
    Surface.ROTATION_270 -> 270
    else -> 0
}

// Rotação que o MediaRecorder precisa para o vídeo sair em pé
internal fun MainActivity.recordHint(): Int = jpegOrientation() // mesma regra do JPEG: traseira e frontal giram em sentidos opostos

internal fun MainActivity.fitPreview() {
    val container = findViewById<FrameLayout>(R.id.previewContainer)
    val cw = container.width
    val ch = container.height
    if (cw == 0 || ch == 0) return
    val pw = previewSize.width   // buffer da câmera (paisagem)
    val ph = previewSize.height
    val rho0 = (360 - displayDegrees()) % 360
    val displayLandscape = rho0 % 180 != 0
    // Frontal: o sistema já entrega o preview espelhado (efeito espelho). Em paisagem esse espelhamento acontece
    // no eixo do sensor, então a imagem precisaria de mais 180° para ficar em pé.
    val rho = if (isFrontCam() && displayLandscape) (rho0 + 180) % 360 else rho0
    val sourceRatio = pw.toFloat() / ph
    val framingRatio = if (isPhotoMode() && stillFormat() != FMT_RAW) {
        photoAspect.width.toFloat() / photoAspect.height
    } else if (videoCropActive()) {
        val aspect = activeVideoAspect()
        aspect.width.toFloat() / aspect.height
    } else sourceRatio
    val ar = if (displayLandscape) framingRatio else 1f / framingRatio
    var w = cw
    var h = (cw / ar).toInt()
    if (h > ch) { h = ch; w = (h * ar).toInt() }
    fun lp() = FrameLayout.LayoutParams(w, h, Gravity.CENTER)
    applyPreviewMirror()
    texture.layoutParams = lp()
    film.layoutParams = lp()
    zebraView.layoutParams = lp()
    portraitGuide.layoutParams = lp()
    peakView.layoutParams = lp()
    findViewById<View>(R.id.grid)?.layoutParams = lp()
    findViewById<View>(R.id.nouveauOverlay)?.layoutParams = lp()

    val cx = w / 2f
    val cy = h / 2f
    // O TextureView/FilmView entrega a imagem "em pé" (orientação natural do aparelho) ESTICADA para w x h.
    // Por isso a matriz parte desse retângulo (e não do buffer do sensor):
    //  1) desfaz o esticamento, devolvendo a proporção real da imagem;
    //  2) gira para a orientação atual da tela;
    //  3) amplia (center-crop) até cobrir todo o quadro w x h, sem faixas pretas nem deslocamento.
    val natW = ph.toFloat()   // imagem em pé: largura = lado curto do buffer paisagem
    val natH = pw.toFloat()
    val m = Matrix()
    m.setScale(natW / w, natH / h, cx, cy)
    if (rho != 0) m.postRotate(rho.toFloat(), cx, cy)
    val rotW = if (rho % 180 == 0) natW else natH
    val rotH = if (rho % 180 == 0) natH else natW
    val sc = maxOf(w / rotW, h / rotH)
    m.postScale(sc, sc, cx, cy)
    // tamanho da imagem inteira (sem o recorte) na tela: usado pelo toque para focar, pelo medidor e pela guia de retrato
    previewImgW = rotW * sc
    previewImgH = rotH * sc

    texture.setTransform(m)
    film.setTransform(m)
    hugPreview(container, w, h)
}

// A moldura acompanha a proporção escolhida: sem faixas escuras em volta da imagem, e os controles
// sobrepostos (zoom, intensidade, desligar filtro) ficam presos às bordas dela.
private fun MainActivity.hugPreview(container: FrameLayout, w: Int, h: Int) {
    val full = recording || cleanView
    // Em tela cheia as sobras continuam escuras; com os controles visíveis aparece o papel.
    (container.background?.mutate() as? GradientDrawable)?.setColor(if (full) 0xFF171513.toInt() else 0)
    val side = if (full) 0 else (container.width - w) / 2
    val gap = if (full) 0 else (container.height - h) / 2
    // Depois do passe de layout atual, para que o novo tamanho dos controles não seja ignorado.
    container.post {
        for (id in intArrayOf(R.id.previewReadouts, R.id.intensityRow)) {
            val row = findViewById<View>(id)
            val lp = row.layoutParams as ViewGroup.MarginLayoutParams
            val margin = dpPx(10) + side
            // Margem (e não translationY) para o toque continuar funcionando na nova posição.
            if (lp.leftMargin != margin || lp.rightMargin != margin || lp.bottomMargin != gap) {
                lp.leftMargin = margin
                lp.rightMargin = margin
                lp.bottomMargin = gap
                row.layoutParams = lp
            }
        }
        // O texto de resolução não pode invadir os botões de zoom num quadro estreito.
        val readout = findViewById<View>(R.id.videoReadout)
        val free = (container.width - 2 * side - dpPx(144)) / 2 - dpPx(5)
        val width = free.coerceIn(dpPx(48), dpPx(91))
        if (readout.layoutParams.width != width) {
            readout.layoutParams = readout.layoutParams.apply { this.width = width }
        }
        val off = findViewById<View>(R.id.btnFilmOff)
        off.translationX = -side.toFloat()
        off.translationY = gap.toFloat()
    }
}

internal fun MainActivity.wantsFilmSurface() =
    kncsActive || filmPreviewActive() || videoCropActive() || videoNeedsGpu() || steadyActive() || (film.logLook!=null && !klog.direct)

internal fun MainActivity.previewSurface(): Surface {
    if (wantsFilmSurface()) {
        // a câmera escreve no filme (OES); o shader desenha o resultado já revelado no FilmView
        film.cameraSurface(previewSize.width, previewSize.height)?.let { return it }
        require(!kncsActive) { "Visor KNCS indisponível. Desative o KNCS e tente de novo." }
        require(!steadyActive()) { "Visor do Kitsu Steady indisponível." }
        // Never feed an unprocessed surface to the K-Log preview.
        require(film.logLook==null || klog.direct) { "Entrada do visor K-Log indisponível." }
    } else if (film.cameraAttached) {
        film.releaseCamera()
    }
    val st = requireNotNull(texture.surfaceTexture) { "O visor foi fechado." }
    textureBuffer = previewSize
    st.setDefaultBufferSize(previewSize.width, previewSize.height)
    return Surface(st)
}

internal fun MainActivity.startPreview() = sessions.preview()

internal fun MainActivity.createSession(cam:CameraDevice, targets:List<Surface>,
    onRejected:(()->Unit)?=null, onReady:()->Unit) =
    sessions.recording(cam,targets,onRejected,onReady)
