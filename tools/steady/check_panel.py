"""Extrai os métodos reais para um teste de JVM sem câmera. Rode na raiz FoxyCam."""
from pathlib import Path
import sys

root=Path('app/src/main/java/com/example/procam')
steady=(root/'Steady.kt').read_text('utf-8')
reports=(root/'MainReports.kt').read_text('utf-8')
stats=steady[steady.index('    fun stats('):steady.index('    // Resumo de estado')]
guard=reports[reports.index('internal inline fun panelReading'):reports.index('internal fun MainActivity.thermalInfo')]
guard=guard.replace('android.util.Log.w("KitsuPanel", section, ex)','check(section.isNotBlank())')
labels=next(line for line in steady.splitlines() if line.startswith('internal val steadyLabels'))
code=r'''
import kotlin.math.roundToInt
import java.util.Locale
var mode = 0
var confidence = 0f
var encodedFps = 0f
var failed = false
var full = true
var async = false
var isolated = false
var zoom = 1.11f
var observed = 24f
val costMs = 1.6f
val readMs = 0.5f
val offset = 0.32f
val misses = 3
val sensorFps = 24f
''' + labels+'\n'+stats+'\n'+guard+r'''
fun main() {
    var count = 0
    for (locale in listOf("pt-BR", "en-US", "es-ES")) {
        Locale.setDefault(Locale.forLanguageTag(locale))
        for (m in 0..4) for (q in listOf(0f,.84f,1f,-.1f,1.25f,Float.NaN,Float.POSITIVE_INFINITY))
        for (out in listOf(0f,24f)) for (short in listOf(false,true)) for (path in 0..2) {
            mode = m
            confidence = q
            encodedFps = out
            full = path != 0
            async = path == 2
            isolated = path == 1
            val line = stats(short)
            if (m == 0) check(line.isEmpty()) else {
                check(steadyLabels[m] in line)
                check((if (q.isFinite()) (q.coerceIn(0f,1f)*100).roundToInt().toString()+"%" else "—") in line)
                check(("Envio" in line) == (!short && out>0f))
                check("NaN" !in line && "Infinity" !in line)
                if (short) check(line.count { it == '\n' } == 1)
            }
            count++
        }
    }
    mode = 4
    zoom = Float.NaN
    observed = Float.NEGATIVE_INFINITY
    check("NaN" !in stats() && "Infinity" !in stats())
    failed = true
    check("indisponível" in stats())
    failed = false
    mode = 99
    check("indisponível" in stats())
    val panel = panelReading("REC") { "24 fps" } + panelReading("Sensor") { error("teste") } +
        panelReading("Temperatura") { "38 °C" }
    check("24 fps" in panel && "Sensor indisponível" in panel && "38 °C" in panel)
    println("PASS $count panel cases plus invalid readings, mode and isolated failure")
}
'''
Path(sys.argv[1] if len(sys.argv)>1 else 'PanelCheck.kt').write_bytes(code.encode())
