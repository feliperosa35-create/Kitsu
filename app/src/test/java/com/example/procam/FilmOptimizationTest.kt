package com.example.procam

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.pow
import kotlin.math.sqrt

class FilmOptimizationTest {
    @Test fun finishTableIsDeterministicAndCentered() {
        val a=FilmFinishTable.bytes()
        assertArrayEquals(a,FilmFinishTable.bytes())
        assertEquals(FilmFinishTable.W*FilmFinishTable.H*4,a.size)
        var sum=0.0; var sq=0.0
        for(i in a.indices step 4) {
            val x=2.0*(a[i].toInt() and 255)/255.0-1.0
            sum+=x; sq+=x*x
        }
        val n=a.size/4
        assertTrue(kotlin.math.abs(sum/n)<0.01)
        assertEquals(1.0/6,sq/n,0.01)
    }
    @Test fun radialTableMatchesAnalyticCurveAndIsMonotone() {
        val a=FilmFinishTable.bytes()
        var last=0
        for(x in 0 until FilmFinishTable.W) {
            val i=x*4
            val value=((a[i+1].toInt() and 255) shl 8)+(a[i+2].toInt() and 255)
            assertTrue(value>=last)
            val t=((sqrt(x.toDouble()/(FilmFinishTable.W-1)*1.1025)-0.30)/0.75).coerceIn(0.0,1.0)
            assertEquals((t*t*(3-2*t)).pow(1.6), value/65535.0, 1.0/65535.0)
            last=value
        }
        assertEquals(65535,last)
    }
    @Test fun sharedCopyMatrixMapsCornersForAllOrthogonalOrientations() {
        val m=FloatArray(16)
        for (swap in listOf(false,true)) for (x in listOf(-1f,1f)) for (y in listOf(-1f,1f)) {
            val a=if(swap) floatArrayOf(0f,y,x,0f) else floatArrayOf(x,0f,0f,y)
            FilmSharePolicy.sampleMatrix(a,m)
            val corners=HashSet<Pair<Float,Float>>()
            for(u in listOf(0f,1f)) for(v in listOf(0f,1f)) {
                val aU=m[0]*u+m[4]*v+m[12]; val aV=m[1]*u+m[5]*v+m[13]
                assertEquals((a[0]*(u*2-1)+a[2]*(v*2-1)+1)/2,aU,0f)
                assertEquals((a[1]*(u*2-1)+a[3]*(v*2-1)+1)/2,aV,0f)
                corners.add(aU to aV)
            }
            assertEquals(4,corners.size)
        }
    }
    @Test fun shareGateAvoidsCropSmallPreviewAndOversize() {
        assertTrue(FilmSharePolicy.eligible(540,960,1920,1080,1920,1080,true))
        assertTrue(FilmSharePolicy.eligible(960,540,1920,1080,1920,1080,false))
        assertFalse(FilmSharePolicy.eligible(360,640,1920,1080,1920,1080,true))
        assertFalse(FilmSharePolicy.eligible(540,960,1920,1080,1440,1080,true))
        assertFalse(FilmSharePolicy.eligible(540,960,3840,2160,3840,2160,true))
        assertFalse(FilmSharePolicy.eligible(0,0,1920,1080,1920,1080,true))
    }
}
