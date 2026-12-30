package com.example.procam

import kotlin.math.*

/** Bake the Retinal Oklab transform in the film renderer's green-row, blue-slice layout. */
internal object RetinalFilm {
    private fun smooth(x:Double,a:Double,b:Double):Double {
        val t=((x-a)/(b-a)).coerceIn(0.0,1.0)
        return t*t*(3-2*t)
    }
    private fun cube(v:Double)=v*v*v
    private fun rgb(l:Double,a:Double,b:Double,out:DoubleArray):Boolean {
        val x=cube(l+.3963377774*a+.2158037573*b)
        val y=cube(l-.1055613458*a-.0638541728*b)
        val z=cube(l-.0894841775*a-1.291485548*b)
        out[0]=4.076741662*x-3.307711591*y+.230969929*z
        out[1]=-1.268438005*x+2.609757401*y-.341319396*z
        out[2]=-.004196086*x-.703418615*y+1.707614701*z
        return out.all { it in -.000001..1.000001 }
    }
    fun bake(t:RetinalTuning,rec709:Boolean,size:Int=17):Lut {
        val scale=size-1.0
        val linear=DoubleArray(size) {
            val v=it/scale
            if(rec709) { if(v<.081) v/4.5 else ((v+.099)/1.099).pow(1/.45) }
            else if(v<=.04045) v/12.92 else ((v+.055)/1.055).pow(2.4)
        }
        val data=ByteArray(size*size*size*4)
        val half=if(size>=33) ShortArray(data.size) else null
        val out=DoubleArray(3)
        val start=t.start.toDouble()
        for(g in linear.indices) for(b in linear.indices) for(r in linear.indices) {
            val red=linear[r];val green=linear[g];val blue=linear[b]
            val x=Math.cbrt(.4122214708*red+.5363325363*green+.0514459929*blue)
            val y=Math.cbrt(.2119034982*red+.6806995451*green+.1073969566*blue)
            val z=Math.cbrt(.0883024619*red+.2817188376*green+.6299787005*blue)
            val l=(.2104542553*x+.793617785*y-.0040720468*z).coerceIn(0.0,1.0)
            val u=1.977998495*x-2.428592205*y+.45059371*z
            val v=.025904037*x+.782771766*y-.808675766*z
            val c=sqrt(u*u+v*v)
            val skin=smooth((u*.78801+v*.61566)/max(c,.00001),.82,.975)*smooth(c,.012,.045)*
                (1-smooth(c,.155,.25))*smooth(l,.13,.30)*(1-smooth(l,.86,.99))*t.skin/100
            var light=l+t.contrast*.04*l*(1-l)*(l-.5)*(1-.70*skin)
            if(light>start) {
                val h=(light-start)/(1-start)
                light+=(1-start)*t.strength*h*h*(1-h)
            }
            var sat=smooth(light,.02,t.dark.toDouble())*(1-.65*smooth(light,start,1.0))*
                (1+t.color*.04*light*(1-light))
            sat+=(1-sat)*.85*skin
            if(!rgb(light,u*sat,v*sat,out)) {
                var lo=0.0;var hi=sat
                repeat(8) {
                    val mid=(lo+hi)*.5
                    if(rgb(light,u*mid,v*mid,out)) lo=mid else hi=mid
                }
                rgb(light,u*lo,v*lo,out)
            }
            val offset=((g*size+b)*size+r)*4
            for(i in 0..2) {
                val a=out[i].coerceIn(0.0,1.0)
                val encoded=if(a<.018) 4.5*a else 1.099*a.pow(.45)-.099
                val original=(if(i==0) r else if(i==1) g else b)/scale
                val value=(original+(encoded-original)*t.intensity/100).coerceIn(0.0,1.0)
                data[offset+i]=(value*255).roundToInt().toByte()
                half?.set(offset+i,toHalfBits(value.toFloat()))
            }
            data[offset+3]=(-1).toByte()
            half?.set(offset+3,toHalfBits(1f))
        }
        return Lut("Retinal",size,data,half)
    }
}
