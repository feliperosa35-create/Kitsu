import com.example.procam.*
import java.io.File

/** Uso: AdaptiveCheck <arquivo.rgb> <largura> <altura> [forca]. Imprime medidas e a receita alvo. Sem argumentos: roda as verificações internas. */
fun check(c: Boolean, m: String) { if (!c) { println("FALHOU: $m"); System.exit(1) } }

fun main(args: Array<String>) {
    if (args.size >= 3) {
        val b = File(args[0]).readBytes(); val n = b.size / 3
        val px = IntArray(n) { i -> (255 shl 24) or ((b[i * 3].toInt() and 255) shl 16) or ((b[i * 3 + 1].toInt() and 255) shl 8) or (b[i * 3 + 2].toInt() and 255) }
        val s = SceneStats.measure(px)!!
        val t = AdaptiveGrade.target(s, args.getOrNull(3)?.toFloat() ?: 0.8f)
        println(s); println("estado: " + AdaptiveGrade.classify(s).label + "  " + AdaptiveGrade.target(s, args.getOrNull(3)?.toFloat() ?: 0.8f, AdaptiveGrade.classify(s))); return
    }
    fun flat(r: Int, g: Int, b: Int, n: Int = 400) = IntArray(n) { (255 shl 24) or (r shl 16) or (g shl 8) or b }
    // cena neutra e média: nada se move
    val mid = SceneStats.measure(IntArray(400) { i -> val v = 90 + (i % 100); (255 shl 24) or (v shl 16) or (v shl 8) or v })!!
    val tm = AdaptiveGrade.target(mid, 1f)
    check(tm.shadows > 0.99f && tm.highs > 0.95f && tm.sat > 0.95f, "cena média neutra deve quase não mexer: $tm")
    // cena escura: sombras entram menos
    val dark = SceneStats.measure(flat(12, 14, 20))!!
    check(AdaptiveGrade.target(dark, 1f).shadows < 0.7f, "cena escura reduz sombras")
    // estourada: realces entram menos
    val blown = SceneStats.measure(flat(255, 255, 255))!!
    check(AdaptiveGrade.target(blown, 1f).highs < 0.6f, "luz estourada reduz realces")
    // força 0 = neutro
    val z = AdaptiveGrade.target(blown, 0f); check(z.highs == 1f && z.shadows == 1f && z.skin == 0f, "força 0 = neutro")
    // pele detectada
    val skin = SceneStats.measure(flat(200, 140, 110))!!
    check(skin.skin > 0.9f && AdaptiveGrade.target(skin, 1f).skin > 0.4f, "pele detectada")
    // suavizador: primeira medida entra inteira; mudança pequena não republica; ritmo mínimo respeitado
    val sm = AdaptiveSmoother()
    check(sm.feed(dark, 1f, 0L) != null, "primeira medida publica")
    check(sm.feed(dark, 1f, 500L) == null, "repetida não publica")
    val bright = SceneStats.measure(flat(230, 230, 230))!!
    check(sm.feed(bright, 1f, 700L) == null, "dentro do intervalo mínimo não publica")
    val a = sm.feed(bright, 1f, 2000L); check(a != null, "corte de cena publica depois do intervalo")
    // estabilidade: mil quadros iguais não geram publicações depois de convergir
    val st = AdaptiveSmoother(); var pushes = 0; var t = 0L
    repeat(400) { if (st.feed(dark, 1f, t) != null) pushes++; t += 500 }
    check(pushes <= 3, "cena estável convergiu com poucas publicações ($pushes)")
    // oscilação rápida entre duas cenas parecidas não deve virar pisca-pisca
    val ss = AdaptiveSmoother(); pushes = 0; t = 0L
    val m1 = SceneStats.measure(IntArray(400) { i -> val v = 80 + (i % 100); (255 shl 24) or (v shl 16) or (v shl 8) or v })!!
    val m2 = SceneStats.measure(IntArray(400) { i -> val v = 95 + (i % 100); (255 shl 24) or (v shl 16) or (v shl 8) or v })!!
    repeat(200) { if (ss.feed(if (it % 2 == 0) m1 else m2, 1f, t) != null) pushes++; t += 500 }
    check(pushes <= 3, "alternância pequena não pisca ($pushes)")
    // estados de cena
    fun mix(n: Int, bright: Int, share: Double, base: Int) = IntArray(n) { i -> val v = if (i < n * share) bright else base; (255 shl 24) or (v shl 16) or (v shl 8) or v }
    check(AdaptiveGrade.classify(SceneStats.measure(mix(1000, 255, 0.06, 150))!!) == SceneState.HARSH_SUN, "sol duro")
    check(AdaptiveGrade.classify(SceneStats.measure(mix(1000, 255, 0.10, 50))!!) == SceneState.BACKLIGHT, "contraluz")
    check(AdaptiveGrade.classify(SceneStats.measure(mix(1000, 120, 0.0, 70))!!) == SceneState.LOW_KEY, "baixa luz")
    check(AdaptiveGrade.classify(SceneStats.measure(mix(1000, 120, 0.0, 110))!!, 1.8f) == SceneState.INTERIOR_WARM, "interno quente pelo AWB")
    check(AdaptiveGrade.classify(SceneStats.measure(mix(1000, 200, 0.0, 180))!!, 0.8f) == SceneState.NORMAL, "luz do dia sem estado")
    val neonPx = IntArray(1000) { i -> if (i < 80) (255 shl 24) or (20 shl 16) or (240 shl 8) or 250 else (255 shl 24) or (12 shl 16) or (12 shl 8) or 20 }
    check(AdaptiveGrade.classify(SceneStats.measure(neonPx)!!) == SceneState.NEON, "neon ciano em cena escura")
    val court = IntArray(1000) { (255 shl 24) or (10 shl 16) or (110 shl 8) or 190 }   // azul de quadra, cena clara: não é neon
    check(AdaptiveGrade.classify(SceneStats.measure(court)!!) != SceneState.NEON, "azul de quadra não vira neon")
    // histerese: 1 medida não troca; 2 trocam; sair exige 4
    val h = AdaptiveSmoother(); val sun = SceneStats.measure(mix(1000, 255, 0.06, 150))!!; val norm = SceneStats.measure(IntArray(400) { i -> val v = 90 + (i % 100); (255 shl 24) or (v shl 16) or (v shl 8) or v })!!
    var tt = 0L
    h.feed(norm, 1f, tt); tt += 500; h.feed(sun, 1f, tt); check(h.state() == SceneState.NORMAL || sun.p50 - norm.p50 > 0.2f, "uma medida não troca de estado (sem corte)")
    h.reset(); tt = 0L; h.feed(sun, 1f, tt); tt += 500; h.feed(sun, 1f, tt); check(h.state() == SceneState.HARSH_SUN, "duas medidas entram no estado")
    repeat(3) { tt += 500; h.feed(norm, 1f, tt) }; check(h.state() == SceneState.HARSH_SUN, "3 medidas normais ainda não saem")
    tt += 500; h.feed(norm, 1f, tt); check(h.state() == SceneState.NORMAL, "4 medidas normais saem")
    // sol duro empurra os realces mais que cena normal igual
    check(AdaptiveGrade.target(sun, 1f, SceneState.HARSH_SUN).highs < AdaptiveGrade.target(sun, 1f).highs + 1e-6f, "estado reduz realces")
    println("ok: verificações internas passaram")
}
