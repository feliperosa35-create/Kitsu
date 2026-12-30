package com.example.procam

import java.io.*
import java.nio.file.Files
import java.util.concurrent.*
import org.junit.Assert.*
import org.junit.Test

class LutSafetyTest {
    private val identity = "LUT_3D_SIZE 2\n0 0 0\n1 0 0\n0 1 0\n1 1 0\n0 0 1\n1 0 1\n0 1 1\n1 1 1"
    private fun read(s: String) = CubeParser.read("lut",s.byteInputStream())

    @Test fun malformedInputAndBigHeadersRejectedBeforeAnyData() {
        for(s in listOf("LUT_3D_SIZE 66","LUT_3D_SIZE 256","LUT_3D_SIZE 2147483647",
            "LUT_1D_SIZE 65537","LUT_3D_SIZE -1","LUT_3D_SIZE 2\n"+identity,
            "DOMAIN_MAX 1 0 1\n"+identity,"DOMAIN_MIN 0 NaN 0\n"+identity,
            "DOMAIN_MIN 0 0\n"+identity, identity.replace("0 0 0","0 Infinity 1"),
            "NaN 0 0\n"+identity,identity.dropLast(3),identity+"\n0 0 0",identity+"\n0 0",
            "#"+"a".repeat(4096)+"\n"+identity, identity+"\n# "+"é".repeat(2100))) {
            assertThrows(IllegalArgumentException::class.java) { read(s) }
        }
        for (edge in listOf(66,256)) {
            val e = assertThrows(IllegalArgumentException::class.java) { read("LUT_3D_SIZE $edge") }
            assertTrue(e.message!!.contains("65"))
        }
    }

    @Test fun unknownLengthAndCommentsCountAgainstBudget() {
        val input = object: InputStream() {
            var count = 0
            override fun read(): Int = error("Use bounded block reads")
            override fun read(dst: ByteArray, off: Int, len: Int): Int {
                check(count + len <= CubeParser.MAX_BYTES+1)
                for(i in off until off+len) dst[i] = if ((count++ + 1) % 2048 == 0) 10 else 35
                return len
            }
        }
        val e = assertThrows(IllegalArgumentException::class.java) { CubeParser.read("x",input) }
        assertTrue(e.message!!.contains("16 MiB"))
        assertEquals(CubeParser.MAX_BYTES + 1, input.count)
        CubeParser.checkBytes(CubeParser.MAX_BYTES.toLong())
        assertThrows(IllegalArgumentException::class.java) { CubeParser.checkBytes(Long.MAX_VALUE) }
    }

    @Test fun invalidReplacementNeverOverwritesOrLeavesPartialFiles() {
        val folder = Files.createTempDirectory("luts").toFile()
        try {
            val original = "\uFEFF# kitsu:space=linear\r\n" + identity.replace("\n","\r")
            val lut = LutStore.importInto(folder,"safe.cube",original.byteInputStream())
            assertTrue(lut.linear)
            assertThrows(IllegalArgumentException::class.java) {
                LutStore.importInto(folder,"safe.cube","LUT_3D_SIZE 256".byteInputStream())
            }
            assertThrows(IOException::class.java) {
                LutStore.importInto(folder,"safe.cube",object : InputStream() {
                    override fun read():Int = throw IOException("provider failed")
                })
            }
            assertEquals(original,folder.listFiles()!!.single().readText())
            LutStore.importInto(folder,"safe.cube",identity.byteInputStream())
            assertEquals(identity,folder.listFiles()!!.single().readText())
        } finally { folder.deleteRecursively() }
    }

    @Test fun actual65CubeAndMaximumShaper() {
        val file = File("../luts/Kitsu_KLog_Rec709.cube")
        val large = file.inputStream().use { CubeParser.read("KLog",it) }
        assertEquals(49,large.size)
        assertNotNull(large.half)
        assertEquals(9,large.reduced(9).size)
        assertEquals(33,large.reduced(33).size)
        val shaper = read("LUT_1D_SIZE 65536\n"+"0.4 0.7 0.8\n".repeat(65536))
        assertEquals(.4f, shaper.channel(0), .001f)
    }

    @Test fun neutralExportKeepsFp16InLinearSpace() {
        val lut = read("# kitsu:space=linear\n"+identity.replace("0 0 0","0.0002 0.003 0.999"))
        assertEquals(0,lut.rgba[0].toInt())
        assertTrue(lut.channel(0)>0f)
        val out = StringWriter()
        CubeWriter.write(lut,out)
        for (text in listOf(out.toString(),ApplyRecipe.NEUTRAL.bake(lut,"A"))) {
            val again=read(text)
            assertTrue(again.linear)
            assertArrayEquals(lut.half,again.half)
        }
    }

    @Test fun editorAndRetinalBuildBothGrids() {
        val compiler = LutCompiler(false)
        for (edge in listOf(33,49)) {
            val a = compiler.build(LutRecipe(),edge)
            val b = RetinalFilm.bake(RetinalTuning(),false,edge)
            for(lut in listOf(a,b)) {
                assertEquals(edge,lut.size)
                assertEquals(4*edge*edge*edge,lut.half!!.size)
                assertTrue(lut.half!!.all { it.toInt() in 0..0x3c00 })
                assertTrue(lut.half!!.indices.any { kotlin.math.abs(lut.channel(it)*255f-(lut.rgba[it].toInt() and 255)) > .05f })
            }
        }
    }

    @Test fun bothQueuesDrainAndRejectLateSubmissions() {
        repeat(2) {
            val worker=Executors.newSingleThreadExecutor()
            val gate=CountDownLatch(1)
            val flags=CopyOnWriteArrayList<Int>()
            try {
                assertTrue(worker.trySubmit { gate.await(3,TimeUnit.SECONDS); flags.add(1) })
                assertTrue(worker.trySubmit { flags.add(2) })
                worker.shutdown()
                assertFalse(worker.trySubmit { flags.add(3) })
                gate.countDown()
                assertTrue(worker.awaitTermination(5,TimeUnit.SECONDS))
                assertEquals(listOf(1,2),flags.toList())
            } finally { worker.shutdownNow() }
        }
    }

    @Test fun tetrahedralInterpolationProtectsGrayAcrossNonlinearTables() {
        val src = FloatArray(2*2*2*3) { i ->
            val corner = i/3
            if (corner == 0) 0f else if (corner == 7 || i%3 == 0) 1f else 0f
        }
        val lut = CubeParser.fromSamples("gray",2,src,49)
        for (i in 0..48) {
            val index = (i*49*49+i*49+i)*4
            assertEquals(lut.channel(index),lut.channel(index+1),0f)
            assertEquals(lut.channel(index),lut.channel(index+2),0f)
            assertEquals(i/48f,lut.channel(index),.0003f)
        }
    }
}
