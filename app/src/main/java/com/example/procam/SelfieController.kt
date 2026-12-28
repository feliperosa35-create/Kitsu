package com.example.procam

import android.graphics.ImageFormat
import android.hardware.camera2.*
import android.media.ImageReader
import android.os.*
import android.util.Size
import android.view.View
import android.widget.*
import kotlin.math.*

internal class SelfieShot(val reader:ImageReader, var count:Int, val options:SelfieOptions,
    val aspect:PhotoAspect, val compare:Boolean, val plan:SelfiePlan) {
    val frames = ArrayList<SelfieFrame>()
    var sensor:CameraCharacteristics?=null
    val results=java.util.concurrent.ConcurrentHashMap<Long,TotalCaptureResult>()
    var planned=count
    var requested=count
    val starts = HashSet<Long>()
    val waiting = HashMap<Long,ByteArray>()
    val hdrFrames=ArrayList<HdrFrame>()
    val hdrWaiting=HashMap<Long,HdrFrame>()
    var directHdr=false
    var packer:HdrNv21Packer?=null
    var epoch=0L
    var limit=count
    var reasons=listOf<SelfieHdrPolicy.Reason>()
    var diagnostic=""
    var nrRequested:Int?=null
    var nrReported=listOf<Int>()
    val receivedCount get()=frames.size+hdrFrames.size
    fun restricted(reason:SelfieHdrPolicy.Reason,newLimit:Int) {
        limit=minOf(limit,newLimit.coerceAtLeast(1))
        reasons=(reasons+reason).distinct()
    }
}

internal class SelfieController(private val a:MainActivity) {
    private val prefs = a.getSharedPreferences("selfie1",0)
    @Volatile var enabled = false
        private set
    @Volatile private var mode = 1
    val classic get() = enabled && mode == 0
    fun restoreSession(state: android.os.Bundle?) {
        enabled = state?.getBoolean("selfieEnabled") == true
        mode = (state?.getInt("sessionSelfie",1) ?: 1).coerceIn(0,3)
    }
    fun saveSession(out: android.os.Bundle) {
        out.putBoolean("selfieEnabled",enabled)
        out.putInt("sessionSelfie",mode)
    }
    fun setFeature(on: Boolean) {
        enabled = on
        if (!on) {
            a.lowLight = MainActivity.LOW_OFF
            cancel()
        }
        if (a.isCharsReady) {
            lens()
            a.nightPhotoConfig = if (classic) a.readNightPhotoConfig() else null
            a.refreshLowLight()
            a.updateFmtHint()
            if (a.isPhotoMode() && a.isFrontCam()) a.reconfigureCapture(true)
        }
    }
    private var supported = false
    private var rawOk=false
    @Volatile var rawReader:ImageReader?=null
    @Volatile private var resolution=prefs.getInt("resolution",0).coerceIn(0,4)
    private fun hdrEnabled()=prefs.getBoolean("hdrFusion",true)
    private fun hdrFrames()=SelfieHdrPolicy.selection(prefs.getInt("hdrFrames",SelfieHdrPolicy.AUTO))
    fun useRaw()=active() && mode==3 && rawOk && resolution!=3 && !hdrEnabled()
    private fun thermal()=a.getSystemService(PowerManager::class.java).currentThermalStatus
    fun plan(classic:Boolean=false,progress:Int=0):SelfiePlan {
        if (!enabled) return SelfiePlan()
        val pick=when(resolution) {
            0 -> when {
                classic -> if(progress>4) 2 else 1
                hdrEnabled() -> 1
                mode==3 -> if(useRaw()) 2 else 3
                else -> 1
            }
            else -> resolution
        }
        if(pick==1) return SelfiePlan()
        if(thermal()>=PowerManager.THERMAL_STATUS_SEVERE) return SelfiePlan(reason="limite térmico")
        val scale=if(classic && resolution==0) SelfieUpscale.factorFor(progress) else 1.5f
        return SelfiePlan(scale,pick-1,prefs.getBoolean("linearSR",false),
            prefs.getInt("finishSR",0).coerceIn(0,2))
    }
    private fun showLegacyScale() {
        val state=if(resolution==0) View.VISIBLE else View.GONE
        a.findViewById<View>(R.id.sbUpscale)?.visibility=state
        a.findViewById<View>(R.id.tvUpscale)?.visibility=state
    }
    fun report(info:String) { if(::result.isInitialized) result.displayText=info }
    fun metadata(job:SelfieShot,res:TotalCaptureResult) {
        val ts=res.get(CaptureResult.SENSOR_TIMESTAMP) ?: return
        if(job.sensor!=null || job.options.hdr) job.results[ts]=res
    }
    fun raw(reader:ImageReader,image:android.media.Image) {
        val current=synchronized(this) { shot } ?: return
        if(reader!==current.reader || current.sensor==null) return
        try {
            receive(reader,image.timestamp,SelfieRaw.copy(image))
        } catch(e:Exception) {

            failed(current)
        }
    }
    @Volatile private var target:MeterTarget? = null
    @Volatile private var movingUntil = 0L
    @Volatile var processing = false
        private set
    private var shot:SelfieShot? = null
    private val hdrPool=HdrBufferPool()
    private var bufferEpoch=0L
    private fun reasonText(reason:SelfieHdrPolicy.Reason)=UiLanguage.text(when(reason) {
        SelfieHdrPolicy.Reason.CAMERA -> "Capacidade da câmera"
        SelfieHdrPolicy.Reason.FLASH -> "Flash ligado"
        SelfieHdrPolicy.Reason.MOVEMENT -> "Movimento detectado"
        SelfieHdrPolicy.Reason.EXPOSURE -> "Exposição longa"
        SelfieHdrPolicy.Reason.THERMAL_MODERATE -> "Calor moderado"
        SelfieHdrPolicy.Reason.THERMAL_SEVERE -> "Calor elevado"
        SelfieHdrPolicy.Reason.HEAP -> "Memória Java insuficiente"
        SelfieHdrPolicy.Reason.SYSTEM_MEMORY -> "Memória disponível insuficiente"
        SelfieHdrPolicy.Reason.NATIVE_BUDGET -> "Orçamento de memória nativa"
        SelfieHdrPolicy.Reason.ALLOCATION -> "Falha ao reservar buffer"
        SelfieHdrPolicy.Reason.BURST -> "Rajada recusada ou incompleta"
        SelfieHdrPolicy.Reason.THERMAL_RISE -> "Calor elevado durante a captura"
        SelfieHdrPolicy.Reason.TIMEOUT -> "Tempo de captura excedido"
    })
    private fun nrName(mode:Int?)=when(mode) {
        CameraMetadata.NOISE_REDUCTION_MODE_OFF -> "OFF"
        CameraMetadata.NOISE_REDUCTION_MODE_MINIMAL -> "MINIMAL"
        CameraMetadata.NOISE_REDUCTION_MODE_FAST -> "FAST"
        CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY -> "HQ"
        CameraMetadata.NOISE_REDUCTION_MODE_ZERO_SHUTTER_LAG -> "ZSL"
        else -> mode?.toString() ?: "—"
    }
    private fun hdrStatus(job:SelfieShot):String =
        UiLanguage.text("Alvo: ${job.requested} quadros • limite: ${job.limit}")+
            (if(job.reasons.isEmpty()) "" else "\n"+job.reasons.joinToString(" • ",transform=::reasonText))+
            "\n"+job.diagnostic+" · NR req="+nrName(job.nrRequested)+
            (if(job.nrReported.isEmpty()) "" else " · NR result="+job.nrReported.joinToString("/",transform=::nrName))
    private fun releaseHdr(job:SelfieShot,keep:Boolean=false) {
        synchronized(this) {
            val cache=keep && job.epoch==bufferEpoch && thermal()<PowerManager.THERMAL_STATUS_MODERATE
            job.hdrFrames.forEach { hdrPool.release(it.buffer,cache) }
            job.hdrWaiting.values.forEach { hdrPool.release(it.buffer,false) }
            job.hdrFrames.clear();job.hdrWaiting.clear();job.packer=null
        }
    }
    private var fill:View?=null
    private var oldBrightness=-1f
    fun lightDelay():Long {
        if(!active() || a.liveIso<1200 || !prefs.getBoolean("fill",false) ||
            a.swManual.isChecked || (a.flashOk && a.photoFlash!=0) || fill!=null) return 0
        val strength=(a.liveIso/4800f).coerceIn(.35f,.95f)
        oldBrightness=a.window.attributes.screenBrightness
        val overlay=View(a)
        overlay.setBackgroundColor(android.graphics.Color.rgb(255,244,230))
        overlay.alpha=strength
        a.addContentView(overlay,android.view.ViewGroup.LayoutParams(-1,-1))
        fill=overlay
        a.window.attributes=a.window.attributes.apply { screenBrightness=1f }
        a.ui.postDelayed({ if(fill===overlay) restoreLight() },if(hdrEnabled()) 9000L else 3000L)
        return 550L
    }
    fun restoreLight() {
        val v=fill ?: return
        fill=null
        (v.parent as? android.view.ViewGroup)?.removeView(v)
        a.window.attributes=a.window.attributes.apply { screenBrightness=oldBrightness }
    }
    private lateinit var status:TextView
    private lateinit var result:TextView
    private var cap = 8000000L

    fun fits(s:Size) = s.width%2==0 && s.height%2==0 && min(s.width,s.height)>=240 && s.width.toLong()*s.height<=cap
    fun lens() {
        cancel()
        target=null
        movingUntil=0
        if (!enabled) { supported=false;rawOk=false;return }
        val heap=Runtime.getRuntime().maxMemory()
        cap=min( if (DeviceProfile.tier==DeviceProfile.Tier.FULL) 12500000L else 5000000L,heap/24)
        supported=a.isFrontCam() && !DeviceProfile.safeMode && runCatching {
            a.chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?.getOutputSizes(ImageFormat.YUV_420_888)?.any { fits(it) } == true
        }.getOrDefault(false)
        rawOk=supported && a.rawAvail && DeviceProfile.allowStack && SelfieRaw.compatible(a.chars,cap)
        a.refreshChrome()
    }
    fun rejected() {
        if(useRaw()) {
            rawOk=false
            a.refreshChrome()
            a.updateFmtHint()
            a.toast("RAW indisponível nesta sessão. Usando YUV.")
            return
        }
        supported=false
        a.refreshChrome()
        a.refreshLowLight()
        a.updateFmtHint()
        a.toast("Frontal recusou o YUV. Voltando à foto comum.")
    }
    fun active() = enabled && mode != 0 && supported && a.currentMode==MainActivity.MODE_PHOTO &&
        a.isFrontCam() && a.spStillFmt.selectedItemPosition!=a.FMT_RAW

    fun chrome() {
        val photo=a.isPhotoMode()
        a.refreshKitsuPanel()
        if (!enabled) return
        if (::status.isInitialized) status.displayText=when {
            !photo -> "Disponível no modo Foto da câmera frontal."
            !a.isFrontCam() -> "Configure aqui e vire para a câmera frontal para fotografar."
            classic -> "Modo clássico com ajustes manuais de textura e ruído."
            !supported -> "Frontal sem YUV compatível ou modo seguro ativo. Captura padrão."
            !active() -> "RAW selecionado. Escolha JPEG ou YUV para usar Selfie."
            useRaw() -> "Frontal • RAW → JPEG  ·  Fusão Bayer adaptativa. Para salvar DNG use o formato RAW em Foto."
            hdrEnabled() -> "Frontal • YUV → JPEG  ·  HDR adaptativo com fusão temporal."
            else -> "Frontal • YUV → JPEG  ·  Tratamento adaptativo de luz, textura e ruído."
        }
    }

    fun bind() {
        val box=a.findViewById<LinearLayout>(R.id.selfieCard)
        fun label(s:String, size:Float=14f)=TextView(a).apply {
            displayText=s; textSize=size; setTextColor(a.getColor(R.color.text_secondary))
            setPadding(0,a.dpPx(6),0,a.dpPx(6)); box.addView(this)
        }
        label("Kitsu Selfie",19f).setTextColor(a.getColor(R.color.ice_ink))
        status=label("")
        val picker=Spinner(a,Spinner.MODE_DIALOG)
        picker.prompt="Modo de selfie"
        picker.isSaveEnabled=false
        picker.adapter=LocalizedArrayAdapter(a,R.layout.spinner_item,listOf("Clássica","Automático","Rápido","Máxima qualidade"))
        picker.setSelection(mode)
        box.addView(picker,LinearLayout.LayoutParams(-1,a.dpPx(48)))
        val hints=listOf("Sem fusão adicional.","Adapta a sequência à luz e ao movimento.",
            "Automático usa até 3 quadros neste modo.","Até 8 quadros automáticos ou 12 escolhidos no HDR.")
        val hint=label(hints[mode])
        val advanced = mutableListOf<View>()
        val hdrOnly = mutableListOf<View>()
        fun updateMode() {
            for (view in advanced) view.visibility = if (mode == 0) View.GONE else View.VISIBLE
            for (view in hdrOnly) view.visibility = if (mode != 0 && hdrEnabled()) View.VISIBLE else View.GONE
        }
        picker.onItemSelectedListener=object:AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(p:AdapterView<*>?) {}
            override fun onItemSelected(p:AdapterView<*>?,v:View?,i:Int,id:Long) {
                if (i==mode) return
                if (!enabled || a.photoBusy || processing) { picker.setSelection(mode);a.toast("Aguarde a foto atual");return }
                val before=active()
                val wasRaw=useRaw()
                mode=i; hint.displayText=hints[i]
                updateMode()
                if (a.isCharsReady) {
                    a.nightPhotoConfig = if (classic) a.readNightPhotoConfig() else null
                    a.refreshLowLight()
                }
                a.refreshChrome()
                if (before!=active() || wasRaw!=useRaw()) {
                    a.updateFmtHint()
                    a.refreshLowLight()
                    a.reconfigureCapture(true)
                }
            }
        }
        fun toggle(key:String,title:String,default:Boolean) {
            val sw=Switch(a)
            sw.displayText=title;sw.textSize=15f;sw.isSaveEnabled=false
            sw.setTextColor(a.getColor(R.color.text_secondary))
            sw.isChecked=prefs.getBoolean(key,default)
            sw.setOnCheckedChangeListener { _,on ->
                if(key=="hdrFusion" && (a.photoBusy || processing)) {
                    val current=hdrEnabled()
                    if(on!=current) { sw.isChecked=current;a.toast("Aguarde a foto atual") }
                } else {
                    val wasRaw=useRaw()
                    prefs.edit().putBoolean(key,on).apply()
                    if(key=="hdrFusion") {
                        updateMode()
                        a.refreshChrome()
                        if(wasRaw!=useRaw() && a.isCharsReady) { a.updateFmtHint();a.reconfigureCapture(true) }
                    }
                }
            }
            box.addView(sw,LinearLayout.LayoutParams(-1,a.dpPx(48)))
        }
        val firstAdvanced = box.childCount
        toggle("hdrFusion","HDR adaptativo",true)
        label("Combina exposições iguais e equilibra luz e sombras. Em contraluz, protege os realces quando a câmera permite.")
        val framesCaption=label("Quadros HDR",16f)
        val frameChoices=listOf(SelfieHdrPolicy.AUTO)+(2..SelfieHdrPolicy.MAX_FRAMES).toList()
        val framesPicker=Spinner(a,Spinner.MODE_DIALOG).apply {
            prompt=UiLanguage.text("Quadros HDR")
            isSaveEnabled=false
            adapter=LocalizedArrayAdapter(a,R.layout.spinner_item,frameChoices.map { if(it==0) "Automático" else "$it quadros" })
            setSelection(frameChoices.indexOf(hdrFrames()).coerceAtLeast(0))
        }
        box.addView(framesPicker,LinearLayout.LayoutParams(-1,a.dpPx(48)))
        val framesHint=label("O número escolhido é o alvo. Movimento, calor, memória e câmera podem reduzir a rajada.")
        hdrOnly.addAll(listOf(framesCaption,framesPicker,framesHint))
        framesPicker.onItemSelectedListener=object:AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(p:AdapterView<*>?) {}
            override fun onItemSelected(p:AdapterView<*>?,v:View?,i:Int,id:Long) {
                val selected=frameChoices.getOrElse(i){SelfieHdrPolicy.AUTO}
                if(selected==hdrFrames()) return
                if(a.photoBusy || processing) {
                    framesPicker.setSelection(frameChoices.indexOf(hdrFrames()).coerceAtLeast(0))
                    a.toast("Aguarde a foto atual");return
                }
                prefs.edit().putInt("hdrFrames",selected).apply()
            }
        }
        toggle("tone","Equilibrar luz no rosto",false)
        toggle("fill","Luz de tela em baixa luz",false)
        toggle("detail","Reconstrução de detalhes",false)
        toggle("skin","Preservar textura da pele",false)
        fun slider(key:String,title:String,default:Int) {
            val bar=SeekBar(a)
            bar.isSaveEnabled=false;bar.progress=prefs.getInt(key,default)
            val t=label("$title  ·  ${bar.progress}%")
            bar.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(b:SeekBar) {}
                override fun onStopTrackingTouch(b:SeekBar) {prefs.edit().putInt(key,b.progress).apply()}
                override fun onProgressChanged(b:SeekBar,n:Int,user:Boolean) { t.displayText="$title  ·  $n%" }
            })
            box.addView(bar,LinearLayout.LayoutParams(-1,a.dpPx(40)))
        }
        slider("texture","Nitidez local",0)
        slider("noise","Redução de ruído",0)
        slider("colorNoise","Ruído de cor",0)
        for (i in firstAdvanced until box.childCount) advanced.add(box.getChildAt(i))
        updateMode()
        label("Resolução e acabamento",17f).setTextColor(a.getColor(R.color.ice_ink))
        val methods=listOf("Automática", "Tamanho original", "Lanczos 1,5×", "Multiquadro 1,5×", "Neural 1,5× · experimental")
        val descriptions=listOf(
            "Com HDR, mantém o tamanho original. Sem HDR, o Máximo pode ampliar até 1,5×. Na selfie clássica vale a barra de resolução.",
            "Mantém as dimensões do sensor. O acabamento extra fica desligado.",
            "Amplia mesmo com um quadro. Boa opção para expressões em movimento.",
            "Busca detalhe em quadros YUV ou JPEG. Com HDR ou sem deslocamento útil, usa Lanczos após a fusão.",
            "Rede local de luminância treinada em padrões sintéticos. Pode criar textura artificial. Substitui a nitidez final.")
        val scale=Spinner(a,Spinner.MODE_DIALOG).apply {
            prompt="Resolução da selfie"
            isSaveEnabled=false
            adapter=LocalizedArrayAdapter(a,R.layout.spinner_item,methods)
            setSelection(resolution)
        }
        box.addView(scale,LinearLayout.LayoutParams(-1,a.dpPx(48)))
        val description=label(descriptions[resolution])
        toggle("linearSR","Reamostrar em luz linear",false)
        label("Nitidez final da ampliação")
        val sharpen=Spinner(a,Spinner.MODE_DIALOG).apply {
            prompt="Nitidez final da ampliação"
            isSaveEnabled=false
            adapter=LocalizedArrayAdapter(a,R.layout.spinner_item,listOf("Sem nitidez extra","Unsharp suave","Richardson–Lucy leve"))
            setSelection(prefs.getInt("finishSR",0).coerceIn(0,2))
            onItemSelectedListener=object:AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(p:AdapterView<*>?) {}
                override fun onItemSelected(p:AdapterView<*>?,v:View?,i:Int,id:Long) {
                    prefs.edit().putInt("finishSR",i).apply()
                }
            }
        }
        box.addView(sharpen,LinearLayout.LayoutParams(-1,a.dpPx(48)))
        fun showPlan() {
            description.displayText=descriptions[resolution]
            sharpen.isEnabled=resolution!=1 && resolution!=4
            sharpen.alpha=if(sharpen.isEnabled) 1f else .45f
            showLegacyScale()
        }
        showPlan()
        scale.onItemSelectedListener=object:AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(p:AdapterView<*>?) {}
            override fun onItemSelected(p:AdapterView<*>?,v:View?,i:Int,id:Long) {
                if(i==resolution) return
                if(a.photoBusy || processing) { scale.setSelection(resolution);a.toast("Aguarde a foto atual");return }
                val before=useRaw()
                resolution=i
                prefs.edit().putInt("resolution",i).apply()
                showPlan()
                if(before!=useRaw()) {
                    a.refreshChrome()
                    a.updateFmtHint()
                    a.reconfigureCapture(true)
                }
            }
        }
        label("Até 20 MP. Com pouca memória ou calor excessivo, salva no tamanho original. Neural exige a escala exata de 1,5×.")
        toggle("compare","Salvar também a referência",false)
        result=label("Compare as fotos ampliadas na galeria. A referência recebe o sufixo REF.")
    }

    fun track(t:MeterTarget) {
        val prev=target
        if (prev!=null && prev.session===t.session && t.time-prev.time<75) return
        if (prev!=null && prev.session===t.session && t.time-prev.time<400 &&
            abs(t.bounds.centerX()-prev.bounds.centerX())+abs(t.bounds.centerY()-prev.bounds.centerY())>t.bounds.width()/16)
            movingUntil=t.time+450
        target=t
    }

    private fun region(w:Int,h:Int):SelfieRegion {
        val t=target?.takeIf { it.session===a.session && SystemClock.elapsedRealtime()-it.time<600 }
            ?: return SelfieRegion()
        val c=t.crop ?: a.chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return SelfieRegion()
        val scale=max(w.toFloat()/c.width(),h.toFloat()/c.height())
        val f=t.bounds
        return SelfieRegion(.5f+(f.exactCenterX()-c.exactCenterX())*scale/w,
            .5f+(f.exactCenterY()-c.exactCenterY())*scale/h,
            (f.width()*scale/w).coerceIn(.05f,1f),(f.height()*scale/h).coerceIn(.05f,1f),true)
    }

    private fun contrast():Boolean = runCatching {
        val bm=a.texture.getBitmap(48,48) ?: return false
        val p=IntArray(2304)
        bm.getPixels(p,0,48,0,0,48,48);bm.recycle()
        val hist=IntArray(256)
        for(v in p) hist[((54*(v shr 16 and 255)+183*(v shr 8 and 255)+19*(v and 255)) shr 8)]++
        hist.sliceArray(225..255).sum()>115 && hist.sliceArray(0..105).sum()>400
    }.getOrDefault(false)

    // Alteração temporária do AE antes da rajada, sem modificar o EV escolhido pelo usuário.
    private var preparedSession:CameraCaptureSession?=null
    private var preparedEv:Int?=null
    private var sceneBacklit=false

    fun prepareHdr():Long {
        if(!active() || !hdrEnabled()) return 0
        sceneBacklit=contrast()
        if(!sceneBacklit || fill!=null || a.swManual.isChecked || a.swAeLock.isChecked ||
            a.postProfile.active || (a.flashOk && a.photoFlash!=0)) return 0
        val s=a.session ?: return 0
        val cam=a.camera ?: return 0
        val range=a.chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE) ?: return 0
        val step=a.chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat() ?: return 0
        if(!step.isFinite() || step<=0f || a.currentTargets.isEmpty()) return 0
        val ev=range.clamp(a.effectiveEv-(1f/step).roundToInt().coerceAtLeast(1))
        if(ev>=a.effectiveEv) return 0
        return try {
            val b=a.frameBuilder(cam)
            a.currentTargets.forEach { b.addTarget(it) }
            a.applyParams(b)
            b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION,ev)
            b.set(CaptureRequest.CONTROL_AE_LOCK,false)
            a.repeatingSequence=s.setRepeatingRequest(b.build(),a.captureCb,a.handler)
            preparedSession=s;preparedEv=ev
            450L
        } catch(_:Exception) { 0L }
    }

    fun restoreCapture() {
        val prior=preparedSession
        preparedSession=null;preparedEv=null;sceneBacklit=false
        restoreLight()
        if(prior!=null) a.ui.post { if(a.session===prior && preparedSession==null) a.updateRepeating() }
    }

    fun capture(s:CameraCaptureSession,r:ImageReader,b:CaptureRequest.Builder):Boolean {
        if (!active()) return false
        val raw=useRaw()
        if (r.imageFormat!=(if(raw) ImageFormat.RAW_SENSOR else ImageFormat.YUV_420_888)) {
            restoreCapture();a.photoBusy=false;a.toast("Aguarde a câmera frontal");return true
        }
        val iso=a.liveIso.coerceAtLeast(1)
        val exp=a.liveExpNs
        val moving=SystemClock.elapsedRealtime()<movingUntil
        val thermalNow=thermal()
        val plan=plan()
        val hot=thermalNow>=PowerManager.THERMAL_STATUS_MODERATE
        val hdr=!raw && hdrEnabled()
        val level=a.chars.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)
        // A condição clássica exige mode==0; o modo avançado precisa de sua própria sondagem.
        val canStack=DeviceProfile.allowStack && !DeviceProfile.safeMode &&
            level!=null && level!=CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY
        val single=!canStack || (a.flashOk && a.photoFlash!=0) ||
            thermalNow>=PowerManager.THERMAL_STATUS_SEVERE
        val rt=Runtime.getRuntime()
        val free=rt.maxMemory()-rt.totalMemory()+rt.freeMemory()
        val bytes=r.width.toLong()*r.height*(if(raw) 4 else 3)/2
        if(raw && free<bytes*6+32L*1024*1024) {
            restoreCapture();a.photoBusy=false;rejected();a.reconfigureCapture(true);return true
        }
        val mi=android.app.ActivityManager.MemoryInfo()
        a.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(mi)
        val backlit=hdr && sceneBacklit
        val selection=hdrFrames()
        val hdrBudget=if(hdr) SelfieHdrPolicy.memoryBudget(bytes,free,mi.availMem,mi.threshold,mi.lowMemory,
            DeviceProfile.tier!=DeviceProfile.Tier.FULL,hdrPool.cachedBytes(),plan.active) else null
        val decision=if(hdrBudget!=null) SelfieHdrPolicy.decision(mode,iso,exp,moving,backlit,canStack,
            a.flashOk && a.photoFlash!=0,thermalNow,hdrBudget,selection) else null
        val budget=hdrBudget?.count ?: if(mi.lowMemory) 1
            else ((free-32L*1024*1024)/bytes-(if(raw) 5 else 3)).coerceIn(1,8).toInt()
        val wanted=decision?.count ?: SelfieFusion.count(mode,iso,exp,moving,false,single)
        val srCount=if(!hdr && plan.multi && !single && !moving && !raw)
            max(wanted,if(mode==2) 3 else 4) else wanted
        val n=decision?.count ?: minOf(budget,if(raw) (if(moving || exp>=80000000L) 2 else 4)
            else if(DeviceProfile.tier==DeviceProfile.Tier.LITE) 4 else 8,
            if(hot) min(3,srCount) else srCount)
        val opts=SelfieOptions(r.width,r.height,a.shotOri,iso,region(r.width,r.height),prefs.getInt("texture",0),
            prefs.getInt("noise",0),prefs.getBoolean("detail",false),prefs.getBoolean("skin",false),hdr,prefs.getBoolean("tone",false),mode=mode,bayer=raw,colorNoise=prefs.getInt("colorNoise",0),
            multi=plan.multi && !raw && !hdr && n>=3,finalDetail=plan.finalDetail,backlight=backlit)
        val job=SelfieShot(r,n,opts,a.shotAspect,prefs.getBoolean("compare",false),plan)
        job.requested=decision?.target ?: n
        if(hdr) {
            job.directHdr=true;job.epoch=bufferEpoch
            job.packer=HdrNv21Packer(r.width,r.height)
            job.reasons=decision?.reasons.orEmpty()
            val mb=1024L*1024
            job.diagnostic="T=$thermalNow · heap ${free/mb} MiB · RAM ${mi.availMem/mb} MiB · ${r.width}×${r.height}"
            if(mi.lowMemory || hot) hdrPool.clear()
        }
        if(raw) job.sensor=a.chars
        if(!raw) {
            val nr=a.chars.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES)
            if(hdr) {
                // HDR owns the burst noise policy; the separate Color preference is not modified.
                // Keep OFF for long bursts when selected; FAST only for short bursts.
                val fast=CameraMetadata.NOISE_REDUCTION_MODE_FAST
                val minimal=CameraMetadata.NOISE_REDUCTION_MODE_MINIMAL
                val off=CameraMetadata.NOISE_REDUCTION_MODE_OFF
                val selected=SelfieHdrPolicy.noiseReduction(n,nr ?: intArrayOf(),fast,minimal,off,a.spNr.selectedItemPosition==1)
                selected?.let { b.set(CaptureRequest.NOISE_REDUCTION_MODE,it) }
            } else if(!hdr && nr?.contains(CameraMetadata.NOISE_REDUCTION_MODE_MINIMAL)==true && iso<1600)
                b.set(CaptureRequest.NOISE_REDUCTION_MODE,CameraMetadata.NOISE_REDUCTION_MODE_MINIMAL)
        }
        if(hdr) job.nrRequested=b.get(CaptureRequest.NOISE_REDUCTION_MODE)
        if(hdr) result.text=UiLanguage.text("Capturando • $n quadros")+"\n"+hdrStatus(job)
        else result.displayText=when {
            hot -> "Carga térmica • $n quadro(s)"
            single -> "Captura de um quadro • flash ou limite do aparelho"
            budget==1 -> "Memória disponível para um quadro"
            hdr && n<job.requested -> "Limite da captura • $n de ${job.requested} quadros"
            else -> "Capturando • $n quadros"
        }
        // Every request in the HDR burst has identical controls; no exposure brackets.
        if(hdr && !a.swManual.isChecked && !a.postProfile.active && !(a.flashOk && a.photoFlash!=0)) {
            if(preparedSession===s) preparedEv?.let { b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION,it) }
            if(a.chars.get(CameraCharacteristics.CONTROL_AE_LOCK_AVAILABLE)==true)
                b.set(CaptureRequest.CONTROL_AE_LOCK,true)
            if(a.chars.get(CameraCharacteristics.CONTROL_AWB_LOCK_AVAILABLE)==true &&
                b.get(CaptureRequest.CONTROL_AWB_MODE)==CameraMetadata.CONTROL_AWB_MODE_AUTO)
                b.set(CaptureRequest.CONTROL_AWB_LOCK,true)
        }
        b.setTag(job)
        val base=b.build()
        val requests=List(n){base}
        synchronized(this) { shot=job }
        a.ui.removeCallbacks(a.busyGuard)
        a.ui.postDelayed({ timeout(job) },(exp/1000000L*n+2500L).coerceIn(6500L,30000L))
        try {
            if(n==1) s.capture(base,a.stillCb,a.handler) else s.captureBurst(requests,a.stillCb,a.handler)
        } catch(e:Exception) {
            synchronized(this) { job.count=1;job.planned=1;if(hdr) job.restricted(SelfieHdrPolicy.Reason.BURST,1) }
            try {
                if(hdr) {
                    val fast=CameraMetadata.NOISE_REDUCTION_MODE_FAST
                    val supported=a.chars.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES)
                    if(supported?.contains(fast)==true) b.set(CaptureRequest.NOISE_REDUCTION_MODE,fast)
                    job.nrRequested=b.get(CaptureRequest.NOISE_REDUCTION_MODE)
                    s.capture(b.build(),a.stillCb,a.handler)
                } else s.capture(base,a.stillCb,a.handler)
            } catch (ex:Exception) { cancel();throw ex }
        }
        if(job.count>1) a.toast("Selfie  ·  ${job.count} quadros")
        return true
    }

    @Synchronized fun cancel() {
        shot?.let { releaseHdr(it) };shot=null
        bufferEpoch++;hdrPool.clear();restoreCapture()
    }
    @Synchronized private fun timeout(job:SelfieShot) {
        if(shot!==job) return
        if(job.options.hdr && job.receivedCount<job.count)
            job.restricted(SelfieHdrPolicy.Reason.TIMEOUT,job.receivedCount)
        finish(job)
    }
    @Synchronized fun failed(job:SelfieShot) {
        if(shot!==job) return
        job.count--
        if(job.options.hdr) job.restricted(SelfieHdrPolicy.Reason.BURST,job.count)
        if(job.count<=job.receivedCount) finish(job)
    }
    @Synchronized fun started(job:SelfieShot,ts:Long) {
        if (shot!==job) return
        job.starts.add(ts)
        job.hdrWaiting.remove(ts)?.let {
            job.starts.remove(ts);job.hdrFrames.add(it)
            if(job.receivedCount>=job.count) finish(job)
        }
        job.waiting.remove(ts)?.let { receive(job.reader,ts,it) }
    }
    @Synchronized fun receive(r:ImageReader,ts:Long,data:ByteArray):Boolean {
        val job=shot
        if (job==null || r!==job.reader) return activeReader
        if(job.directHdr) return true
        if (!job.starts.remove(ts)) {
            if (job.waiting.size+job.frames.size<job.count) job.waiting[ts]=data
            return true
        }
        job.frames.add(SelfieFrame(ts,data))
        if (job.receivedCount>=job.count) finish(job)
        return true
    }
    /** Runs on the camera callback thread, while the Image lease is still valid. */
    @Synchronized fun receiveHdr(r:ImageReader,image:android.media.Image):Boolean {
        val job=shot
        if(job==null || r!==job.reader) return activeReader
        if(!job.options.hdr || !job.directHdr) return false
        if(job.receivedCount>=job.count) { finish(job);return true }
        val queued=job.receivedCount+job.hdrWaiting.size
        if(queued>=job.count) return true
        val t=thermal()
        if(t>=PowerManager.THERMAL_STATUS_SEVERE && job.count>1) {
            job.restricted(SelfieHdrPolicy.Reason.THERMAL_RISE,job.receivedCount)
            job.count=maxOf(1,job.receivedCount)
            hdrPool.clear()
            if(job.receivedCount>=job.count) { finish(job);return true }
        } else if(queued>0 && queued%3==0) {
            val mi=android.app.ActivityManager.MemoryInfo()
            a.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(mi)
            if(mi.lowMemory) {
                job.restricted(SelfieHdrPolicy.Reason.SYSTEM_MEMORY,job.receivedCount)
                job.count=maxOf(1,job.receivedCount)
                hdrPool.clear()
                if(job.receivedCount>=job.count) { finish(job);return true }
            }
        }
        val size=job.options.w*job.options.h*3/2
        val buffer=hdrPool.obtain(size)
        if(buffer==null) {
            job.restricted(SelfieHdrPolicy.Reason.ALLOCATION,job.receivedCount)
            if(job.receivedCount>0) { job.count=job.receivedCount;finish(job);return true }
            releaseHdr(job)
            job.directHdr=false;job.count=1
            return false // original single-frame path; the current Image is still valid
        }
        try {
            val p=image.planes
            require(image.width==job.options.w && image.height==job.options.h)
            job.packer!!.pack(buffer.data,p[0].buffer,p[0].rowStride,p[0].pixelStride,
                p[1].buffer,p[1].rowStride,p[1].pixelStride,p[2].buffer,p[2].rowStride,p[2].pixelStride)
            check(NativeCore.selfiePrepareBuffer(buffer.data,job.options.w,job.options.h))
        } catch(e:Throwable) {
            hdrPool.release(buffer,false)
            if(e !is Exception && e !is OutOfMemoryError && e !is LinkageError) throw e
            job.restricted(SelfieHdrPolicy.Reason.ALLOCATION,job.receivedCount)
            if(job.receivedCount>0) { job.count=job.receivedCount;finish(job);return true }
            releaseHdr(job);job.directHdr=false;job.count=1
            return false
        }
        val ts=image.timestamp
        val f=HdrFrame(ts,buffer)
        if(job.starts.remove(ts)) job.hdrFrames.add(f)
        else job.hdrWaiting.put(ts,f)?.let { hdrPool.release(it.buffer,false) }
        if(job.receivedCount>=job.count) finish(job)
        return true
    }
    @Synchronized fun memoryFailure(reader:ImageReader):Boolean {
        val job=shot ?: return false
        if(job.reader!==reader || !job.options.hdr)return false
        job.restricted(SelfieHdrPolicy.Reason.ALLOCATION,job.receivedCount)
        finish(job);return true
    }
    @Volatile var activeReader=false
    @Synchronized private fun finish(job:SelfieShot) {
        if(shot!==job) return
        shot=null
        a.ui.post { restoreCapture() }
        job.waiting.clear()
        job.hdrWaiting.values.forEach { hdrPool.release(it.buffer,false) }
        job.hdrWaiting.clear()
        if(job.receivedCount==0) {
            releaseHdr(job)
            a.runOnUiThread {
                a.photoBusy=false
                if(job.sensor!=null && useRaw()) { rejected();a.reconfigureCapture(true) }
                else a.toast("Sem quadros da frontal. Tente o modo Rápido.")
                if(job.options.hdr) result.text=hdrStatus(job)
            }
            return
        }
        processing=true
        try { a.procExec.execute {
            val opt=job.options
            var meta:LongArray?=null
            fun jpeg(frame:SelfieFrame, data:ByteArray, width:Int=opt.w, height:Int=opt.h,
                     info:String?=null):ByteArray {
                if (meta==null) meta=a.awaitMeta(frame.ts) ?: longArrayOf(0L,0L)
                return a.nv21ToJpeg(data,width,height,frame.ts,opt.ori,meta,info)
            }
            val started=SystemClock.elapsedRealtime()
            try {
                val out=if(job.sensor==null) {
                    if(opt.hdr) {
                        val direct=job.directHdr
                        val ordered=job.frames.sortedBy { it.ts }
                        val hdrOrdered=job.hdrFrames.sortedBy { it.ts }
                        val timestamps=if(direct) hdrOrdered.map { it.ts } else ordered.map { it.ts }
                        for(i in 0 until 25) {
                            if(timestamps.all { job.results.containsKey(it) }) break
                            Thread.sleep(10)
                        }
                        job.nrReported=timestamps.mapNotNull { job.results[it]?.get(CaptureResult.NOISE_REDUCTION_MODE) }.distinct().sorted()
                        fun exposure(ts:Long):Double? {
                            val m=job.results[ts] ?: return null
                            val iso=m.get(CaptureResult.SENSOR_SENSITIVITY) ?: return null
                            val time=m.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: return null
                            return (iso.toDouble()*time).takeIf { it>0 }
                        }
                        val anchor=exposure(timestamps.first())
                        fun matches(ts:Long):Boolean {
                            val e=exposure(ts)
                            return anchor==null || e==null || SelfieHdrPolicy.similarExposure(anchor,e)
                        }
                        if(direct) SelfieFusion.mergeHdrDirect(hdrOrdered.filter { matches(it.ts) },opt,hdrOrdered.size)
                        else SelfieFusion.mergeHdr(ordered.filter { matches(it.ts) },opt,ordered.size)
                    } else SelfieFusion.merge(job.frames.sortedBy { it.ts },opt)
                } else {
                    for(i in 0 until 30) {
                        if(job.frames.all { job.results.containsKey(it.ts) }) break
                        Thread.sleep(10)
                    }
                    SelfieRaw.process(job)
                }
                job.frames.clear();job.frames.add(out.ref)
                // Drop full-resolution native sources before allocating JPEG/EXIF/upscale work.
                val mi=android.app.ActivityManager.MemoryInfo()
                a.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(mi)
                releaseHdr(job,keep=!mi.lowMemory)
                val tag=when(opt.mode) { 2->"RAPIDO";3->"MAX";else->"AUTO" }+
                    (if(job.sensor!=null) "_RAW" else "_YUV")
                if(job.compare) {
                    val original=jpeg(out.ref,out.ref.data)
                    a.savePhoto(original,job.aspect,null,true,false,"_${tag}_REF")
                }
                val plan=if(job.plan.active && thermal()>=PowerManager.THERMAL_STATUS_SEVERE)
                    SelfiePlan(reason="limite térmico") else job.plan
                val big=SelfieUpscale.nv21(out.data,opt,plan,out.samples)
                val width=big?.w ?: opt.w
                val height=big?.h ?: opt.h
                val info=big?.info ?: plan.label(0,1f)
                val desc="Kitsu Selfie | $tag | $info | ${width}x$height | ${out.used}/${out.total}"+if(out.hdrApplied) " | HDR" else ""
                val bytes=jpeg(out.ref,big?.image ?: out.data,width,height,desc)
                val ok=a.savePhoto(bytes,job.aspect,null,true,false,"_${tag}_SELFIE")

                if(ok) a.runOnUiThread {
                    val path=if(job.sensor!=null) "RAW" else "YUV"
                    val summary="$info\n$path  ·  $width × $height  ·  ${out.used} úteis de ${out.total} recebidos (${job.planned} pedidos)"+
                        if(out.hdrApplied) "\nHDR adaptativo • ${out.coverage}% da imagem com fusão"
                        else if(opt.hdr) "\nHDR indisponível • referência preservada"
                        else "\nPeso dos extras na área ${if(opt.face.detected) "facial" else "central"} · ${out.coverage}%"
                    result.text=UiLanguage.text(summary)+(if(opt.hdr) "\n"+hdrStatus(job) else "")
                }
            } catch(e:Throwable) {
                if(e !is Exception && e !is OutOfMemoryError) throw e

                val first=job.frames.firstOrNull()?.takeIf { it.data.size==opt.w*opt.h*3/2 }
                    ?: runCatching { job.hdrFrames.firstOrNull()?.let { SelfieFrame(it.ts,it.buffer.copyToArray()) } }.getOrNull()
                releaseHdr(job)
                if(job.sensor!=null) a.runOnUiThread {
                    if(useRaw()) { rejected();a.reconfigureCapture(true) }
                }
                val ok=first!=null && runCatching { a.savePhoto(jpeg(first,first.data),job.aspect,null,true,false) }.getOrDefault(false)
                a.runOnUiThread {
                    if(opt.hdr) result.text=hdrStatus(job)+"\n"+UiLanguage.text("HDR indisponível • referência preservada")
                    a.toast(if(ok) "Salvei um quadro sem fusão" else "Falha ao processar a selfie")
                }
            } finally {
                releaseHdr(job);job.frames.clear();job.results.clear()
                a.runOnUiThread { processing=false;a.photoBusy=false }
            }
        } } catch(_:java.util.concurrent.RejectedExecutionException) {
            releaseHdr(job);job.frames.clear();job.results.clear()
            processing=false;a.ui.post { a.photoBusy=false }
        }
    }
}
