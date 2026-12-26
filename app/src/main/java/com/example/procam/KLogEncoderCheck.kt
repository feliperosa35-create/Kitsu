package com.example.procam

import android.media.*
import kotlin.math.max

internal fun EncConfig.forLog(advanced:Boolean):EncConfig {
    val name=if (advanced) encoderName else null
    val limits=runCatching {
        val selected=EncoderFactory.pick(mime,name)
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull { it.name==selected }
            ?.getCapabilitiesForType(mime)?.videoCapabilities?.bitrateRange
    }.getOrNull()
    val target=max(bitrate,KLog.floorBps(width,height,fps,mime==EncoderScanner.HEVC))
    val mode=if (advanced && bitrateMode==MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR) bitrateMode
        else MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR
    return copy(encoderName=name,bitrate=limits?.clamp(target) ?: target,bitrateMode=mode,
        profile=null,hdr=0,bt709=true,fullRange=false,bFrames=0,lowLatency=false,
        iFrameSec=if (advanced) iFrameSec else 1f)
}

