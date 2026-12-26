package com.example.procam

import kotlin.math.max

/** Pure selection policy. No model list. Reported durations and actual cadence are separate. */
internal data class RawStream(
    val bits:Int, val width:Int, val height:Int, val minNs:Long, val stallNs:Long,
    val activeWidth:Int, val activeHeight:Int, val white:Int
) {
    val name get()=if(bits==16) "RAW_SENSOR" else "RAW$bits"
    val id get()="${name}_${width}x$height"
    val pixels get()=width.toLong()*height
    val rowBytes get()=(width.toLong()*bits+7)/8
    fun memory(outputPixels:Long):Long {
        // Five input buffers, aligned rows, encoder and RGBA buffers.
        val row=(rowBytes+255) and -256L
        return 5L*row*height+12L*outputPixels
    }
}

internal data class RawLimits(val width:Int,val height:Int,val fps:Int,val maxPixels:Long,
                              val free:Long,val previewMinNs:Long=0L) {
    fun problem(s:RawStream):String? {
        if (fps !in 1..30 || width<2 || height<2) return "saída incompatível"
        if (s.bits !in listOf(10,12,16) || s.width !in 2..16384 || s.height !in 2..16384 ||
            s.width%2!=0 || s.height%2!=0 || (s.bits!=16 && s.width%4!=0)) return "geometria inválida"
        if (s.activeWidth<=0 || s.activeHeight<=0) return "área Bayer não identificada"
        if (s.activeWidth<width || s.activeHeight<height) return "área ativa menor que a saída"
        if (s.white !in 1 until (1 shl s.bits)) return "nível de branco incompatível"
        if (s.pixels>maxPixels) return "acima do limite de memória do perfil"
        if (s.memory(width.toLong()*height)>free) return "memória livre insuficiente"
        if (max(s.minNs,previewMinNs)>1_040_000_000L/fps) return "duração mínima acima do orçamento para $fps fps"
        // A nonzero stall is not by itself proof that repeated capture will fail.
        return null
    }
    fun rank(streams:List<RawStream>,preferred:String?=null):List<RawStream> {
        val budget=1_040_000_000L/fps.coerceAtLeast(1)
        fun risk(s:RawStream):Int {
            val min=max(s.minNs,previewMinNs)
            return when {
                s.stallNs>budget-min -> 2
                s.minNs<=0 || s.stallNs<0 -> 1
                else -> 0
            }
        }
        return streams.distinctBy { it.id }.filter { problem(it)==null }.sortedWith(
            compareBy<RawStream>({ it.id!=preferred }, { risk(it) },
                { it.pixels },{ -it.bits },{ it.stallNs }))
    }
}

internal object KLogPolicy {
    const val PAUSE_MS=10*60*1000L
    fun cooling(now:Long,failed:Long)=failed>0 && now>=failed && now-failed<PAUSE_MS
    fun points(supported:Boolean,max:Int,ceiling:Int=256):Int {
        val available=minOf(max,ceiling,256)
        return if (supported && available>=16) available else 0
    }
    fun lower(points:Int)=when { points>64 -> 64; points>16 -> 16; else -> 0 }
    fun optionalRates(exact:List<Int>)=listOf(20,15).filter { it in exact }
}

/** Runs only during preflight. Ignore warmup, then observe timestamps and end-to-end work. */
internal class RawProbe(private val fps:Int) {
    private val costs=LongArray(10)
    private var count=0
    private var first=0L
    private var last=0L
    private var gap=0L
    private var firstWall=0L
    data class Result(val rate:Double,val p90:Double,val accepted:Boolean) {
        fun text()="%.1f fps · processamento P90 %.1f ms".format(rate,p90)
    }
    fun add(timestamp:Long,start:Long,end:Long):Result? {
        if (count>=13 || timestamp<=last || end<start) return null
        if (count>=3) gap=max(gap,timestamp-last)
        last=timestamp
        count++
        if (count==3) { first=timestamp; firstWall=end }
        if (count<=3) return null
        costs[count-4]=end-start
        if (count<13) return null
        costs.sort()
        val period=1e9/fps
        val rate=1e10/(timestamp-first)
        val fits=rate>=fps*.95 && gap<=period*1.8 && end-firstWall<=period*11.5 &&
            costs[8]<=period && costs.average()<=period*.95
        return Result(rate,costs[8]/1e6,fits)
    }
}
