package com.example.procam

import android.content.Context

/**
 * Como a LUT é APLICADA (não a tabela em si). Cada LUT, importada ou de filme, mantém a tabela 3D imutável e ganha estes controles,
 * que o shader aplica em cima do efeito (delta) dela. Nada aqui recompila a tabela: ajustar um controle custa só alguns cálculos por pixel.
 * O bake completo (nova tabela 33³) só acontece ao salvar a predefinição ([bake]).
 *
 * Valores neutros (1, 1, 1, 1, 0, 0) = "como a LUT veio".
 */
data class ApplyRecipe(
    /** Quanto do efeito da LUT entra em cada faixa de luminância (0 = nada, 1 = como veio, até 1,5). */
    val shadows: Float = 1f,
    val mids: Float = 1f,
    val highs: Float = 1f,
    /** Croma que a LUT acrescenta (0 = só a cor de entrada, 1 = como veio, até 1,5). */
    val saturation: Float = 1f,
    /** Devolve o tom de pele da imagem antes da LUT (0..1). */
    val skin: Float = 0f,
    /** Microcontraste depois da LUT (0..1); entra na "clareza" do shader. */
    val detail: Float = 0f
) {
    val isNeutral get() = shadows == 1f && mids == 1f && highs == 1f && saturation == 1f && skin == 0f && detail == 0f
    /** O shader só precisa do ramo de zonas se algum destes saiu do neutro. */
    val needsZones get() = shadows != 1f || mids != 1f || highs != 1f || saturation != 1f || skin > 0.001f

    fun clamped() = ApplyRecipe(shadows.coerceIn(0f, 1.5f), mids.coerceIn(0f, 1.5f), highs.coerceIn(0f, 1.5f),
        saturation.coerceIn(0f, 1.5f), skin.coerceIn(0f, 1f), detail.coerceIn(0f, 1f))

    fun encode() = "$shadows;$mids;$highs;$saturation;$skin;$detail"

    /** Extra de clareza no shader a partir do controle Detalhe. */
    val clarityBoost get() = detail * 0.55f

    /**
     * Gera a tabela 3D com os ajustes "assados" (mesma conta do shader, nos nós da grade). [Lut.rgba] é 8 bits; o resultado sai em
     * texto .cube de 6 casas, pronto para [LutStore.import] ou para exportar.
     */
    fun bake(base: Lut, title: String): String {
        val n = base.size
        val sb = StringBuilder(n * n * n * 24 + 64)
        sb.append("TITLE \"").append(title.replace('"', '\'')).append("\"\n")
        sb.append("# Kitsu: LUT base + aplicacao (sombras ").append(shadows).append(", meios ").append(mids)
            .append(", realces ").append(highs).append(", saturacao ").append(saturation).append(", pele ").append(skin).append(")\n")
        sb.append("LUT_3D_SIZE ").append(n).append('\n')
        val c = clamped()
        val px = base.rgba
        for (b in 0 until n) for (g in 0 until n) for (r in 0 until n) {
            val o = (g * (n * n) + (b * n + r)) * 4
            val pre = floatArrayOf(r / (n - 1f), g / (n - 1f), b / (n - 1f))
            val post = floatArrayOf((px[o].toInt() and 255) / 255f, (px[o + 1].toInt() and 255) / 255f, (px[o + 2].toInt() and 255) / 255f)
            val out = c.applyTo(pre, post)
            for (k in 0..2) { sb.append(String.format(java.util.Locale.US, "%.6f", out[k].coerceIn(0f, 1f))); sb.append(if (k < 2) ' ' else '\n') }
        }
        return sb.toString()
    }

    /** A mesma conta de FilmShader (bloco "ApplyRecipe"): [pre] = cor antes da LUT, [post] = depois. */
    internal fun applyTo(pre: FloatArray, post: FloatArray): FloatArray {
        fun luma(a: FloatArray) = 0.2126f * a[0] + 0.7152f * a[1] + 0.0722f * a[2]
        fun smooth(e0: Float, e1: Float, x: Float): Float { val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f); return t * t * (3f - 2f * t) }
        val lp = luma(pre)
        val wS = 1f - smooth(0.15f, 0.50f, lp)
        val wH = smooth(0.50f, 0.85f, lp)
        val wM = maxOf(1f - wS - wH, 0f)
        val k = wS * shadows + wM * mids + wH * highs
        val o = FloatArray(3) { pre[it] + (post[it] - pre[it]) * k }
        if (saturation != 1f) {
            val lq = luma(o)
            val lpre = luma(pre)
            for (i in 0..2) { val cPre = pre[i] - lpre; o[i] = lq + cPre + ((o[i] - lq) - cPre) * saturation }
        }
        if (skin > 0.001f) {
            val rg = pre[0] - pre[1]
            val sk = smooth(0.02f, 0.10f, rg) * smooth(0f, 0.08f, pre[1] - pre[2]) * (1f - smooth(0.35f, 0.6f, rg)) * smooth(0.15f, 0.35f, pre[0])
            for (i in 0..2) o[i] += (pre[i] - o[i]) * sk * skin
        }
        return o
    }

    companion object {
        val NEUTRAL = ApplyRecipe()
        fun decode(s: String?): ApplyRecipe {
            val p = s?.split(';') ?: return NEUTRAL
            if (p.size < 6) return NEUTRAL
            val f = p.map { it.toFloatOrNull() ?: return NEUTRAL }
            return ApplyRecipe(f[0], f[1], f[2], f[3], f[4], f[5]).clamped()
        }
    }
}

/** Guarda a aplicação de cada LUT/grade pelo nome; o ajuste volta sozinho na próxima abertura. */
internal object ApplyStore {
    private const val PREFS = "kitsu_apply_recipes"
    fun load(ctx: Context, key: String?): ApplyRecipe =
        if (key == null) ApplyRecipe.NEUTRAL else ApplyRecipe.decode(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, null))
    fun save(ctx: Context, key: String, r: ApplyRecipe) {
        val e = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        if (r.isNeutral) e.remove(key) else e.putString(key, r.encode())
        e.apply()
    }
}
