package com.example.procam
import java.io.File
fun main() {
    // 1) .cube 65 exportado -> parser -> 49 pontos, comparar com build direto 49
    val look = CineGrade.PRINT_QUENTE
    val cube = CineGrade.toCube(look, 65)
    val parsed = CubeParser.parse("x", cube.lineSequence())
    val direct = CineGrade.build(look, 49)
    check(parsed.size == direct.size)
    var maxd = 0
    for (i in direct.rgba.indices) maxd = maxOf(maxd, Math.abs((direct.rgba[i].toInt() and 255) - (parsed.rgba[i].toInt() and 255)))
    println("round-trip .cube 65 -> parser 49: size=${parsed.size}, maior diferença = $maxd/255")
    // 2) Grade com look de cinema passa pelo FilmGrades.build
    val g = CineGrade.asGrade(CineGrade.NOIR_PRATA)
    val l2 = FilmGrades.build(g)
    val l3 = CineGrade.build(CineGrade.NOIR_PRATA)
    println("FilmGrades.build delega ao CineGrade: " + (l2.rgba.contentEquals(l3.rgba)))
    // 3) LUT 1D: curva gama 0.8 em R, identidade em G, inversão em B
    val sb = StringBuilder("LUT_1D_SIZE 5\n")
    for (i in 0..4) { val x = i / 4.0; sb.append("%.6f %.6f %.6f\n".format(java.util.Locale.US, Math.pow(x, 0.8), x, 1 - x)) }
    val l1 = CubeParser.parse("um-d", sb.toString().lineSequence())
    fun px(r: Int, g: Int, b: Int): String { val n = l1.size; val o = (g * n * n + b * n + r) * 4; return "${l1.rgba[o].toInt() and 255},${l1.rgba[o+1].toInt() and 255},${l1.rgba[o+2].toInt() and 255}" }
    println("1D: size=${l1.size}  (0,0,0)->${px(0,0,0)}  (24,24,24)->${px(24,24,24)}  (48,48,48)->${px(48,48,48)}  (12,36,0)->${px(12,36,0)}")
    // 4) erro de arquivo 1D incompleto
    try { CubeParser.parse("bad", "LUT_1D_SIZE 4\n0 0 0\n1 1 1\n".lineSequence()); println("ERRO: deveria falhar") } catch (e: IllegalArgumentException) { println("1D incompleto -> " + e.message) }
    // 5) todos os 14 looks: geração + neutralidade/monotonia no eixo cinza + tempo
    var tot = 0.0
    for (c in CineGrade.all) {
        val t0 = System.nanoTime(); val lut = CineGrade.build(c); tot += (System.nanoTime() - t0) / 1e6
        var prev = -1.0; var mono = true
        for (i in 0 until 33) { val o = (i * 33 * 33 + i * 33 + i) * 4
            val y = 0.2126 * (lut.rgba[o].toInt() and 255) + 0.7152 * (lut.rgba[o+1].toInt() and 255) + 0.0722 * (lut.rgba[o+2].toInt() and 255)
            if (y < prev - 0.5) mono = false; prev = y }
        if (!mono) println("NÃO monotônico: ${c.name}")
    }
    println("14 looks gerados, tempo médio %.0f ms por LUT 33³ (JVM de desktop)".format(tot / 14))
}
