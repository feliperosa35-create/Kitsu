package com.example.procam

import android.hardware.camera2.CaptureResult as CR
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CameraMetadata
import android.media.Image
import android.media.ImageReader
import android.os.SystemClock
import android.util.Size
import android.view.Surface
import java.nio.ByteBuffer
import kotlin.math.min

/** Imagem e metadados são pareados pelo timestamp do sensor. A fila só retém uma imagem. */
internal class KLogRaw(
    private val plan: RawPlan, out: Size, gain: Double, private val fps: Int,
    private val film: FilmView, private val owner: KLogWriter,
    private val ready: (RawProbe.Result) -> Unit, private val error: (String) -> Unit
) {
    private val gl = checkNotNull(film.logHandler)
    private val base = FloatArray(19)
    private var withMap = FloatArray(0)
    @Volatile private var appliedMaps=0
    @Volatile private var neutralMaps=0
    @Volatile private var missingMaps=0
    @Volatile private var boostMin=Int.MAX_VALUE
    @Volatile private var boostMax=0
    @Volatile private var boostDefaults=0
    @Volatile private var requestMap=plan.mapSupported
    private val geo: IntArray
    private val rgba = ByteBuffer.allocateDirect(out.width*out.height*4)
    private val kncs = film.kncs
    private val table = ByteBuffer.allocateDirect(KLog.RAW_BYTES).apply { put(KLog.rawTable(gain,kncs.enabled && kncs.log2)); rewind() }
    private val results = LinkedHashMap<Long,TotalCaptureResult>()
    private var pending: Image? = null
    private val probe=RawProbe(fps)
    private var lastTs = 0L
    private var failed = false
    @Volatile private var closed = false
    private val reader: ImageReader
    val surface: Surface get() = reader.surface

    init {
        val a = plan.active
        val evenLeft=(a.left+1) and -2
        val evenTop=(a.top+1) and -2
        val maxWidth=(a.right and -2)-evenLeft
        val maxHeight=(a.bottom and -2)-evenTop
        val scale = min(maxWidth.toDouble()/out.width, maxHeight.toDouble()/out.height)
        require(scale>=1.0) { "área Bayer alinhada insuficiente" }
        val w = (out.width*scale).toInt() and -2
        val h = (out.height*scale).toInt() and -2
        val left = ((a.left + (a.width()-w)/2) and -2).coerceAtLeast(evenLeft)
        val top = ((a.top + (a.height()-h)/2) and -2).coerceAtLeast(evenTop)
        geo = intArrayOf(plan.size.width,plan.size.height,0,left,top,w,h,out.width,out.height,
            plan.cfa,NativeCore.threads().coerceAtMost(4),a.left,a.top,a.width(),a.height(),0,0,plan.stream.bits)
        reader = ImageReader.newInstance(plan.size.width,plan.size.height,plan.format,3)
        try {
            reader.setOnImageAvailableListener({ r -> guarded {
                val img = r.acquireLatestImage() ?: return@guarded
                pending?.close()
                pending = img
                match()
            } }, gl)
        } catch (e: Throwable) { reader.close(); throw e }
    }

    fun configure(b:CaptureRequest.Builder) {
        if (!closed && requestMap) {
            try {
                b.set(CaptureRequest.STATISTICS_LENS_SHADING_MAP_MODE,
                    CameraMetadata.STATISTICS_LENS_SHADING_MAP_MODE_ON)
            } catch (_:IllegalArgumentException) { requestMap=false }
        }
    }

    // Camera2 supplies the *remaining* correction when SENSOR_INFO_LENS_SHADING_APPLIED is true.
    // Use only the current capture result, never a cached full lens profile or a previous frame.
    private fun mapFor(r:TotalCaptureResult):FloatArray? {
        val map=r.get(CR.STATISTICS_LENS_SHADING_CORRECTION_MAP) ?: return null
        val cols=map.columnCount
        val rows=map.rowCount
        if (cols !in 1..128 || rows !in 1..128 || map.gainFactorCount!=cols*rows*4) return null
        val count=base.size+map.gainFactorCount
        if (withMap.size!=count) withMap=FloatArray(count)
        map.copyGainFactors(withMap,base.size)
        var changed=false
        for (i in base.size until count) {
            val v=withMap[i]
            if (!v.isFinite() || v<=0f) return null
            if (v!=1f) changed=true
        }
        if (!changed) return base
        geo[15]=cols
        geo[16]=rows
        return withMap
    }

    private fun metadata(r:TotalCaptureResult,send:Boolean):FloatArray {
        geo[15]=0
        geo[16]=0
        val color=try { mapFor(r) } catch (_:RuntimeException) { null }
        val boost=r.get(CR.CONTROL_POST_RAW_SENSITIVITY_BOOST)?.takeIf {
            it>0 && plan.boostRange?.contains(it)!=false
        }
        val percent=boost ?: 100
        if (send) {
            when {
                color==null -> missingMaps++
                color===base -> neutralMaps++
                else -> appliedMaps++
            }
            if (boost==null) boostDefaults++
            boostMin=minOf(boostMin,percent)
            boostMax=maxOf(boostMax,percent)
        }
        return (color ?: base).also { it[18]=percent/100f }
    }

    fun report():String {
        val kind=when(plan.sensorShaded) {
            true -> "residual"
            false -> "completo"
            null -> "do sensor"
        }
        val range=when {
            boostMax==0 -> "sem dados"
            boostMin==boostMax -> "$boostMax%"
            else -> "$boostMin–$boostMax%"
        }
        return "\nMapa $kind · $appliedMaps aplicados · $neutralMaps neutros · $missingMaps ausentes ou inválidos" +
            "\nGanho pós-sensor $range · $boostDefaults quadros sem leitura válida"
    }

    private inline fun guarded(action: () -> Unit) {
        if (closed || failed) return
        try { action() } catch (e: Throwable) {
            failed = true

            error(e.message ?: "falha no fluxo RAW")
        }
    }

    fun result(result: TotalCaptureResult) {
        if (closed) return
        val ts = result.get(CR.SENSOR_TIMESTAMP) ?: return
        gl.post { guarded {
            results[ts] = result
            if (results.size > 6) results.remove(results.keys.first())
            match()
        } }
    }

    private fun match() {
        val img = pending ?: return
        val ts = img.timestamp
        val r = results.remove(ts) ?: return
        pending = null
        img.use {
            if (ts<=lastTs || closed || owner !== film.logWriter) return
            lastTs=ts
            val send=owner.armed
            val start=SystemClock.elapsedRealtimeNanos()
            val color=metadata(r,send)
            val wb = requireNotNull(r.get(CR.COLOR_CORRECTION_GAINS)) { "sem ganhos de branco" }
            val ccm = requireNotNull(r.get(CR.COLOR_CORRECTION_TRANSFORM)) { "sem matriz de cor" }
            val black = r.get(CR.SENSOR_DYNAMIC_BLACK_LEVEL)
            for (i in 0..3) color[i] = black?.getOrNull(i) ?: plan.black[i].toFloat()
            color[4] = (r.get(CR.SENSOR_DYNAMIC_WHITE_LEVEL) ?: plan.white).toFloat()
            wb.copyTo(color,5)
            for (i in 0..8) color[9+i]=ccm.getElement(i%3,i/3).toFloat()
            kncs.compose(color,9)
            val plane = img.planes.single()
            check(img.format==plan.format && img.width==plan.size.width && img.height==plan.size.height &&
                plane.pixelStride==(if(plan.stream.bits==16) 2 else 0)) { "formato RAW diferente do solicitado" }
            check(color[4]<=((1 shl plan.stream.bits)-1).toFloat()) { "nível de branco fora do formato" }
            geo[2]=plane.rowStride
            check(NativeCore.klogRaw(plane.buffer.slice(),rgba,table,geo,color)) { "quadro RAW inválido" }
            if (closed || owner !== film.logWriter) return
            film.drawLogRaw(owner,rgba,ts,send && owner.armed)
            if (!send) {
                val result=probe.add(ts,start,SystemClock.elapsedRealtimeNanos()) ?: return
                if (!result.accepted) error("Abaixo de $fps fps · "+result.text()) else ready(result)
            }
        }
    }

    // Continue consuming the remaining images without submitting work to the encoder.
    // The reader is released only after the previous session has drained.
    fun retire() {
        closed=true
        reader.setOnImageAvailableListener({ r ->
            try { r.acquireLatestImage()?.close() } catch (_:IllegalStateException) {}
        },gl)
        gl.post {
            pending?.close()
            pending=null
            results.clear()
        }
    }

    fun close() {
        closed = true
        reader.setOnImageAvailableListener(null,null)
        val release = Runnable {
            pending?.close()
            pending=null
            results.clear()
            reader.close()
        }
        if (!gl.post(release)) release.run()
    }
}
