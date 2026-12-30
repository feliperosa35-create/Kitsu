package com.example.procam

import android.opengl.GLES20.*
import android.opengl.GLES30
import java.io.File

internal enum class VideoLutMode(val label:String,val highQuality:Boolean,val beta:Boolean=false, val shared:Boolean=false, val computeGroup:Int=0, val specialized:Boolean=false, val fp16:Boolean=false) {
    LIGHT("Leve",false), QUALITY("Qualidade",true), BETA_LIGHT("Beta Leve",false,true), BETA_QUALITY("Beta Qualidade",true,true),
    BETA_SHARED("Beta Único",true,true,shared=true),
    BETA_COMPUTE8("Beta Compute 8",true,true,computeGroup=8),
    BETA_COMPUTE16("Beta Compute 16",true,true,computeGroup=16),
    BETA_SPECIALIZED("Beta Especializado",true,true,specialized=true),
    BETA_SPECIALIZED_FP16("Beta FP16",true,true,specialized=true,fp16=true),
    BETA_SPECIALIZED_SHARED("Beta Especializado Único",true,true,shared=true,specialized=true);

    companion object {
        // Old enum values remain readable for migrations. Only these two can be selected.
        val betaModes = listOf(BETA_SPECIALIZED, LIGHT)
        fun initialBeta(saved: String?, migrated: Boolean): VideoLutMode =
            if (migrated && (saved == LIGHT.name || saved == BETA_LIGHT.name)) LIGHT else BETA_SPECIALIZED
    }
}

/** A variant is valid only for the exact resources actually ready in this frame. */
internal object FilmSpecialization {
    const val OPTICAL_TABLE = 1
    const val CLARITY_TABLE = 2
    const val DETAIL_INLINE = 4
    const val FINISH_TABLE = 8
    const val BLUE_TABLE = 16
    const val FP16 = 32
    fun mask(optical:Boolean, glowReady:Boolean, detail:Boolean, wide:Boolean, clarityReady:Boolean,
             finishReady:Boolean, blueReady:Boolean, fp16:Boolean):Int =
        (if(optical && glowReady) OPTICAL_TABLE else 0) or
        (if(detail && wide && clarityReady) CLARITY_TABLE else 0) or
        (if(detail && !wide) DETAIL_INLINE else 0) or
        (if(finishReady) FINISH_TABLE else 0) or
        (if(blueReady) BLUE_TABLE else 0) or
        (if(fp16) FP16 else 0)
    // The first five share the same paper shader. Their window and aspect remain uniforms.
    fun frameKind(type:Int):Int = when(type) { in 1..5 -> 1; in 6..9 -> type; else -> 0 }
    fun key(base:Int,mask:Int,kind:Int):Int = base or (mask shl 10) or (kind shl 16)
}

/**
 * Cache local ao contexto EGL de film-gl. A textura 2 contém o cubo original e
 * a 3 recebe o resultado da curva, da LUT e da intensidade perceptual.
 * Sem cópia da câmera, leitura de pixels ou alocação por quadro.
 */
internal class DirectLut(private val quality: Boolean = false, private val binaryDir: File? = null) {
    private val edge = if (quality) 49 else 33
    private val width = edge * edge
    private class BakedTable {
        var half = false
        var table = 0
        var fbo = 0
        val volume = FilmVolume()
        fun release() {
            volume.release()
            if (fbo != 0) glDeleteFramebuffers(1, intArrayOf(fbo), 0)
            if (table != 0) glDeleteTextures(1, intArrayOf(table), 0)
            fbo=0; table=0
        }
    }
    // Up to 2 resident baked recipes per renderer, including their optional volumes.
    // 2 * 49^3 * 8 * 2 ~= 3.6 MiB on the quality route; the 33^3 route is smaller.
    private val bakedCache = FilmColorCache<BakedTable> { it.release() }
    private var active: BakedTable? = null
    var bakeRoute = "off"; private set
    private val half get() = active?.half == true
    val description get() = when {
        !quality -> "LUT Leve"
        half -> "LUT Qualidade · FP16"
        else -> "LUT Qualidade · 8 bits"
    }
    private var baker: FilmProgram? = null
    // Cache LRU por recursos, nunca por nome do filme.
    private val programs = LinkedHashMap<Int, FilmProgram>(16, 0.75f, true)
    private var finishTexture = 0
    private var finishAttempted = false
    private var sharedBlue = 0
    private var blueAttempted = false
    private val rejectedVariants = HashSet<Int>()
    var specialRoute = "base"; private set
    private var clarityExternal: FilmGlow? = null
    private var clarity2d: FilmGlow? = null
    private val graph=FilmGraphController()
    private var volumeRejected=false
    private val volumeSupport=arrayOfNulls<Boolean>(2)
    private var unavailable = false
    private val idlePasses = RetiredPasses<FilmGlow> { it.release() }
    private var glowExternal: FilmGlow? = null
    private var glow2d: FilmGlow? = null
    var opticalRoute = "off"; private set
    var clarityRoute = "off"; private set
    var rejectReason = "none"; private set

    fun supports(p: FilmParams) = p.fx == 0 &&
        p.gate == 0f && p.weave == 0f && p.flicker == 0f && p.retinalPreview == 0

    fun prepare(p: FilmParams, external: Boolean, viewport: IntArray, matrix: FloatArray, kncs:Kncs, allowCompile:Boolean=true,
                aspect: Float = 1f, timer: GlTimer? = null, beta:Boolean=false,inputW:Int=0,inputH:Int=0,computeGroup:Int=0,specialized:Boolean=false,fp16:Boolean=false,sourceHalf:Boolean=false): FilmProgram? {
        opticalRoute="off"; clarityRoute="off"; rejectReason="none"; specialRoute="base"; bakeRoute="off"
        if (p.lut == null) return null
        if (unavailable) { rejectReason="driver"; return null }
        val lens = p.dist != 0f || p.vig > 0f || p.stampKind > 0
        val finish = !quality
        val frame = p.frameType != 0
        val clarity = p.clarity + p.apply.clarityBoost
        val fine = 1.15f*p.texture + 1.6f*p.sharp
        val mixed = !FilmPerf.fullPrecision
        val flags=(if(external)1 else 0)+(if(lens)2 else 0)+(if(finish)4 else 0)+(if(frame)8 else 0)+(if(mixed)128 else 0)
        val plan=if(beta) graph.get(p,flags,inputW,inputH) else null
        val optimized=plan!=null
        val optical=plan?.optical ?: (quality && (p.glow>0f || p.hal>0f))
        val detail=plan?.detail ?: (quality && kotlin.math.abs((fine+0.8f*clarity)*p.intensity)>=0.0001f)
        val wide=plan?.wide ?: (detail && kotlin.math.abs(clarity)>kotlin.math.abs(fine))
        val grain=plan?.grain ?: (p.grain>0f)
        val index=flags+(if(optical)16 else 0)+(if(detail)32 else 0)+(if(grain)64 else 0)+(if(optimized)512 else 0)
        if (!allowCompile && (programs[index] == null || baker == null)) { rejectReason="not_warmed"; return null }
        fun getProgram(useVolume:Boolean, mask:Int=0, kind:Int=0):FilmProgram? {
            val key=FilmSpecialization.key(index+(if(useVolume)256 else 0),mask,kind)
            if(key in rejectedVariants)return null
            programs[key]?.let {return it}
            if(!allowCompile)return null
            val source=fragment(external,lens,quality,edge,finish,frame,optical,detail,grain,mixed,volume=useVolume,specialMask=mask,frameKind=kind)
            return try { FilmProgram(external,0,customFragment=source,
                customVertex=if(useVolume) vertex3d() else VERTEX,
                direct=true,quality=quality,finish=finish,binaryDir=binaryDir,nativeBatch=optimized,volumeLut=useVolume).also {
                if(programs.size>=24) {
                    val oldest=programs.entries.iterator()
                    oldest.next().value.release();oldest.remove()
                }
                programs[key]=it
            } } catch(ex:RuntimeException) {
                if(mask==0 && kind==0) throw ex
                rejectedVariants.add(key)
                android.util.Log.w(FilmPerf.TAG,"Specialized shader rejected key=$key; using reference",ex)
                null
            }
        }
        return try {
            // Always warm the atlas before the optional 3D variant; no new compilation during REC.
            val atlas=getProgram(false) ?: return null
            val capacity = if (specialized && optimized) 2 else 1
            val hit = bakedCache.find(p, kncs, sourceHalf)
            val baked = if (hit != null) {
                bakeRoute = "hit"
                bakedCache.trim(capacity)
                hit
            } else {
                // Recycle the oldest allocation instead of reallocating for each slider tick.
                // During REC never expand the cache on a color miss.
                val entry = bakedCache.recycle(if(allowCompile) capacity else 1) ?: BakedTable()
                entry.volume.invalidate()
                try {
                    bake(entry,p,viewport,matrix,kncs)
                    bakedCache.add(FilmColorKey(p,kncs,sourceHalf),entry,capacity)
                    bakeRoute = "bake"
                    entry
                } catch (ex: RuntimeException) {
                    entry.release()
                    throw ex
                }
            }
            active = baked
            val volume = baked.volume
            var program=atlas
            if(optimized && !volumeRejected && !FilmPerf.volumeOff && supportsVolume(external)) {
                // Recipe changes during REC use the atlas if the volume needs rebuilding.
                if(!volume.current && allowCompile && !volume.update(baked.fbo,edge,baked.half)) volumeRejected=true
                if(volume.current && !volumeRejected) {
                    val candidate=try {getProgram(true)} catch(_:RuntimeException){volumeRejected=true;null}
                    if(candidate!=null) {program=candidate;volume.bind()}
                }
            }
            glActiveTexture(GL_TEXTURE3);glBindTexture(GL_TEXTURE_2D,baked.table);glActiveTexture(GL_TEXTURE0)
            program.finishReady = false
            if (!FilmPerf.textureOff && (grain || lens)) {
                glActiveTexture(GL_TEXTURE6)
                if (!finishAttempted && allowCompile) { finishAttempted = true; finishTexture = FilmFinishTable.upload() }
                glBindTexture(GL_TEXTURE_2D,finishTexture)
                program.finishReady = finishTexture != 0
                glActiveTexture(GL_TEXTURE0)
            }
            // Same radius and colour math as Film Lab 3; the native graph may resize the optical target.
            val w=plan?.w ?: 480; val h=plan?.h ?: 270
            val compute=if (optimized) (if(computeGroup!=0) computeGroup else if(FilmPerf.computeOn) 8 else 0) else 0
            fun pass(old:FilmGlow?,clarityPass:Boolean):FilmGlow? {
                if(old!=null && (old.matches(w,h,compute)||!allowCompile))return old
                if(!allowCompile)return null
                val hit = idlePasses.exchange(old) { it.reusable(external,clarityPass,w,h,compute) }
                return hit ?: FilmGlow(external,clarityPass,w,h,compute>0,if(compute==16)16 else 8,binaryDir)
            }
            program.glowReady = false
            if(optical) opticalRoute="inline"
            if(optical && !FilmPerf.glowOff) {
                val pass=pass(if(external)glowExternal else glow2d,false)
                if(external)glowExternal=pass else glow2d=pass
                if(pass!=null) {
                    val draw={program.glowReady=pass.render(matrix,aspect,viewport,allowCompile)}
                    if(timer!=null)timer.measure("brilho",draw) else draw()
                    opticalRoute=if(program.glowReady) pass.route else "inline"
                }
            }
            program.clarityReady = false
            if(wide) clarityRoute="inline"
            if(wide && !FilmPerf.clarityOff) {
                val pass=pass(if(external)clarityExternal else clarity2d,true)
                if(external)clarityExternal=pass else clarity2d=pass
                if(pass!=null) {
                    val draw={program.clarityReady=pass.render(matrix,aspect,viewport,allowCompile)}
                    if(timer!=null)timer.measure("clareza",draw) else draw()
                    clarityRoute=if(program.clarityReady) pass.route else "inline"
                }
            }
            if(specialized && optimized) {
                // Identical noise data shared by all specialized programs; never assume upload success.
                if(!blueAttempted && allowCompile) {
                    blueAttempted=true
                    sharedBlue=FilmBlueTable.upload()
                }
                // Keep the current texture unit stable. Selection cannot change the pass results.
                val mask=FilmSpecialization.mask(optical,program.glowReady,detail,wide,program.clarityReady,
                    program.finishReady,sharedBlue!=0,fp16 && mixed)
                val kind=FilmSpecialization.frameKind(p.frameType)
                // Prewarm both resource representations during preview. If a new
                // color recipe invalidates the volume during REC, the precise
                // atlas specialization is already available.
                if(allowCompile && program.volumeLut && (mask!=0 || kind!=0))
                    getProgram(false,mask,kind)
                val candidate=if(mask!=0 || kind!=0) getProgram(program.volumeLut,mask,kind) else null
                if(candidate!=null) {
                    candidate.glowReady=program.glowReady
                    candidate.clarityReady=program.clarityReady
                    candidate.finishReady=program.finishReady
                    candidate.sharedBlueTexture=sharedBlue
                    specialRoute="mask=$mask,frame=$kind"
                    program=candidate
                } else if(mask!=0 || kind!=0) {
                    specialRoute="fallback"
                }
            }
            program
        } catch (ex: RuntimeException) {
            release(); unavailable=true; rejectReason="driver"; android.util.Log.w(FilmPerf.TAG,"DirectLut quality=$quality fallback",ex); null
        }
    }

    private fun supportsVolume(external:Boolean):Boolean {
        val i=if(external)1 else 0
        volumeSupport[i]?.let{return it}
        val version=glGetString(GL_VERSION).orEmpty()
        val yes=version.startsWith("OpenGL ES 3") && (!external ||
            glGetString(GL_EXTENSIONS).orEmpty().split(' ').contains("GL_OES_EGL_image_external_essl3"))
        volumeSupport[i]=yes
        return yes
    }

    private fun bake(entry: BakedTable, p: FilmParams, viewport: IntArray, matrix: FloatArray, kncs:Kncs) {
        glGetError() // Isolar erros de operações anteriores, somente quando muda o look.
        val program = baker ?: FilmProgram(false, 0, customFragment = FilmShader.bakeFragment(edge), binaryDir=binaryDir, nativeBatch=true)
            .also { baker = it }
        // Chamado apenas na troca de receita, com a janela de prévia ativa.
        try {
            if (entry.table == 0) {
                val ids = IntArray(2)
                if (quality) {
                    glGetIntegerv(GL_MAX_TEXTURE_SIZE, ids, 0)
                    check(ids[0] >= width)
                    glGetIntegerv(GL_MAX_VIEWPORT_DIMS, ids, 0)
                    check(ids[0] >= width && ids[1] >= edge)
                    ids[0] = 0
                }
                glGenTextures(1, ids, 0)
                entry.table = ids[0]
                glGenFramebuffers(1, ids, 0)
                entry.fbo = ids[0]
                check(entry.table != 0 && entry.fbo != 0)
                glActiveTexture(GL_TEXTURE3)
                glBindTexture(GL_TEXTURE_2D, entry.table)
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
                glBindFramebuffer(GL_FRAMEBUFFER, entry.fbo)
                // O suporte a upload em FP16 não garante que o FBO aceite gravar em FP16.
                // A validação acontece uma vez por contexto, antes da primeira gravação.
                entry.half = quality && glGetString(GL_VERSION)?.startsWith("OpenGL ES 3") == true &&
                    allocate(entry,GLES30.GL_RGBA16F, GLES30.GL_HALF_FLOAT)
                if (!entry.half) check(allocate(entry,GL_RGBA, GL_UNSIGNED_BYTE))
            } else glBindFramebuffer(GL_FRAMEBUFFER, entry.fbo)
            glViewport(0, 0, width, edge)
            program.draw(p, 1f, 0f, matrix, 1f, FilmStamp.rect(0),kncs=kncs)
            check(glGetError() == GL_NO_ERROR) { "Erro GL ao calcular a LUT" }
        } finally {
            glBindFramebuffer(GL_FRAMEBUFFER, 0)
            glViewport(0, 0, viewport[0], viewport[1])
            glActiveTexture(GL_TEXTURE0)
        }
    }

    private fun allocate(entry:BakedTable, format: Int, type: Int): Boolean {
        glTexImage2D(GL_TEXTURE_2D, 0, format, width, edge, 0, GL_RGBA, type, null)
        if (glGetError() != GL_NO_ERROR) return false
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, entry.table, 0)
        val status = glCheckFramebufferStatus(GL_FRAMEBUFFER)
        return glGetError() == GL_NO_ERROR && status == GL_FRAMEBUFFER_COMPLETE
    }

    fun release() {
        idlePasses.clear()
        bakedCache.clear(); active=null; volumeRejected=false; volumeSupport.fill(null); graph.reset()
        programs.values.forEach { it.release() }
        programs.clear(); rejectedVariants.clear()
        if(sharedBlue!=0) glDeleteTextures(1,intArrayOf(sharedBlue),0)
        sharedBlue=0;blueAttempted=false
        clarityExternal?.release(); clarityExternal = null
        clarity2d?.release(); clarity2d = null
        if (finishTexture != 0) glDeleteTextures(1,intArrayOf(finishTexture),0)
        finishTexture=0; finishAttempted=false
        baker?.release()
        baker = null
        glowExternal?.release(); glowExternal = null
        glow2d?.release(); glow2d = null
        unavailable = false
    }

    companion object {
        internal const val VERTEX = """
attribute vec2 aPos;
uniform float uFlipY;
uniform mat2 uA;
uniform mat4 uTexMat;
uniform float uCrop;
varying highp vec2 vUv;
varying highp vec2 vCamera;
void main() {
    vec2 p = uA * aPos;
    gl_Position = vec4(p.x, p.y * uFlipY, 0.0, 1.0);
    vUv = aPos * 0.5 + 0.5;
    vCamera = (uTexMat * vec4(0.5 + aPos * (0.5 / uCrop), 0.0, 1.0)).xy;
}
"""
        internal fun vertex3d() = "#version 300 es\n"+VERTEX.replace("attribute ","in ").replace("varying ","out ")
        internal fun fragment(external: Boolean, lens: Boolean, quality: Boolean, edge: Int, finish: Boolean = false, frame: Boolean = false,
                             optical: Boolean = quality, detail: Boolean = quality, grain: Boolean = true, mixed: Boolean = true, volume:Boolean=false, specialMask:Int=0,frameKind:Int=0):String {
            val head=(if(volume) "#version 300 es\n#define VOLUME_LUT 1\n" else "") +
                (if (external) (if(volume) "#extension GL_OES_EGL_image_external_essl3 : require\n" else "#extension GL_OES_EGL_image_external : require\n")+"#define INPUT samplerExternalOES\n"
                 else "#define INPUT sampler2D\n") + (if (lens) "#define LENS 1\n" else "") +
                (if (quality) "#define QUALITY_LUT 1\n" else "") + (if (finish) "#define LIGHT_GRAIN 1\n" else "") + "#define LUT_EDGE $edge.0\n" +
                (if (optical) "#define OPTICAL 1\n" else "") + (if (detail) "#define DETAIL 1\n" else "") +
                (if (grain) "#define GRAIN 1\n" else "") + "#define COLORP " + (if (mixed) "mediump\n" else "highp\n")
            val special=buildString {
                if(specialMask and FilmSpecialization.OPTICAL_TABLE != 0) append("#define OPTICAL_TABLE 1\n")
                if(specialMask and FilmSpecialization.CLARITY_TABLE != 0) append("#define CLARITY_TABLE 1\n")
                if(specialMask and FilmSpecialization.DETAIL_INLINE != 0) append("#define DETAIL_INLINE 1\n")
                if(specialMask and FilmSpecialization.FINISH_TABLE != 0) append("#define FINISH_TABLE 1\n")
                if(specialMask and FilmSpecialization.BLUE_TABLE != 0) append("#define BLUE_TABLE 1\n")
                if(specialMask and FilmSpecialization.FP16 != 0) append("#define COLOR_FP16 1\n")
                if(frame && frameKind in listOf(1,6,7,8,9)) append("#define FRAME_KIND $frameKind\n")
            }
            val body=(if (frame) "#define FRAME 1\nprecision highp float;\n" + FilmShader.frameFunctions() else "") + BODY
            return head+special+if(volume) "precision highp float;\nout highp vec4 filmColor;\n"+body.replace("varying ","in ").replace("texture2D(","texture(").replace("gl_FragColor","filmColor") else body
        }

        private const val BODY = """
precision highp float;
varying highp vec2 vCamera;
uniform highp INPUT uTex;
#ifdef VOLUME_LUT
layout(std140) uniform FilmBlock {
    highp vec4 filmA;
    highp vec4 filmB;
};
#define uAspect filmA.x
#define uIntensity filmA.y
#define uSeed filmA.z
#define uGrain filmA.w
#define uGrainSize filmB.x
#define uGrainRes filmB.y
uniform highp sampler3D uBaked;
#else
uniform highp sampler2D uBaked;
#endif
uniform highp sampler2D uFinishTable;
uniform float uFinishReady;
#ifndef COLORP
#define COLORP highp
#endif
float vignetteCurve(float r2) {
#ifndef FINISH_TABLE
    if (uFinishReady > 0.5) {
#endif
        float x = (clamp(r2/1.1025,0.0,1.0)*511.0+0.5)/512.0;
        vec2 v = texture2D(uFinishTable,vec2(x,0.5/256.0)).gb;
        return dot(v,vec2(65280.0,255.0))/65535.0;
#ifndef FINISH_TABLE
    }
    return pow(smoothstep(0.30,1.05,sqrt(r2)),1.6);
#endif
}
#if defined(LENS) || defined(QUALITY_LUT) || defined(LIGHT_GRAIN) || defined(FRAME)
varying highp vec2 vUv;
uniform mat4 uTexMat;
#ifndef VOLUME_LUT
uniform float uAspect, uIntensity;
#endif
#endif
#ifdef FRAME
uniform float uFrameType, uCardK, uTurn, uSrcAspect;
#ifdef FRAME_KIND
#define DIRECT_FRAME_KIND float(FRAME_KIND)
#else
#define DIRECT_FRAME_KIND uFrameType
#endif
uniform vec4 uWin;
#endif
#if defined(FRAME) && !defined(LENS)
uniform float uCrop;
#endif
#ifdef LENS
uniform float uCrop, uDist, uVig, uStampOn;
uniform sampler2D uStamp;
uniform vec4 uStampRect;
#endif
#if defined(QUALITY_LUT) || defined(LIGHT_GRAIN)
#ifndef VOLUME_LUT
uniform float uSeed, uGrain, uGrainSize, uGrainRes;
#endif
uniform sampler2D uBlueNoise;
uniform float uBlueReady;
float luminance(vec3 col) { return dot(col, vec3(0.2126, 0.7152, 0.0722)); }
#ifdef COLOR_FP16
mediump float luminance16(mediump vec3 c) {
    const mediump vec3 w = vec3(0.2126,0.7152,0.0722);
    return dot(c,w);
}
#endif
float noiseAt(vec2 p) {
    vec3 q = fract(vec3(p.xyx) * vec3(0.1031,0.1030,0.0973));
    q += dot(q, q.yzx + 33.33);
    return fract((q.x + q.y) * q.z);
}
#endif
#ifdef OPTICAL
uniform vec2 uOptics; // bloom, halation; zerados pelo governador se necessário
uniform vec3 uHalColor;
uniform sampler2D uGlow; // passe de FilmGlow
uniform float uGlowReady;
vec3 bright(vec2 pos) {
    vec3 v = texture2D(uTex, pos).rgb;
    v *= v;
    return v * smoothstep(0.40, 0.92, luminance(v));
}
COLORP vec3 optical(vec2 pos, vec3 center) {
    if (max(uOptics.x, uOptics.y) < 0.0001) return vec3(0.0);
    COLORP vec3 bloom;
    COLORP float spread;
#ifndef OPTICAL_TABLE
    if (uGlowReady > 0.5) {
#endif
        vec4 g = texture2D(uGlow, pos);
        bloom = g.rgb;
        spread = g.a;
#ifndef OPTICAL_TABLE
    } else {
        // Dois raios em coordenadas da imagem, sem buffers ou leituras de CPU.
        vec2 dx = uTexMat[0].xy * (0.0045 / uAspect);
        vec2 dy = uTexMat[1].xy * 0.0045;
        vec3 nearLight = 0.25 * (bright(pos + dx) + bright(pos - dx) +
                                   bright(pos + dy) + bright(pos - dy));
        vec3 farLight = 0.25 * (bright(pos + 2.8 * dx + 2.8 * dy) +
                                  bright(pos + 2.8 * dx - 2.8 * dy) +
                                  bright(pos - 2.8 * dx + 2.8 * dy) +
                                  bright(pos - 2.8 * dx - 2.8 * dy));
        bloom = 0.70 * nearLight + 0.30 * farLight;
        spread = luminance(0.65 * nearLight + 0.35 * farLight);
    }
#endif
    float cy = luminance(center * center);
    // Halação nas bordas claras, não uma tinta vermelha na imagem inteira.
    float halo = max(spread - cy * smoothstep(0.40, 0.92, cy), 0.0);
    return uOptics.x * bloom + uOptics.y * uHalColor * halo;
}
#endif
#ifdef DETAIL
uniform vec2 uLocal;
uniform highp sampler2D uClarityTable;
uniform float uClarityReady;
vec3 localContrast(vec2 pos, vec3 center) {
    // Os quatro vizinhos só entram quando há um ajuste de detalhe.
    if (abs(uLocal.x) < 0.0001) return center;
    float average;
#ifndef DETAIL_INLINE
#ifndef CLARITY_TABLE
    if (uClarityReady > 0.5 && uLocal.y > 0.01) {
#endif
        vec2 packValue = texture2D(uClarityTable,pos).rg;
        average = dot(packValue,vec2(65280.0,255.0))/65535.0;
#endif
#ifndef CLARITY_TABLE
#ifndef DETAIL_INLINE
    } else {
#endif
        vec2 dx = uTexMat[0].xy * (uLocal.y / uAspect);
        vec2 dy = uTexMat[1].xy * uLocal.y;
        vec3 mean = 0.25 * (texture2D(uTex, pos + dx).rgb + texture2D(uTex, pos - dx).rgb
                           + texture2D(uTex, pos + dy).rgb + texture2D(uTex, pos - dy).rgb);
        average = luminance(mean);
#ifndef DETAIL_INLINE
    }
#endif
#endif
    float y = luminance(center);
    float delta = y - average;
    float mask = (1.0 - smoothstep(0.07, 0.30, abs(delta))) * (4.0 * y * (1.0 - y));
    return clamp(center + uLocal.x * delta * mask, 0.0, 1.0);
}
#endif
void main() {
    vec2 pos = vec2(0.0);
#if defined(LENS) || defined(QUALITY_LUT) || defined(LIGHT_GRAIN) || defined(FRAME)
    pos = vUv;
#endif
    float asp = 1.0;
    float shade = 1.0;
#ifdef FRAME
    int turn = int(uTurn + 0.5);
    bool side = turn == 1 || turn == 3;
    float FA = side ? 1.0 / uAspect : uAspect;
    vec2 fuv = turn == 1 ? vec2(vUv.y, 1.0 - vUv.x) : turn == 2 ? 1.0 - vUv : turn == 3 ? vec2(1.0 - vUv.y, vUv.x) : vUv;
    vec2 q = fuv;
    if (DIRECT_FRAME_KIND < 6.5) {
        float K = uCardK > 0.0 ? uCardK : FA;
        float chUv = 1.0;
        float cwUv = K / FA;
        if (cwUv > 1.0) { cwUv = 1.0; chUv = FA / K; }
        vec2 cs = vec2(cwUv, chUv);
        vec2 c0 = 0.5 - cs * 0.5;
        vec2 cuv = (fuv - c0) / cs;
        if (cuv.x < 0.0 || cuv.x > 1.0 || cuv.y < 0.0 || cuv.y > 1.0) {
            gl_FragColor = vec4(frameBackground(fuv, c0, cs), 1.0);
            return;
        }
        vec4 win = uCardK <= 0.0 ? vec4(0.03, 0.03 * K, 0.94, 1.0 - 0.06 * K) : uWin;
        q = (cuv - win.xy) / win.zw;
        if (q.x < 0.0 || q.x > 1.0 || q.y < 0.0 || q.y > 1.0) {
            gl_FragColor = vec4(cardColor(cuv, K, DIRECT_FRAME_KIND), 1.0);
            return;
        }
        float winAsp = win.z * K / win.w;
        asp = side ? 1.0 / winAsp : winAsp;
        vec2 e = min(q, 1.0 - q) * vec2(winAsp, 1.0);
        shade = 1.0 - 0.22 * (1.0 - smoothstep(0.0, 0.02, min(e.x, e.y)));
    } else {
        float ar = DIRECT_FRAME_KIND > 8.5 ? 2.0 : (DIRECT_FRAME_KIND > 7.5 ? 1.85 : 2.39);
        float hv = min(1.0, FA / ar);
        q.y = (fuv.y - 0.5) / hv + 0.5;
        if (q.y < 0.0 || q.y > 1.0) { gl_FragColor = vec4(0.0, 0.0, 0.0, 1.0); return; }
        asp = side ? hv / FA : FA / hv;
    }
    pos = turn == 1 ? vec2(1.0 - q.y, q.x) : turn == 2 ? 1.0 - q : turn == 3 ? vec2(q.y, 1.0 - q.x) : q;
    vec2 gCrop = vec2(min(1.0, asp / uSrcAspect), min(1.0, uSrcAspect / asp));
#elif defined(LENS)
    asp = uAspect;
#endif
#ifdef LENS
    vec2 d = pos - 0.5;
    vec2 v = d * vec2(asp, 1.0);
    float r2 = dot(v, v);
    float max2 = (1.0 + asp * asp) * 0.25;
    float scale = (1.0 + uDist * r2) / ((1.0 + max(uDist, 0.0) * max2) * uCrop);
    vec2 lensPos = d * scale;
#ifdef FRAME
    lensPos *= gCrop;
#endif
    vec2 uv = (uTexMat * vec4(clamp(0.5 + lensPos, 0.0, 1.0), 0.0, 1.0)).xy;
    vec3 src = texture2D(uTex, uv).rgb;
#ifdef OPTICAL
    COLORP vec3 opticalLight = optical(uv, src);
#endif
#ifdef DETAIL
    src = localContrast(uv, src);
#endif
    if (uVig > 0.0) src *= sqrt(max(0.0, 1.0 - uVig * uIntensity * vignetteCurve(r2 / max2)));
#else
    vec2 cam = vCamera;
#ifdef FRAME
    cam = (uTexMat * vec4(0.5 + (pos - 0.5) * gCrop / uCrop, 0.0, 1.0)).xy;
#endif
    vec3 src = texture2D(uTex, cam).rgb;
#ifdef OPTICAL
    COLORP vec3 opticalLight = optical(cam, src);
#endif
#ifdef DETAIL
    src = localContrast(cam, src);
#endif
#endif
    const float n = LUT_EDGE;
    vec3 p = clamp(src, 0.0, 1.0) * (n - 1.0);
#ifdef VOLUME_LUT
    COLORP vec3 graded = texture(uBaked,(p+0.5)/n).rgb;
#else
    float b = min(floor(p.b), n - 2.0);
    vec2 xy = (vec2(b * n + p.r, p.g) + 0.5) / vec2(n*n, n);
    COLORP vec3 low = texture2D(uBaked, xy).rgb;
    COLORP vec3 high = texture2D(uBaked, xy + vec2(1.0/n, 0.0)).rgb;
    COLORP float fraction = p.b - b;
    COLORP vec3 graded = mix(low, high, fraction);
#endif
    highp vec3 col = graded;
#ifdef OPTICAL
    // Composição em luz aproximada, com reserva de altas luzes; força é aplicada uma só vez.
#ifdef COLOR_FP16
    // Only normalized color math; LUT addressing and the final dither stay highp.
    mediump vec3 c16 = col;
    mediump vec3 opt16 = opticalLight;
    mediump float amount16 = uIntensity;
    mediump vec3 lin16 = c16 * c16;
    const mediump vec3 one16 = vec3(1.0);
    const mediump vec3 zero16 = vec3(0.0);
    mediump vec3 combined16 = clamp(lin16 + opt16 * (one16-lin16) * amount16, zero16, one16);
    col = sqrt(combined16);
#else
    COLORP vec3 lin = col * col;
    col = sqrt(clamp(lin + opticalLight * (1.0 - lin) * uIntensity, 0.0, 1.0));
#endif
#endif
#if defined(QUALITY_LUT) || defined(LIGHT_GRAIN)
    // Ruído triangular de média zero. Mesma fase no visor e no vídeo.
    vec2 coord = vUv * vec2(uAspect, 1.0) * (900.0 * uGrainRes);
    #ifdef LIGHT_GRAIN
    vec2 tile = floor(coord / max(1.5, uGrainSize * 1.5));
#else
    vec2 tile = floor(coord / max(0.5, uGrainSize));
#endif
    vec2 phase = vec2(mod(uSeed, 251.0), mod(uSeed, 127.0));
    float t = 0.0;
#ifdef GRAIN
#ifndef FINISH_TABLE
    if (uFinishReady > 0.5) {
#endif
        vec2 grainUV = (mod(tile + phase * vec2(17.0,13.0),vec2(512.0,256.0))+0.5)/vec2(512.0,256.0);
        t = 2.0*texture2D(uFinishTable,grainUV).r-1.0;
#ifndef FINISH_TABLE
    } else t = noiseAt(tile + phase) + noiseAt(tile.yx - phase + 19.0) - 1.0;
#endif
#ifdef COLOR_FP16
    mediump vec3 grainColor16 = col;
    mediump float l = luminance16(grainColor16);
    mediump float amountGrain16 = uGrain;
    mediump float noise16 = t;
    const mediump float oneG = 1.0;
    const mediump float biasG = 0.35;
    const mediump float factorG = 2.6;
    mediump float weightG = biasG + factorG * l * (oneG-l);
#ifdef LIGHT_GRAIN
    const mediump float limitG = 0.05;
    const mediump float gainG = 0.90;
    mediump float grainTerm = noise16 * (min(amountGrain16,limitG) * weightG * gainG);
#else
    const mediump float gainG = 0.30;
    mediump float grainTerm = noise16 * (amountGrain16 * weightG * gainG);
#endif
#else
    COLORP float l = luminance(col);
#ifdef LIGHT_GRAIN
    // Leve: o grão dos looks (~0,6% de desvio) some no codec; aqui entra com ganho 3x (~1,5-2% nos meios-tons), célula >= 1,5 px.
    // teto em 0,05: looks muito granulados (0,10+) passariam de 3% de desvio e virariam ruído de sensor
    COLORP float grain = min(uGrain, 0.05) * (0.35 + 2.6 * l * (1.0 - l)) * 0.90;
#else
    COLORP float grain = uGrain * (0.35 + 2.6 * l * (1.0 - l)) * 0.30;
#endif
    COLORP float grainTerm = t * grain;
#endif
#else
    float grainTerm = 0.0;
#endif
    float neutral = 1.0 - smoothstep(0.0, 0.25, max(max(col.r,col.g),col.b)-min(min(col.r,col.g),col.b));
    vec2 blueUV = (gl_FragCoord.xy + vec2(mod(uSeed,64.0), mod(uSeed*17.0,64.0))) / 64.0;
#ifdef BLUE_TABLE
    float dither = (texture2D(uBlueNoise, blueUV).r - 0.5) * (0.65 + 0.55 * neutral) / 255.0;
#else
    float dither = (uBlueReady > 0.5 ? texture2D(uBlueNoise, blueUV).r - 0.5 : (noiseAt(gl_FragCoord.xy + uSeed) + noiseAt(gl_FragCoord.yx - uSeed + 19.0) - 1.0) * 0.5) *
                   (0.65 + 0.55 * neutral) / 255.0;
#endif
    col = clamp(col + (grainTerm + dither) * uIntensity, 0.0, 1.0);
#endif
#ifdef LENS
    if (uStampOn > 0.5) {
        vec2 st = (pos - uStampRect.xy) / vec2(uStampRect.z, uStampRect.w * asp);
        if (st.x > 0.0 && st.x < 1.0 && st.y > 0.0 && st.y < 1.0) {
            vec4 ink = texture2D(uStamp, vec2(st.x, 1.0 - st.y));
            col = mix(col, col * (1.0 - ink.a) + ink.rgb, uIntensity);
        }
    }
#endif
    gl_FragColor = vec4(col * shade, 1.0);
}
"""
    }
}
