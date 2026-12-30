package com.example.procam

import org.junit.Assert.*
import org.junit.Test

class FilmCinemaLooksTest {
    @Test fun newLooksAreAppendedWithoutChangingSavedIndices() {
        val films = FilmCatalog.films
        assertEquals(48, films.size)
        assertEquals("Ardósia", films[0].name)
        assertEquals("Obsidiana", films[36].name)
        assertEquals("Penumbra", films[38].name)
        assertEquals("Obsidiana Flat", films[39].name)
        assertEquals(listOf("Âmbar Velado", "Verão Analógico", "Seda Pastel", "Jardim Rubro",
            "Horizonte Mineral", "Veludo Noturno", "Vento Livre", "Vale Encantado"), films.drop(40).map { it.name })
        assertEquals(films.size, films.map { it.name }.distinct().size)
    }

    @Test fun allNewLooksUseMonotonicCurveAndDistinctLutWithFp16() {
        val stock = FilmCinemaLooks.stocks
        val signatures = mutableSetOf<Int>()
        for (film in stock) {
            val grade = requireNotNull(film.grade)
            assertEquals(14, grade.curve.size)
            for (i in 2 until grade.curve.size step 2) {
                assertTrue(grade.curve[i] > grade.curve[i - 2])
                assertTrue(grade.curve[i + 1] > grade.curve[i - 1])
            }
            val lut = FilmGrades.build(grade, 33)
            assertEquals(33*33*33*4, lut.rgba.size)
            assertEquals(lut.rgba.size, requireNotNull(lut.half).size)
            assertTrue(signatures.add(lut.rgba.contentHashCode()))
            // Neutral ramp should not reverse luminance (tolerance for byte quantization).
            var previous=-1f
            for (n in 0 until lut.size) {
                val i=(n*lut.size*lut.size+n*lut.size+n)*4
                val y=.2126f*(lut.rgba[i].toInt() and 255)+.7152f*(lut.rgba[i+1].toInt() and 255)+.0722f*(lut.rgba[i+2].toInt() and 255)
                assertTrue(film.name + " gray ramp at " + n,y>=previous-1f)
                previous=y
            }
        }
    }

    @Test fun fixedTableMatchesOriginalCubeAndThumbnail() {
        val film=FilmCinemaLooks.stocks.last()
        assertEquals("Vale Encantado",film.name)
        val grade=requireNotNull(film.grade)
        val path=java.io.File("../luts/Kitsu_Vale_Encantado_33.cube").takeIf { it.isFile }
            ?: java.io.File("luts/Kitsu_Vale_Encantado_33.cube")
        val expected=path.useLines { CubeParser.parse(film.name,it) }
        val actual=FilmGrades.build(grade,33)
        assertArrayEquals(expected.rgba,actual.rgba)
        assertArrayEquals(expected.half,actual.half)
        assertFalse(actual.linear)
        val thumb=FilmGrades.build(grade,9)
        assertEquals(9,thumb.size)
        for (b in 0..8) for (g in 0..8) for (r in 0..8) {
            val dst=(g*81+b*9+r)*4
            val src=(g*4*1089+b*4*33+r*4)*4
            for (c in 0..3) assertEquals(expected.rgba[src+c],thumb.rgba[dst+c])
        }
    }

    @Test fun legacyGradesAlsoHaveFp16AndNewSharedDefaults() {
        for (film in FilmCatalog.films.take(40)) {
            val grade=requireNotNull(film.grade)
            // Full 33³ path includes FP16 even in the specialized cinema engines.
            val lut=FilmGrades.build(grade,33)
            assertNotNull(film.name,lut.half)
        }
    }

    @Test fun allNewStocksUseCommonParamsForStrengthAndOptics() {
        for (film in FilmCinemaLooks.stocks) {
            val p=FilmCatalog.build(FilmCatalog.noBody,FilmCatalog.noLens,film,
                FilmCatalog.frames.first(),FilmCatalog.fxs.first(),.5f,1f)
            assertEquals(.5f,p.intensity,0f)
            assertEquals(film.grain,p.grain,0f)
            assertEquals(film.hal,p.hal,0f)
            assertEquals(film.glow,p.glow,0f)
            assertEquals(film.vig,p.vig,0f)
        }
    }
}
