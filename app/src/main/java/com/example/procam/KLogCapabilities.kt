package com.example.procam

import android.app.ActivityManager
import android.graphics.ImageFormat
import android.graphics.Rect
import android.hardware.camera2.CameraCharacteristics as CC
import android.hardware.camera2.CameraMetadata
import android.os.PowerManager
import android.util.Range
import android.util.Size
import kotlin.math.abs

internal data class RawPlan(val stream:RawStream, val active:Rect,val cfa:Int,val black:IntArray,
    val mapSupported:Boolean,val sensorShaded:Boolean?,val boostRange:Range<Int>?) {
    val size=Size(stream.width,stream.height)
    val white get()=stream.white
    val format get()=when(stream.bits) {10->ImageFormat.RAW10;12->ImageFormat.RAW12;else->ImageFormat.RAW_SENSOR}
}

internal data class RawOptions(val plans:List<RawPlan>,val reason:String,val report:String)

internal fun MainActivity.rawOptions(out:Size,preferred:String?=null):RawOptions {
    return try { inspectRaw(out,preferred) } catch (_:Exception) {
        RawOptions(emptyList(),"metadados da câmera incompletos","Não foi possível consultar os formatos RAW.")
    }
}

private fun MainActivity.inspectRaw(out:Size,preferred:String?):RawOptions {
    val map=requireNotNull(chars.get(CC.SCALER_STREAM_CONFIGURATION_MAP))
    val modes=listOf(16 to ImageFormat.RAW_SENSOR,12 to ImageFormat.RAW12,10 to ImageFormat.RAW10)
    val frame=chars.get(CC.SENSOR_INFO_PIXEL_ARRAY_SIZE)
    val active=chars.get(CC.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE) ?: chars.get(CC.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
    val white=chars.get(CC.SENSOR_INFO_WHITE_LEVEL) ?: 0
    val pattern=chars.get(CC.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT) ?: -1
    val black=chars.get(CC.SENSOR_BLACK_LEVEL_PATTERN)
    val mem=ActivityManager.MemoryInfo()
    getSystemService(ActivityManager::class.java)?.getMemoryInfo(mem)
    val hot=getSystemService(PowerManager::class.java)?.currentThermalStatus?.let {
        it>=PowerManager.THERMAL_STATUS_SEVERE
    }==true
    val cap=when(DeviceProfile.tier) {
        DeviceProfile.Tier.BASIC->4_300_000L
        DeviceProfile.Tier.LITE->8_500_000L
        else->16_500_000L
    }
    val preview=runCatching { map.getOutputMinFrameDuration(android.graphics.SurfaceTexture::class.java,videoSize) }
        .getOrDefault(0L)
    val limits=RawLimits(out.width,out.height,fps,cap,mem.availMem-mem.threshold,preview)
    val raw=mutableListOf<RawStream>()
    val rects=mutableMapOf<String,Rect>()
    val lines=mutableListOf<String>()
    fun ms(v:Long)=if (v<0) "?" else "%.2f ms".format(v/1e6)
    for ((bits,format) in modes) {
        val name=if (bits==16) "RAW_SENSOR" else "RAW$bits"
        val sizes=runCatching { map.getOutputSizes(format) }.getOrNull().orEmpty()
        if (sizes.isEmpty()) lines+="$name · sem saída anunciada"
        for (size in sizes) {
            val w=size.width
            val h=size.height
            // Packed bytes change storage, not the physical Bayer geometry.
            val rect=when {
                active==null->Rect()
                size==frame -> Rect(active)
                w==active.width() && h==active.height() -> Rect(0,0,w,h)
                else->Rect()
            }
            if (rect.left<0 || rect.top<0 || rect.right>w || rect.bottom>h) rect.setEmpty()
            val stream=RawStream(bits,w,h,
                runCatching { map.getOutputMinFrameDuration(format,size) }.getOrDefault(0L),
                runCatching { map.getOutputStallDuration(format,size) }.getOrDefault(-1L),
                (rect.right and -2)-((rect.left+1) and -2),
                (rect.bottom and -2)-((rect.top+1) and -2),white)
            raw+=stream
            rects[stream.id]=rect
            val duration=if(stream.minNs<=0) "?" else ms(stream.minNs)
            val blocked=limits.problem(stream)
            lines+="$name · $size · mínimo $duration · atraso ${ms(stream.stallNs)} · "+(blocked ?: "candidato")
        }
    }
    val reason=when {
        raw.isEmpty()->"esta câmera não anuncia saídas RAW"
        !NativeCore.available->"biblioteca nativa indisponível"
        DeviceProfile.safeMode->"modo seguro"
        fps !in 1..30 || out.width.toLong()*out.height>2_100_000 || videoSize.width>1920->"use até 1080p e 30 fps"
        abs(effectiveZoom()-1f)>=.001f->"use a lente em 1×"
        hot->"temperatura elevada"
        mem.lowMemory->"pouca memória livre"
        black==null || white<=0 || active==null->"faltam referências do sensor"
        pattern !in 0..3->"mosaico Bayer sem suporte"
        else->""
    }
    val ranked=if (reason.isEmpty()) limits.rank(raw,preferred) else emptyList()
    val message=reason.ifEmpty { if(ranked.isEmpty()) raw.firstNotNullOfOrNull(limits::problem)
        ?: "sem configuração RAW compatível" else "" }
    val plans=ranked.map {
        RawPlan(it,rects.getValue(it.id),pattern,IntArray(4) { i->requireNotNull(black).getOffsetForIndex(i%2,i/2) },
            chars.get(CC.STATISTICS_INFO_AVAILABLE_LENS_SHADING_MAP_MODES)
                ?.contains(CameraMetadata.STATISTICS_LENS_SHADING_MAP_MODE_ON)==true,
            chars.get(CC.SENSOR_INFO_LENS_SHADING_APPLIED), chars.get(CC.CONTROL_POST_RAW_SENSITIVITY_BOOST_RANGE))
    }
    val header="Câmera $cameraId · $out · $fps fps\nPerfil ${DeviceProfile.tier} · limite ${cap/1e6} MP · branco $white"
    return RawOptions(plans,message,header+"\n"+lines.joinToString("\n"))
}
