package com.example.procam

import android.os.Build
import android.hardware.camera2.*
import android.hardware.camera2.params.TonemapCurve
import android.os.Bundle
import android.os.SystemClock
import android.util.Size
import android.view.Surface
import android.view.View
import android.widget.*
import kotlin.math.*

internal class KLogController(private val a: MainActivity) {
    private val selector = a.findViewById<Spinner>(R.id.spKLog)
    private val note = a.findViewById<TextView>(R.id.tvKLog)
    private val sample = a.findViewById<View>(R.id.kLogGray)
    private val reset = a.findViewById<View>(R.id.kLogReset)
    private val prefs = a.getSharedPreferences("klog-v1",0)
    private var choice = 0
    private val reserve=a.findViewById<Switch>(R.id.kLogReserve)
    private val profile=a.findViewById<Button>(R.id.kLogProfile)
    private val meter=a.findViewById<Button>(R.id.kLogMeter)
    @Volatile private var calibration:KLogCalibration?=null
    val busy get()=calibration!=null
    private val lens get()=a.cameraId+"|"+a.lensKey
    private val ceilings=mutableMapOf<String,Int>()
    private val profileName get()=if(a.kncsActive) a.kncs.logName+" · KNCS" else "K-Log"
    private val points get()=if (!a.isCharsReady) 0 else KLogPolicy.points(a.tonemapOk,
        a.chars.get(CameraCharacteristics.TONEMAP_MAX_CURVE_POINTS) ?: 0,minOf(ceilings[lens] ?: 64,if(choice==2) 32 else 64))
    val selected get() = choice != 0
    val rawSelected get() = active && choice==3
    val direct get()=active && !a.kncsActive && !a.steadyActive() && (choice==1 || choice==2) && points>0 && !a.videoCropActive() && !a.videoNeedsGpu()
    @Volatile private var directFile=false
    private var details=""
    @Volatile private var hybridCheck:((Boolean)->Unit)?=null
    @Volatile private var rawError:((String)->Unit)?=null
    private val key get()=listOf("v11",Build.MANUFACTURER,Build.MODEL,Build.FINGERPRINT,
        a.cameraId,a.lensKey,points,if(a.isVideoSizeReady) a.videoSize else "-",a.fps).joinToString("|")
    private var changingReserve=false
    private fun loadReserve() {
        changingReserve=true
        reserve.displayText="Exposição automática · reservar 1 EV nas altas luzes"
        reserve.isChecked=prefs.getBoolean("reserve",true)
        changingReserve=false
    }
    fun ev(value:Int):Int {
        if (!reserve.isChecked) return value
        return KLog.reserve(value,a.evStep,a.evMin,a.evMax)
    }
    fun cancelMeasurement() { calibration?.cancel() }

    fun resetPreview() {
        if (a.recording) return
        cancelMeasurement()
        choice=0
        selector.setSelection(0)
        if (a.isCharsReady && a.isVideoSizeReady) a.rebuildFps()
        a.refreshFilmUi()
    }

    fun reduceAfterDisconnect() {
        if (direct && points>32) ceilings[lens]=32
    }

    fun cameraFailure(reason:String) {
        if (a.film.logWriter?.raw!=true) return
        val out=a.recordedSize ?: return
        KLogHistory(a,out).rejected(reason)
    }

    private fun releaseRaw() {
        val previous=raw ?: return
        raw=null
        a.sessions.retireRaw(previous)
    }

    private var curve: TonemapCurve? = null
    @Volatile var raw: KLogRaw? = null
        private set
    private var timeout: Runnable? = null
    private var watchdog: Runnable? = null
    private var label = ""
    private var mismatches = 0
    val active get() = choice != 0 && !a.isPhotoMode() && !a.filmPreviewActive() &&
        a.hdrMode == 0 && !DeviceProfile.safeMode
    val timer get() = if (a.film.logWriter != null) "$label · " else ""
    fun save(out:Bundle) = out.putInt("klogChoice",choice)

    fun leaveForFilm() {
        if (choice == 0) return
        choice = 0
        selector.setSelection(0)
    }

    fun setup(saved: Bundle?) {
        choice = if (DeviceProfile.safeMode) 0 else (saved?.getInt("klogChoice") ?: 0).takeIf { it in 0..4 } ?: 0
        selector.adapter = LocalizedArrayAdapter(a,R.layout.spinner_item,listOf(
            "Desligado", "Híbrido · automático", "Híbrido · leve", "Somente RAW · experimental", "Híbrido · GPU avançado"))
        selector.setSelection(choice)
        selector.onItemSelectedListener = a.onPick { pos ->
            if (pos != 0 && (a.postProfile.active || a.calibration.running)) {
                selector.setSelection(choice)
                a.toast("K-Log indisponível durante o Perfil Pós ou a calibração.")
                return@onPick
            }
            if (choice != pos && !a.recording) {
                val was = active
                val oldSurface=a.wantsFilmSurface()
                val switching = pos != 0 && (a.isPhotoMode() || a.filmPreviewActive())
                choice = pos
                loadReserve()
                if (pos != 0 && (switching || a.lutBrowsing)) a.disableAnalog(toVideo = true, keepSheet = true)
                if (active!=was && a.isCharsReady && a.isVideoSizeReady) a.rebuildFps()
                a.refreshFilmUi()
                if (!switching && a.isCharsReady && a.camera!=null) {
                    if (oldSurface!=a.wantsFilmSurface()) a.reconfigureCapture(true)
                    else a.updateRepeating()
                }
                if (choice != 0 && !active) a.toast(note.text.toString())
            }
        }
        loadReserve()
        reserve.setOnCheckedChangeListener { _,v ->
            if (changingReserve) return@setOnCheckedChangeListener
            prefs.edit().putBoolean("reserve",v).apply()
            a.updateLabels()
            a.updateRepeating()
        }
        sample.setOnClickListener { measure(false) }
        meter.setOnClickListener { measure(false,readOnly=true) }
        profile.setOnClickListener {
            if (calibration!=null) cancelMeasurement() else measure(true)
        }
        reset.setOnClickListener {
            if (!a.recording && a.isCharsReady) {
                prefs.edit().remove(key).remove("linear."+key).remove("response."+key).apply()
                sync()
                a.toast("Cinza e resposta desta configuração zerados.")
            }
        }
        a.refreshFilmUi()
    }

    fun sync() {
        val use = active
        val enabled = use && a.isCharsReady
        val job=calibration
        if (job!=null) {
            if (!enabled || key!=job.key || a.swMonLut.isChecked) job.cancel()
            return
        }
        val gain = if (enabled && !direct) {
            val id=key
            if (prefs.contains("linear."+id))
                prefs.getFloat("linear."+id,1f).toDouble().takeIf { KLog.safeGain(it) } ?: 1.0
            else KLog.linearFromLegacy(prefs.getFloat(id,1f).toDouble())
        } else 1.0
        val response = if (enabled && !direct) KResponse.parse(prefs.getString("response."+key,null)) else null
        val current = a.film.logLook
        if (!enabled) {
            a.film.logLook=null
            curve=null
        } else if (current==null || current.points!=points || current.gain!=gain || current.monitor!=a.swMonLut.isChecked || current.response!=response || current.color!=a.film.kncs) {
            val look=KLogLook(points,gain,a.swMonLut.isChecked,response,color=a.film.kncs)
            curve=look.curve?.let { TonemapCurve(it,it,it) }
            a.film.logLook=look
        }
        selector.isEnabled=!a.recording && !DeviceProfile.safeMode && !busy
        val editable=enabled && !a.recording && !busy
        a.swMonLut.isEnabled=!direct && !a.recording
        sample.isEnabled=editable && !direct
        reset.isEnabled=sample.isEnabled && (gain!=1.0 || response!=null)
        profile.isEnabled=sample.isEnabled
        meter.isEnabled=sample.isEnabled
        reserve.isEnabled=editable && a.evMin<a.evMax && a.evStep>0
        for (v in listOf(profile,reserve,meter)) v.visibility=if (use) View.VISIBLE else View.GONE
        for(v in listOf(sample,reset,meter,profile)) {
            v.visibility=if(use) View.VISIBLE else View.GONE
        }
        profile.displayText="Medir resposta da lente · 5 exposições"
        if (a.isCharsReady) a.updateLabels()
        a.spProfile.isEnabled=a.tonemapOk && a.sdrNow() && !use
        a.applyMonitorLut()
        note.displayText=when {
            DeviceProfile.safeMode -> "K-Log pausado no modo seguro."
            choice==0 -> "Para editar depois. O MP4 recebe K-Log em 8 bits. O híbrido funciona sem RAW."
            a.isPhotoMode() -> "$profileName em espera. Selecione Vídeo."
            a.hdrMode!=0 -> "$profileName em espera. Selecione SDR."
            a.filmPreviewActive() -> "$profileName em espera. Desligue o Analógico."
            !enabled -> "Aguardando a câmera."
            else -> {
                val input=if (points>0) "ISP · $points pontos" else "SDR aproximado"
                val route=when {
                    direct -> "ISP direto · para calibrar, selecione GPU avançado"
                    choice==3 -> "Exige RAW contínuo a 1×"
                    else -> "Híbrido GPU"
                }
                val measured=if (response==null) "nominal" else "medido"
                "$profileName · $route · visor $input · híbrido $measured · cinza ×%.2f\n".format(gain) +
                    "SDR até 1080p/30. No manual, ajuste ISO ou obturador até o cartão de 18% atingir 42% no visor K-Log. Confira o RAW no clipe."
            }
        }
    }

    fun apply(b: CaptureRequest.Builder) {
        raw?.configure(b)
        calibration?.apply(b)
        curve?.let {
            b.set(CaptureRequest.TONEMAP_MODE, CameraMetadata.TONEMAP_MODE_CONTRAST_CURVE)
            b.set(CaptureRequest.TONEMAP_CURVE,it)
        }
    }

    // Never replace a curve in an armed file. Limits are independent per camera/lens.
    private fun lowerCurve():Boolean {
        val current=a.film.logLook?.points ?: return false
        if (current<=0 || calibration!=null || a.film.logWriter?.armed==true) return false
        val previous=direct
        if (previous && a.recording && current<=16) return false
        ceilings[lens]=KLogPolicy.lower(current)
        if (previous && !direct) {
            a.refreshFilmUi()
            a.reconfigureCapture(true)
            return true
        }
        sync()
        a.updateRepeating()
        return true
    }

    fun requestFailed(session:CameraCaptureSession) {
        val fail=rawError
        val check=hybridCheck
        val look=a.film.logLook
        a.ui.post {
            if (a.session!==session || look!==a.film.logLook || !active) return@post
            if (!a.recording) lowerCurve()
            else if (a.film.logWriter?.armed==false) {
                if (fail!=null && fail===rawError) fail("O driver recusou os parâmetros RAW.")
                else if (check!=null && check===hybridCheck && !lowerCurve()) check(false)
            }
        }
    }

    fun onRecordResult(s:CameraCaptureSession,req:CaptureRequest,r:TotalCaptureResult) {
        val stream=raw
        if (stream!=null) { stream.result(r); return }
        val check=hybridCheck ?: return
        val look=a.film.logLook ?: return
        val manual=CameraMetadata.TONEMAP_MODE_CONTRAST_CURVE
        val asked=req.get(CaptureRequest.TONEMAP_MODE)==manual
        if (asked!=(look.points>0)) return
        if (asked && req.get(CaptureRequest.TONEMAP_CURVE)?.getPointCount(0)?.let { it!=look.points }==true) return
        val actual=r.get(CaptureResult.TONEMAP_MODE)
        val accepted=!asked || actual==manual || (actual==null && !directFile)
        a.ui.post {
            if (s===a.session && check===hybridCheck && look===a.film.logLook) check(accepted)
        }
    }

    fun checkPreview(session:CameraCaptureSession, req:CaptureRequest, result:TotalCaptureResult) {
        calibration?.result(req,result)
        val manual=CameraMetadata.TONEMAP_MODE_CONTRAST_CURVE
        val current=a.film.logLook ?: return
        val actual=result.get(CaptureResult.TONEMAP_MODE)
        if (req.get(CaptureRequest.TONEMAP_MODE)!=manual || actual==null || actual==manual ||
            req.get(CaptureRequest.TONEMAP_CURVE)?.getPointCount(0)?.let { it!=current.points }==true) {
            mismatches=0
            return
        }
        if (++mismatches<3) return
        mismatches=0
        a.ui.post {
            if (a.session===session && !a.recording && active && a.film.logLook===current && lowerCurve()) {
                a.toast(if (points>0) "Ajustando a curva para $points pontos." else "Usando SDR aproximado nesta lente.")
            }
        }
    }

    private fun measure(sweep:Boolean,readOnly:Boolean=false) {
        if (busy || a.recording) return
        sync()
        val look=a.film.logLook ?: return
        if (a.session==null || !a.film.cameraAttached || a.film.logFailed) return a.toast("Aguarde o visor K-Log.")
        if (look.monitor) return a.toast("Desligue a correção da prévia antes de medir.")
        val id=key
        val job=KLogCalibration(a,id,sweep,readOnly,{ note.displayText=it }) { gain,response,msg ->
            calibration=null
            if (gain!=null && active && id==key) {
                val update=prefs.edit().putFloat("linear."+id,gain.toFloat()).remove(id)
                if (response!=null) update.putString("response."+id,response.serialize())
                update.apply()
            }
            sync()
            a.updateRepeating()
            if (readOnly && active && id==key) note.displayText=msg
            a.toast(msg)
        }
        calibration=job
        if (!readOnly) a.film.logLook=look.copy(gain=1.0,response=if (sweep) null else look.response)
        for (v in listOf(selector,reset,sample,reserve,meter)) v.isEnabled=false
        profile.displayText="Cancelar medição"
        job.begin()
    }

    fun canRecord(out:Size): Boolean {
        if (busy) { a.toast("Aguarde a medição do K-Log."); return false }
        if (!active) {
            if (choice!=0) a.toast("$profileName em espera. Desligue o Analógico e o HDR ou desative o K-Log.")
            return choice==0
        }
        sync()
        val problem=when {
            a.fps>30 || out.width.toLong()*out.height>2_100_000 || a.videoSize.width>1920 ->
                "$profileName requer até 1080p e 30 fps. Experimente 720p."
            a.spCodec.selectedItemPosition !in 0..1 -> "Selecione H.264 ou HEVC para o $profileName."
            (!direct && (!a.film.isReady || !a.film.cameraAttached || a.film.logFailed)) || a.film.logLook==null -> "O visor $profileName ainda não está pronto."
            choice==3 -> a.rawOptions(out).reason.takeIf { it.isNotBlank() }?.let { "RAW indisponível. $it" }
            else -> null
        }
        if (problem!=null) a.toast(problem)
        return problem==null
    }

    fun start(cam:CameraDevice, preview:Surface, out:Size, run:()->Unit, encoder:Surface?=null) {
        directFile=encoder!=null
        val owner=checkNotNull(a.film.logWriter)
        details=""
        val history=KLogHistory(a,out)
        fun valid()=a.recording && a.film.logWriter===owner && a.camera===cam
        fun cancelTimeout() { timeout?.let(a.ui::removeCallbacks); timeout=null }
        fun abort(message:String) {
            if (!a.recording || a.film.logWriter!==owner) return
            a.stopRecording()
            a.toast(message)
        }
        fun arm() {
            if (!valid() || owner.armed) return
            cancelTimeout()
            hybridCheck=null
            rawError=null
            run()
            if (!valid() || !a.shutterRecording) return
            owner.lastFrame=SystemClock.elapsedRealtime()
            owner.armed=true
            if (encoder!=null) {
                a.currentTargets=listOf(preview,encoder)
                a.updateRepeating()
                if (!valid()) return
            }
            watchdog=object:Runnable {
                override fun run() {
                    if (!valid()) { abort("A câmera foi desconectada."); return }
                    if (!owner.armed) return
                    if (encoder!=null) {
                        val frames=a.advRec?.frames?.toInt() ?: 0
                        if (frames>owner.frames) {
                            owner.frames=frames
                            owner.lastFrame=SystemClock.elapsedRealtime()
                        }
                    }
                    if ((encoder==null && !a.film.encoderAttached) || SystemClock.elapsedRealtime()-owner.lastFrame>3000L) {
                        if (owner.raw) history.rejected("O fluxo parou durante a gravação.")
                        abort("O fluxo $profileName parou. Confira o último clipe.")
                    } else a.ui.postDelayed(this,750)
                }
            }.also { a.ui.postDelayed(it,750) }
        }
        fun hybrid(reason:String?) {
            if (!valid()) return
            cancelTimeout()
            rawError=null
            releaseRaw()
            owner.raw=false
            if (choice==3) return abort("RAW indisponível. $reason")
            if (reason!=null) {
                details+="\nHíbrido · $reason"
                a.toast("Usando híbrido. $reason")
            }
            a.tvRecTimer.displayText="Preparando $profileName…"
            timeout=Runnable { abort("A câmera não iniciou o $profileName.") }.also { a.ui.postDelayed(it,5500) }
            var good=0
            var rejected=0
            hybridCheck=check@{ accepted ->
                if (!valid() || owner.armed) return@check
                if (!accepted) {
                    good=0
                    if (++rejected>=3) {
                        rejected=0
                        if (!lowerCurve()) abort("O driver não confirmou o modo de cor. Verifique a configuração da câmera.")
                    }
                } else {
                    rejected=0
                    if (++good>=3) {
                        val p=a.film.logLook?.points ?: 0
                        label=if (encoder!=null) "K-Log direto" else if (p>0) "$profileName ISP" else "$profileName SDR"
                        details+=if (p>0) "\nCurva solicitada · $p pontos" else "\nEntrada SDR aproximada"
                        arm()
                    }
                }
            }
            try {
                a.createSession(cam,listOfNotNull(preview,encoder),onRejected={abort("A câmera recusou a sessão híbrida.")}) {}
            } catch (_:Exception) { abort("Falha ao iniciar $profileName.") }
        }
        if (choice!=3) return hybrid(null)
        val status=a.rawOptions(out,history.preferred)
        val candidates=status.plans.take(if (choice==3) 3 else 2)
        if (candidates.isEmpty()) return hybrid(status.reason)
        val started=SystemClock.elapsedRealtime()
        var serial=0
        fun attempt(index:Int) {
            if (!valid() || owner.armed) return
            val plan=candidates[index]
            val token=++serial
            fun current()=valid() && owner.raw && token==serial
            fun failed(why:String,retry:Boolean=true) {
                if (!current()) return
                serial++
                cancelTimeout()
                rawError=null
                details+="\n${plan.stream.name} ${plan.size} · $why"
                if (owner.armed) {
                    history.rejected(details.trim())
                    abort("Fluxo RAW interrompido. $why")
                    return
                }
                releaseRaw()
                if (retry && index+1<candidates.size && SystemClock.elapsedRealtime()-started<3600) {
                    attempt(index+1)
                } else {
                    history.rejected(details.trim())
                    hybrid(why)
                }
            }
            label="$profileName RAW"
            owner.raw=true
            a.tvRecTimer.displayText="Testando ${plan.stream.name} · ${index+1}/${candidates.size}"
            try {
                val stream=KLogRaw(plan,out,1.0,a.fps,a.film,owner,
                    { result -> a.ui.post {
                        if (current() && !owner.armed) {
                            details+="\n${plan.stream.name} ${plan.size} · "+result.text()
                            history.accepted(plan.stream,details.trim())
                            arm()
                        }
                    } },
                    { why -> a.ui.post { failed(why) } })
                raw=stream
                rawError={ failed(it) }
                timeout=Runnable { failed("Sem quadros RAW sincronizados.",false) }.also { a.ui.postDelayed(it,4600) }
                a.createSession(cam,listOf(preview,stream.surface),onRejected={failed("A câmera recusou o fluxo RAW.")}) {}
            } catch (e:Exception) { failed(e.message ?: "Falha ao abrir RAW.") }
            catch (_:OutOfMemoryError) { failed("Sem memória para RAW.",false) }
        }
        attempt(0)
    }

    fun stop(): String {
        val owner=a.film.logWriter ?: return ""
        if (directFile && owner.armed) owner.frames=a.advRec?.frames?.toInt() ?: 0
        owner.armed=false
        timeout?.let(a.ui::removeCallbacks)
        watchdog?.let(a.ui::removeCallbacks)
        timeout=null
        watchdog=null
        hybridCheck=null
        rawError=null
        details+=raw?.report().orEmpty()
        releaseRaw()
        return "\n$label · 8 bits · ${owner.frames} quadros enviados"+details
    }
}
