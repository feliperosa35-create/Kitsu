package com.example.procam

import android.graphics.Color
import android.hardware.camera2.*
import android.os.SystemClock
import kotlin.math.abs

/** Short, cancellable sequence. Only frames acknowledged by both Camera2 and GL count. */
internal class KLogCalibration(
    private val a: MainActivity,
    val key: String,
    private val sweep: Boolean,
    private val readOnly:Boolean,
    private val progress: (String)->Unit,
    private val done: (Double?,KResponse?,String)->Unit
) {
    private val session=a.session
    private val manual=a.swManual.isChecked
    private val exposure=a.manualExposure()
    private val wb=a.spWb.selectedItemPosition
    private val ev=a.evValue
    private val zoom=a.effectiveZoom()
    private val times=if (sweep) listOf(-2,-1,0,1,2).map {
        if (it<0) exposure.second shr -it else exposure.second shl it
    } else listOf(exposure.second)
    private val values=mutableListOf<Double>()
    private val actual=mutableListOf<Long>()
    private val samples=mutableListOf<Double>()
    private val exposures=mutableListOf<Long>()
    private var accepted=0
    private var previous=0L
    private var next=0L
    private var finished=false
    private val timeout=Runnable { finish("Sem quadros estáveis. Confira o cartão, a luz e o controle de exposição.") }
    @Volatile private var token:Any?=null

    fun begin() {
        if (sweep && (!manual || wb!=a.WB_LOCK)) return finish("Use ISO e obturador manuais e trave o balanço de branco.")
        if (sweep && (times.first()<a.expMin || times.last()>minOf(a.expMax,1_000_000_000L/a.fps)))
            return finish("Escolha um obturador mais rápido, por exemplo 1/160 a 30 fps, para permitir ±2 EV.")
        if (!manual && !a.swAeLock.isChecked) return finish("Trave a exposição ou use o modo manual.")
        startStep()
    }
    private fun startStep() {
        accepted=0
        samples.clear()
        exposures.clear()
        previous=a.film.logTimestamp
        token=Any()
        progress(if (sweep) "Medindo o cartão · ${values.size+1}/5 · mantenha a câmera imóvel" else "Medindo o cartão · mantenha a câmera imóvel")
        a.ui.removeCallbacks(timeout)
        a.ui.postDelayed(timeout,4500L)
        a.updateRepeating()
    }
    fun apply(b:CaptureRequest.Builder) {
        val id=token ?: return
        if (sweep && manual && valid()) b.set(CaptureRequest.SENSOR_EXPOSURE_TIME,times[values.size])
        b.setTag(id)
    }
    private fun valid() = !finished && session===a.session && session!=null && !a.recording &&
        manual==a.swManual.isChecked && wb==a.spWb.selectedItemPosition && ev==a.evValue &&
        zoom==a.effectiveZoom() && (!manual || exposure==a.manualExposure()) &&
        (manual || a.swAeLock.isChecked) && !a.film.logFailed && a.film.logLook?.monitor==false

    fun result(req: CaptureRequest,r:TotalCaptureResult) {
        val id=token ?: return
        if (req.tag!==id) return
        val ns=r.get(CaptureResult.SENSOR_EXPOSURE_TIME)
        val iso=r.get(CaptureResult.SENSOR_SENSITIVITY)
        val stamp=r.get(CaptureResult.SENSOR_TIMESTAMP) ?: return
        val locked=r.get(CaptureResult.CONTROL_AE_LOCK)
        val wbLock=r.get(CaptureResult.CONTROL_AWB_LOCK)
        val wbMode=r.get(CaptureResult.CONTROL_AWB_MODE)
        a.ui.post {
            if (id!==token) return@post
            if (!valid()) return@post cancel()
            if (!manual && locked==false) return@post
            if (sweep && wbMode!=CameraMetadata.CONTROL_AWB_MODE_OFF && wbLock!=true) return@post
            if (sweep && (ns==null || iso!=exposure.first || abs(ns.toDouble()/times[values.size]-1)>.04)) return@post
            val frame=a.film.logTimestamp
            if (++accepted<=4 || frame<=previous || abs(frame-stamp)>180_000_000L || SystemClock.uptimeMillis()<next) return@post
            previous=frame
            next=SystemClock.uptimeMillis()+75
            val value=readCenter() ?: return@post
            samples.add(value)
            exposures.add(ns ?: 0L)
            if (samples.size<7) return@post
            val v=KLog.stable(samples) ?: return@post finish("Medição instável. Evite sombras e luz pulsante.")
            values.add(v)
            actual.add(exposures.sorted()[3])
            if (values.size<times.size) return@post startStep()
            val center=values[values.size/2]
            if (readOnly) {
                val delta=KLog.grayEv(center)
                val tip=if (abs(delta)<.06) "Exposição próxima do alvo."
                    else "Ajuste estimado %+.2f EV. Meça novamente.".format(delta)
                return@post finish("Visor %.1f%% · alvo 42%%. ".format(100*(if(a.kncsActive && a.kncs.log2) Kncs.encode2(center) else KLog.encode(center)))+tip)
            }
            val g=KLog.grayGain(center)
            if (!KLog.safeGain(g)) return@post finish("Cinza fora do limite. " +
                if (center<KLog.GRAY) "Aumente a exposição e repita." else "Reduza a exposição e repita.")
            val response=if (sweep) runCatching { KResponse.fit(values,actual) }.getOrNull()
                ?: return@post finish("Resposta irregular. Perfil anterior preservado.") else null
            finish(if (sweep) "Perfil híbrido medido e salvo nesta lente." else "Cinza ajustado para 42% nesta lente.",g,response)
        }
    }

    private fun readCenter():Double? {
        val bitmap=runCatching { a.film.getBitmap(100,100) }.getOrNull() ?: return null
        val pixels=DoubleArray(256)
        var n=0
        var chroma=0.0
        try {
            for (y in 42..57) for (x in 42..57) {
                val p=bitmap.getPixel(x,y)
                val r=Color.red(p); val g=Color.green(p); val b=Color.blue(p)
                chroma+=maxOf(r,g,b)-minOf(r,g,b)
                val code=(.2126*r+.7152*g+.0722*b)/255
                pixels[n++]=if(a.kncsActive && a.kncs.log2) Kncs.decode2(code) else KLog.decode(code)
            }
        } finally { bitmap.recycle() }
        pixels.sort()
        val mid=pixels[128]
        return mid.takeIf { chroma/256<=12 && pixels[230]-pixels[25]<=.24*mid && pixels[10]>.003 && pixels[245]<.9 }
    }
    fun cancel() = finish("Medição cancelada.")
    private fun finish(msg:String,g:Double?=null,response:KResponse?=null) {
        if (finished) return
        finished=true
        token=null
        a.ui.removeCallbacks(timeout)
        done(g,response,msg)
    }
}
