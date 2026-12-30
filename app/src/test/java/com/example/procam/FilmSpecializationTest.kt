package com.example.procam

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class FilmSpecializationTest {
    private val f=FilmSpecialization
    @Test fun requiresLiveResourcesAndNoConflictingDetailPaths() {
        val absent=f.mask(true,false,true,true,false,false,false,false)
        assertEquals(0,absent)
        val ready=f.mask(true,true,true,true,true,true,true,true)
        assertEquals(f.OPTICAL_TABLE or f.CLARITY_TABLE or f.FINISH_TABLE or f.BLUE_TABLE or f.FP16,ready)
        val fine=f.mask(false,false,true,false,true,false,false,false)
        assertEquals(f.DETAIL_INLINE,fine)
        assertEquals(0,fine and f.CLARITY_TABLE)
        assertEquals(0,f.mask(false,true,false,true,true,false,false,false))
    }
    @Test fun keyIsCollisionFreeForAllPackedFlagsAndFrameKinds() {
        val keys=HashSet<Int>()
        for(base in 0..1023) for(mask in 0..63) for(frame in listOf(0,1,6,7,8,9))
            assertTrue(keys.add(f.key(base,mask,frame)))
        assertEquals(0,f.frameKind(0));assertEquals(0,f.frameKind(99))
        for(n in 1..5)assertEquals(1,f.frameKind(n))
        for(n in 6..9)assertEquals(n,f.frameKind(n))
    }
    @Test fun newModesPreserveQualityAndKeepFp16OptIn() {
        assertFalse(VideoLutMode.BETA_QUALITY.specialized)
        assertTrue(VideoLutMode.BETA_SPECIALIZED.highQuality && VideoLutMode.BETA_SPECIALIZED.specialized)
        assertFalse(VideoLutMode.BETA_SPECIALIZED.fp16)
        assertTrue(VideoLutMode.BETA_SPECIALIZED_FP16.fp16)
        assertTrue(VideoLutMode.BETA_SPECIALIZED_SHARED.shared)
        assertEquals(0,VideoLutMode.BETA_SPECIALIZED.computeGroup)
    }
    @Test fun beta6OnlyOffersSpecializedAndLight() {
        assertEquals(listOf(VideoLutMode.BETA_SPECIALIZED,VideoLutMode.LIGHT), VideoLutMode.betaModes)
        assertEquals(VideoLutMode.BETA_SPECIALIZED,VideoLutMode.initialBeta(null,false))
        for(mode in VideoLutMode.entries) {
            assertEquals(VideoLutMode.BETA_SPECIALIZED,VideoLutMode.initialBeta(mode.name,false))
            val expected=if(mode==VideoLutMode.LIGHT || mode==VideoLutMode.BETA_LIGHT) VideoLutMode.LIGHT else VideoLutMode.BETA_SPECIALIZED
            assertEquals(expected,VideoLutMode.initialBeta(mode.name,true))
        }
        assertEquals(VideoLutMode.BETA_SPECIALIZED,VideoLutMode.initialBeta(null,true))
        assertEquals(VideoLutMode.BETA_SPECIALIZED,VideoLutMode.initialBeta("unknown",true))
    }
    @Test fun exportActualKotlinGeneratedSources() {
        // Optional local output, no Android context needed. No copied GLSL generator.
        val out=System.getenv("KITSU_SHADER_EXPORT_DIR")?.let(::File)
        out?.mkdirs()
        data class Case(val name:String,val quality:Boolean=true,val lens:Boolean=false,val frame:Int=0,
                        val optical:Boolean=false,val detail:Boolean=false,val wide:Boolean=false,
                        val grain:Boolean=true,val glowReady:Boolean=optical,val clarityReady:Boolean=wide,
                        val finishReady:Boolean=grain||lens,val blueReady:Boolean=true)
        val cases=listOf(
            Case("plain"), Case("no_grain",grain=false), Case("optical",optical=true),
            Case("optical_fallback",optical=true,glowReady=false),
            Case("fine",detail=true),Case("wide",detail=true,wide=true),
            Case("wide_fallback",detail=true,wide=true,clarityReady=false),
            Case("optical_wide",optical=true,detail=true,wide=true),
            Case("lens_optical_wide",lens=true,optical=true,detail=true,wide=true),
            Case("paper",frame=3,optical=true,detail=true,wide=true),
            Case("negative",frame=6,optical=true,detail=true,wide=true,lens=true),
            Case("cinema239",frame=7,optical=true,detail=true,wide=true),
            Case("cinema185",frame=8,optical=true,detail=true,wide=true),
            Case("cinema200",frame=9,optical=true,detail=true,wide=true),
            Case("finish_fallback",lens=true,optical=true,detail=true,wide=true,finishReady=false,blueReady=false),
            Case("light_plain",quality=false),Case("light_lens",quality=false,lens=true))
        val manifest=StringBuilder("scenario,external,volume,quality,lens,frame,optical,detail,wide,grain,glow_ready,clarity_ready,finish_ready,blue_ready,mask,frame_kind,reference,specialized,fp16\n")
        for(c in cases) for(external in listOf(false,true)) for(volume in listOf(false,true)) {
            val key="${c.name}__${if(external)"oes" else "2d"}__${if(volume)"volume" else "atlas"}"
            val kind=f.frameKind(c.frame)
            val mask=f.mask(c.optical,c.glowReady,c.detail,c.wide,c.clarityReady,c.finishReady,c.blueReady,false)
            fun shader(special:Int,frameKind:Int)=DirectLut.fragment(external,c.lens,c.quality,
                if(c.quality)49 else 33,!c.quality,c.frame!=0,c.optical,c.detail,c.grain,true,volume,special,frameKind)
            val sources=listOf(shader(0,0),shader(mask,kind),shader(mask or f.FP16,kind))
            val names=listOf("ref__$key.frag","spec__$key.frag","fp16__$key.frag")
            assertEquals(volume,sources[0].startsWith("#version 300 es"))
            assertEquals(c.glowReady && c.optical,sources[1].contains("#define OPTICAL_TABLE 1"))
            assertEquals(c.detail && c.wide && c.clarityReady,sources[1].contains("#define CLARITY_TABLE 1"))
            assertEquals(c.detail && !c.wide,sources[1].contains("#define DETAIL_INLINE 1"))
            assertEquals(c.blueReady,sources[1].contains("#define BLUE_TABLE 1"))
            assertTrue(sources[2].contains("#define COLOR_FP16 1"))
            names.zip(sources).forEach{(name,source)->out?.resolve(name)?.writeText(source)}
            manifest.append(listOf(c.name,external,volume,c.quality,c.lens,c.frame,c.optical,c.detail,c.wide,c.grain,c.glowReady,c.clarityReady,c.finishReady,c.blueReady,mask,kind).joinToString(","))
            manifest.append(",").append(names.joinToString(",")).append("\n")
        }
        out?.resolve("reference_atlas.vert")?.writeText(DirectLut.VERTEX)
        out?.resolve("reference_volume.vert")?.writeText(DirectLut.vertex3d())
        out?.resolve("pares.csv")?.writeText(manifest.toString())
        out?.resolve("warmup")?.let { dir ->
            dir.mkdirs()
            fun pair(name: String, fs: String, vs: String = FilmShader.VERTEX) {
                dir.resolve("$name.vert").writeText(vs)
                dir.resolve("$name.frag").writeText(fs)
            }
            pair("copy",FilmShader.COPY_EXTERNAL.replace("mediump","highp"))
            for (edge in listOf(33,49)) pair("bake$edge",FilmShader.bakeFragment(edge))
            for (taps in 2..5) {
                pair("preview$taps",FilmShader.fragment(true,taps))
                if (taps<5) pair("lite$taps",FilmShader.fragment(true,taps,lite=true))
            }
            for (clarity in listOf(false,true))
                pair("optics$clarity",FilmGlow.rasterSource(true,clarity),FilmGlow.VERTEX)
        }
    }
}
