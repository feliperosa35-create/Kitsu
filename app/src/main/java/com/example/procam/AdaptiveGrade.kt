package com.example.procam

import kotlin.math.abs
import kotlin.math.max

/**
 * Ajuste fino da LUT conforme a cena (Kitsu Adaptativo).
 *
 * A LUT continua a mesma. Só muda COMO ela é aplicada, pelos mesmos controles do [ApplyRecipe] (sombras, meios-tons, realces,
 * saturação do look e proteção de pele), porque trocar a tabela por quadro custaria demais no C65. Cada fator é um multiplicador
 * sobre a receita que o usuário já escolheu (1 = não mexe). Tudo é limitado e passa por [AdaptiveSmoother]: a cena muda devagar, nunca por quadro.
 *
 * Regras (cada uma move no máximo ~20-40% e só quando a cena pede):
 *  - cena escura: a LUT entra menos nas sombras (evita tingir e levantar ruído);
 *  - cena clara ou com luz estourada: a LUT entra menos nos realces (o branco continua branco, em vez de virar cinza tingido);
 *  - cena chapada: mais LUT nos meios-tons (mais contraste); cena dura: menos;
 *  - cena já muito saturada: menos croma do look; cena pálida: mais;
 *  - rosto/pele na imagem: devolve parte do tom de pele de antes da LUT.
 *
 * Por cima das regras contínuas há 5 estados de cena (guia "cinema + detalhe" do C65), com histerese para não piscar:
 * sol duro, contraluz, interno quente, baixa luz e neon. Cada estado empurra a receita um pouco mais (ver [stateDelta]).
 */
enum class SceneState(val label: String) {
    NORMAL(""), HARSH_SUN("sol duro"), BACKLIGHT("contraluz"), INTERIOR_WARM("interno"), LOW_KEY("baixa luz"), NEON("neon")
}

object AdaptiveGrade {
    /**
     * Estado da cena neste quadro (sem histerese). [blueOverRed] = ganho azul / ganho vermelho do AWB da câmera: luz de tungstênio
     * pede muito azul, então a cor do interior vem do balanço de branco e não de adivinhar pelos pixels (parede laranja parece pele).
     * 0 = desconhecido.
     */
    fun classify(s: SceneStats, blueOverRed: Float = 0f): SceneState = when {
        s.clipHi > 0.05f && s.p50 < 0.45f -> SceneState.BACKLIGHT
        s.clipHi > 0.03f && s.p50 >= 0.45f -> SceneState.HARSH_SUN
        s.neon > 0.02f && s.p50 < 0.35f -> SceneState.NEON
        blueOverRed > 1.4f && s.clipHi < 0.03f -> SceneState.INTERIOR_WARM
        s.p90 < 0.55f && s.clipHi < 0.01f -> SceneState.LOW_KEY
        else -> SceneState.NORMAL
    }

    /** Empurrão extra por estado: multiplicadores em sombras/meios/realces/sat e piso de pele somado. */
    private fun stateDelta(st: SceneState): FloatArray = when (st) {
        SceneState.HARSH_SUN -> floatArrayOf(1f, 1f, 0.85f, 1f, 0.10f)      // rolloff antecipado, pele -8
        SceneState.BACKLIGHT -> floatArrayOf(1f, 1f, 0.85f, 1f, 0.10f)      // protege rosto e céu
        SceneState.INTERIOR_WARM -> floatArrayOf(1f, 1f, 1f, 0.95f, 0.15f) // pele -6: o ambiente já é quente
        SceneState.LOW_KEY -> floatArrayOf(0.90f, 1f, 1f, 0.95f, 0.05f)    // sombras e croma contidos
        SceneState.NEON -> floatArrayOf(1f, 1f, 1f, 1f, 0.20f)              // pele -10, ciano e magenta intactos
        SceneState.NORMAL -> floatArrayOf(1f, 1f, 1f, 1f, 0f)
    }

    /** Fatores sobre a receita do usuário. [skin] é um piso para a proteção de pele (0..1), não um multiplicador. */
    class Tweak(val shadows: Float, val mids: Float, val highs: Float, val sat: Float, val skin: Float) {
        fun toArray() = floatArrayOf(shadows, mids, highs, sat, skin)
        override fun toString() = "sombras x%.2f  meios x%.2f  realces x%.2f  sat x%.2f  pele %.2f".format(shadows, mids, highs, sat, skin)
        companion object {
            val NEUTRAL = Tweak(1f, 1f, 1f, 1f, 0f)
            fun of(a: FloatArray) = Tweak(a[0], a[1], a[2], a[3], a[4])
        }
    }

    private fun smooth(a: Float, b: Float, x: Float): Float {
        val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** [strength] 0..1: 0 = neutro, 1 = regras inteiras. */
    fun target(s: SceneStats, strength: Float, state: SceneState = SceneState.NORMAL): Tweak {
        val k = strength.coerceIn(0f, 1f)
        val low = 1f - smooth(0.08f, 0.25f, s.p50)
        val high = smooth(0.62f, 0.80f, s.p50)
        val clip = smooth(0.02f, 0.10f, s.clipHi)
        val spread = s.p90 - s.p10
        val flat = 1f - smooth(0.20f, 0.40f, spread)
        val harsh = smooth(0.65f, 0.85f, spread)
        val vivid = smooth(0.20f, 0.40f, s.chroma)
        val dull = 1f - smooth(0.04f, 0.12f, s.chroma)
        val skin = smooth(0.01f, 0.04f, s.skin)
        val sh = 1f - 0.35f * low
        val hi = 1f - 0.20f * high - 0.40f * clip
        val mi = 1f + 0.15f * flat - 0.12f * harsh
        val sa = 1f + 0.15f * dull - 0.22f * vivid
        val d = stateDelta(state)
        return Tweak(1f + (sh * d[0] - 1f) * k, 1f + (mi * d[1] - 1f) * k, max(1f + (hi * d[2] - 1f) * k, 0.4f),
            1f + (sa * d[3] - 1f) * k, minOf(0.55f * skin * k + d[4] * k, 0.7f))
    }
}

/**
 * Suaviza o alvo no tempo. Cada nova tabela (re-assar a LUT) custa uma passada da GPU, então só se publica quando a mudança
 * passa de [deadband], no máximo a cada [minGapMs], em passos de [maxStep]. Mudança brusca de cena (corte, virar para a janela)
 * pula direto para o alvo.
 */
class AdaptiveSmoother(
    private val minGapMs: Long = 1200L,
    private val deadband: Float = 0.025f,
    private val maxStep: Float = 0.06f
) {
    private var ema: FloatArray? = null
    private val cur = AdaptiveGrade.Tweak.NEUTRAL.toArray()
    private var lastPush = Long.MIN_VALUE / 2
    private var lastP50 = -1f
    // histerese de estado: entrar exige a mesma condição em 2 medidas seguidas (~1 s); sair, em 4 (~2 s)
    private var state = SceneState.NORMAL
    private var cand = SceneState.NORMAL
    private var candCount = 0

    /** Estado de cena vigente (com histerese). */
    fun state() = state

    fun reset() {
        ema = null; AdaptiveGrade.Tweak.NEUTRAL.toArray().copyInto(cur); lastPush = Long.MIN_VALUE / 2; lastP50 = -1f
        state = SceneState.NORMAL; cand = SceneState.NORMAL; candCount = 0
    }
    fun current() = AdaptiveGrade.Tweak.of(cur)

    private fun updateState(s: SceneStats, blueOverRed: Float, cut: Boolean) {
        val c = AdaptiveGrade.classify(s, blueOverRed)
        if (c == state) { cand = state; candCount = 0; return }
        if (c == cand) candCount++ else { cand = c; candCount = 1 }
        val need = if (cut) 1 else if (state == SceneState.NORMAL) 2 else 4
        if (candCount >= need) { state = cand; candCount = 0 }
    }

    /** Devolve a nova receita a aplicar, ou null se nada deve mudar agora. [blueOverRed]: ganho azul / vermelho do AWB (0 = desconhecido). */
    fun feed(s: SceneStats, strength: Float, nowMs: Long, blueOverRed: Float = 0f): AdaptiveGrade.Tweak? {
        val cutNow = lastP50 >= 0f && abs(s.p50 - lastP50) > 0.20f
        updateState(s, blueOverRed, cutNow)
        val t = AdaptiveGrade.target(s, strength, state).toArray()
        val first = ema == null
        val cut = lastP50 >= 0f && abs(s.p50 - lastP50) > 0.20f
        lastP50 = s.p50
        val e = ema ?: t.copyOf().also { ema = it }
        if (!first) { val a = if (cut) 0.8f else 0.3f; for (i in e.indices) e[i] += (t[i] - e[i]) * a }
        var diff = 0f
        for (i in e.indices) diff = max(diff, abs(e[i] - cur[i]))
        if (diff < deadband || nowMs - lastPush < minGapMs) return null
        val step = if (first || cut) 1f else maxStep
        for (i in cur.indices) cur[i] += (e[i] - cur[i]).coerceIn(-step, step)
        lastPush = nowMs
        return AdaptiveGrade.Tweak.of(cur)
    }
}
