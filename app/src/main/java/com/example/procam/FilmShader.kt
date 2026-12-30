package com.example.procam

/**
 * Shader do modo Analógico. O MESMO código roda no preview ao vivo (samplerExternalOES, vindo da câmera)
 * e na revelação da foto em resolução cheia (sampler2D, vindo do JPEG), então o que você vê é o que sai.
 *
 * Ordem: geometria da lente (zoom, distorção, aberração) -> desfoque de borda -> brilho/halação/estria ->
 * vinheta e exposição (luz linear) -> curva de filme, mixer de cor, tons -> vazamento de luz, poeira, data -> grão.
 */
internal object FilmShader {

    const val VERTEX = """
attribute vec2 aPos;
uniform float uFlipY;
uniform mat2 uA;
varying vec2 vUv;
void main() {
    vUv = aPos * 0.5 + 0.5;
    vec2 p = uA * aPos;
    gl_Position = vec4(p.x, p.y * uFlipY, 0.0, 1.0);
}
"""

    const val COPY_EXTERNAL = """
#extension GL_OES_EGL_image_external : require
precision highp float;
varying vec2 vUv;
uniform highp samplerExternalOES uTex;
uniform mat4 uTexMat;
${KncsShader.DISPLAY}
void main() {
    vec4 src=texture2D(uTex, (uTexMat * vec4(vUv, 0.0, 1.0)).xy);
    gl_FragColor = vec4(knDivider(knBefore(vUv.x) ? src.rgb : knDisplay(src.rgb),vUv.x),src.a);
}
"""

    /**
     * [lite]: variante do VISOR durante a gravação. Mantém a cor, a LUT, a vinheta e o joelho idênticos ao arquivo,
     * mas não faz as passadas de vizinhança (desfoque, nitidez, brilho, halação, estria). O arquivo gravado usa o shader completo.
     */
    fun fragment(external: Boolean, taps: Int, lite: Boolean = false, liveLut: Boolean = false): String {
        val head = StringBuilder()
        if (external) head.append("#extension GL_OES_EGL_image_external : require\n")
        head.append("precision highp float;\n")
        head.append("#define NTAPS ").append(taps).append('\n')
        // amostras da nitidez: no máximo 6 (GLSL ES 1.00 não tem min() para inteiros)
        head.append("#define STAPS ").append(minOf(taps, 6)).append('\n')
        head.append("#define SAMPLER ").append(if (external) "samplerExternalOES" else "sampler2D").append('\n')
        if (lite) head.append("#define LITE 1\n")
        if (liveLut) head.append("#define LIVE_LUT 1\n")
        return head.toString() + KncsShader.DISPLAY + BODY
    }

    // Usa exatamente a curva de cor e o mixer do filme, em uma grade de cores.
    // A LUT de entrada continua em NEAREST (tetraédrica). Só a saída é filtrada.
    fun bakeFragment(edge: Int) = "#define BAKE_LUT 1\n#define LUT_EDGE $edge.0\n" + fragment(false, 2)

    // FILM_BODY_BEGIN
    /** hash e desenho do cartão/fundo, reaproveitados pelo atalho de LUT (DirectLut). */
    fun frameFunctions() = BODY.substring(BODY.indexOf("float hash12"), BODY.indexOf("float hash11")) +
        BODY.substring(BODY.indexOf("// ---------- molduras"), BODY.indexOf("void main()"))

    private const val BODY = """
varying vec2 vUv;
uniform highp SAMPLER uTex;
uniform sampler2D uStamp;
uniform mat4 uTexMat;
uniform float uAspect;
uniform float uSrcAspect;
uniform float uSeed;
uniform float uFrame;
uniform float uDustSeed;

uniform float uFrameType;
uniform float uTurn;
uniform float uCardK;
uniform vec4 uWin;
uniform float uPad;
uniform float uFx;

uniform float uCrop;
uniform float uDist;
uniform float uCA;
uniform float uSoft;
uniform float uGlow;
uniform float uStreak;
uniform float uVig;
uniform float uSharp;
uniform vec2 uDetail;
uniform float uReadInput;

uniform float uExp;
uniform float uContrast;
uniform vec3 uContrastRGB;
uniform float uSat;
uniform float uFade;
uniform float uWhite;
uniform vec3 uMixR;
uniform vec3 uMixG;
uniform vec3 uMixB;
uniform vec3 uShadowTint;
uniform vec3 uHiTint;
uniform float uBW;
uniform vec3 uBWW;
uniform float uGrain;
uniform float uGrainSize;
uniform float uChroma;
uniform float uHal;
uniform vec3 uHalColor;
uniform float uLeak;
uniform float uDust;
uniform float uIntensity;
uniform float uRetinalPreview;
uniform float uStampOn;
uniform vec4 uStampRect;

uniform float uWeave;
uniform float uFlicker;
uniform float uGate;
uniform float uMotion;
uniform highp sampler2D uLut;
uniform float uLutSize;
uniform float uLutOn;
// Direções das amostras em espiral (cos, sin, raio de NTAPS, raio de STAPS): calculadas uma vez na CPU em vez de cos/sin por amostra e por pixel.
uniform vec4 uSp[8];
uniform float uLod;          // 0 = completo; 1 sem estria; 2 sem brilho/halação; 3 sem desfoque e aberração (só o governador mexe)
uniform float uKnee;         // início do ombro com LUT (0.70 = antigo)
uniform float uLutLinear;    // 1 = a LUT espera luz linear (contrato .cube)
uniform vec3 uZone;          // quanto do efeito da LUT entra em sombras / meios-tons / realces (1,1,1 = como a LUT veio)
uniform float uSkinKeep;     // 0..1: devolve o tom de pele pré-LUT
uniform float uLutSat;       // saturação do efeito da LUT (1 = como veio)
uniform float uGrainRes;     // densidade do grão por resolução de saída (1 = 1080p)
uniform sampler2D uBlueNoise;
uniform float uBlueReady;

vec2 gCrop = vec2(1.0);
vec2 gRot = vec2(1.0, 0.0);

// gira o vetor por um ângulo por pixel (soma de ângulos: o mesmo resultado de cos(a0 + rot), sin(a0 + rot) sem trigonometria por amostra)
vec2 spin(vec2 d) { return vec2(d.x * gRot.x - d.y * gRot.y, d.x * gRot.y + d.y * gRot.x); }

float luma(vec3 c) { return dot(c, vec3(0.2126, 0.7152, 0.0722)); }

float hash12(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

float hash11(float p) {
    p = fract(p * 0.1031);
    p *= p + 33.33;
    p *= p + p;
    return fract(p);
}

float vnoise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    float a = hash12(i);
    float b = hash12(i + vec2(1.0, 0.0));
    float c = hash12(i + vec2(0.0, 1.0));
    float d = hash12(i + vec2(1.0, 1.0));
    return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}

vec3 tap(vec2 uv) {
    vec2 t = (uTexMat * vec4(clamp(uv, 0.0, 1.0), 0.0, 1.0)).xy;
    return texture2D(uTex, t).rgb;
}

// amostra no espaço da "janela" (a foto dentro da moldura); sem moldura gCrop = 1
vec3 tapw(vec2 w) { return tap(0.5 + (w - 0.5) * gCrop); }

float sig(float z) { return 1.0 / (1.0 + exp(-z)); }

// curva em S (c > 1 endurece, c < 1 achata)
float curve(float x, float c) {
    if (c >= 1.0) {
        // sig(-3) = 0.04742587, sig(3) = 0.95257413 (constantes: antes eram 2 exp por canal e por pixel)
        float s = (sig(6.0 * (x - 0.5)) - 0.04742587) / 0.90514826;
        return mix(x, s, clamp(c - 1.0, 0.0, 1.0));
    }
    return 0.5 + (x - 0.5) * c;
}

vec3 leakColor(vec2 uv, float asp) {
    float s1 = hash11(uFrame * 1.7 + 0.3);
    float s2 = hash11(uFrame * 3.1 + 4.0);
    float s3 = hash11(uFrame * 5.3 + 9.0);
    float side = step(0.5, s1);
    vec2 c = vec2(side, 0.12 + 0.76 * s2);
    vec2 d = uv - c;
    d.x *= asp;
    float dist = length(d * vec2(1.0, 0.55));
    float g = exp(-dist * dist * (2.2 + 3.5 * s3));
    float band = 0.75 + 0.25 * sin(uv.y * (6.0 + 8.0 * s3) + s2 * 6.0);
    g *= band;
    vec3 warm = mix(vec3(1.0, 0.22, 0.04), vec3(1.0, 0.78, 0.30), smoothstep(0.15, 0.95, g));
    return warm * g;
}

float dustAmt(vec2 uv, float asp) {
    vec2 p = uv * vec2(asp, 1.0) * 60.0;
    vec2 id = floor(p);
    vec2 f = fract(p) - 0.5;
    float h = hash12(id + uDustSeed * 17.0);
    float h2 = hash12(id * 1.37 + 5.0 + uDustSeed);
    vec2 off = (vec2(hash12(id + 3.1 + uDustSeed), hash12(id + 7.7 + uDustSeed)) - 0.5) * 0.6;
    float size = 0.02 + 0.07 * h2 * h2;
    float spec = step(1.0 - 0.014 * uDust, h) * smoothstep(size, size * 0.35, length(f - off));
    float sgn = (hash12(id + 91.0 + uDustSeed) > 0.3) ? 1.0 : -0.7;
    float res = spec * sgn;
    // risco vertical fino, em alguns fotogramas
    float lx = hash11(uDustSeed * 2.2 + 1.0);
    float on = step(0.55, hash11(uDustSeed * 4.7 + 2.0)) * step(0.35, uDust);
    float yv = 0.4 + 0.6 * vnoise(vec2(uv.y * 6.0, uDustSeed));
    float line = smoothstep(0.0009, 0.0002, abs(uv.x - lx)) * on * smoothstep(0.45, 0.8, yv);
    return res + line * 0.35;
}

// LUT 3D guardada como faixa 2D (largura n*n, altura n): pixel (b*n + r, g), amostrada SEM filtro (NEAREST) no centro do texel.
vec3 lutAt(float r, float g, float b) {
    float n = uLutSize;
    return texture2D(uLut, vec2((b * n + r + 0.5) / (n * n), (g + 0.5) / n)).rgb;
}

// Interpolação TETRAÉDRICA (padrão dos softwares de cor): 4 nós por pixel em vez de 8, e os cinzas não ganham tinta entre os nós,
// o que importa em LUTs de cinema com sombras e altas luzes de cores diferentes. Caminha de (0,0,0) a (1,1,1) pelos eixos,
// do maior para o menor peso fracionário.
vec3 applyLut(vec3 c) {
    float n = uLutSize;
    vec3 p = clamp(c, 0.0, 1.0) * (n - 1.0);
#ifdef LIVE_LUT
    // The strip is indexed by (blue * n + red, green). Stay within texel
    // centres, including at white, so GL_LINEAR never samples a neighbouring tile.
    float z = min(floor(p.b), n - 2.0);
    vec2 size = vec2(n * n, n);
    vec2 base = vec2(z * n + p.r + 0.5, p.g + 0.5);
    vec3 lo = texture2D(uLut, base / size).rgb;
    vec3 hi = texture2D(uLut, (base + vec2(n, 0.0)) / size).rgb;
    return mix(lo, hi, p.b - z);
#else
    vec3 i0 = min(floor(p), vec3(n - 2.0));
    vec3 f = p - i0;
    vec3 i1 = i0 + 1.0;
    vec3 c000 = lutAt(i0.r, i0.g, i0.b);
    vec3 c111 = lutAt(i1.r, i1.g, i1.b);
    vec3 o;
    if (f.r >= f.g) {
        if (f.g >= f.b) {
            vec3 c100 = lutAt(i1.r, i0.g, i0.b);
            vec3 c110 = lutAt(i1.r, i1.g, i0.b);
            o = c000 + f.r * (c100 - c000) + f.g * (c110 - c100) + f.b * (c111 - c110);
        } else if (f.r >= f.b) {
            vec3 c100 = lutAt(i1.r, i0.g, i0.b);
            vec3 c101 = lutAt(i1.r, i0.g, i1.b);
            o = c000 + f.r * (c100 - c000) + f.b * (c101 - c100) + f.g * (c111 - c101);
        } else {
            vec3 c001 = lutAt(i0.r, i0.g, i1.b);
            vec3 c101 = lutAt(i1.r, i0.g, i1.b);
            o = c000 + f.b * (c001 - c000) + f.r * (c101 - c001) + f.g * (c111 - c101);
        }
    } else {
        if (f.b >= f.g) {
            vec3 c001 = lutAt(i0.r, i0.g, i1.b);
            vec3 c011 = lutAt(i0.r, i1.g, i1.b);
            o = c000 + f.b * (c001 - c000) + f.g * (c011 - c001) + f.r * (c111 - c011);
        } else if (f.b >= f.r) {
            vec3 c010 = lutAt(i0.r, i1.g, i0.b);
            vec3 c011 = lutAt(i0.r, i1.g, i1.b);
            o = c000 + f.g * (c010 - c000) + f.b * (c011 - c010) + f.r * (c111 - c011);
        } else {
            vec3 c010 = lutAt(i0.r, i1.g, i0.b);
            vec3 c110 = lutAt(i1.r, i1.g, i0.b);
            o = c000 + f.g * (c010 - c000) + f.r * (c110 - c010) + f.b * (c111 - c110);
        }
    }
    return o;
#endif
}

// OKLab aproximado (entrada em gama sRGB: x*x vira luz linear). Só roda com FORÇA abaixo de 100%.
vec3 toLab(vec3 c) {
    vec3 l = max(c, 0.0); l *= l;
    vec3 m = vec3(0.4122214708 * l.r + 0.5363325363 * l.g + 0.0514459929 * l.b,
                  0.2119034982 * l.r + 0.6806995451 * l.g + 0.1073969566 * l.b,
                  0.0883024619 * l.r + 0.2817188376 * l.g + 0.6299787005 * l.b);
    m = pow(max(m, 1e-6), vec3(0.3333333));
    return vec3(0.2104542553 * m.x + 0.7936177850 * m.y - 0.0040720468 * m.z,
                1.9779984951 * m.x - 2.4285922050 * m.y + 0.4505937099 * m.z,
                0.0259040371 * m.x + 0.7827717662 * m.y - 0.8086757660 * m.z);
}
vec3 fromLab(vec3 L) {
    vec3 m = vec3(L.x + 0.3963377774 * L.y + 0.2158037573 * L.z,
                  L.x - 0.1055613458 * L.y - 0.0638541728 * L.z,
                  L.x - 0.0894841775 * L.y - 1.2914855480 * L.z);
    m = m * m * m;
    vec3 l = vec3( 4.0767416621 * m.x - 3.3077115913 * m.y + 0.2309699292 * m.z,
                  -1.2684380046 * m.x + 2.6097574011 * m.y - 0.3413193965 * m.z,
                  -0.0041960863 * m.x - 0.7034186147 * m.y + 1.7076147010 * m.z);
    return sqrt(max(l, 0.0));
}
// L interpola linear; o croma (a, b) interpola em direção linear mas com a MAGNITUDE interpolada à parte. Uma mistura linear de dois
// vetores de croma de matizes diferentes encolhe o resultado (é o "lavado" da mistura RGB); reescalar para a média das magnitudes
// mantém a saturação que o olho espera de 40-70% do look. O ganho é limitado (1.5x) para matizes quase opostos.
vec3 labMix(vec3 a, vec3 b, float t) {
    vec3 la = toLab(a), lb = toLab(b);
    vec2 cm = mix(la.yz, lb.yz, t);
    float len = length(cm);
    float want = mix(length(la.yz), length(lb.yz), t);
    cm *= min(want / max(len, 1e-4), 1.5);
    return fromLab(vec3(mix(la.x, lb.x, t), cm));
}

// ---------- molduras ----------
float sdBox(vec2 p, vec2 b) {
    vec2 d = abs(p) - b;
    return length(max(d, 0.0)) + min(max(d.x, d.y), 0.0);
}

vec3 frameBackground(vec2 uv, vec2 c0, vec2 cs) {
    vec3 bg = vec3(0.150, 0.138, 0.125);
    float r = length((uv - 0.5) * vec2(1.0, 1.1));
    bg *= 1.0 - 0.55 * smoothstep(0.2, 0.85, r);
    float sd = sdBox(uv - (c0 + cs * 0.5) - vec2(0.004, -0.010), cs * 0.5);
    bg *= 1.0 - 0.75 * exp(-max(sd, 0.0) * 38.0);
    return bg;
}

// cor do cartão fora da janela; c em 0..1 no cartão, K = largura/altura do cartão
vec3 cardColor(vec2 c, float K, float t) {
    if (t > 5.5) {
        // negativo 35 mm: base escura e furos de perfuração nas faixas de cima e de baixo
        vec3 base = vec3(0.075, 0.048, 0.030) + (hash12(c * vec2(K, 1.0) * 500.0) - 0.5) * 0.012;
        float bandY = -1.0;
        if (c.y < 0.157) bandY = c.y / 0.157;
        else if (c.y > 0.843) bandY = (1.0 - c.y) / 0.157;
        if (bandY >= 0.0) {
            float sx = fract(c.x * K / 0.1357 + 0.5) - 0.5;
            vec2 q = vec2(sx * 0.1357, (bandY - 0.5) * 0.157);
            vec2 hs = vec2(0.040, 0.0286);
            float r = 0.012;
            vec2 dd = max(abs(q) - hs + r, 0.0);
            float d = length(dd) - r;
            float hole = 1.0 - smoothstep(-0.002, 0.002, d);
            base = mix(base, vec3(0.95, 0.92, 0.82), hole);
        }
        // fio laranja de borda, como o impresso do negativo
        base += vec3(0.55, 0.24, 0.04) * (1.0 - smoothstep(0.0, 0.004, abs(c.y - 0.157 * 0.12))) * 0.6;
        return base;
    }
    vec3 paper = vec3(0.965, 0.955, 0.925);
    paper += (hash12(c * vec2(K, 1.0) * 700.0) - 0.5) * 0.014;
    float e = min(min(c.x * K, (1.0 - c.x) * K), min(c.y, 1.0 - c.y));
    paper *= 0.982 + 0.018 * smoothstep(0.0, 0.03, e);
    paper *= 1.0 - 0.025 * (1.0 - c.y); // a base do cartão fica um pouco mais quente/escura
    return paper;
}

void main() {
#ifdef BAKE_LUT
    // O centro do texel tem deslocamento 0.5. O canal azul determina a fatia.
    vec2 ij = floor(gl_FragCoord.xy);
    float b = floor(ij.x / LUT_EDGE);
    vec3 orig = vec3(ij.x - b * LUT_EDGE, ij.y, b) / (LUT_EDGE - 1.0);
    orig = knDisplay(orig);
    vec3 lin = orig * orig;
    float fx = 0.0;
#else
    float A = uAspect;
    vec2 uv = vUv;
    float asp = A;
    float winEdge = 1.0;
    float ftype = uFrameType;
    // moldura montada como a pessoa vê o aparelho (turn = quartos de volta no sentido horário)
    int turn = int(uTurn + 0.5);
    bool side = turn == 1 || turn == 3;
    float FA = side ? 1.0 / A : A;
    vec2 fuv = turn == 1 ? vec2(vUv.y, 1.0 - vUv.x) : turn == 2 ? 1.0 - vUv : turn == 3 ? vec2(1.0 - vUv.y, vUv.x) : vUv;
    if (ftype > 0.5 && ftype < 6.5) {
        float K = uCardK > 0.0 ? uCardK : FA;
        float chUv = 1.0 - 2.0 * uPad;
        float cwUv = K * chUv / FA;
        if (cwUv > 1.0 - 2.0 * uPad) {
            cwUv = 1.0 - 2.0 * uPad;
            chUv = cwUv * FA / K;
        }
        vec2 cs = vec2(cwUv, chUv);
        vec2 c0 = 0.5 - cs * 0.5;
        vec2 cuv = (fuv - c0) / cs;
        if (cuv.x < 0.0 || cuv.x > 1.0 || cuv.y < 0.0 || cuv.y > 1.0) {
            gl_FragColor = vec4(frameBackground(fuv, c0, cs), 1.0);
            return;
        }
        vec4 win = uWin;
        if (uCardK <= 0.0) win = vec4(0.03, 0.03 * K, 1.0 - 0.06, 1.0 - 0.06 * K);
        vec2 iuv = (cuv - win.xy) / win.zw;
        if (iuv.x < 0.0 || iuv.x > 1.0 || iuv.y < 0.0 || iuv.y > 1.0) {
            gl_FragColor = vec4(cardColor(cuv, K, ftype), 1.0);
            return;
        }
        // volta para as coordenadas do sensor, onde a imagem é amostrada
        uv = turn == 1 ? vec2(1.0 - iuv.y, iuv.x) : turn == 2 ? 1.0 - iuv : turn == 3 ? vec2(iuv.y, 1.0 - iuv.x) : iuv;
        float winAsp = win.z * K / win.w;
        asp = side ? 1.0 / winAsp : winAsp;
        gCrop = vec2(min(1.0, asp / uSrcAspect), min(1.0, uSrcAspect / asp));
        vec2 e = min(iuv, 1.0 - iuv) * vec2(winAsp, 1.0);
        winEdge = min(e.x, e.y);
    } else if (ftype > 6.5) {
        // barras de cinema: janela centralizada na proporção pedida (7 = 2.39, 8 = 1.85, 9 = 2.0); o resto fica preto.
        // A imagem é recortada no centro (não esticada). Na foto revelada o arquivo já sai nessa proporção e não há barras.
        float ar = ftype > 8.5 ? 2.0 : (ftype > 7.5 ? 1.85 : 2.39);
        float hv = min(1.0, FA / ar);
        float yy = (fuv.y - 0.5) / hv + 0.5;
        if (yy < 0.0 || yy > 1.0) {
            gl_FragColor = vec4(0.0, 0.0, 0.0, 1.0);
            return;
        }
        vec2 q = vec2(fuv.x, yy);
        uv = turn == 1 ? vec2(1.0 - q.y, q.x) : turn == 2 ? 1.0 - q : turn == 3 ? vec2(q.y, 1.0 - q.x) : q;
        asp = side ? hv / FA : FA / hv;
        gCrop = vec2(min(1.0, asp / uSrcAspect), min(1.0, uSrcAspect / asp));
    }

    float fx = uFx;
    float rmax2 = (asp * asp + 1.0) * 0.25;

    // --- 8 mm vintage: o quadro treme dentro da janela do projetor (gate weave) ---
    vec2 uv0 = uv;
    if (uWeave > 0.0) {
        vec2 wv = vec2(hash12(vec2(uSeed, 1.7)), hash12(vec2(uSeed, 9.1))) - 0.5;
        uv += wv * uWeave * 2.0 * vec2(1.0 / asp, 1.0);
    }

    // --- efeitos que mexem na geometria (antes da lente) ---
    if (fx > 7.5 && fx < 8.5) {
        uv.x = 0.5 - abs(uv.x - 0.5);                              // espelho
    } else if (fx > 8.5) {
        vec2 cells = vec2(110.0 * asp, 110.0);                     // pixel
        uv = (floor(uv * cells) + 0.5) / cells;
    } else if (fx > 6.5) {
        float row = floor(uv.y * 36.0);                            // glitch: fatias deslocadas
        float g = hash12(vec2(row, uSeed));
        if (g > 0.86) uv.x += (hash12(vec2(row, uSeed + 3.0)) - 0.5) * 0.12;
    } else if (fx > 5.5) {
        uv.x += (hash12(vec2(floor(uv.y * 270.0), uSeed)) - 0.5) * 0.0025; // VHS: tremida por linha
        float by = fract(uSeed * 0.037);
        uv.x += smoothstep(0.03, 0.0, abs(uv.y - by)) * 0.04 * (hash12(vec2(uSeed, 1.0)) - 0.3);
    }

    vec2 d = (uv - 0.5) * vec2(asp, 1.0);
    float r2 = dot(d, d);
    float rn = sqrt(r2 / rmax2);

    // --- geometria da lente ---
    float norm = 1.0 + max(uDist, 0.0) * rmax2;
    vec2 dd = d * (1.0 + uDist * r2) / norm / uCrop;
    vec2 suv = dd / vec2(asp, 1.0) + 0.5;
    vec2 aspv = vec2(1.0 / asp, 1.0);
    float rot = hash12(gl_FragCoord.xy + uSeed * 7.0) * 6.2831853;
    gRot = vec2(cos(rot), sin(rot));

    vec2 chroma = vec2(0.0);
    if (fx > 6.5 && fx < 7.5) chroma = vec2(0.010, 0.0);
    else if (fx > 5.5 && fx < 6.5) chroma = vec2(0.0035, 0.0);

    vec3 base;
#ifdef LITE
    if (false) {
#else
    if ((uCA > 0.001 && uLod < 3.0) || fx > 5.5) {
#endif
        vec2 c0 = suv - 0.5;
        float k = uCA * 0.010 * rn * rn;
        base = vec3(tapw(suv + c0 * k - chroma).r, tapw(suv).g, tapw(suv - c0 * k + chroma).b);
    } else {
        base = tapw(suv);
    }

    // --- desfoque: borda da lente, miniatura (tilt-shift), noite (reduz ruído), VHS ---
    float sm = clamp(uSoft * (0.12 + 1.6 * rn * rn), 0.0, 1.0);
    float rad = 0.007 * uSoft * (0.4 + 1.6 * rn);
    if (fx > 4.5 && fx < 5.5) {
        float tilt = smoothstep(0.10, 0.42, abs(uv.y - 0.5));
        sm = max(sm, tilt);
        rad = max(rad, 0.016 * tilt);
    } else if (fx > 2.5 && fx < 3.5) {
        sm = max(sm, (1.0 - smoothstep(0.05, 0.5, luma(base))) * 0.75);
        rad = max(rad, 0.004);
    } else if (fx > 5.5 && fx < 6.5) {
        sm = max(sm, 0.35);
        rad = max(rad, 0.003);
    }
#ifdef LITE
    if (false) {
#else
    if (sm > 0.03 && uLod < 3.0) {
#endif
        vec3 acc = base;
        for (int i = 0; i < NTAPS; i++) {
            vec2 o = spin(uSp[i].xy) * uSp[i].z * aspv;
            acc += tapw(suv + o * rad);
        }
        base = mix(base, acc / float(NTAPS + 1), sm);
    }
    // --- nitidez (Meu LUT): realça a diferença entre o pixel e a média dos vizinhos ---
#ifdef LITE
    if (false) {
#else
    if (uSharp > 0.0001 && uLod < 3.0) {
#endif
        vec3 acc2 = base;
        for (int i = 0; i < NTAPS; i++) {
            if (i >= STAPS) break;   // nitidez não precisa de todas as amostras
            vec2 o2 = spin(uSp[i].xy) * uSp[i].w * aspv;
            acc2 += tapw(suv + o2 * 0.0022);
        }
        base = max(base + (base - acc2 / float(STAPS + 1)) * uSharp * 2.0, vec3(0.0));
    }

    // Detalhe local na luminância. Só amostra os vizinhos com controle ativo.
#ifdef LITE
    if (false) {
#else
    if (abs(uDetail.x) > 0.0001 || abs(uDetail.y) > 0.0001) {
#endif
        float y0 = luma(base);
        float amount = 0.0;
        for (int j = 0; j < 2; j++) {
            float power = j == 0 ? uDetail.x : uDetail.y;
            if (abs(power) > 0.0001) {
                vec2 delta = aspv * (j == 0 ? 0.0035 : 0.016);
                vec2 dx = vec2(delta.x, 0.0);
                vec2 dy = vec2(0.0, delta.y);
                vec3 avg = (tapw(suv+dx)+tapw(suv-dx)+tapw(suv+dy)+tapw(suv-dy))*0.25;
                float diff = y0 - luma(avg);
                float local = 1.0 - smoothstep(0.07, 0.30, abs(diff));
                amount += power * diff * local * (j == 0 ? 1.15 : 0.8);
            }
        }
        base = max(vec3(0.0), base + amount * 4.0 * y0 * (1.0-y0));
    }

    // --- efeitos de imagem ---
    if (fx > 0.5 && fx < 1.5) {
        // pele suave: filtro bilateral (suaviza sem borrar contornos), mais forte onde a cor lembra pele
        vec3 acc = base;
        float wsum = 1.0;
        for (int i = 0; i < NTAPS; i++) {
            vec2 o = spin(uSp[i].xy) * uSp[i].z * aspv;
            vec3 s = tapw(suv + o * 0.0065);
            float w = exp(-dot(s - base, s - base) * 55.0);
            acc += s * w;
            wsum += w;
        }
        float skin = smoothstep(0.02, 0.10, base.r - base.g) * smoothstep(0.0, 0.08, base.g - base.b)
                   * (1.0 - smoothstep(0.35, 0.6, base.r - base.g)) * smoothstep(0.15, 0.35, base.r);
        base = mix(base, acc / wsum, 0.30 + 0.65 * skin);
        base = mix(base, base * vec3(1.03, 1.0, 0.985) + 0.015, skin);
    } else if (fx > 1.5 && fx < 2.5) {
        // clareza: realça contraste local (máscara de nitidez de raio largo)
        vec3 m = vec3(0.0);
        for (int i = 0; i < NTAPS; i++) {
            vec2 o = spin(uSp[i].xy) * uSp[i].z * aspv;
            m += tapw(suv + o * 0.014);
        }
        m /= float(NTAPS);
        base = clamp(base + (base - m) * 1.1, 0.0, 1.0);
    } else if (fx > 2.5 && fx < 3.5) {
        // noite: levanta as sombras, esfria e dá brilho
        base = pow(max(base, 0.0), vec3(0.74));
        base *= vec3(0.96, 1.0, 1.06);
    } else if (fx > 3.5 && fx < 4.5) {
        // documento: divide pela luz local (tira sombra e iluminação desigual) e deixa papel branco e texto preto
        vec3 m = vec3(0.0);
        for (int i = 0; i < NTAPS; i++) {
            vec2 o = spin(uSp[i].xy) * uSp[i].z * aspv;
            m += tapw(suv + o * 0.032);
        }
        m /= float(NTAPS);
        float v = smoothstep(0.55, 0.93, luma(base) / (luma(m) + 0.03));
        vec3 doc=mix(base, vec3(v), uIntensity);
        gl_FragColor = vec4(knDivider(knBefore(vUv.x) ? doc : knDisplay(doc),vUv.x), 1.0);
        return;
    }
    if (!knBefore(vUv.x)) base = knDisplay(base);
    vec3 orig = base;
    vec3 lin = base * base;

    // --- brilho (glow) e halação: só o que passa de certo limite de luz ---
#ifdef LITE
    if (false) {
#else
    if ((uGlow > 0.0001 || uHal > 0.0001) && uLod < 2.0) {
#endif
        vec3 glowAcc = vec3(0.0);
        float halAcc = 0.0;
        for (int i = 0; i < NTAPS; i++) {
            vec2 o = spin(uSp[i].xy) * uSp[i].z * aspv;
            vec3 s = tapw(suv + o * 0.022);
            vec3 sl = s * s;
            float lu = luma(sl);
            glowAcc += sl * smoothstep(0.25, 0.95, lu);
            halAcc += smoothstep(0.55, 1.0, lu);
        }
        lin += glowAcc / float(NTAPS) * uGlow * 1.3;
        float centerHi = smoothstep(0.55, 1.0, luma(lin));
        lin += max(halAcc / float(NTAPS) - centerHi, 0.0) * uHalColor * uHal * 1.6;
    }

    // --- estria anamórfica (horizontal, azulada) ---
#ifdef LITE
    if (false) {
#else
    if (uStreak > 0.001 && uLod < 1.0) {
#endif
        float sacc = 0.0;
        for (int i = 0; i < 10; i++) {
            float o = (float(i) + hash12(gl_FragCoord.xy + uSeed)) / 10.0 * 2.0 - 1.0;
            vec3 s = tapw(suv + vec2(o * 0.16, 0.0));
            float w = exp(-abs(o) * 3.0);
            sacc += max(luma(s * s) - 0.55, 0.0) * w;
        }
        lin += vec3(0.30, 0.50, 1.0) * (sacc / 10.0) * uStreak * 2.2;
    }

    // --- vinheta e exposição (luz linear) ---
    float v = smoothstep(0.30, 1.05, rn);
    lin *= 1.0 - uVig * pow(v, 1.6);
#endif
    lin *= exp2(uExp);
#ifndef BAKE_LUT
    lin *= 1.0 + (hash11(uSeed * 1.37 + 3.1) - 0.5) * uFlicker;   // cintilação do projetor

#endif
    vec3 col = sqrt(max(lin, 0.0));
    // ombro suave: o que passa do branco (brilho, halação, exposição) estoura devagar, como no filme; o branco puro continua branco
    vec3 hi = max(col - 1.0, 0.0);
    if (uLutOn > 0.5) {
        // com LUT: o joelho começa antes do branco, para clarear sem chapar céu e parede.
        // Sem exposição positiva (m = 1) não muda nada; com ela, o antigo máximo m volta a caber em 1.0.
        float knee = uKnee;
        float m = sqrt(exp2(max(uExp, 0.0)));
        float a = (m - knee) / (1.0 - knee);
        vec3 t = clamp((col - knee) / (m - knee), 0.0, 1.0);
        vec3 soft = knee + (1.0 - knee) * (a * t / (1.0 + (a - 1.0) * t));
        col = mix(col, soft, step(vec3(knee), col));
    } else {
        col = min(col, vec3(1.0)) + 0.10 * (1.0 - exp(-hi / 0.10));
    }

    // --- cor e tom do filme ---
    if (uBW > 0.5) {
        col = vec3(dot(col, uBWW));
    }
    col = vec3(dot(col, uMixR), dot(col, uMixG), dot(col, uMixB));
    float l = luma(col);
    float satx = uSat;
    float conx = uContrast;
    if (fx > 4.5 && fx < 5.5) { satx *= 1.35; conx *= 1.08; }          // miniatura: cores de maquete
    else if (fx > 5.5 && fx < 6.5) { satx *= 1.18; conx *= 0.92; }     // VHS: cor lavada e saturada
    col = mix(vec3(l), col, satx);
    col = vec3(curve(col.r, conx * uContrastRGB.r),
               curve(col.g, conx * uContrastRGB.g),
               curve(col.b, conx * uContrastRGB.b));
    l = luma(col);
    col += uShadowTint * (1.0 - smoothstep(0.0, 0.55, l)) + uHiTint * smoothstep(0.45, 1.0, l);
    col = col * (uWhite - uFade) + uFade;
    col = clamp(col, 0.0, 1.0);
    if (uReadInput > 0.5) { gl_FragColor = vec4(col, 1.0); return; }
    if (uLutOn > 0.5 && !(uRetinalPreview>0.5 && vUv.x<0.5)) {
        vec3 pre = col;
        vec3 post;
        if (uKncs.y>0.5) post=knOutput(applyLut(clamp(knInput(pre),0.0,1.0)));
        else post = uLutLinear > 0.5 ? sqrt(max(applyLut(pre * pre), 0.0)) : applyLut(pre);
        // ApplyRecipe: modula o EFEITO da LUT (delta) por zona de luminância, sem recompilar a tabela 3D
        if (uZone.x != 1.0 || uZone.y != 1.0 || uZone.z != 1.0 || uSkinKeep > 0.001 || uLutSat != 1.0) {
            float lp = luma(pre);
            float wS = 1.0 - smoothstep(0.15, 0.50, lp);
            float wH = smoothstep(0.50, 0.85, lp);
            float wM = max(1.0 - wS - wH, 0.0);
            post = pre + (post - pre) * (wS * uZone.x + wM * uZone.y + wH * uZone.z);
            if (uLutSat != 1.0) {
                // só o croma que a LUT ACRESCENTA: 0 = a cor de entrada com a luminância da LUT, 1 = como a LUT veio
                float lq = luma(post);
                vec3 cPre = pre - luma(pre);
                post = lq + cPre + ((post - lq) - cPre) * uLutSat;
            }
            if (uSkinKeep > 0.001) {
                float rg = pre.r - pre.g;
                float sk = smoothstep(0.02, 0.10, rg) * smoothstep(0.0, 0.08, pre.g - pre.b)
                         * (1.0 - smoothstep(0.35, 0.6, rg)) * smoothstep(0.15, 0.35, pre.r);
                post = mix(post, pre, sk * uSkinKeep);
            }
        }
        col = post;
    }
#ifndef BAKE_LUT
    if (uRetinalPreview>1.5) { gl_FragColor=vec4(1.0-orig.g,orig.r*0.12,1.0-orig.b*0.25,1.0);return; }

    // --- VHS: linhas de varredura, ruído e faixa de rastreio ---
    if (fx > 5.5 && fx < 6.5) {
        col *= 0.90 + 0.10 * sin(uv.y * 6.2831853 * 270.0);
        float by = fract(uSeed * 0.037);
        float inb = smoothstep(0.05, 0.0, abs(uv.y - by));
        col += (hash12(vec2(gl_FragCoord.x * 0.31, gl_FragCoord.y + uSeed)) - 0.5) * (0.05 + 0.25 * inb);
        col = col * 0.93 + 0.045;
    } else if (fx > 6.5 && fx < 7.5) {
        col += vec3(0.02, -0.01, 0.03) * step(0.86, hash12(vec2(floor(uv.y * 36.0), uSeed)));
    }

    // --- vazamento de luz, poeira, carimbo ---
    if (uLeak > 0.001) {
        float pulse = mix(1.0, 0.35 + 1.1 * vnoise(vec2(uSeed * 0.18, 3.0)), uMotion);   // no vídeo o vazamento pulsa
        vec3 lk = leakColor(uv, asp) * uLeak * pulse;
        col = 1.0 - (1.0 - col) * (1.0 - clamp(lk, 0.0, 1.0));
    }
    if (uDust > 0.001) {
        col = clamp(col + vec3(dustAmt(uv, asp) * 0.75), 0.0, 1.0);
    }
    if (uStampOn > 0.5) {
        vec2 sp = (uv - uStampRect.xy) / vec2(uStampRect.z, uStampRect.w * asp);
        if (sp.x > 0.0 && sp.x < 1.0 && sp.y > 0.0 && sp.y < 1.0) {
            vec4 st = texture2D(uStamp, vec2(sp.x, 1.0 - sp.y));
            col = col * (1.0 - st.a) + st.rgb;
        }
    }

    // --- grão ---
    if (uGrain > 0.0001) {
        vec2 gp = uv * vec2(asp, 1.0) * (900.0 * uGrainRes / uGrainSize);
        vec2 sh = vec2(uSeed * 13.37, uSeed * 7.11);
        float n1 = vnoise(gp + sh) * 0.6 + vnoise(gp * 2.3 + sh * 1.7 + 19.0) * 0.4;
        vec3 n3 = vec3(n1);
        if (uChroma > 0.01) {
            n3 = mix(n3, vec3(vnoise(gp + sh + 3.0), vnoise(gp + sh + 11.0), vnoise(gp + sh + 23.0)), uChroma);
        }
        float l2 = luma(col);
        float gm = 0.35 + 0.65 * (1.0 - pow(abs(l2 * 2.0 - 1.0), 2.0));
        col += (n3 - 0.5) * uGrain * gm * 0.75;
    }
    // Dither blue-noise compartilhado com DirectLut; triangular como fallback.
    {
        float cmax = max(col.r, max(col.g, col.b));
        float cmin = min(col.r, min(col.g, col.b));
        float lowSat = 1.0 - smoothstep(0.0, 0.25, cmax - cmin);
        float tri = hash12(gl_FragCoord.xy + uSeed) + hash12(gl_FragCoord.yx * 1.37 + uSeed * 0.61 + 7.0) - 1.0;
        vec2 blueUV = (gl_FragCoord.xy + vec2(mod(uSeed,64.0), mod(uSeed*17.0,64.0))) / 64.0;
        float dither = uBlueReady > 0.5 ? texture2D(uBlueNoise, blueUV).r - 0.5 : tri * 0.5;
        col += dither * (0.65 + 0.55 * lowSat) / 255.0;
    }

#endif
    vec3 gc = clamp(col, 0.0, 1.0);
    vec3 outc;
    if (uIntensity >= 0.999) {
        outc = gc;
    } else if (uIntensity <= 0.001) {
        outc = orig;
    } else {
        // FORÇA em espaço perceptual (aproximação de OKLab): L e a/b interpolam de forma separada, então 50% não "lava" a cor
        outc = clamp(labMix(orig, gc, uIntensity), 0.0, 1.0);
    }
#ifndef BAKE_LUT
    if (ftype > 0.5) outc *= 1.0 - 0.22 * (1.0 - smoothstep(0.0, 0.02, winEdge)); // sombra interna da janela
    if (uGate > 0.0) {
        // janela do projetor com cantos arredondados (fora dela, preto)
        vec2 q = (uv0 - 0.5) * vec2(asp, 1.0);
        vec2 hb = vec2(asp, 1.0) * 0.5 - uGate;
        float sd = length(max(abs(q) - hb, 0.0)) - uGate;
        outc *= 1.0 - smoothstep(-0.006, 0.010, sd);
    }
#endif
#ifndef BAKE_LUT
    outc=knDivider(outc,vUv.x);
#endif
    gl_FragColor = vec4(outc, 1.0);
}
"""
    // FILM_BODY_END
}
