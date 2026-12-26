package com.example.procam

/**
 * Governador de custo do filme durante a GRAVAÇÃO.
 *
 * Com filme + LUT ligados a GPU desenha cada quadro duas vezes (visor e arquivo) com o shader completo. Em GPU de entrada
 * (Mali-G52 do Helio G85, POCO C65) isso passa do orçamento de 1/fps e a câmera começa a perder quadros (24 -> 12, 30 -> 8).
 * O governador mede o custo real de cada quadro e, se estourar, tira trabalho NA ORDEM QUE MENOS APARECE NO ARQUIVO:
 *
 *  nível 0  completo (visor e arquivo iguais)
 *  nível 1  visor com no máximo [DISPLAY_PIXELS] pixels (o compositor amplia; o arquivo não muda)
 *  nível 2  visor LITE: cor, LUT, joelho e vinheta idênticos ao arquivo, sem passadas de vizinhança (só o visor muda)
 *  nível 3  arquivo sem estria anamórfica            (uLod = 1)
 *  nível 4  arquivo sem brilho/halação               (uLod = 2)
 *  nível 5  arquivo sem desfoque/aberração/nitidez   (uLod = 3)
 *
 * Os níveis 0-2 não mudam o arquivo. Do 3 em diante o arquivo perde um efeito para manter a taxa de quadros: [fileDegraded] fica true e a
 * interface avisa. A cor e a LUT (a razão de usar o filme) nunca são removidas. Sem estouro por tempo suficiente, o governador volta um nível.
 *
 * Sem dependência de Android: testável no PC.
 */
class FilmGovernor(
    /** Nível inicial por aparelho (0 em aparelho bom, 1-2 em entrada). */
    private val startLevel: Int = 0,
    private val maxLevel: Int = MAX_LEVEL,
    private val downAfterBad: Int = 6,
    private val upAfterGoodMs: Long = 6_000L,
    private val minHoldMs: Long = 2_500L
) {
    companion object {
        const val MAX_LEVEL = 5
        const val DISPLAY_PIXELS = 520_000
        /** Fator de custo (fração do período do quadro) acima do qual o quadro conta como estourado. */
        const val BAD_COST = 0.85
        /** Abaixo disto, o quadro conta como folgado para subir de nível. */
        const val GOOD_COST = 0.55

        /** Nível inicial sugerido para o perfil. */
        fun startFor(tier: DeviceProfile.Tier, modestGpu: Boolean): Int = when {
            tier == DeviceProfile.Tier.BASIC -> 2
            tier == DeviceProfile.Tier.LITE || modestGpu -> 1
            else -> 0
        }
    }

    @Volatile var level = startLevel.coerceIn(0, maxLevel)
        private set
    private var bad = 0
    private var goodSince = Long.MIN_VALUE
    private var lastChange = Long.MIN_VALUE
    private var lastUpAt = Long.MIN_VALUE
    private var ceiling = 0          // não sobe abaixo deste nível depois de uma oscilação
    @Volatile var changes = 0
        private set
    @Volatile var worstLevel = level
        private set

    /** Pixels máximos do visor durante a gravação (0 = sem limite). */
    val displayPixels: Int get() = if (level >= 1) DISPLAY_PIXELS else 0
    val displayLite: Boolean get() = level >= 2
    /** Valor do uniform uLod para o arquivo e para o visor completo. */
    val fileLod: Float get() = if (level >= 3) (level - 2).toFloat() else 0f
    val fileDegraded: Boolean get() = level >= 3
    val everFileDegraded: Boolean get() = worstLevel >= 3

    fun reset(nowMs: Long) {
        level = startLevel.coerceIn(0, maxLevel); worstLevel = level
        bad = 0; goodSince = Long.MIN_VALUE; lastChange = nowMs; lastUpAt = Long.MIN_VALUE; ceiling = 0; changes = 0
    }

    /**
     * Um quadro entregue ao arquivo.
     * @param costMs tempo gasto no quadro na thread de GL, incluindo o bloqueio das trocas de buffer (que reflete a GPU quando ela é o gargalo)
     * @param periodMs período alvo (1000 / fps do arquivo)
     * @param gapMs intervalo desde o quadro anterior da câmera (0 se desconhecido)
     * @return true se o nível mudou neste quadro
     */
    fun onFrame(nowMs: Long, costMs: Float, periodMs: Float, gapMs: Float = 0f): Boolean {
        if (periodMs <= 0f) return false
        val ratio = costMs / periodMs
        // quadro perdido: a câmera atrasou mais de 1,6 período E o gravador gastou mais da metade do período (descarta luz fraca, onde a câmera cai de fps sozinha)
        val lost = gapMs > periodMs * 1.6f && ratio > 0.55f
        val over = ratio > BAD_COST || lost
        if (over) {
            goodSince = Long.MIN_VALUE
            if (++bad >= downAfterBad && level < maxLevel) {
                bad = 0
                // oscilou (subiu e caiu logo depois): trava o teto neste nível até o fim da gravação
                if (lastUpAt != Long.MIN_VALUE && nowMs - lastUpAt < 20_000L) ceiling = level + 1
                level++
                if (level > worstLevel) worstLevel = level
                lastChange = nowMs; changes++
                return true
            }
            return false
        }
        bad = 0
        if (ratio < GOOD_COST && level > ceiling && level > 0) {
            if (goodSince == Long.MIN_VALUE) goodSince = nowMs
            if (nowMs - goodSince >= upAfterGoodMs && (lastChange == Long.MIN_VALUE || nowMs - lastChange >= minHoldMs)) {
                level--
                lastChange = nowMs; lastUpAt = nowMs; goodSince = Long.MIN_VALUE; changes++
                return true
            }
        } else goodSince = Long.MIN_VALUE
        return false
    }

    fun describe(): String = "gov nivel=$level (pior $worstLevel, ${changes} trocas)" +
        (if (displayPixels > 0) " visor<=${displayPixels / 1000}kpx" else "") +
        (if (displayLite) " LITE" else "") + (if (fileDegraded) " ARQUIVO lod=${fileLod.toInt()}" else "")
}
