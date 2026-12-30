package com.example.procam

import android.Manifest
import android.content.pm.PackageManager
import android.content.ContentValues
import android.content.ContentResolver
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.view.View
import java.util.concurrent.Executors
import android.content.pm.ActivityInfo
import android.provider.MediaStore
import java.io.FileDescriptor
import android.hardware.camera2.*
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaMetadataRetriever
import android.media.MediaFormat
import android.media.MediaRecorder
import android.os.SystemClock
import android.view.Surface
import android.widget.*
import java.text.SimpleDateFormat
import java.util.*

// Cria o arquivo em DCIM/Camera (aparece na Galeria)
internal fun MainActivity.createOutput(webm: Boolean = false): Pair<FileDescriptor, String> {
    val name = (when {
        kncsActive && klog.active -> if(kncs.log2) "KITSU_KNCS_LOG2_" else "KITSU_KNCS_LOG1_"
        kncsActive -> "KITSU_KNCS_"
        klog.active -> "KITSU_KLOG8_"
        else -> "FOXYCAM_"
    }) +
        SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date()) + if (webm) ".webm" else ".mp4"
    val values = ContentValues().apply {
        put(MediaStore.Video.Media.DISPLAY_NAME, name)
        put(MediaStore.Video.Media.MIME_TYPE, if (webm) "video/webm" else "video/mp4")
        put(MediaStore.Video.Media.RELATIVE_PATH, "DCIM/Camera")
        put(MediaStore.Video.Media.IS_PENDING, 1)
    }
    val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)!!
    outUri = uri
    val pfd = contentResolver.openFileDescriptor(uri, "rw")!!
    outPfd = pfd
    return Pair(pfd.fileDescriptor, name)
}

// A fila mantém os recursos do clipe até o fechamento, mesmo se a tela for destruída.
internal val clipFinalizer = Executors.newSingleThreadExecutor { task ->
    Thread(task, "Kitsu-SalvarVideo")
}

private class ClipOutput(val uri: Uri?, val descriptor: ParcelFileDescriptor?) {
    fun finish(resolver: ContentResolver, valid: Boolean): Boolean {
        runCatching { descriptor?.close() }
        val target = uri ?: return false
        return try {
            if (valid) {
                val values = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
                resolver.update(target, values, null, null) > 0
            } else {
                resolver.delete(target, null, null)
                false
            }
        } catch (_: Exception) { false }
    }
}

private fun MainActivity.takeOutput(): ClipOutput {
    val output = ClipOutput(outUri, outPfd)
    outUri = null
    outPfd = null
    return output
}

private fun MainActivity.discardOutput() {
    val output = takeOutput()
    val resolver = applicationContext.contentResolver
    clipFinalizer.execute { output.finish(resolver, false) }
}

internal fun MainActivity.usesAdvancedRecorder() = adv.enabled || hdrMode != 0 || spCodec.selectedItemPosition >= 2 || (kLogReady && klog.active)

// Usa o estado térmico público do sistema. O telefone continua responsável pelos limites físicos.
internal fun MainActivity.thermalStatus() = runCatching {
    getSystemService(android.os.PowerManager::class.java)?.currentThermalStatus ?: 0
}.getOrDefault(0)
internal fun MainActivity.thermalSevere() = thermalStatus() >= android.os.PowerManager.THERMAL_STATUS_SEVERE
internal fun MainActivity.thermalCritical() = thermalStatus() >= android.os.PowerManager.THERMAL_STATUS_CRITICAL

internal fun MainActivity.startRecording() {
    if (recording || clipSaving || isPhotoMode() || !isVideoSizeReady) return
    if (thermalSevere())
        return toast("Aparelho quente. Aguarde esfriar antes de gravar.")
    if (session==null || sessions.busy || camera==null) return toast("Aguarde o visor da câmera.")
    if (calibration.running) return toast("Aguarde o fim da calibração.")
    if (!postProfile.ready()) return
    syncVideoSelection()
    updateFilmFps()
    val steady = steadyActive()
    if (steady && (!film.isReady || !film.cameraAttached || film.steady.failed))
        return toast("Visor do Kitsu Steady indisponível. Aguarde ou desligue a estabilização.")
    if(kncsActive && (!film.cameraAttached || !film.isReady || film.kncs!=kncs))
        return toast("Aguarde o visor KNCS antes de gravar.")
    val filmOn = filmPreviewActive()
    val filmBlock = if (filmOn) filmVideoBlockReason() else null
    val look = if (filmOn) film.params else null
    val needsLut = look != null && look.intensity > 0f &&
        (look.grade != null || look.pendingRecipe != null || look.lut != null)
    if (filmBlock != null) {
        val size = videoOutputSize()
        return toast("${size.width}×${size.height} · $fps fps. $filmBlock")
    }
    if (needsLut && (look?.lut == null || look.pendingRecipe != null)) {
        return toast("Aguarde a aplicação do LUT e toque em gravar novamente.")
    }
    val size = videoOutputSize()
    if (!klog.canRecord(size)) return
    val logActive = klog.active
    if ((videoCropActive() || videoNeedsGpu()) && !encoderOk(codecMime(spCodec.selectedItemPosition), size.width, size.height, effRecFps())) {
        toast("O codificador não aceita a resolução e o FPS atuais passando pela GPU")
        return
    }
    val micOk = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    if (!micOk) toast("Sem permissão do microfone: gravando sem áudio")
    audioMeter?.stop(); audioMeter = null // libera o microfone do medidor antes de gravar
    ui.removeCallbacks(meterRunnable)
    val cam = camera ?: return
    val (fd, fileName) = try { createOutput(codecMime(spCodec.selectedItemPosition) == EncoderScanner.VP9) } catch (e: Exception) {
        discardOutput()
        localizedToast(this, "Erro ao criar arquivo: ${e.message}", Toast.LENGTH_LONG).show(); return
    }

    var mr: MediaRecorder? = null
    var advR: AdvancedRecorder? = null
    var targetRate=bitrate
    var target: Surface? = null
    // Quando os quadros passam pela GPU (Steady, filtro de filme, recorte), o MediaRecorder recebe carimbos de tempo
    // gerados por nós e os alinha ao áudio com um relógio interno que muda de versão do Android / aparelho: em
    // alguns sai um MP4 de duração absurda que não toca. O MediaCodec + MediaMuxer controla os carimbos por conta
    // própria (cada trilha começa em zero), então é o caminho usado sempre que a GPU está no meio.
    val glPath = kncsActive || videoCropActive() || videoNeedsGpu() || steady || filmOn
    // A inversão é feita na imagem (não nos carimbos do filme). Com o aparelho deitado, o eixo é o outro.
    recordOrientation = deviceOri
    recordStartHint = recordHint()
    cameraFlipped = false
    film.turnOutput = false
    val turned = (recordHint() - (chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90) + 360) % 180 != 0
    film.mirrorFile = if (!videoMirrorActive()) 0 else if (turned) 2 else 1
    if (usesAdvancedRecorder() || glPath) {
        // caminho avançado (HDR e os codecs extras AV1/VP9/APV sempre usam o MediaCodec): câmera -> Surface do MediaCodec -> MediaMuxer (MP4)
        val inp = advInputs()
        val cfg = if (usesAdvancedRecorder()) {
            val base=adv.buildConfig(inp)
            if (logActive) base.forLog(adv.enabled) else base
        } else EncConfig(
            mime = codecMime(spCodec.selectedItemPosition), encoderName = null,
            width = size.width, height = size.height, fps = effRecFps(), bitrate = bitrate,
            bitrateMode = MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR, quality = 0,
            iFrameSec = 1f, bFrames = 0, profile = null, lowLatency = false,
            fullRange = false, bt709 = true, audio = micOk, audioUnprocessed = false,
            orientationHint = recordHint(), hdr = 0)
        targetRate=cfg.bitrate
        val r = AdvancedRecorder(cfg, fd, inp.realtimeTs)
        try {
            r.prepare()
            advR = r
            target = r.surface
        } catch (e: Exception) {
            r.release()
            if (forcedActive()) revertForced("o codificador recusou ${videoSize.width}x${videoSize.height} a $fps fps")
            localizedToast(this, "Codificador avançado falhou: ${e.message}", Toast.LENGTH_LONG).show()
            discardOutput(); return
        }
    } else {
        val m = MediaRecorder()
        try {
            if (micOk) m.setAudioSource(AudioTools.source)
            m.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            m.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            m.setOutputFile(fd)
            m.setVideoEncodingBitRate(bitrate)
            m.setVideoFrameRate(effRecFps())
            m.setVideoSize(size.width, size.height)
            m.setVideoEncoder(if (spCodec.selectedItemPosition == 0)
                MediaRecorder.VideoEncoder.HEVC else MediaRecorder.VideoEncoder.H264)
            if (micOk) {
                m.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                m.setAudioEncodingBitRate(AudioTools.bitrate)
                m.setAudioSamplingRate(AudioTools.sampleRate)
                m.setAudioChannels(AudioTools.channels)
                AudioTools.preferredDevice?.let { m.setPreferredDevice(it) }
            }
            m.setOrientationHint(recordHint())
            m.prepare()
            mr = m
            target = m.surface
        } catch (e: Exception) {
            if (forcedActive()) revertForced("o gravador recusou ${videoSize.width}x${videoSize.height} a $fps fps")
            localizedToast(this, "Erro no recorder: ${e.message}", Toast.LENGTH_LONG).show()
            m.release(); discardOutput(); return
        }
    }
    val targetSurface = target ?: run { discardOutput(); return }
    val crop = videoCropActive()
    film.showLook = filmOn
    var filmSurface: Surface? = null
    if (logActive) film.logWriter=KLogWriter()
    if (kncsActive || crop || videoNeedsGpu() || steady || film.showLook || (logActive && !klog.direct)) {
        filmSurface = film.cameraSurface(videoSize.width, videoSize.height)
        if (filmSurface == null || !film.attachEncoder(targetSurface, size.width, size.height)) {
            // Se o filtro foi escolhido, não trocar para a câmera direta no meio do REC.
            film.logWriter = null
            advR?.release()
            mr?.release()
            discardOutput()
            refreshFilmUi()
            startPreview()
            refreshAudioMeter()
            toast(when {
                logActive -> "Não foi possível ligar o perfil ao gravador."
                steady -> "A GPU não conseguiu conectar o Kitsu Steady ao gravador."
                kncsActive -> "O gravador não recebeu a imagem KNCS."
                needsLut -> "A gravação não iniciou. O gravador não recebeu o LUT."
                filmOn -> "O filtro ainda não está pronto. Toque em gravar novamente."
                else -> "Não foi possível gravar nessa proporção."
            })
            return
        }
    }
    recorder = mr
    advRec = advR
    recordedSize = size
    liveRecordingSample = null
    autoEvBeforeManual = null
    recording = true
    requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    recFps = effRecFps()
    recBitrate = targetRate
    recCodec = codecLabel(spCodec.selectedItemPosition)
    // bitrate/codec/fps e o módulo avançado ficam fixos durante a gravação
    listOf(sbBitrate, spCodec, spFps, spRes, spLens, spForceRes, spForceFps).forEach { it.isEnabled = false }
    swMoreCodecs.isEnabled = false
    adv.setControlsEnabled(false)
    // as abas somem: ficam o painel ao vivo, o botão de gravar e os botões flutuantes de exposição.
    // O estado da trava não muda: se você travou antes de gravar, continua travado.
    previewRateSuffix = ""
    tvRecTimer.displayText = "00:00"
    setRecordingUi(true)

    val mrFinal = mr
    val advFinal = advR
    val begin: () -> Unit = begin@{
        if (!recording || recorder !== mrFinal || advRec !== advFinal) return@begin
        recStartElapsedNs = SystemClock.elapsedRealtimeNanos()
        afScans = 0
        try {
            if (advFinal != null) advFinal.start() else mrFinal!!.start()
        } catch (e: Exception) {
            runOnUiThread {
                if (forcedActive()) revertForced("o encoder não iniciou com a configuração forçada")
                localizedToast(this, "Falha ao iniciar (bitrate alto demais para o encoder?): ${e.message}", Toast.LENGTH_LONG).show()
                stopRecording()
            }
            return@begin
        }
        runOnUiThread {
            if (!recording || recorder !== mrFinal || advRec !== advFinal) return@runOnUiThread
            film.rates.begin(SystemClock.elapsedRealtimeNanos(), film.encoderAttached, advFinal?.frames)
            shutterRecording = true
            refreshFloat()
            updateShutterIcon()
            tvRecTimer.displayText = klog.timer + "00:00"
            if (forcedFps > 0) startFpsProbe(true) // confere o fps real nos primeiros segundos
            localizedToast(this, if (logActive) klog.timer + "Gravando" else fileName, Toast.LENGTH_SHORT).show()
            ui.removeCallbacks(liveRunnable); ui.post(liveRunnable)
        }
    }
    val fs = filmSurface
    if (logActive && klog.direct) klog.start(cam,currentTargets.first(),size,begin,targetSurface)
    else if (logActive && fs != null) klog.start(cam,fs,size,begin)
    else if (fs != null) createSession(cam, listOf(fs), onReady=begin)
    else createSession(cam, listOf(previewSurface(), targetSurface), onReady=begin)
}

private fun MainActivity.showSavingClip() {
    pullAnimator?.cancel()
    closeFloat()
    refreshFloat()
    ui.removeCallbacks(liveRunnable)
    ui.removeCallbacks(meterRunnable)
    tvLive.visibility = View.GONE
    tvRecTimer.displayText = "Salvando…"
    btnRec.isEnabled = false
    btnRec.alpha = 0.5f
    btnRec.displayDescription = "Salvando vídeo"
}

// Camera2 pode notificar o fim da sequência antes de onReady. Só aceitamos
// a última sequência da sessão ativa e o mesmo pedido de parada.
internal fun MainActivity.finishStoppedSequence(source: CameraCaptureSession, sequence: Int) {
    val stop = pendingClipStop ?: return
    if (source !== session || sequence != repeatingSequence) return
    ui.post {
        if (source === session && sequence == repeatingSequence && pendingClipStop === stop)
            stop.run()
    }
}

internal fun MainActivity.requestClipStop() {
    if (!recording || pendingClipStop != null || clipSaving) return
    val active = session
    if (!shutterRecording || active == null) return stopRecording()
    val stop = object : Runnable {
        override fun run() {
            if (pendingClipStop === this) stopRecording()
        }
    }
    pendingClipStop = stop
    showSavingClip()
    // O prazo só protege contra drivers que omitem as duas notificações.
    ui.postDelayed(stop, 1200L)
    val posted = handler?.post {
        if (session === active && pendingClipStop === stop) {
            try { active.stopRepeating() }
            catch (_: Exception) { ui.post(stop) }
        }
    }
    if (posted != true) stop.run()
}

// Em alguns aparelhos stop() falha mesmo após o contêiner ter sido fechado.
// Antes de excluir, procure uma amostra de vídeo, sem consultar a duração.
private fun hasVideoSample(fd: FileDescriptor): Boolean {
    val reader = MediaExtractor()
    return try {
        reader.setDataSource(fd)
        (0 until reader.trackCount).any { i ->
            if (reader.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("video/") != true) false
            else {
                reader.selectTrack(i)
                val found = reader.sampleTrackIndex == i && reader.sampleSize > 0
                reader.unselectTrack(i)
                found
            }
        }
    } catch (_: Exception) { false }
    finally { reader.release() }
}

/** Optional read-only diagnostics after MediaStore publication. File validity and
 * the ability to start a new recording never depend on these measurements. */
private fun ContentResolver.savedClipRate(uri: Uri): ClipRate? {
    val pfd = openFileDescriptor(uri,"r") ?: return null
    return ParcelFileDescriptor.AutoCloseInputStream(pfd).use { stream ->
        val indexed = runCatching { ClipIndex(stream.channel).read() }.getOrNull()
        if (indexed != null) return@use indexed
        // WebM and containers without an ordinary MP4 sample table.
        val meta = MediaMetadataRetriever()
        val count = try {
            meta.setDataSource(stream.fd)
            meta.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toLongOrNull()
        } finally { meta.release() }
        if (count == null) return@use null
        val reader = MediaExtractor()
        try {
            reader.setDataSource(stream.fd)
            for (i in 0 until reader.trackCount) {
                val track = reader.getTrackFormat(i)
                if (track.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true &&
                    track.containsKey(MediaFormat.KEY_DURATION)) {
                    return@use ClipRate.fromTrack(count,1_000_000L,track.getLong(MediaFormat.KEY_DURATION))
                }
            }
            null
        } finally { reader.release() }
    }
}

private fun MainActivity.reportSavedClip(uri: Uri, message: String, report: String) {
    val ended = recEndElapsedNs
    val requested = recFps
    val resolver = applicationContext.contentResolver
    ioExec.trySubmit {
        val info = runCatching { resolver.savedClipRate(uri) }.getOrNull()
        ui.post {
            if (isDestroyed || isFinishing || ended != recEndElapsedNs || recording) return@post
            val fileText = if (info == null) uiText("FPS do arquivo indisponível") else
                uiText("Arquivo %.1f fps · %d quadros".format(info.fps,info.frames))
            tvLast.displayText = report + "\n" + fileText + "\n" + uiText("FPS pedido $requested")
            if (steadyResumed) localizedToast(this,
                if (info == null) message else uiText("Vídeo salvo · %.1f fps".format(info.fps)),
                Toast.LENGTH_LONG).show()
        }
    }
}

private data class ClipResult(
    val saved: Boolean, val size: Long, val description: String, val message: String
)

// Executado na fila de salvamento. Não acessa os controles nem os campos do próximo REC.
private fun closeClip(
    resolver: ContentResolver, output: ClipOutput, standard: MediaRecorder?,
    advanced: AdvancedRecorder?, preparing: Boolean, bitrate: Int,
    log: Boolean, inspectSamples: Boolean
): ClipResult {
    var valid = false
    if (preparing) {
        runCatching { advanced?.release() }
        runCatching { standard?.release() }
    } else if (advanced != null) {
        valid = try { advanced.stop() } catch (_: Exception) {
            runCatching { advanced.release() }
            false
        }
    } else {
        valid = try { checkNotNull(standard).stop(); true } catch (_: Exception) {
            false
        } finally { runCatching { standard?.release() } }
    }
    val size = runCatching { output.descriptor?.statSize ?: 0L }.getOrDefault(0L)
    if (!preparing && (!valid || size <= 0L || inspectSamples)) {
        valid = runCatching { output.descriptor?.fileDescriptor?.let(::hasVideoSample) == true }.getOrDefault(false)
    }
    val saved = output.finish(resolver, valid)
    val details = if (advanced == null || preparing) "" else runCatching {
        "\n" + advanced.summary(bitrate) + if (log) "\n" + advanced.rangeText else ""
    }.getOrDefault("")
    val message = when {
        saved -> "Salvo em DCIM/Camera (Galeria)"
        preparing -> "A gravação ainda não tinha iniciado."
        valid -> "Não foi possível publicar o vídeo na galeria."
        advanced != null && advanced.frames == 0L -> "O codificador não recebeu quadros de vídeo."
        else -> "Não foi possível finalizar um arquivo de vídeo válido."
    }
    return ClipResult(saved, size, details, message)
}

internal fun MainActivity.stopRecording() {
    if (!recording || clipSaving) return
    clipSaving = true
    detachingClip = true
    val stopRequested = pendingClipStop != null
    pendingClipStop?.let(ui::removeCallbacks)
    pendingClipStop = null
    showSavingClip()
    val preparing = !shutterRecording
    val writer = film.logWriter
    val direct = klog.direct
    val active = session
    recording = false
    shutterRecording = false
    val measurements = if (preparing) "" else
        film.clipMeasurements(SystemClock.elapsedRealtimeNanos(),advRec?.frames)
    film.rates.end()
    previewRateSuffix = ""
    liveRecordingSample = null
    autoEvBeforeManual = null
    recEndElapsedNs = SystemClock.elapsedRealtimeNanos()
    val stabilization = if (preparing) "" else videoStab.finish()
    val logSummary = klog.stop()
    val standard = recorder
    val advanced = advRec
    recorder = null
    advRec = null
    val output = takeOutput()
    val resolver = applicationContext.contentResolver
    val rate = recBitrate
    val renderer = film

    clipFinalizer.execute {
        // Também cobre cancelamento, perda da câmera e falha ao iniciar.
        if (!stopRequested) try { active?.stopRepeating() } catch (_: Exception) {}
        try { renderer.detachEncoder() } catch (_: Exception) {}
        renderer.logWriter = null
        // O visor pode voltar enquanto o encoder fecha áudio, vídeo e contêiner.
        ui.post {
            detachingClip = false
            if (!isDestroyed && !isFinishing && steadyResumed) startPreview()
        }
        val result = closeClip(resolver, output, standard, advanced, preparing, rate,
            writer != null, writer != null && !direct && writer.frames == 0)
        ui.post {
            clipSaving = false
            if (isDestroyed || isFinishing) return@post
            val report = if (preparing) "Preparação do vídeo cancelada" else
                "Última gravação" + bitrateReport(result.saved, result.size) +
                    result.description + logSummary + stabilization + measurements
            tvLast.displayText = report
            listOf(sbBitrate, spCodec, spFps, spRes, spLens, spForceRes, spForceFps).forEach { it.isEnabled = true }
            swMoreCodecs.isEnabled = moreCodecsAvailable
            adv.setControlsEnabled(true)
            pendingRevert?.let { revertForced(it); pendingRevert = null }
            btnRec.alpha = 1f
            btnRec.isEnabled = true
            setRecordingUi(false)
            if (result.saved && output.uri != null) {
                reportSavedClip(output.uri, result.message, report)
                if (steadyResumed) setGalleryThumb(output.uri)
            } else if (steadyResumed) {
                localizedToast(this, result.message, Toast.LENGTH_LONG).show()
            }
        }
    }
}
