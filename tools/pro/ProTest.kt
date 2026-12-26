import com.example.procam.*
import kotlin.math.abs

fun main() {
    // cromaticidades conhecidas
    val d65 = WhiteBalance.chromaticity(6504.0); check(abs(d65[0] - 0.3127) < 0.002 && abs(d65[1] - 0.3291) < 0.002)
    val a = WhiteBalance.chromaticity(2856.0); check(abs(a[0] - 0.4476) < 0.003 && abs(a[1] - 0.4074) < 0.003)
    // sensor de exemplo (XYZ -> linear sRGB): sob D65 os ganhos são 1; em luz quente sobe o azul
    val m = doubleArrayOf(3.2406, -1.5372, -0.4986, -0.9689, 1.8758, 0.0415, 0.0557, -0.2040, 1.0570)
    val day = WhiteBalance.fromSensor(6504.0, m, 6504.0, null, 6504.0)!!; check(abs(day[0] - 1) < 0.02 && abs(day[2] - 1) < 0.02)
    var red = 0.0; var blue = 99.0
    for (k in 2500..10000 step 100) {
        val g = WhiteBalance.fromSensor(k.toDouble(), m, 2856.0, m, 6504.0)!!
        check(g[0] > red && g[2] < blue) { "não é monotônico em $k" }; red = g[0]; blue = g[2]
        val q = WhiteBalance.approximate(k.toDouble(), doubleArrayOf(2.0, 1.0, 1.7)); check(q.all { it.isFinite() && it > 0 })
    }
    val f = WhiteBalance.finish(doubleArrayOf(2.0, 1.0, 1.6), 25); check(abs(f[1] - 1) < 1e-9 && f[0] > 2.0)
    // conta-gotas: área azulada pede menos azul e mais vermelho
    val p = WhiteBalance.fromGray(doubleArrayOf(2.0, 1.0, 1.7), 0.40, 0.45, 0.55)!!; check(p[0] > 2.0 && p[2] < 1.7)
    check(WhiteBalance.fromGray(doubleArrayOf(2.0, 1.0, 1.7), 1.0, 1.0, 1.0) == null)
    // monitores
    check(Monitor.falseColor(0) != Monitor.falseColor(255) && Monitor.falseColor(105) == 0xFF2FA84F.toInt())
    check(Monitor.falseColor(180) == 0xFFB4B4B4.toInt())
    val w = Monitor.waveform(IntArray(64 * 8) { if (it % 64 < 32) 0 else 255 }, 64, 8, 16, 9)
    check(w[8 * 16] != 0x00DCEEFF && w[0] == 0x00DCEEFF && w[15] != 0x00DCEEFF)
    check(Monitor.timecode(3_723_500_000_000L, 30) == "01:02:03:15")
    check(Monitor.timecode(999_999_999L, 24) == "00:00:00:23")
    check(Monitor.minutesLeft(10_000_000_000L, 20_000_000, 192_000) == 64L && Monitor.minutesLeft(1000, 1, 1) == 0L)
    println("Ferramentas profissionais OK")
}
