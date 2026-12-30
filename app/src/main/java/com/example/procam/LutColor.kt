package com.example.procam

import kotlin.math.*

internal object LutColor {
    private val linear = FloatArray(256) { linear(it/255f) }
    fun linear(value:Float) = if(value<=.04045f) value/12.92f else ((value+.055f)/1.055f).pow(2.4f)
    fun encode(x:Float) = if(x<=.0031308f) 12.92f*x else 1.055f*x.pow(1f/2.4f)-.055f
    fun smooth(a:Float,b:Float,x:Float):Float {
        val t=((x-a)/(b-a)).coerceIn(0f,1f)
        return t*t*(3f-2f*t)
    }
    fun distance(a:Float,b:Float)=abs((a-b+540f)%360f-180f)
    fun response(x:Float) = x*(.55f+.45f*abs(x))
    fun lab(rgb:Int,out:FloatArray) {
        lab(linear[rgb ushr 16 and 255],linear[rgb ushr 8 and 255],linear[rgb and 255],out,0)
    }
    fun lab(r:Float,g:Float,b:Float,out:FloatArray,i:Int) {
        val x=cbrt(.41222147f*r+.53633254f*g+.05144599f*b)
        val y=cbrt(.21190350f*r+.68069955f*g+.10739696f*b)
        val z=cbrt(.08830246f*r+.28171884f*g+.6299787f*b)
        val a=1.9779985f*x-2.4285922f*y+.4505937f*z
        val bb=.02590404f*x+.78277177f*y-.80867577f*z
        out[i]=(.21045426f*x+.7936178f*y-.00407205f*z).coerceIn(0f,1f)
        out[i+1]=sqrt(a*a+bb*bb)
        out[i+2]=(atan2(bb,a)*57.29578f+360f)%360f
    }
    fun rgb(l:Float,a:Float,b:Float,d:FloatArray) {
        var x=l+.39633778f*a+.21580376f*b
        var y=l-.10556135f*a-.06385417f*b
        var z=l-.08948418f*a-1.2914855f*b
        x=x*x*x; y=y*y*y; z=z*z*z
        d[0]=4.0767417f*x-3.3077116f*y+.23096994f*z
        d[1]=-1.268438f*x+2.6097574f*y-.3413194f*z
        d[2]=-.00419609f*x-.7034186f*y+1.7076147f*z
    }
    fun swatch(degrees:Float,light:Float=.72f,chroma:Float=.15f):Int {
        val rgb=FloatArray(3)
        val a=degrees*.017453293f
        rgb(light,chroma*cos(a),chroma*sin(a),rgb)
        var out=-0x1000000
        for(k in 0..2) out=out or ((encode(rgb[k].coerceIn(0f,1f))*255f+.5f).toInt() shl (16-k*8))
        return out
    }

    // Bradford em RGB linear. O ajuste é relativo ao branco D65 do sinal sRGB.
    fun adaptation(temp:Float,tint:Float):FloatArray {
        fun mul(a:FloatArray,b:FloatArray)=FloatArray(9) { i ->
            val j=(i/3)*3
            val k=i%3
            a[j]*b[k]+a[j+1]*b[k+3]+a[j+2]*b[k+6]
        }
        val toXyz=floatArrayOf(.4124564f,.3575761f,.1804375f,.2126729f,.7151522f,.072175f,.0193339f,.119192f,.9503041f)
        val back=floatArrayOf(3.2404542f,-1.5371385f,-.4985314f,-.969266f,1.8760108f,.041556f,.0556434f,-.2040259f,1.0572252f)
        val b=floatArrayOf(.8951f,.2664f,-.1614f,-.7502f,1.7135f,.0367f,.0389f,-.0685f,1.0296f)
        val inv=floatArrayOf(.986993f,-.1470543f,.1599627f,.4323053f,.5183603f,.0492912f,-.0085287f,.0400428f,.9684867f)
        val x=.3127f+temp*.047f+tint*.009f
        val y=.3290f+temp*.022f-tint*.03f
        fun cone(i:Int,u:Float,v:Float)=(b[i]*u+b[i+1]*v+b[i+2]*(1-u-v))/v
        val gain=FloatArray(9)
        for(i in 0..2) gain[i*4]=cone(i*3,x,y)/cone(i*3,.3127f,.3290f)
        return mul(mul(back,inv),mul(gain,mul(b,toXyz)))
    }
}

internal class LutSelection(r:LutRecipe) {
    private val sample=FloatArray(3).also { LutColor.lab(r["picked"],it) }
    private val enabled=r["picked"]>=0
    private val hue=r["range"]*.1f
    private val chroma=r.unit("chroma")*.35f
    private val lum=r.unit("lightness")
    private val fade=1f-r.unit("feather").coerceAtLeast(.02f)
    fun weight(l:Float,c:Float,h:Float):Float {
        if(!enabled) return 0f
        val d=max(abs(c-sample[1])/chroma,abs(l-sample[0])/lum)
        if(d>=1f) return 0f
        val dh=if(sample[1]<.016f) 0f else LutColor.distance(h,sample[2])/hue
        return 1f-LutColor.smooth(fade,1f,max(d,dh))
    }
}

internal class LutCompiler(private val useNative:Boolean=true) {
    // Duas grades por compilador, uma para prévia e outra para a versão final.
    private var preview:FloatArray?=null
    private var final:FloatArray?=null
    private var work=FloatArray(0)
    private val hShift=FloatArray(721)
    private val hSat=FloatArray(721)
    private val hLight=FloatArray(721)
    private val tone=FloatArray(1025)
    private val tintA=FloatArray(1025)
    private val tintB=FloatArray(1025)
    private val toneSat=FloatArray(1025)
    private val customRamps by lazy { FloatArray(3*4097) }
    private var lastChannels:List<List<Knot>>?=null
    private fun outputRamps(r:LutRecipe,curves:Array<LutCurve>):FloatArray {
        if(r.lines.keys.none { it in 0..4 && it!=1 }) return DEFAULT_RAMPS
        val channels=listOf(r.points(0),r.points(2),r.points(3),r.points(4))
        if(channels!=lastChannels) {
            for(i in 0..4096) {
                val common=curves[0].at(ENCODED[i])
                for(k in 0..2) customRamps[k*4097+i]=curves[k+2].at(common)*255f
            }
            lastChannels=channels
        }
        return customRamps
    }
    var nativeUsed=false
        private set
    private fun basis(n:Int):FloatArray {
        val size=n*n*n*3
        val store=if(n>=33) final else preview
        if(store!=null && store.size==size) return store
        val a=FloatArray(size)
        val c=FloatArray(n) { LutColor.linear(it/(n-1f)) }
        var i=0
        for(g in c) for(b in c) for(r in c) {
            LutColor.lab(r,g,b,a,i)
            i+=3
        }
        if(n>=33) final=a else preview=a
        return a
    }
    fun build(recipe:LutRecipe,n:Int):Lut {
        require(n in 5..49)
        val r=recipe.colorOnly()
        val base=basis(n)
        val len=base.size
        if(work.size<len) work=FloatArray(len)
        val lab=work
        fun v(k:String)=LutColor.response(r.unit(k))
        val curves=Array(9){LutCurve(r.points(it))}
        val centers=LutTools.hues
        val widths=FloatArray(8){r["width"+it]*.1f}
        val shifts=FloatArray(8){v("h"+it+"h")*30f}
        val saturation=FloatArray(8){v("h"+it+"s")}
        val lights=FloatArray(8){v("h"+it+"l")*.135f}
        for(i in 0..720) {
            val h=i*.5f
            val x=i/720f
            var shift=(curves[5].at(x)-.5f)*100f
            var sat=curves[6].at(x)*2f
            var brightness=(curves[7].at(x)-.5f)*.32f
            for(k in 0..7) {
                if(shifts[k]==0f && saturation[k]==0f && lights[k]==0f) continue
                val distance=LutColor.distance(h,centers[k].toFloat())
                if(distance>=widths[k]) continue
                val weight=.5f+.5f*cos(PI.toFloat()*distance/widths[k])
                // O matiz se desloca em relação à cor original. Saturação nunca puxa ao centro.
                shift+=shifts[k]*weight
                sat*=1f+saturation[k]*weight
                brightness+=lights[k]*weight
            }
            hShift[i]=shift
            hSat[i]=sat
            hLight[i]=brightness
        }
        val gain=2f.pow(r["ev"]/300f)
        val pivot=r.unit("pivot")
        val balance=v("balance")*.18f
        val span=.08f+.27f*r.unit("blend")
        val zA=FloatArray(4)
        val zB=FloatArray(4)
        val zY=FloatArray(4)
        for((j,w) in LutTools.wheels.withIndex()) {
            val angle=r[w[0].key]*.0017453293f
            val power=v(w[1].key)*.14f
            zA[j]=power*cos(angle); zB[j]=power*sin(angle); zY[j]=v(w[2].key)*.16f
        }
        val gamma=2f.pow(-.65f*v("illum"))
        val contrast=v("contrast")*1.55f
        val bright=v("bright")*.19f
        val shadows=v("shadow")*.13f
        val highlights=v("highl")*.13f
        val whites=v("whites")*.11f
        val blacks=v("blacks")*.11f
        val fade=v("fade")*.22f
        var last=0f
        for(i in tone.indices) {
            val x=i/1024f
            var y=x*gain
            if(gain>1f && y>.76f) {
                val excess=y-.76f
                y=.76f+excess/(1f+excess*(1f/.24f-1f/(gain-.76f)))
            }
            y=y.coerceIn(0f,1f).pow(gamma)
            val mids=4f*y*(1f-y)
            y += mids*(bright+contrast*(y-pivot)*.5f)
            val low=1f-LutColor.smooth(.2f,.63f,y)
            val hi=LutColor.smooth(.42f,.85f,y)
            y+=shadows*low*LutColor.smooth(0f,.22f,y) + highlights*hi*(1f-LutColor.smooth(.85f,1f,y)) +
                blacks*(1f-LutColor.smooth(0f,.28f,y)) + whites*LutColor.smooth(.75f,1f,y)
            val s=1f-LutColor.smooth(.35f-span,.35f+span,x+balance)
            val h=LutColor.smooth(.72f-span,.72f+span,x+balance)
            val m=(1f-s-h).coerceAtLeast(0f)
            val guard=LutColor.smooth(0f,.18f,x)*(1f-LutColor.smooth(.88f,1f,x))
            tintA[i]=(s*zA[0]+m*zA[1]+h*zA[2]+zA[3])*guard
            tintB[i]=(s*zB[0]+m*zB[1]+h*zB[2]+zB[3])*guard
            y+=mids*(s*zY[0]+m*zY[1]+h*zY[2]+zY[3])
            y=fade+(1f-fade)*y
            last=max(last,y.coerceIn(0f,1f))
            tone[i]=curves[1].at(last)
            toneSat[i]=2f*curves[8].at(x)
        }
        val sel=LutSelection(r)
        val usePoint=r["picked"]>=0
        val dh=v("pointh")*60f
        val ds=v("points")
        val dl=v("pointl")*.2f
        val allHue=v("hue")*60f
        val allSat=1f+v("sat")
        val vibrance=v("vib")
        val protect=r.unit("skin")
        for(i in 0 until len step 3) {
            val l=base[i]
            val c=base[i+1]
            val h=base[i+2]
            val u=(l*1024f).toInt().coerceAtMost(1023)
            val f=l*1024f-u
            val k=(h*2f).toInt().coerceIn(0,719)
            val t=h*2f-k
            val colored=LutColor.smooth(.008f,.06f,c)
            val w=if(usePoint) sel.weight(l,c,h) else 0f
            val angle=(h+allHue+interpolate(hShift,k,t)*colored+w*dh)*.017453293f
            val skin=(1f-LutColor.smooth(10f,40f,LutColor.distance(h,52f)))*protect
            val vib=1f+vibrance*(1f-LutColor.smooth(.03f,.25f,c))*(1f-skin)
            val sat=c*allSat*(1f+colored*(interpolate(hSat,k,t)-1f))*(1f+w*ds)*interpolate(toneSat,u,f)*vib
            val y=interpolate(tone,u,f)
            lab[i]=(y+(colored*interpolate(hLight,k,t)+w*dl)*4f*y*(1f-y)).coerceIn(0f,1f)
            lab[i+1]=sat*cos(angle)+interpolate(tintA,u,f)
            lab[i+2]=sat*sin(angle)+interpolate(tintB,u,f)
        }
        val matrix=LutColor.adaptation(v("temp"),v("tint"))
        val output=ByteArray(n*n*n*4)
        val ramps=outputRamps(r,curves)
        // Para grades pequenas, evita a cópia das rampas de 48 KiB pela JNI a cada movimento.
        val half = if(n>=33) ShortArray(output.size) else null
        nativeUsed=n>=17 && useNative && try { NativeCore.available && NativeCore.finishLutFp(lab,matrix,ramps,output,half) }
            catch (_: UnsatisfiedLinkError) { false }
        if(!nativeUsed) finish(lab,matrix,ramps,output,half)
        return Lut("Meu LUT",n,output,half)
    }

    private fun interpolate(table:FloatArray,i:Int,f:Float) =
        table[i]+f*(table[i+1]-table[i])

    private fun finish(lab:FloatArray,m:FloatArray,ramp:FloatArray,out:ByteArray,half:ShortArray?) {
        val rgb=FloatArray(3)
        for(p in 0 until out.size/4) {
            val i=p*3
            val l=lab[i]; val a=lab[i+1]; val b=lab[i+2]
            LutColor.rgb(l,a,b,rgb)
            if(!inside(rgb)) {
                var lo=0f; var hi=1f
                repeat(8) {
                    val f=(lo+hi)*.5f
                    LutColor.rgb(l,a*f,b*f,rgb)
                    if(inside(rgb)) lo=f else hi=f
                }
                LutColor.rgb(l,a*lo,b*lo,rgb)
            }
            for(k in 0..2) {
                val j=k*3
                val x=(m[j]*rgb[0]+m[j+1]*rgb[1]+m[j+2]*rgb[2]).coerceIn(0f,1f)*4096f
                val ix=min(x.toInt(),4095)
                val q=4097*k+ix
                val value=ramp[q]+(x-ix)*(ramp[q+1]-ramp[q])
                out[p*4+k]=(value+.5f).toInt().toByte()
                half?.set(p*4+k, toHalfBits(value/255f))
            }
            out[p*4+3]=(-1).toByte()
            half?.set(p*4+3, toHalfBits(1f))
        }
    }
    private fun inside(c:FloatArray) = c[0] in -.00001f..1.00001f && c[1] in -.00001f..1.00001f && c[2] in -.00001f..1.00001f
    companion object {
        private val ENCODED=FloatArray(4097){ LutColor.encode(it/4096f) }
        private val DEFAULT_RAMPS=FloatArray(3*4097){ ENCODED[it%4097]*255f }
    }
}
