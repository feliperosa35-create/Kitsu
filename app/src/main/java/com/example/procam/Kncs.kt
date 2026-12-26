package com.example.procam

import kotlin.math.*

/** Immutable snapshot. Input tags only affect imported cubes, never the film catalogue. */
internal data class Kncs(val enabled:Boolean=false, val curve:Int=0, val input:Int=0,
                         val log2:Boolean=false, val faithful:Boolean=false, val light:Float=0f) {
    val logName get() = if (enabled && log2) "K-Log 2" else "K-Log"
    val shaderCurve get() = if (enabled) (curve+1).toFloat() else 0f
    val shaderLog get() = if (!enabled) 0f else if(log2) 2f else 1f

    // Left multiply the sensor-to-working-space matrix. No additional frame, no new JNI ABI.
    fun compose(ccm:FloatArray, offset:Int) {
        if (!enabled) return
        for (i in offset until offset+3) {
            val r=ccm[i]; val g=ccm[i+3]; val b=ccm[i+6]
            ccm[i]=1.026f*r-.018f*g-.008f*b
            ccm[i+3]=.008f*r+1.004f*g-.012f*b
            ccm[i+6]=-.009f*r+.021f*g+.988f*b
        }
    }
    companion object {
        val OFF=Kncs()
        fun encode2(x:Double)=ln1p(44.0*x.coerceIn(0.0,1.0))/ln(45.0)
        fun decode2(y:Double)=expm1(ln(45.0)*y.coerceIn(0.0,1.0))/44.0
        val curves=listOf("K-Natural","K-Film","K-Soft","K-Dense","K-Linear")
        val inputs=listOf("Padrão do Kitsu","sRGB → sRGB","Rec.709 → Rec.709",
            "Linear → Linear","K-Log → Rec.709","K-Log 2 → Rec.709")
    }
}

/** The same matrix is used before the native RAW table and in the hybrid shader. */
internal object KncsShader {
    const val BASE = """
uniform highp vec4 uKncs;
uniform float uKncsSplit;
bool knBefore(float x) { return uKncsSplit>0.5 && x<0.5; }
vec3 knDivider(vec3 c,float x) {
    if (uKncsSplit>0.5 && abs(x-0.5)<0.0015) return vec3(0.96);
    return c;
}
vec3 knMatrix(vec3 c) {
    return max(vec3(0.0),vec3(dot(c,vec3(1.026,-0.018,-0.008)),
        dot(c,vec3(0.008,1.004,-0.012)),dot(c,vec3(-0.009,0.021,0.988))));
}
vec3 kn709(vec3 c) {
    return mix(4.5*c,1.099*pow(max(c,0.0),vec3(0.45))-0.099,step(vec3(0.018),c));
}
vec3 knLog(vec3 c, float variant) {
    c=clamp(c,0.0,1.0);
    if (variant>1.5) return log(1.0+44.0*c)/log(45.0);
    float toe=0.020/0.036;
    return (min(c,0.020)/0.036+log(max(c+0.016,0.036)/0.036))/(toe+log(1.016/0.036));
}
"""
    const val DISPLAY = BASE + """
vec3 knDecode(vec3 c) {
    return mix(c/12.92,pow(max((c+0.055)/1.055,0.0),vec3(2.4)),step(vec3(0.04045),c));
}
vec3 knEncode(vec3 c) {
    return mix(c*12.92,1.055*pow(max(c,0.0),vec3(1.0/2.4))-0.055,step(vec3(0.0031308),c));
}
vec3 knFrom709(vec3 c) {
    return mix(c/4.5,pow(max((c+0.099)/1.099,0.0),vec3(1.0/0.45)),step(vec3(0.081),c));
}
float knWarm(vec3 c) {
    vec3 v=c/max(max(c.r,c.g),max(c.b,0.04));
    return smoothstep(0.02,0.15,v.r-v.g)*smoothstep(-0.03,0.13,v.g-v.b)
        *(1.0-smoothstep(0.44,0.74,v.r-v.g));
}
uniform highp sampler2D uNaturalTable;
uniform highp float uNaturalLight;
vec3 knNatural(vec3 src) {
    vec3 v=clamp(src,0.0,1.0);
    vec3 p=v*32.0;
    float b=min(floor(p.b),31.0);
    vec2 uv=(vec2(33.0*b+p.r,p.g)+0.5)/vec2(1089.0,33.0);
    vec3 low=texture2D(uNaturalTable,uv).rgb;
    vec3 high=texture2D(uNaturalTable,uv+vec2(1.0/33.0,0.0)).rgb;
    vec3 d=(255.0*mix(low,high,p.b-b)-128.0)/1020.0;
    // Neutral-axis constraint for off-grid greys. Attenuate chromatic change only.
    float span=max(v.r,max(v.g,v.b))-min(v.r,min(v.g,v.b));
    const vec3 w=vec3(0.2126,0.7152,0.0722);
    float y=dot(v,w);
    float amount=1.0-uNaturalLight*(0.24+0.48*(1.0-smoothstep(0.10,0.52,y)));
    d=mix(vec3(dot(d,w)),d,smoothstep(0.0,0.038,span)*amount);
    return clamp(v+d,0.0,1.0);
}
vec3 knDisplay(vec3 src) {
    float curve=uKncs.x;
    if (curve<0.5 || uKncs.w>0.5) return src;
    if(curve<1.5) return knNatural(src);
    vec3 c=knEncode(knMatrix(knDecode(clamp(src,0.0,1.0))));
    float y=clamp(dot(c,vec3(0.2126,0.7152,0.0722)),0.0,1.0);
    float bend=y*(1.0-y);
    float s=1.0;
    float t=y;
    if (curve<2.5) { t+=bend*(0.46*(2.0*y-1.0)+0.05)+0.026*(1.0-y)-0.034*y; s=0.95; }
    else if (curve<3.5) { t+=bend*(0.28-0.38*y); s=0.91; }
    else if (curve<4.5) { t+=bend*(0.49*(2.0*y-1.0)-0.11); s=1.19; }
    // Keep warm hues close to source saturation. No face detection or skin brightening.
    float warm=knWarm(c);
    s=mix(s,1.0,warm*0.77);
    if (curve<4.5) {
        s*=1.0-0.085*smoothstep(0.76,1.0,y)-0.08*(1.0-smoothstep(0.01,0.15,y));
        s*=1.0-0.08*smoothstep(0.06,0.35,c.g-max(c.r,c.b));
    }
    vec3 d=(c-y)*s;
    float m=max(max(d.r,d.g),d.b)/max(1.0-t,0.0001);
    float n=-min(min(d.r,d.g),d.b)/max(t,0.0001);
    float q=max(m,n);
    if(q>0.90) d*=(0.90+0.10*(q-0.90)/(q-0.80))/q;
    return clamp(vec3(t)+d,0.0,1.0);
}
vec3 knInput(vec3 c) {
    float tag=uKncs.y;
    if (tag<1.5) return c;
    vec3 x=knDecode(c);
    if (tag<2.5) return kn709(x);
    if (tag<3.5) return x;
    return knLog(x*0.5,tag-3.0);
}
vec3 knOutput(vec3 c) {
    if (uKncs.y<1.5) return c;
    return knEncode(uKncs.y==3.0 ? c : knFrom709(c));
}
"""
}
