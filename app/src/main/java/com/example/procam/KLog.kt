package com.example.procam

import kotlin.math.*

/** K-Log v1. Valores RGB normalizados. A faixa de vídeo pertence ao codificador. */
internal object KLog {
    const val TOE = .02
    const val B = .016
    const val GRAY = .09
    private const val H = TOE + B
    private val d = TOE / H + ln((1 + B) / H)

    fun encode(x: Double): Double {
        val v = x.coerceIn(0.0, 1.0)
        return (if (v <= TOE) v / H else TOE / H + ln((v + B) / H)) / d
    }

    fun decode(y: Double): Double {
        val q = y.coerceIn(0.0, 1.0) * d
        return if (q <= TOE / H) q * H else H * exp(q - TOE / H) - B
    }

    // Exposição de referência: 0,09 no perfil equivale a 18% de luz na cena.
    // Ombro contínuo entre o branco difuso (0,90) e o pico (2,00).
    fun display(y: Double): Double {
        val x = 2 * decode(y)
        val h = (x - .90).coerceAtLeast(0.0)
        val v = if (x <= .90) x else .90 + h / (1 + (100.0 / 11) * h)
        return if (v < .018) 4.5 * v else 1.099 * v.pow(.45) - .099
    }

    fun points(count: Int): FloatArray {
        require(count in 3..4096)
        val a = FloatArray(count * 2)
        for (i in 1 until count) {
            val x = if (i == count - 1) 1.0 else H * ((1 + B) / H).pow((i - 1.0) / (count - 2)) - B
            a[2*i] = x.toFloat()
            a[2*i+1] = encode(x).toFloat()
        }
        return a
    }

    // The decoder always recovers exposed linear light up to the clipping point.
    fun trim(x: Double, gain: Double) = (gain*x).coerceIn(0.0,1.0)
    fun grayGain(x: Double) = GRAY / x
    fun grayEv(x: Double) = log2(grayGain(x))
    // Recover the same measured gray from a v1.1 rational gain without changing saved data.
    fun linearFromLegacy(old:Double) = if (safeGain(old)) GRAY+(1-GRAY)*old else 1.0

    fun srgbToLinear(v: Double) = if (v <= .04045) v / 12.92 else ((v + .055) / 1.055).pow(2.4)

    /** Inversa da interpolação linear realmente solicitada ao ISP, incluindo o trecho escuro. */
    fun unpack(y: Double, curve: FloatArray?): Double {
        if (curve == null) return srgbToLinear(y)
        var hi = 2
        while (hi < curve.size - 2 && y > curve[hi + 1]) hi += 2
        val a = curve[hi-1].toDouble()
        val b = curve[hi+1].toDouble()
        return curve[hi-2] + (curve[hi] - curve[hi-2]) * ((y - a) / (b - a)).coerceIn(0.0, 1.0)
    }

    const val TABLE = 16384
    const val RAW_BYTES = TABLE*2 + 4096
    fun rawTable(gain: Double, second:Boolean=false): ByteArray {
        val buf = java.nio.ByteBuffer.allocate(RAW_BYTES).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until TABLE) {
            val x=trim(i.toDouble() / (TABLE-1), gain)
            val log = if(second) Kncs.encode2(x) else encode(x)
            buf.putShort((65535 * log).roundToInt().toShort())
        }
        return buf.put(KBlue.bytes).array()
    }

    fun reserve(ev:Int,step:Float,lo:Int,hi:Int):Int {
        if (step<=0f || !step.isFinite() || lo>hi) return ev
        return (ev.toLong() - (1.0/step).roundToInt()).coerceIn(lo.toLong(),hi.toLong()).toInt()
    }
    fun density(x:Double) = 219 * ln(2.0) * x / (d * (max(TOE,x)+B))
    fun floorBps(w:Int,h:Int,fps:Int,hevc:Boolean):Int {
        val hd=w.toLong()*h<=1280*720
        val mb=if (hevc) (if (hd) 8 else 14) else (if (hd) 10 else 20)
        return ceil(mb*fps.coerceIn(24,30)/30.0).toInt()*1_000_000
    }
    fun safeGain(x: Double) = x in 0.70710678..1.41421357
    fun stable(samples: List<Double>): Double? {
        if (samples.size<5 || samples.any { !it.isFinite() || it !in .004.. .85 }) return null
        val s=samples.sorted()
        val m=s[s.size/2]
        return m.takeIf { s[s.size-2]-s[1] <= .06*m && abs(s.first()-m)+abs(s.last()-m) <= .18*m }
    }
}

/** Residual response relative to the nominal inverse. Measured on the hybrid preview only. */
internal data class KResponse(val x: List<Double>, val y: List<Double>) {
    init {
        require(x.size==7 && y.size==7)
        for (v in listOf(x,y)) {
            require(v.first()==0.0 && v.last()==1.0 && v.zipWithNext().all { (l,r) -> r-l>.002 })
        }
        require(x[3]==y[3] && KLog.safeGain(KLog.grayGain(x[3])))
        for (i in 1..6) require((y[i]-y[i-1])/(x[i]-x[i-1]) in .25..4.0)
    }
    fun map(v:Double):Double {
        val i=(1..6).firstOrNull { v<=x[it] } ?: return 1.0
        return y[i-1]+(y[i]-y[i-1])*(v-x[i-1])/(x[i]-x[i-1])
    }
    fun serialize()=(x+y).joinToString(",")
    companion object {
        fun fit(values:List<Double>,times:List<Long>):KResponse {
            require(times.size==5 && values.size==5 && times.all { it>0 })
            val target=times.map { values[2]*(it.toDouble()/times[2]) }
            return KResponse(listOf(0.0)+values+1.0,listOf(0.0)+target+1.0)
        }
        fun parse(s:String?)=runCatching {
            val v=s!!.split(",").map { it.toDouble() }
            KResponse(v.take(7),v.drop(7))
        }.getOrNull()
    }
}

internal data class KLogLook(val points:Int, val gain:Double, val monitor:Boolean, val response:KResponse?=null, val retinal:Int=0, val tuning:RetinalTuning=RetinalTuning(), val color:Kncs=Kncs.OFF) {
    val curve = if (points >= 3) KLog.points(points) else null
    fun linear(sample: Double) = KLog.unpack(sample, curve).let { response?.map(it) ?: it }
    fun table() = FloatArray(2048) { i ->
        val x=KLog.trim(linear((i % 1024) / 1023.0), gain)
        if (color.enabled) return@FloatArray x.toFloat()
        val log = KLog.encode(x)
        (if (i < 1024) log else KLog.display(log)).coerceIn(0.0,1.0).toFloat()
    }
}

internal data class RetinalTuning(
    val style:Int=1, val intensity:Int=100, val contrast:Int=14,
    val color:Int=18, val skin:Int=70, val compare:Int=0
) {
    val start get()=when(style){0->.72f; 2->.58f; else->.65f}
    val strength get()=when(style){0->.35f; 2->.65f; else->.50f}
    val dark get()=when(style){0->.18f; 2->.35f; else->.28f}
    fun diagnostic(view:Boolean)=if(view) compare.toFloat() else 0f
}
