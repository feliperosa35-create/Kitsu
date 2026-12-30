package com.example.procam

import java.io.*
import java.util.zip.DeflaterOutputStream
import org.junit.Assert.*
import org.junit.Test

class NativeFilmTableTest {
    private fun encode(lut: Lut, file: File) {
        val half = requireNotNull(lut.half)
        val count = half.size/4
        requireNotNull(file.parentFile).mkdirs()
        DataOutputStream(DeflaterOutputStream(file.outputStream().buffered()).buffered()).use { data ->
            data.writeInt(NativeFilmTable.MAGIC)
            data.writeUTF(lut.name)
            data.writeInt(lut.size)
            for (k in 0..2) {
                for (shift in listOf(0,8)) {
                    var prev = 0
                    for (i in 0 until count) {
                        val v = half[i*4+k].toInt()
                        data.writeByte((v-prev) shr shift)
                        prev = v
                    }
                }
                var prev = 0
                for (i in 0 until count) {
                    val v = lut.rgba[i*4+k].toInt()
                    data.writeByte(v-prev)
                    prev = v
                }
            }
        }
    }

    @Test fun nativeCatalogMatchesSource() {
        val output = System.getenv("KITSU_NATIVE_EXPORT")?.let(::File)
        val root = output ?: File("src/beta/assets")
        val paths = HashSet<String>()
        val grades = FilmCatalog.films.map { requireNotNull(it.grade) }
        assertEquals(48, grades.size)
        assertEquals(1, grades.count { it.fixedTable != null })
        for (g in grades) {
            val file = File(root,NativeFilmTable.path(g.name))
            assertTrue(paths.add(file.name))
            val expected = FilmGrades.build(g,49)
            assertEquals(g.name, expected.name)
            assertFalse(expected.linear)
            if (output != null) encode(expected,file)
            val lut = file.inputStream().use { NativeFilmTable.read(g.name,it) }
            assertArrayEquals(g.name, expected.half, lut.half)
            assertArrayEquals(g.name, expected.rgba, lut.rgba)
            var last = -1f
            for (i in 0..48) {
                val index = (i*49*49+i*49+i)*4
                val luma = .2126f*lut.channel(index)+.7152f*lut.channel(index+1)+.0722f*lut.channel(index+2)
                assertTrue(g.name+" gray ramp at "+i,luma >= last)
                last = luma
            }
            val small = FilmGrades.build(g,33)
            // Every common node must agree, including Vale Encantado and exact black and white.
            for (b in 0..16) for (y in 0..16) for (r in 0..16) {
                val a = (y*33*33+b*33+r)*2*4
                val c = (y*49*49+b*49+r)*3*4
                for (k in 0..2) if(small.half!![a+k] != lut.half!![c+k])
                    fail("Mismatch in "+g.name+" at "+listOf(r,y,b,k))
            }
        }
    }

    @Test fun cacheIsBoundedAndFallsBackToTheOriginalSource() {
        val grades = FilmCatalog.films.map { requireNotNull(it.grade) }
        val prior = FilmGrades.openNative
        try {
            var count = 0
            FilmGrades.openNative = { count++; File("src/beta/assets",it).inputStream() }
            val first = FilmGrades.lut(grades[0],49)
            assertSame(first,FilmGrades.lut(grades[0],49))
            assertNotSame(first,FilmGrades.lut(grades[0],33))
            for (i in 1..3) FilmGrades.lut(grades[i],49)
            assertEquals(4,count)
            assertNull(FilmGrades.ready(grades[0],49))
            assertNotNull(FilmGrades.ready(grades[0],33))
            FilmGrades.openNative = { ByteArrayInputStream(ByteArray(10)) }
            val restored = FilmGrades.lut(grades[0],49)
            assertArrayEquals(first.half,restored.half)
            assertArrayEquals(first.rgba,restored.rgba)
        } finally { FilmGrades.openNative = prior }
    }
}
