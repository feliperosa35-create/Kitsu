package com.example.procam

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/**
 * Perfil de desempenho do aparelho, detectado na abertura do app.
 *
 * - FULL  : cerca de 4 GB de RAM ou mais. São os valores que o app já usava (nada muda para esse público).
 * - LITE  : cerca de 3 GB, ou poucos núcleos. Prévia, análise e fotos um pouco mais leves.
 * - BASIC : 2 GB ou menos, ou "Android Go" (isLowRamDevice). Sem empilhamento de selfie, imagens menores, análise mais lenta.
 *
 * MODO SEGURO: se o app fechar 2 vezes seguidas antes de o preview funcionar, ele abre simples nas 3 aberturas seguintes
 * (sem o modo Analógico e sem filme no vídeo), para o usuário conseguir usar a câmera em vez de ficar preso num travamento.
 *
 * Observação: a RAM total informada pelo Android é menor que a da caixa (um celular "4 GB" informa ~3,5 a 3,9 GB),
 * por isso os cortes ficam abaixo do número comercial.
 */
object DeviceProfile {
    enum class Tier { FULL, LITE, BASIC }

    @Volatile var tier = Tier.FULL
        private set
    @Volatile var safeMode = false
        private set
    @Volatile var ramMb = 0L
        private set
    @Volatile var cores = 0
        private set
    @Volatile var lowRamFlag = false
        private set

    private const val PREFS = "device_profile"
    private const val SAFE_LAUNCHES = 3
    private const val CRASH_LIMIT = 2

    /** Intervalo do histograma/zebra/peaking (ms). */
    val analysisMs: Long get() = when (tier) { Tier.FULL -> 300L; Tier.LITE -> 400L; Tier.BASIC -> 600L }
    /** Escala do quadro analisado (1 = 216x384 no peaking). */
    val analysisScale: Float get() = if (tier == Tier.BASIC) 0.67f else 1f
    /** Amostras do shader do filme: prévia e gravação. */
    val previewTaps: Int get() = when (tier) { Tier.FULL -> 4; Tier.LITE -> 3; Tier.BASIC -> 2 }
    val encoderTaps: Int get() = when (tier) { Tier.FULL -> 5; Tier.LITE -> 4; Tier.BASIC -> 3 }
    /** Empilhamento de 6 quadros da selfie. */
    val allowStack: Boolean get() = tier != Tier.BASIC
    /** Tamanho máximo (pixels) do filtro de ruído na GPU e da "revelação" do filme. */
    val gpuMaxPixels: Long get() = when (tier) { Tier.FULL -> 20_000_000L; Tier.LITE -> 12_000_000L; Tier.BASIC -> 8_000_000L }
    val filmMaxPixels: Long get() = when (tier) { Tier.FULL -> 20_500_000L; Tier.LITE -> 12_000_000L; Tier.BASIC -> 8_000_000L }

    /**
     * GPU de entrada (Mali-G52 do Helio G85: POCO C65 e parentes). O filme + LUT desenha cada quadro duas vezes; nestes aparelhos o
     * governador de custo ([FilmGovernor]) já começa com o visor reduzido.
     */
    val modestGpu: Boolean by lazy {
        listOf(Build.HARDWARE, Build.MODEL, if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else "")
            .any { id -> listOf("mt676", "mt675", "mt677", "g85", "c65", "2310fp").any { id.contains(it, true) } }
    }

    fun init(ctx: Context) {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        ramMb = mi.totalMem / (1024L * 1024L)
        cores = Runtime.getRuntime().availableProcessors()
        lowRamFlag = am.isLowRamDevice
        var t = when {
            lowRamFlag || ramMb < 2200L -> Tier.BASIC
            ramMb < 3400L -> Tier.LITE
            else -> Tier.FULL
        }
        if (t == Tier.FULL && cores <= 4) t = Tier.LITE

        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        var safeLeft = p.getInt("safeLeft", 0)
        var streak = p.getInt("bootStreak", 0)
        val camOk = ctx.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (safeLeft > 0) {
            safeLeft--; safeMode = true; streak = 0
        } else if (streak >= CRASH_LIMIT) {
            safeLeft = SAFE_LAUNCHES - 1; safeMode = true; streak = 0
        } else if (camOk) {
            streak++ // só conta se a câmera já tinha permissão (negar a permissão e sair não é travamento)
        }
        // commit (síncrono): precisa estar gravado se o app fechar logo depois
        p.edit().putInt("safeLeft", safeLeft).putInt("bootStreak", streak).commit()
        tier = if (safeMode) Tier.BASIC else t
    }

    /** Chamado quando o preview da câmera foi configurado com sucesso: a abertura não travou. */
    fun markHealthy(ctx: Context) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt("bootStreak", 0).apply()
    }

    fun describe(): String = "$tier | RAM ${ramMb} MB | núcleos $cores | lowRam=$lowRamFlag | modoSeguro=$safeMode"
}
