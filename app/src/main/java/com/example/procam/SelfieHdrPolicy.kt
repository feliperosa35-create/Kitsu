package com.example.procam

/** Capture policy independent of Android; a target is never a guaranteed count. */
internal object SelfieHdrPolicy {
    const val AUTO=0
    const val MAX_FRAMES=12
    private const val MIB=1024L*1024
    enum class Reason { CAMERA, FLASH, MOVEMENT, EXPOSURE, THERMAL_MODERATE, THERMAL_SEVERE, HEAP, SYSTEM_MEMORY, NATIVE_BUDGET, ALLOCATION, BURST, THERMAL_RISE, TIMEOUT }
    data class Budget(val heap:Int,val system:Int,val native:Int) {
        val count get()=minOf(heap,system,native)
    }
    data class Decision(val target:Int,val count:Int,val reasons:List<Reason>)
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
    fun thermalCap(status:Int,exp:Long)=when {
        status>=3 -> 1
        status==2 -> if(exp>=50_000_000L) 6 else 8
        else -> MAX_FRAMES
    }
    fun decision(mode:Int,iso:Int,exp:Long,moving:Boolean,backlit:Boolean,canStack:Boolean,flash:Boolean,thermal:Int,budget:Budget,manual:Int=AUTO):Decision {
        val target=requested(mode,iso,exp,backlit,manual)
        val caps=mutableListOf<Pair<Reason,Int>>()
        if(!canStack || mode==0) caps.add(Reason.CAMERA to 1)
        if(flash) caps.add(Reason.FLASH to 1)
        if(moving) caps.add(Reason.MOVEMENT to if(mode==2) 1 else 2)
        if(exp>=100_000_000L) caps.add(Reason.EXPOSURE to if(mode==2) 1 else 2)
        if(thermal>=2) caps.add((if(thermal>=3) Reason.THERMAL_SEVERE else Reason.THERMAL_MODERATE) to thermalCap(thermal,exp))
        caps.add(Reason.HEAP to budget.heap)
        caps.add(Reason.SYSTEM_MEMORY to budget.system)
        caps.add(Reason.NATIVE_BUDGET to budget.native)
        val count=minOf(target,caps.minOf { it.second })
        return Decision(target,count,caps.filter { it.second<target && it.second==count }.map { it.first })
    }
    /** Native sources have one copy each; Java reserves only fixed-size output and encoding work.
     * Budgets are intentionally conservative estimates, not reservations or guarantees. */
    fun memoryBudget(frameBytes:Long,javaFree:Long,systemFree:Long,systemThreshold:Long,lowMemory:Boolean,modest:Boolean,cachedBytes:Long=0,extraOutput:Boolean=false):Budget {
        if(frameBytes<=0 || frameBytes>18_750_000L) return Budget(1,1,1)
        if(lowMemory) return Budget(12,1,12)
        val heapNeed=24*MIB+(if(extraOutput) 5 else 3)*frameBytes
        val heap=if(javaFree>=heapNeed) MAX_FRAMES else 1
        val reserve=maxOf(128*MIB,systemThreshold+32*MIB)
        // Reserve one extra source-sized allowance for overlapping face grids and local support maps.
        val work=16*MIB+(if(extraOutput) 7 else 5)*frameBytes
        fun frames(bytes:Long)=(bytes/frameBytes).coerceIn(1,MAX_FRAMES.toLong()).toInt()
        val system=frames(systemFree-reserve-work+cachedBytes.coerceIn(0,16*MIB))
        val native=frames((if(modest) 144 else 224)*MIB-work)
        return Budget(heap,system,native)
    }
    // FAST only for short HDR bursts. For longer bursts keep OFF if selected,
    // otherwise prefer MINIMAL. Null means that the driver has no compatible mode.
    fun noiseReduction(count:Int,available:IntArray,fast:Int,minimal:Int,off:Int,preferOff:Boolean=false):Int? =
        (if(count<=2) listOf(fast,minimal,off) else if(preferOff) listOf(off,minimal) else listOf(minimal,off)).firstOrNull { it in available }
    fun similarExposure(anchor:Double,other:Double)=anchor>0 && other>0 && other/anchor in 0.85..1.15
}
