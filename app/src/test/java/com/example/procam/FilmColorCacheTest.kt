package com.example.procam

import org.junit.Assert.*
import org.junit.Test

class FilmColorCacheTest {
    private val lut= Lut("test",2,ByteArray(32))
    private fun film(grain:Float=0f, vig:Float=0f, intensity:Float=1f,
                     exp:Float=0f, contrast:Float=1f, bw:Boolean=false, source:Lut=lut) =
        FilmParams(1f,0f,0f,0f,0f,0f,vig,exp,contrast,floatArrayOf(1f,1f,1f),
            1f,0f,1f,floatArrayOf(1f,0f,0f,0f,1f,0f,0f,0f,1f),FloatArray(3),FloatArray(3),
            bw,floatArrayOf(.2126f,.7152f,.0722f),grain,1f,0f,0f,FloatArray(3),
            0f,0f,0,intensity,1f,lut=source)
    @Test fun warmupUsesLiveShaderSources() {
        for (quality in listOf(true,false)) {
            val p = film(grain=.32f,vig=.1f)
            val recipe = WarmRecipe.of(p,quality)
            for (volume in listOf(true,false)) {
                val live = DirectLut.fragment(true,true,quality,if(quality)49 else 33,
                    !quality,false,false,false,true,true,volume=volume)
                assertEquals(live,recipe.fragment(volume,false))
                if (quality) {
                    val mask = FilmSpecialization.FINISH_TABLE or FilmSpecialization.BLUE_TABLE
                    val framed = DirectLut.fragment(true,true,true,49,false,true,false,false,true,true,
                        volume=volume,specialMask=mask,frameKind=1)
                    assertEquals(framed,recipe.fragment(volume,true,1))
                }
            }
        }
        assertTrue(FilmGlow.rasterSource(true,true).contains("#define CLARITY 1"))
        assertFalse(FilmGlow.rasterSource(false,false).contains("#define CLARITY 1"))
    }

    @Test fun spatialControlsDoNotInvalidateColor() {
        val a=film()
        val key=FilmColorKey(a,Kncs.OFF)
        val spatial=film(grain=.5f,vig=.7f)
        spatial.apply=ApplyRecipe(detail=.9f)
        assertTrue(key.matches(spatial,Kncs.OFF))
        assertFalse(key.matches(film(intensity=.5f),Kncs.OFF))
        assertFalse(key.matches(film(exp=.25f),Kncs.OFF))
        assertFalse(key.matches(film(contrast=1.1f),Kncs.OFF))
        assertFalse(key.matches(film(bw=true),Kncs.OFF))
        assertFalse(key.matches(film(source=Lut("test",2,ByteArray(32))),Kncs.OFF))
        assertFalse(key.matches(a,Kncs(enabled=true)))
        a.importedCube=true; assertFalse(key.matches(a,Kncs.OFF)); a.importedCube=false
        a.knee=.8f; assertFalse(key.matches(a,Kncs.OFF)); a.knee=.7f
        a.apply=ApplyRecipe(saturation=.9f); assertFalse(key.matches(a,Kncs.OFF))
    }
    @Test fun copiesArraysAndDetectsColorMutations() {
        val p=film();val k=FilmColorKey(p,Kncs.OFF)
        p.mix[0]=.9f
        assertFalse(k.matches(p,Kncs.OFF))
        assertTrue(k.matches(film(),Kncs.OFF))
    }
    @Test fun twoSlotsRetainRecentRecipesAndRecycleLru() {
        val disposed=mutableListOf<Int>()
        val c=FilmColorCache<Int>{disposed.add(it)}
        val a=film(exp=0f);val b=film(exp=.1f);val d=film(exp=.2f)
        c.add(FilmColorKey(a,Kncs.OFF),1,2)
        assertNull(c.recycle(2))
        c.add(FilmColorKey(b,Kncs.OFF),2,2)
        assertEquals(1,c.find(a,Kncs.OFF))
        assertEquals(2,c.recycle(2))
        assertNull(c.find(b,Kncs.OFF))
        c.add(FilmColorKey(d,Kncs.OFF),2,2)
        c.trim(1)
        assertEquals(listOf(1),disposed)
        c.clear()
        assertEquals(listOf(1,2),disposed)
    }
}

class CubeCompositionTest {
    private val identity=buildString {
        for(b in 0..1) for(g in 0..1) for(r in 0..1) appendLine("$r $g $b")
    }
    private fun at(l:Lut,r:Int,g:Int,b:Int,k:Int)=l.rgba[((g*l.size*l.size)+(b*l.size+r))*4+k].toInt() and 255
    @Test fun combinedShaperBefore3dAndDistinctDomains() {
        val s="""LUT_1D_SIZE 3
LUT_3D_SIZE 2
LUT_1D_INPUT_RANGE 0 2
LUT_3D_INPUT_RANGE 0 0.5
0 0 0
0.25 0.125 0.5
1 1 1
"""+identity
        val l=CubeParser.parse("combined",s.lineSequence())
        assertEquals(49,l.size)
        assertEquals(0,at(l,0,0,0,0))
        assertEquals(128,at(l,48,48,48,0))
        assertEquals(64,at(l,48,48,48,1))
        assertEquals(255,at(l,48,48,48,2))
        assertEquals(64,at(l,24,24,24,0))
        assertNotNull(l.half)
    }
    @Test fun pure3dAndLinearTagUnchanged() {
        val l=CubeParser.parse("identity",("# kitsu:space=linear\nLUT_3D_SIZE 2\n"+identity).lineSequence())
        assertTrue(l.linear)
        assertEquals(2,l.size)
        assertEquals(255,at(l,1,0,0,0));assertEquals(0,at(l,1,0,0,1))
    }
    @Test fun rejectsIncompleteShaperAndNonfiniteRows() {
        for(s in listOf("LUT_1D_SIZE 2\nLUT_3D_SIZE 2\n0 0 0\n"+identity,
            "LUT_1D_SIZE 2\n0 0 0\nNaN 1 1",
            "LUT_1D_SIZE 2\nLUT_1D_INPUT_RANGE 1 0\n0 0 0\n1 1 1")) {
            assertTrue(runCatching{CubeParser.parse("bad",s.lineSequence())}.isFailure)
        }
    }
}
