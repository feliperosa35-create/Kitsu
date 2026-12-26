package com.example.procam

internal const val RETINAL_FRAGMENT = """
#extension GL_OES_EGL_image_external : require
precision highp float;

varying vec2 vUv;
uniform samplerExternalOES uTex;
uniform sampler2D uNoise;
uniform mat4 uTexMat;
uniform float uDither;
uniform float uRow;

uniform vec4 uStyle; // shoulder start, strength, dark full, mid boost
uniform vec4 uTune; // intensity, contrast, skin protection, preview mode
#define SHOULDER_START uStyle.x
#define SHOULDER_STR uStyle.y
#define DARK_FULL uStyle.z
#define MID_BOOST uStyle.w
#define HIGH_START uStyle.x
const float DARK_CUT=0.02;
const float HIGH_DESAT=0.65;

vec3 toLinear(vec3 c) {
    c=clamp(c,0.0,1.0);
    // uRow selects only the assumed ISP transfer, never a display LUT.
    if (uRow > 0.5)
        return mix(c/4.5, pow((c+0.099)/1.099,vec3(1.0/0.45)), step(vec3(0.081),c));
    return mix(c/12.92, pow((c+0.055)/1.055,vec3(2.4)), step(vec3(0.04045),c));
}

vec3 toRec709(vec3 c) {
    c = max(c, vec3(0.0));
    vec3 lo = 4.5 * c;
    vec3 hi = 1.099 * pow(c, vec3(0.45)) - 0.099;
    return mix(lo, hi, step(vec3(0.018), c));
}

vec3 rgbToOklab(vec3 c) {
    float l = 0.4122214708 * c.r + 0.5363325363 * c.g + 0.0514459929 * c.b;
    float m = 0.2119034982 * c.r + 0.6806995451 * c.g + 0.1073969566 * c.b;
    float s = 0.0883024619 * c.r + 0.2817188376 * c.g + 0.6299787005 * c.b;

    float l_ = pow(max(l, 0.0), 1.0 / 3.0);
    float m_ = pow(max(m, 0.0), 1.0 / 3.0);
    float s_ = pow(max(s, 0.0), 1.0 / 3.0);

    return vec3(
        0.2104542553 * l_ + 0.7936177850 * m_ - 0.0040720468 * s_,
        1.9779984951 * l_ - 2.4285922050 * m_ + 0.4505937099 * s_,
        0.0259040371 * l_ + 0.7827717662 * m_ - 0.8086757660 * s_
    );
}

vec3 oklabToRgb(vec3 lab) {
    float l_ = lab.x + 0.3963377774 * lab.y + 0.2158037573 * lab.z;
    float m_ = lab.x - 0.1055613458 * lab.y - 0.0638541728 * lab.z;
    float s_ = lab.x - 0.0894841775 * lab.y - 1.2914855480 * lab.z;

    float l = l_ * l_ * l_;
    float m = m_ * m_ * m_;
    float s = s_ * s_ * s_;

    return vec3(
         4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
        -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
        -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s
    );
}

float shoulder(float L) {
    if (L <= SHOULDER_START) return L;
    float u = (L - SHOULDER_START) / (1.0 - SHOULDER_START);
    float compressed = u + SHOULDER_STR*u*u*(1.0-u);
    return SHOULDER_START + (1.0 - SHOULDER_START) * compressed;
}

bool insideRgb(vec3 x) {
    return all(greaterThanEqual(x,vec3(0.0))) && all(lessThanEqual(x,vec3(1.0)));
}
vec3 fitChroma(float light, vec2 ab) {
    vec3 rgb=oklabToRgb(vec3(light,ab));
    if (insideRgb(rgb)) return rgb;
    float lo=0.0, hi=1.0;
    vec3 best=vec3(light*light*light);
    for (int i=0;i<8;++i) {
        float k=(lo+hi)*0.5;
        vec3 testRgb=oklabToRgb(vec3(light,ab*k));
        if (insideRgb(testRgb)) { lo=k; best=testRgb; } else { hi=k; }
    }
    return best;
}

void main() {
    vec2 uv = (uTexMat * vec4(vUv, 0.0, 1.0)).xy;
    vec3 src = texture2D(uTex, uv).rgb;

    if (uTune.w>1.5) {
        gl_FragColor=vec4(1.0-src.g,src.r*0.12,1.0-src.b*0.25,1.0);
        return;
    }
    if (uTune.w>0.5 && vUv.x<0.5) { gl_FragColor=vec4(src,1.0); return; }
    if (uTune.x<=0.0) { gl_FragColor=vec4(src,1.0); return; }
    // 1. Linearização e conversão perceptual
    vec3 lin = toLinear(src);
    vec3 lab = rgbToOklab(lin);

    // 2. Curva tonal (âncora em 0–1 + ombro nas altas luzes)
    float x=clamp(lab.x,0.0,1.0);
    float chroma=length(lab.yz);
    float hue=dot(lab.yz,vec2(0.78801,0.61566))/max(chroma,0.00001);
    float skin=smoothstep(0.82,0.975,hue)*smoothstep(0.012,0.045,chroma)
        *(1.0-smoothstep(0.155,0.25,chroma))*smoothstep(0.13,0.30,x)
        *(1.0-smoothstep(0.86,0.99,x))*uTune.z;
    float contrast=x+uTune.y*4.0*x*(1.0-x)*(x-0.5)*(1.0-0.70*skin);
    float L=clamp(shoulder(contrast),0.0,1.0);

    // 3. Envelope cromático acoplado à luminância
    float wDark = smoothstep(DARK_CUT, DARK_FULL, L);
    float wHigh = 1.0 - HIGH_DESAT * smoothstep(HIGH_START, 1.0, L);
    float wHunt = 1.0 + MID_BOOST * 4.0 * L * (1.0 - L);
    float sat=mix(wDark*wHigh*wHunt,1.0,0.85*skin);

    vec3 outLin = fitChroma(L, lab.yz * sat);

    // 4. Retorno para Rec.709 + Blue Noise Dither
    vec3 outRgb = mix(src,toRec709(clamp(outLin,0.0,1.0)),uTune.x);
    float n = (texture2D(uNoise, gl_FragCoord.xy / 64.0).r - 0.5) * uDither / 255.0;
    gl_FragColor = vec4(clamp(outRgb + n, 0.0, 1.0), 1.0);
}
"""
