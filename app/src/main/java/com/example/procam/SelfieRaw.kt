package com.example.procam

import android.graphics.ImageFormat
import android.hardware.camera2.*
import android.media.Image
import android.os.Build
import kotlin.math.*

internal object SelfieRaw {
    fun compatible(c:CameraCharacteristics,cap:Long):Boolean {
        val fmt=c.get(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT) ?: return false
        val size=c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?.getOutputSizes(ImageFormat.RAW_SENSOR)?.maxByOrNull { it.width.toLong()*it.height } ?: return false
        return fmt in 0..3 && size.width.toLong()*size.height<=cap &&
            min(size.width,size.height)>=240 && size.width%2==0 && size.height%2==0 &&
            c.get(CameraCharacteristics.SENSOR_INFO_WHITE_LEVEL)!=null &&
            c.get(CameraCharacteristics.SENSOR_BLACK_LEVEL_PATTERN)!=null
    }
    fun copy(image:Image):ByteArray {
        val plane=image.planes[0]
        val buf=plane.buffer.duplicate()
        val off=buf.position()
        val stride=plane.rowStride
        val w=image.width
        require(plane.pixelStride==2 && stride>=w*2)
        val raw=ByteArray(w*image.height*2)
        for(y in 0 until image.height) {
            buf.position(off+y*stride)
            buf.get(raw,y*w*2,w*2)
        }
        return raw
    }
    fun process(job:SelfieShot):SelfieResult {
        val c=requireNotNull(job.sensor)
        val o=job.options
        val frames=job.frames.sortedBy { it.ts }
        val first=frames.firstOrNull { job.results[it.ts]!=null } ?: frames.first()
        val res=job.results[first.ts]
        val pattern=requireNotNull(c.get(CameraCharacteristics.SENSOR_BLACK_LEVEL_PATTERN))
        val black=if(Build.VERSION.SDK_INT>=24) res?.get(CaptureResult.SENSOR_DYNAMIC_BLACK_LEVEL) else null
        val white=if(Build.VERSION.SDK_INT>=24) res?.get(CaptureResult.SENSOR_DYNAMIC_WHITE_LEVEL) else null
        val levels=IntArray(4){ black?.getOrNull(it)?.roundToInt() ?: pattern.getOffsetForIndex(it%2,it/2) }
        val gains=res?.get(CaptureResult.COLOR_CORRECTION_GAINS)
        val neutral=res?.get(CaptureResult.SENSOR_NEUTRAL_COLOR_POINT)
        fun gain(i:Int):Float {
            val v=neutral?.getOrNull(i)?.toFloat() ?: 0f
            return if(v>0f) (1f/v).coerceIn(.5f,5f) else 1f
        }
        val wb=floatArrayOf(gains?.red ?: gain(0),gains?.greenEven ?: gain(1),
            gains?.greenOdd ?: gain(1),gains?.blue ?: gain(2))
        val matrix=res?.get(CaptureResult.COLOR_CORRECTION_TRANSFORM)
        val m=FloatArray(9){ matrix?.getElement(it%3,it/3)?.toFloat()?.takeIf { v -> v.isFinite() && abs(v)<5f }
            ?: if(it%4==0) 1f else 0f }
        val profile=res?.get(CaptureResult.SENSOR_NOISE_PROFILE)?.firstOrNull()
        val camera=BayerCamera(requireNotNull(c.get(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT)),
            levels,white ?: requireNotNull(c.get(CameraCharacteristics.SENSOR_INFO_WHITE_LEVEL)),wb,m,
            profile?.first?.toFloat() ?: (o.iso*0.000002f),profile?.second?.toFloat() ?: .000012f)
        val input=listOf(first)+frames.filter { it!==first }
        // Keep only compatible exposures, always retain the single-shot fallback.
        fun ev(r:TotalCaptureResult?)=(r?.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: 0L).toDouble()*
            (r?.get(CaptureResult.SENSOR_SENSITIVITY) ?: 0)
        val ref=ev(res)
        val selected=input.filter { it===first || (ref>0 && ev(job.results[it.ts])/ref in .91..1.09) }
        return BayerSelfie.merge(selected,o,camera,job.compare,frames.size)
    }
}
