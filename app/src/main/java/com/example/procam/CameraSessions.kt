package com.example.procam

import android.hardware.camera2.*
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.os.Build
import android.os.Handler

import android.view.Surface
import java.util.concurrent.Executor

/** UI owns the session state. Blocking Camera2 stream changes run on the camera handler. */
internal class CameraSessions(private val a:MainActivity) {
    private class Request(
        val camera:CameraDevice, val outputs:List<Surface>?, val rejected:(()->Unit)?,
        val ready:()->Unit
    ) { var skipHint = false }
    private val flow=SessionHandoff<CameraCaptureSession,Request>(::drain,::prepare,::discard)
    private val recovery=PreviewRecovery()
    private var waitingGl:Request?=null
    private var timer:Runnable?=null
    private var closingDevice:CameraDevice?=null
    private var opening=false
    private var resumed=false
    private var epoch=0
    private var restartTimer:Runnable?=null
    private var lastIssue:String?=null
    private val retired=mutableListOf<()->Unit>()
    val busy get()=flow.busy || opening || closingDevice!=null
    val canOpen get()=resumed && a.handler!=null && !opening && closingDevice==null &&
        a.camera==null && a.texture.isAvailable && !a.isFinishing && !a.isDestroyed
    fun resume() { resumed=true; recovery.healthy() }

    private fun log(msg:String,ex:Exception?=null) {
        lastIssue="Câmera ${a.cameraId} · $msg"

    }
    private fun cancelTimer() {
        timer?.let(a.ui::removeCallbacks)
        timer=null
    }
    private fun deadline(ms:Long,block:()->Unit) {
        cancelTimer()
        timer=Runnable(block).also { a.ui.postDelayed(it,ms) }
    }
    private fun releaseRetired() {
        val actions=retired.toList()
        retired.clear()
        actions.forEach { it() }
    }
    fun retireRaw(reader:KLogRaw) {
        reader.retire()
        if (a.session!=null || flow.busy) retired.add(reader::close) else reader.close()
    }

    fun preview() {
        val cam=a.camera ?: return
        if (!resumed || a.recording || a.detachingClip || !a.texture.isAvailable) return
        submit(Request(cam,null,null) {})
    }
    fun recording(cam:CameraDevice,outputs:List<Surface>,rejected:(()->Unit)?,ready:()->Unit) {
        if (!resumed || a.camera!==cam || !a.recording) return
        submit(Request(cam,outputs,rejected,ready))
    }
    private fun submit(request:Request) {
        a.cancelNightPhoto?.invoke()
        val active=a.session
        a.videoStab.clear()
        a.session=null
        a.currentTargets=emptyList()
        a.meterTarget=null
        val waiting=waitingGl
        flow.submit(request,active)
        // No Camera2 call is outstanding for a request still waiting on GL.
        if (waiting!=null && waitingGl===waiting) {
            waitingGl=null
            cancelTimer()
            flow.rejected(waiting) {}
        }
    }

    private fun discard(s:CameraCaptureSession) {
        val close=Runnable { try { s.close() } catch (e:Exception) { Unit } }
        if (a.handler?.post(close)!=true) close.run()
    }
    private fun drain(old:CameraCaptureSession) {
        val cam=a.camera ?: return
        deadline(3000) {
            if (flow.isClosing(old)) recover(cam,"Tempo esgotado ao parar o visor anterior.")
        }
        // onClosed só chega quando outra sessão é criada (ou a câmera fecha):
        // não dá para esperar por ele aqui. Basta parar os pedidos e seguir;
        // a nova sessão encerra a anterior.
        val stop=Runnable {
            try { old.stopRepeating() }
            catch (e:Exception) { Unit }
            a.ui.post {
                if (flow.isClosing(old)) {
                    cancelTimer()
                    flow.closed(old)
                }
            }
        }
        if (a.handler?.post(stop)!=true) stop.run()
    }
    fun filmReady() {
        val req=waitingGl
        if (req!=null) {
            waitingGl=null
            cancelTimer()
            if (flow.isStarting(req)) prepare(req)
        } else if (!busy && a.wantsFilmSurface() && !a.film.cameraAttached && !a.photoBusy) {
            preview()
        }
    }

    private fun prepare(req:Request) {
        val cam=req.camera
        if (a.camera!==cam || !resumed || (req.outputs!=null)!=a.recording) {
            flow.rejected(req) {}
            return
        }
        val worker=a.handler ?: return flow.rejected(req) {}
        try {
            val targets:List<Surface>
            val extra:List<Surface>
            if (req.outputs==null) {
                if (!a.texture.isAvailable) { flow.rejected(req) {}; return }
                if (a.wantsFilmSurface() && !a.film.isReady && !a.film.initFailed) {
                    waitingGl=req
                    deadline(5000) {
                        if (waitingGl===req) {
                            waitingGl=null
                            unavailable(req,"O visor da GPU demorou para iniciar.")
                        }
                    }
                    return
                }
                if (a.wantsFilmSurface() && a.film.logLook!=null && a.film.initFailed) {
                    unavailable(req,"A GPU recusou o visor K-Log.")
                    return
                }
                a.reconfigureCapture(false)
                targets=listOf(a.previewSurface())
                extra=if (a.isPhotoMode()) listOfNotNull(a.imageReader?.surface) else emptyList()
            } else {
                // Configure the encoder surface but send only preview requests until REC.
                if (a.film.logWriter!=null && a.klog.direct && req.outputs.size==2) {
                    targets=req.outputs.take(1)
                    extra=req.outputs.drop(1)
                } else {
                    targets=req.outputs
                    extra=emptyList()
                }
            }
            val all=targets+extra
            require(all.isNotEmpty() && all.all { it.isValid }) { "Superfície inválida" }
            val hdr=if (a.isPhotoMode()) 0L else a.activeHdrProfile()
            val hint = if (req.skipHint) null else a.videoStab.hint(req.outputs != null)
            val cb=callback(req,targets,hint != null)
            deadline(6500) {
                if (flow.isStarting(req)) recover(cam,"Tempo esgotado ao configurar as saídas.")
            }
            if (!worker.post {
                if (a.camera!==cam) return@post
                try {
                    // A sessão é criada depois de um possível novo layout do visor: reafirma o tamanho do buffer
                    // para a câmera abrir o fluxo no tamanho que o fitPreview usou (evita imagem esticada).
                    a.textureBuffer?.let { b -> a.texture.surfaceTexture?.setDefaultBufferSize(b.width, b.height) }
                    openSession(cam,all,hdr,worker,cb,hint)
                } catch (e:Exception) {
                    a.ui.post { retryHintOrReject(req,hint != null,e) }
                }
            }) rejected(req,IllegalStateException("Fila da câmera encerrada"))
        } catch (e:Exception) { rejected(req,e) }
    }

    @Suppress("DEPRECATION")
    private fun openSession(cam:CameraDevice, outputs:List<Surface>, profile:Long,
                            worker:Handler, cb:CameraCaptureSession.StateCallback,
                            hint:VideoStabilization.Hint?) {
        if (hint != null || (profile!=0L && Build.VERSION.SDK_INT>=33)) {
            val configs=outputs.map { OutputConfiguration(it).apply {
                if (profile != 0L && Build.VERSION.SDK_INT >= 33) dynamicRangeProfile=profile
            } }
            val config=SessionConfiguration(SessionConfiguration.SESSION_REGULAR,
                configs,Executor { worker.post(it) },cb)
            hint?.let { config.setSessionParameters(it.build(cam)) }
            cam.createCaptureSession(config)
        } else cam.createCaptureSession(outputs,cb,worker)
    }

    private fun retryHintOrReject(req:Request, withHint:Boolean, error:Exception?) {
        if (withHint && !req.skipHint && flow.isStarting(req) && a.camera === req.camera &&
            (error == null || error is IllegalArgumentException || error is UnsupportedOperationException)) {
            req.skipHint = true
            cancelTimer()

            prepare(req)
        } else rejected(req,error)
    }

    private fun callback(req:Request,targets:List<Surface>, withHint:Boolean)=object:CameraCaptureSession.StateCallback() {
        override fun onConfigured(s:CameraCaptureSession) {
            a.ui.post {
                if (flow.isStarting(req)) cancelTimer()
                releaseRetired()
                flow.configured(req,s) {
                    if (!resumed || a.camera!==req.camera || a.recording!=(req.outputs!=null)) {
                        discard(s)
                        return@configured
                    }
                    a.currentTargets=targets
                    a.repeatingSequence = -1
                    a.session=s
                    a.videoStab.begin(s, req.outputs != null)
                    if (req.outputs==null) {
                        DeviceProfile.markHealthy(a)
                        if (a.swPortraitMeter.isChecked) a.startAnalysis()
                    }
                    a.updateRepeating()
                    if (a.session===s) req.ready()
                }
            }
        }
        override fun onReady(s: CameraCaptureSession) {
            val stop = a.pendingClipStop ?: return
            a.ui.post {
                if (a.session === s && a.pendingClipStop === stop) stop.run()
            }
        }
        override fun onConfigureFailed(s:CameraCaptureSession) {
            a.ui.post { retryHintOrReject(req,withHint,null) }
        }
        override fun onClosed(s:CameraCaptureSession) {
            a.ui.post {
                if (flow.isClosing(s)) {
                    cancelTimer()
                    flow.closed(s)
                }
            }
        }
    }
    fun previewHealthy(s:CameraCaptureSession) {
        if (s===a.session && !a.recording) recovery.healthy()
    }

    private fun unavailable(req:Request,msg:String) {
        if (!flow.isStarting(req)) return
        cancelTimer()
        flow.rejected(req) {
            log(msg)
            if (a.film.logLook!=null) {
                a.klog.resetPreview()
                a.toast("$msg K-Log desligado.")
                preview()
            } else a.toast(msg)
        }
    }

    private fun rejected(req:Request,error:Exception?) {
        if (!flow.isStarting(req) || a.camera!==req.camera) return
        cancelTimer()
        if (error is CameraAccessException || error is IllegalStateException) {
            recover(req.camera,"Falha ao trocar a sessão.",error)
            return
        }
        flow.rejected(req) {
            log("Configuração recusada. "+error?.message.orEmpty(),error)
            val fail=req.rejected
            when {
                fail!=null -> fail()
                a.selfie.active() -> { a.selfie.rejected();preview() }
                a.recording -> { a.stopRecording(); a.toast("A câmera recusou a gravação.") }
                a.forcedActive() -> {
                    a.revertForced("a câmera recusou essa resolução/fps")
                    preview()
                }
                a.hdrMode!=0 && !a.isPhotoMode() -> {
                    a.spHdr.setSelection(0)
                    a.toast("A câmera recusou o HDR. Voltando para SDR.")
                }
                a.film.logLook!=null -> {
                    a.klog.resetPreview()
                    a.toast("A câmera recusou o visor K-Log. Voltando para o visor comum.")
                    preview()
                }
                a.lensKey!=a.defaultLensKey -> {
                    a.lensKey=a.defaultLensKey
                    a.switchLens()
                }
                else -> a.toast("Falha ao configurar o visor.")
            }
        }
    }
    fun recover(cam:CameraDevice,msg:String,error:Exception?=null) {
        if (a.camera!==cam || !resumed) return
        log(msg+" "+error?.message.orEmpty(),error)
        val decision=recovery.failed(a.film.logLook!=null)
        val wasRecording=a.recording
        if (wasRecording) a.klog.cameraFailure(lastIssue.orEmpty())
        else if (decision==PreviewRecovery.Action.REOPEN) a.klog.reduceAfterDisconnect()
        if (a.isVideoSizeReady) a.pendingRes=a.videoSize.width
        if (a.isSpFpsReady) a.pendingFps=a.selectedFps
        a.pendingHdr=a.hdrMode
        a.pendingEv=a.sbEv.progress
        disconnect(cam,decision!=PreviewRecovery.Action.STOP)
        when (decision) {
            PreviewRecovery.Action.REOPEN -> a.toast(if (wasRecording)
                "Gravação interrompida. Reabrindo a câmera." else "Reabrindo a câmera para recuperar o visor.")
            PreviewRecovery.Action.NORMAL_PREVIEW -> {
                a.klog.resetPreview()
                a.toast("K-Log desligado após falha da câmera. Recuperando o visor comum.")
            }
            PreviewRecovery.Action.STOP -> a.toast("A câmera não respondeu. Saia e volte ao Kitsu.")
        }
    }
    fun changeLens() {
        recovery.healthy()
        val cam=a.camera
        if (cam!=null) disconnect(cam,true) else if (canOpen) a.openCamera()
    }
    /** Troca o aparelho de câmera sem passar por [disconnect], que encerraria a gravação. */
    @android.annotation.SuppressLint("MissingPermission")
    fun swapWhileRecording(manager:CameraManager, id:String, opened:(CameraDevice)->Unit, failed:()->Unit) {
        val old=a.camera ?: return
        if (!resumed || opening) return
        opening=true
        val ticket=++epoch
        a.camera=null
        a.videoStab.clear()
        a.session=null
        a.currentTargets=emptyList()
        a.meterTarget=null
        cancelTimer()
        waitingGl=null
        flow.clear()
        val callback=object:CameraDevice.StateCallback() {
            override fun onOpened(c:CameraDevice) {
                if (ticket!=epoch || !resumed) { closeDevice(c); return }
                opening=false
                a.camera=c
                // A pessoa pode ter parado durante a troca: então é só reconfigurar o visor.
                if (a.recording) opened(c) else changeLens()
            }
            override fun onDisconnected(c:CameraDevice) = lost(c,"Câmera desconectada.")
            override fun onError(c:CameraDevice,e:Int) = lost(c,"Falha de câmera ($e).")
            private fun lost(c:CameraDevice,text:String) {
                if (ticket!=epoch || !resumed) { closeDevice(c); return }
                if (a.camera===c) { recover(c,text); return }
                opening=false
                closeDevice(c)
                failed()
            }
            override fun onClosed(c:CameraDevice) { closed(c) }
        }
        val task=Runnable {
            try { old.close() } catch (e:Exception) { Unit }
            a.ui.post {
                if (ticket!=epoch || !resumed) return@post
                try { manager.openCamera(id,callback,a.ui) }
                catch (e:Exception) { opening=false; failed() }
            }
        }
        if (a.handler?.post(task)!=true) task.run()
    }
    private fun disconnect(cam:CameraDevice,reopen:Boolean) {
        a.camera=null
        a.videoStab.clear()
        a.session=null
        a.currentTargets=emptyList()
        a.meterTarget=null
        cancelTimer()
        waitingGl=null
        flow.clear()
        a.cancelNightPhoto?.invoke()
        a.klog.cancelMeasurement()
        if (a.recording) a.stopRecording()
        releaseRetired()
        if (reopen && resumed) {
            closingDevice=cam
            restartTimer=Runnable { if (closingDevice===cam) closed(cam) }.also { a.ui.postDelayed(it,3500) }
        }
        closeDevice(cam)
    }
    private fun closeDevice(cam:CameraDevice) {
        val task=Runnable { try { cam.close() } catch (e:Exception) { Unit } }
        if (a.handler?.post(task)!=true) task.run()
    }
    private fun closed(cam:CameraDevice) {
        if (closingDevice!==cam) return
        restartTimer?.let(a.ui::removeCallbacks)
        restartTimer=null
        closingDevice=null
        if (a.film.cameraAttached) a.film.releaseCamera()
        if (canOpen) a.openCamera()
    }
    fun pause() {
        resumed=false
        epoch++
        opening=false
        restartTimer?.let(a.ui::removeCallbacks)
        restartTimer=null
        closingDevice=null
        a.camera?.let { disconnect(it,false) }
        if (a.recording) a.stopRecording()
    }
    @android.annotation.SuppressLint("MissingPermission")
    fun connect(manager:CameraManager) {
        if (!canOpen) return
        opening=true
        val ticket=++epoch
        val lens=a.lensKey
        try {
            manager.openCamera(a.cameraId,object:CameraDevice.StateCallback() {
                override fun onOpened(c:CameraDevice) {
                    if (ticket!=epoch || !resumed) { closeDevice(c); return }
                    opening=false
                    a.camera=c
                    if (lens!=a.lensKey) changeLens() else preview()
                }
                override fun onDisconnected(c:CameraDevice) = failed(c,"Câmera desconectada.")
                override fun onError(c:CameraDevice,e:Int) = failed(c,"Falha de câmera ($e).")
                private fun failed(c:CameraDevice,text:String) {
                    if (ticket!=epoch || !resumed || closingDevice===c) { closeDevice(c); return }
                    if (a.camera===c) { recover(c,text); return }
                    if (!opening) { closeDevice(c); return }
                    opening=false
                    if (a.lensKey!=a.defaultLensKey) {
                        a.lensKey=a.defaultLensKey
                        disconnect(c,true)
                        a.toast("Não foi possível abrir a lente. Voltando para a principal.")
                    } else {
                        closeDevice(c)
                        a.toast(text)
                    }
                }
                override fun onClosed(c:CameraDevice) { closed(c) }
            },a.ui)
        } catch (e:Exception) {
            opening=false
            log("Falha na abertura.",e)
            a.toast("Não foi possível abrir a câmera. "+e.message.orEmpty())
        }
    }
}
