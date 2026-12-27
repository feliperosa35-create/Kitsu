package com.example.procam

/** Pure capture policy; exact sensor capabilities and memory further cap the count in the controller. */
internal object SelfieHdrPolicy {
    const val AUTO=0
    const val MAX_FRAMES=12
    fun selection(value:Int)=if(value in 2..MAX_FRAMES) value else AUTO
    fun requested(mode:Int,iso:Int,exp:Long,backlit:Boolean,manual:Int=AUTO):Int {
        val chosen=selection(manual)
        if(chosen!=AUTO) return chosen
        if(mode==0) return 1
        if(mode==2) return 3
        return when {
            iso>=1200 || exp>=50_000_000L -> if(mode==3) 8 else 6
            backlit -> 5
            iso>=600 || exp>=30_000_000L -> 6
            else -> 3
        }
    }
    fun count(mode:Int,iso:Int,exp:Long,moving:Boolean,backlit:Boolean,single:Boolean,hot:Boolean,manual:Int=AUTO):Int {
        if(single || mode==0) return 1
        if(moving || exp>=100_000_000L) return if(mode==2) 1 else 2
        val desired=requested(mode,iso,exp,backlit,manual)
        return if(hot) minOf(3,desired) else desired
    }

    /** Java holds source arrays and output; native holds copies plus a luma work plane.
     * Camera buffers and JVM headroom are reserved separately. The result is a cap, not a demand. */
    fun memoryCap(frameBytes:Long,javaFree:Long,systemFree:Long,systemThreshold:Long,lowMemory:Boolean):Int {
        if(lowMemory || frameBytes<=0) return 1
        val mib=1024L*1024
        val javaFrames=(javaFree-48*mib)/frameBytes-2
        val reserve=maxOf(128*mib,systemThreshold+32*mib)
        val systemFrames=(systemFree-reserve)/(2*frameBytes)-3
        return minOf(javaFrames,systemFrames).coerceIn(1,MAX_FRAMES.toLong()).toInt()
    }
    fun similarExposure(anchor:Double,other:Double)=anchor>0 && other>0 && other/anchor in 0.85..1.15
}
