package com.example.procam

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.BufferedWriter
import java.nio.file.Files
import java.util.Locale
import kotlin.math.pow

/**
 * Source generator for the exported LUTs. Calls the same production Kotlin
 * color transforms; no imported LUT, camera profile file or photo is used.
 * KITSU_LUT_OUTPUT=/absolute/path writes fresh exports there. Without that
 * variable, generate in a temporary directory and compare to committed data.
 */
class LutSourceTest {
    private fun number(v: Double, precision: Int): String {
        check(v.isFinite() && v >= -1e-10 && v <= 1.0 + 1e-10) { "Invalid LUT value $v" }
        return String.format(Locale.US, "%.${precision}f", if (v == 0.0) 0.0 else v)
    }

    private fun write3(dir: File, name: String, title: String, size: Int,
                       precision: Int, comments: List<String> = emptyList(),
                       domain: Boolean = true,
                       transform: (Double, Double, Double, DoubleArray) -> Unit) {
        File(dir, name).bufferedWriter(Charsets.US_ASCII).use { w ->
            w.appendLine("TITLE \"$title\"")
            comments.forEach { w.appendLine("# $it") }
            w.appendLine("LUT_3D_SIZE $size")
            if (domain) { w.appendLine("DOMAIN_MIN 0 0 0"); w.appendLine("DOMAIN_MAX 1 1 1") }
            val px = DoubleArray(3)
            val den = size - 1.0
            for (b in 0 until size) for (g in 0 until size) for (r in 0 until size) {
                transform(r / den, g / den, b / den, px)
                w.appendLine(px.joinToString(" ") { number(it, precision) })
            }
        }
    }

    private fun channel(fn: (Double) -> Double): (Double, Double, Double, DoubleArray) -> Unit =
        { r, g, b, out -> out[0] = fn(r); out[1] = fn(g); out[2] = fn(b) }

    private fun klog2Display(y: Double): Double {
        val x = 2 * Kncs.decode2(y)
        val h = (x - .90).coerceAtLeast(0.0)
        val t = minOf(.90, x) + h / (1 + 100 * h / 11)
        return if (t < .018) 4.5 * t else 1.099 * t.pow(.45) - .099
    }

    private fun generate(dir: File) {
        check(dir.isDirectory || dir.mkdirs())
        val note = "Aproximacao propria; nao e uma LUT oficial da Blackmagic Design."
        write3(dir, "Kitsu_Obsidiana_33.cube", "Kitsu Obsidiana", 33, 6,
            listOf("Entrada Rec.709/sRGB, saida Rec.709/sRGB", note)) { r,g,b,out ->
            Obsidiana.pixel(Obsidiana.Mode.LOOK, r,g,b,out)
        }
        write3(dir, "Kitsu_Obsidiana_Flat_33.cube", "Kitsu Obsidiana Flat", 33, 6,
            listOf("Entrada Rec.709/sRGB, saida Blackmagic Film Gen 5 / Wide Gamut", note)) { r,g,b,out ->
            Obsidiana.pixel(Obsidiana.Mode.FLAT, r,g,b,out)
        }
        write3(dir, "Kitsu_Obsidiana_Flat_para_Rec709_65.cube", "Kitsu Obsidiana Flat para Rec709", 65, 6,
            listOf("Entrada Obsidiana Flat, saida Rec.709/sRGB. Somente para material gravado em Obsidiana Flat.", note),
            transform = Obsidiana::develop)
        for (recipe in listOf(Toned.ASFALTO, Toned.PENUMBRA)) {
            write3(dir, "Kitsu_${recipe.label}_33.cube", "Kitsu ${recipe.label}", 33, 6,
                domain = false) { r,g,b,out -> Toned.pixel(recipe,r,g,b,out) }
        }
        write3(dir,"Kitsu_KLog_Rec709.cube","Kitsu K-Log v1 to Rec709",65,8,transform=channel(KLog::display))
        write3(dir,"Kitsu_KLog_Rec709_33.cube","Kitsu K-Log v1 to Rec709",33,8,transform=channel(KLog::display))
        write3(dir,"Kitsu_KLog2_Rec709_33.cube","Kitsu KNCS K-Log 2 to Rec.709",33,8,transform=channel(::klog2Display))
        File(dir, "Kitsu_KLog_Linear.cube").bufferedWriter(Charsets.US_ASCII).use { w ->
            w.appendLine("TITLE \"Kitsu K-Log v1 to normalized linear RGB\"")
            w.appendLine("LUT_1D_SIZE 4096")
            for (i in 0..4095) { val v = number(KLog.decode(i/4095.0),8); w.appendLine("$v $v $v") }
        }
    }

    @Test fun exportedLutsFromProjectSource() {
        val destination = System.getenv("KITSU_LUT_OUTPUT")
        if (!destination.isNullOrBlank()) {
            val dir = File(destination)
            require(dir.isAbsolute) { "Use an absolute KITSU_LUT_OUTPUT directory" }
            generate(dir)
            return
        }
        val root = sequenceOf(File("luts"), File("../luts")).firstOrNull { it.isDirectory }
            ?: error("Cannot locate project luts/")
        val tmp = Files.createTempDirectory("kitsu-luts-").toFile()
        try {
            generate(tmp)
            val cubeFiles = tmp.listFiles()!!.filter { it.extension == "cube" }.sortedBy { it.name }
            assertTrue(cubeFiles.size == 9)
            for (f in cubeFiles) assertArrayEquals(f.name, File(root, f.name).readBytes(), f.readBytes())
        } finally { tmp.deleteRecursively() }
    }
}
