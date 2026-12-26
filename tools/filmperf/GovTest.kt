import com.example.procam.*
fun check(c: Boolean, m: String) { if (!c) { println("FALHOU: $m"); kotlin.system.exitProcess(1) } else println("ok  $m") }
fun main() {
    // 1) estouro sustentado desce um nível por vez, só depois de 6 quadros ruins
    var g = FilmGovernor(startLevel = 0)
    var t = 0L
    for (i in 1..5) { g.onFrame(t, 60f, 41.7f); t += 42 }
    check(g.level == 0, "5 quadros ruins ainda nao mudam")
    g.onFrame(t, 60f, 41.7f); t += 42
    check(g.level == 1 && g.displayPixels == 520_000, "6o quadro ruim: nivel 1 (visor reduzido)")
    for (i in 1..6) { g.onFrame(t, 60f, 41.7f); t += 42 }
    check(g.level == 2 && g.displayLite && !g.fileDegraded, "nivel 2: visor LITE, arquivo intacto")
    for (i in 1..18) { g.onFrame(t, 60f, 41.7f); t += 42 }
    check(g.level == 5 && g.fileLod == 3f && g.fileDegraded, "ate o nivel 5 (lod 3) e para no maximo")
    for (i in 1..30) { g.onFrame(t, 60f, 41.7f); t += 42 }
    check(g.level == 5, "nao passa do maximo")
    // 2) quadros folgados por 6 s sobem um nivel
    for (i in 1..130) { g.onFrame(t, 12f, 41.7f); t += 42 }
    check(g.level == 5, "~5,5 s folgado: ainda nao sobe (nivel ${g.level})")
    for (i in 1..40) { g.onFrame(t, 12f, 41.7f); t += 42 }
    check(g.level == 4, "apos 6 s folgado sobe um nivel (nivel ${g.level})")
    // 3) oscilacao trava o teto
    g = FilmGovernor(startLevel = 2); t = 0L
    for (i in 1..200) { g.onFrame(t, 10f, 41.7f); t += 42 }
    val sobiu = g.level
    check(sobiu < 2, "sobe com folga (nivel $sobiu)")
    for (i in 1..6) { g.onFrame(t, 60f, 41.7f); t += 42 }
    val caiu = g.level
    check(caiu == sobiu + 1, "cai de novo (nivel $caiu)")
    for (i in 1..2000) { g.onFrame(t, 10f, 41.7f); t += 42 }
    check(g.level >= caiu, "depois da oscilacao nao sobe mais (nivel ${g.level}, teto ${caiu})")
    // 4) luz fraca: a camera cai de fps mas o gravador esta folgado -> nao degrada
    g = FilmGovernor(startLevel = 0); t = 0L
    for (i in 1..200) { g.onFrame(t, 8f, 41.7f, gapMs = 100f); t += 100 }
    check(g.level == 0, "camera lenta com GPU folgada nao degrada")
    // 5) gap grande + custo alto = quadro perdido
    for (i in 1..6) { g.onFrame(t, 30f, 41.7f, gapMs = 100f); t += 100 }
    check(g.level == 1, "gap grande com custo alto degrada")
    // 6) inicio por perfil
    check(FilmGovernor.startFor(DeviceProfile.Tier.BASIC, false) == 2 && FilmGovernor.startFor(DeviceProfile.Tier.FULL, true) == 1 && FilmGovernor.startFor(DeviceProfile.Tier.FULL, false) == 0, "nivel inicial por perfil")
    println("TODOS OS TESTES DO GOVERNADOR PASSARAM")
}
