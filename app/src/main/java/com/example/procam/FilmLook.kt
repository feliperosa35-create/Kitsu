package com.example.procam

/** Câmera (corpo): caráter da máquina — vinheta, vazamento de luz, poeira, data impressa. */
class FilmBody(
    val name: String, val tag: String,
    val vig: Float = 0.15f, val leakProb: Float = 0f, val leakAmt: Float = 0f, val dust: Float = 0.05f,
    val grain: Float = 1f, val stamp: Boolean = false,
    val exp: Float = 0f, val sat: Float = 1f, val contrast: Float = 1f, val soft: Float = 0f, val fade: Float = 0f,
    /** Projetor/8 mm vintage (só no vídeo): tremida do quadro, cintilação da luz; [gate] = raio dos cantos arredondados. */
    val weave: Float = 0f, val flicker: Float = 0f, val gate: Float = 0f,
    /** Taxa de quadros do estilo no vídeo (0 = a do app). O 8 mm vintage filmava a 18 quadros por segundo. */
    val fps: Int = 0
)

/** Lente: zoom, distorção, aberração cromática, brilho, estria. [ultrawide] pede a câmera ultra-wide quando existir. */
class FilmLens(
    val name: String, val tag: String,
    val crop: Float = 1f, val dist: Float = 0f, val ca: Float = 0f, val soft: Float = 0f,
    val glow: Float = 0.1f, val streak: Float = 0f, val vig: Float = 0f, val contrast: Float = 1f,
    val ultrawide: Boolean = false
)

/** Filme: curva, cor, grão, halação. [mix] são as 3 linhas da matriz de cor (R', G', B'). */
class FilmStock(
    val name: String, val tag: String, val swatch: Int,
    val bw: Boolean = false, val bwWeights: FloatArray = floatArrayOf(0.30f, 0.59f, 0.11f),
    val exp: Float = 0f, val contrast: Float = 1f, val contrastRgb: FloatArray = floatArrayOf(1f, 1f, 1f),
    val sat: Float = 1f, val fade: Float = 0f, val white: Float = 1f,
    val mix: FloatArray = IDENT,
    val shadowTint: FloatArray = ZERO3, val hiTint: FloatArray = ZERO3,
    val grain: Float = 0.35f, val grainSize: Float = 1f, val chroma: Float = 0.3f,
    val hal: Float = 0.2f, val halColor: FloatArray = floatArrayOf(1f, 0.30f, 0.12f),
    /** Color grading em LUT 3D (ver FilmGrades). Quando existe, a cor vem toda dele. */
    val grade: Grade? = null,
    /** Brilho extra nas altas luzes, somado ao da lente. */
    val glow: Float = 0f,
    /** Desfoque e aberração cromática do próprio filme, somados aos da lente. */
    val soft: Float = 0f, val ca: Float = 0f,
    /** Vinheta e nitidez do próprio filme (Meu LUT). */
    val vig: Float = 0f, val sharp: Float = 0f,
    val texture: Float = 0f, val clarity: Float = 0f
) {
    companion object {
        val IDENT = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
        val ZERO3 = floatArrayOf(0f, 0f, 0f)
    }
}

/**
 * Moldura. [type]: 0 nenhuma, 1 Instantânea clássica, 2 instantânea compacta, 3 quadrado puro, 4 quadrado com borda, 5 borda fina, 6 negativo 35 mm.
 * [cardK] = largura/altura do cartão (0 = acompanha a foto). [win] = janela da foto dentro do cartão (x, y de baixo, largura, altura).
 */
class FilmFrame(
    val name: String, val tag: String, val type: Int,
    val cardK: Float = 0f, val win: FloatArray = floatArrayOf(0f, 0f, 1f, 1f)
)

/** Efeito prático. [id] é o que o shader usa (ver FilmShader). */
class FilmFx(val name: String, val tag: String, val id: Int)

/** Taxa de quadros do arquivo de vídeo. [value]: -1 = a do estilo da câmera, 0 = a do app, >0 = fixa. */
class FilmFps(val name: String, val tag: String, val value: Int)

/**
 * Escolhe quais quadros da câmera viram quadros do arquivo, para gravar abaixo do que o sensor aceita (ex.: 18 fps com a
 * câmera a 30). Cada quadro aceito recebe o horário ideal da grade (1/fps), então o arquivo sai com intervalo constante.
 */
class FrameGate {
    private var next = Long.MIN_VALUE

    fun reset() { next = Long.MIN_VALUE }

    /** [tsNs]: horário do quadro da câmera. Devolve o horário do quadro no arquivo, ou -1 se este quadro deve ser descartado. */
    fun accept(tsNs: Long, fps: Int): Long {
        if (fps <= 0 || tsNs <= 0L) { next = Long.MIN_VALUE; return tsNs }
        val period = 1_000_000_000L / fps
        if (next == Long.MIN_VALUE || tsNs - next > period * 3 || tsNs < next - period * 3) next = tsNs
        if (tsNs + 1_000_000L < next) return -1L
        val pts = next
        next += period
        return pts
    }
}

/** Tudo que o shader recebe, já somando corpo + lente + filme. */
class FilmParams(
    val crop: Float, val dist: Float, val ca: Float, val soft: Float, val glow: Float, val streak: Float, val vig: Float,
    val exp: Float, val contrast: Float, val contrastRgb: FloatArray, val sat: Float, val fade: Float, val white: Float,
    val mix: FloatArray, val shadowTint: FloatArray, val hiTint: FloatArray,
    val bw: Boolean, val bwWeights: FloatArray,
    val grain: Float, val grainSize: Float, val chroma: Float, val hal: Float, val halColor: FloatArray,
    val leak: Float, val dust: Float, val stampKind: Int, val intensity: Float, val frameSeed: Float,
    val frameType: Int = 0, val cardK: Float = 0f, val win: FloatArray = floatArrayOf(0f, 0f, 1f, 1f), val fx: Int = 0,
    val weave: Float = 0f, val flicker: Float = 0f, val gate: Float = 0f, var lut: Lut? = null,
    /** Nitidez (0..1), aplicada no shader. */
    val sharp: Float = 0f,
    /** Grading do filme; a [lut] dele pode ainda estar sendo gerada. */
    val grade: Grade? = null,
    val texture: Float = 0f, val clarity: Float = 0f
) {
    internal var retinalPreview=0
    internal var importedCube = false
    internal var lutEdge = 33
    internal var pendingRetinal: Pair<RetinalTuning,Boolean>? = null
    internal var pendingRecipe: LutRecipe? = null
    /** Início do ombro com LUT (0.70 = o antigo). Uma LUT importada de cinema já traz o próprio ombro: ver [FilmUi.params]. */
    var knee: Float = 0.70f
    /** Como a LUT é aplicada (zonas, saturação do look, pele, detalhe). Neutro = como a LUT veio. */
    var apply: ApplyRecipe = ApplyRecipe.NEUTRAL
}

object FilmCatalog {

    private fun c(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    private fun mx(a: Float, b: Float, c: Float, d: Float, e: Float, f: Float, g: Float, h: Float, i: Float) =
        floatArrayOf(a, b, c, d, e, f, g, h, i)
    private fun v(r: Float, g: Float, b: Float) = floatArrayOf(r, g, b)

    val bodies: List<FilmBody> = listOf(
        FilmBody("Compacta 90s", "data impressa", vig = 0.22f, leakProb = 0.15f, leakAmt = 0.55f, dust = 0.15f, stamp = true, exp = 0.05f, sat = 1.05f, contrast = 1.05f),
        FilmBody("Descartável", "flash e vinheta", vig = 0.50f, leakProb = 0.45f, leakAmt = 0.60f, dust = 0.30f, grain = 1.35f, exp = 0.10f, sat = 1.10f, contrast = 1.12f, soft = 0.25f, fade = 0.02f),
        FilmBody("Telêmetro", "limpa e nítida", vig = 0.12f, dust = 0.05f, contrast = 1.08f),
        FilmBody("SLR 70", "clássica", vig = 0.22f, leakProb = 0.15f, leakAmt = 0.45f, dust = 0.20f, grain = 1.1f, sat = 1.05f, contrast = 1.05f),
        FilmBody("Câmera toy", "saturada e escura", vig = 0.75f, leakProb = 0.40f, leakAmt = 0.70f, dust = 0.15f, grain = 1.2f, sat = 1.30f, contrast = 1.22f, soft = 0.15f),
        FilmBody("Caixote Antigo", "suave e gasta", vig = 0.45f, leakProb = 0.25f, leakAmt = 0.50f, dust = 0.55f, grain = 1.4f, sat = 0.80f, contrast = 0.92f, soft = 0.40f, fade = 0.05f),
        FilmBody("8 mm vintage", "projetor, treme e pisca", vig = 0.35f, leakProb = 0.55f, leakAmt = 0.65f, dust = 0.60f, grain = 1.5f, sat = 0.95f, contrast = 0.96f, soft = 0.35f, fade = 0.05f,
            weave = 0.004f, flicker = 0.16f, gate = 0.06f, fps = 18)
    )

    val lenses: List<FilmLens> = listOf(
        FilmLens("Olho de peixe", "ultra-wide 14mm", crop = 1.0f, dist = 0.80f, ca = 0.8f, soft = 0.10f, glow = 0.10f, vig = 0.35f, ultrawide = true),
        FilmLens("Grande-angular", "28mm", crop = 1.0f, dist = 0.06f, ca = 0.35f, glow = 0.10f, vig = 0.15f),
        FilmLens("Clássica", "35mm", crop = 1.3f, dist = 0.03f, ca = 0.20f, glow = 0.12f, vig = 0.10f),
        FilmLens("Normal", "50mm f/1.8", crop = 1.9f, ca = 0.10f, glow = 0.20f, vig = 0.20f),
        FilmLens("Retrato", "85mm", crop = 2.8f, dist = -0.02f, ca = 0.05f, soft = 0.05f, glow = 0.30f, vig = 0.15f),
        FilmLens("Soft Vintage", "58mm brilhante", crop = 1.9f, dist = 0.02f, ca = 0.90f, soft = 0.55f, glow = 0.75f, vig = 0.40f, contrast = 0.90f),
        FilmLens("Anamórfica", "cine 40mm", crop = 1.35f, dist = 0.05f, ca = 0.50f, glow = 0.35f, streak = 1.6f, vig = 0.25f)
    )

    /** Quantos filmes com LUT ficam no começo da lista (usado para migrar a escolha salva). */
    const val GRADED_COUNT = 36

    private fun g(
        grade: Grade, tag: String, swatch: Int, grain: Float, hal: Float, glow: Float = 0f,
        grainSize: Float = 1f, halColor: FloatArray = floatArrayOf(1f, 0.30f, 0.12f), soft: Float = 0f, ca: Float = 0f, exp: Float = 0f
    ) = FilmStock(grade.name, tag, swatch, grain = grain * 0.24f, grainSize = grainSize, chroma = 0.12f,
        hal = hal * 0.28f, halColor = halColor, grade = grade, glow = glow * 0.25f,
        soft = soft * 0.25f, ca = ca * 0.20f, exp = exp * 0.35f)

    /** Proporção das barras de cinema (tipos de moldura 7, 8 e 9). */
    fun scopeAspect(type: Int): Float = when (type) { 7 -> 2.39f; 8 -> 1.85f; else -> 2.0f }

    val films: List<FilmStock> = listOf(
        // ---- looks com LUT 3D ----
        g(FilmGrades.ARDOSIA, "aço frio, pele limpa", c(105, 122, 138), grain = 0.1f, hal = 0.08f, glow = 0.0f),
        g(FilmGrades.BRASA_FRIA, "pele quente, noite ciano", c(190, 105, 80), grain = 0.14f, hal = 0.1f, glow = 0.0f),
        g(FilmGrades.PELICULA_35, "negativo quente e orgânico", c(195, 140, 95), grain = 0.3f, hal = 0.18f, glow = 0.06f),
        g(FilmGrades.VIGILIA_AZUL, "noite limpa e melancólica", c(75, 105, 145), grain = 0.14f, hal = 0.08f, glow = 0.0f),
        g(FilmGrades.GRANDE_ESTREIA, "teal e laranja de cinema", c(215, 125, 55), grain = 0.1f, hal = 0.1f, glow = 0.04f),
        g(FilmGrades.GOLDEN_HOUR, "dourado e pêssego", c(240, 180, 100), grain = 0.18f, hal = 0.25f, glow = 0.15f),
        g(FilmGrades.CINEMATIC_GREEN, "musgo e ciano", c(100, 125, 70), grain = 0.28f, hal = 0.10f),
        g(FilmGrades.WARM, "âmbar e tijolo", c(190, 105, 50), grain = 0.38f, hal = 0.25f, grainSize = 1.2f),
        g(FilmGrades.ORANGE_TEAL, "blockbuster", c(230, 125, 45), grain = 0.12f, hal = 0.12f),
        g(FilmGrades.URBAN, "concreto e aço", c(105, 125, 150), grain = 0.28f, hal = 0.08f),
        g(FilmGrades.STREET, "cru, anos 70/80", c(155, 140, 40), grain = 0.60f, hal = 0.20f, grainSize = 1.3f),
        g(FilmGrades.SERTAO, "sol, ocre e poeira", c(210, 150, 65), grain = 0.30f, hal = 0.20f, glow = 0.12f),
        g(FilmGrades.NEON_RAIN, "cyberpunk molhado", c(110, 80, 230), grain = 0.30f, hal = 0.55f, glow = 0.35f,
            halColor = v(0.75f, 0.12f, 0.90f)),
        g(FilmGrades.SOFT_DAWN, "pastel e etéreo", c(240, 190, 200), grain = 0.14f, hal = 0.10f, glow = 0.30f,
            halColor = v(1f, 0.55f, 0.50f)),
        g(FilmGrades.INDUSTRIAL_DUST, "ferrugem e metal", c(135, 120, 85), grain = 0.55f, hal = 0.08f, grainSize = 1.3f),
        g(FilmGrades.ATLANTIC_FADE, "mar nublado", c(100, 140, 155), grain = 0.24f, hal = 0.08f),
        g(FilmGrades.EMBER_NIGHT, "fogo e brasa", c(215, 70, 25), grain = 0.35f, hal = 0.60f, glow = 0.20f,
            halColor = v(1f, 0.28f, 0.04f)),
        g(FilmGrades.JAPAN_STREET, "neon de Shibuya", c(235, 60, 140), grain = 0.26f, hal = 0.70f, glow = 0.40f,
            halColor = v(1f, 0.10f, 0.45f)),
        g(FilmGrades.DIA_DE_FLORES, "jardim de primavera", c(235, 165, 200), grain = 0.10f, hal = 0.08f, glow = 0.20f,
            halColor = v(1f, 0.60f, 0.55f)),
        g(FilmGrades.GOIABADA, "rosa-queimado e mel", c(200, 90, 85), grain = 0.28f, hal = 0.25f, glow = 0.18f),
        g(FilmGrades.CHOCOLATE, "cacau e âmbar", c(115, 70, 45), grain = 0.25f, hal = 0.15f, glow = 0.08f),
        g(FilmGrades.VERDE_MENTA, "fresco e luminoso", c(150, 220, 195), grain = 0.08f, hal = 0f, glow = 0.15f),
        g(FilmGrades.RUSH_HOUR, "pressa no fim do dia", c(215, 120, 30), grain = 0.65f, hal = 0.45f, glow = 0.20f,
            grainSize = 1.2f),
        g(FilmGrades.LOST_IN_WOODS, "floresta úmida", c(75, 100, 60), grain = 0.30f, hal = 0.12f, glow = 0.25f,
            halColor = v(1f, 0.70f, 0.25f), soft = 0.05f),
        g(FilmGrades.WINTERS_DAY, "inverno silencioso", c(165, 185, 210), grain = 0.18f, hal = 0f, glow = 0.18f,
            soft = 0.10f),
        g(FilmGrades.GIRASSOIS, "sol e magia", c(250, 200, 20), grain = 0.12f, hal = 0.30f, glow = 0.30f,
            halColor = v(1f, 0.70f, 0.08f)),
        g(FilmGrades.NOSTALGIC, "foto de família", c(195, 165, 125), grain = 0.45f, hal = 0.15f, glow = 0.15f,
            grainSize = 1.3f, soft = 0.12f),
        g(FilmGrades.ETERNAL_SUNSHINE, "memória se apagando", c(165, 200, 230), grain = 0.20f, hal = 0.20f, glow = 0.45f,
            halColor = v(1f, 0.55f, 0.50f), soft = 0.22f, ca = 1.4f),
        g(FilmGrades.MIDNIGHT_MARKET, "feira noturna", c(220, 125, 35), grain = 0.35f, hal = 0.55f, glow = 0.30f,
            halColor = v(1f, 0.45f, 0.06f)),
        g(FilmGrades.SOFT_CONCRETE, "minimalista e úmido", c(155, 165, 170), grain = 0.14f, hal = 0f, glow = 0.08f),
        g(FilmGrades.AMBER_HAZE, "névoa dourada", c(225, 150, 50), grain = 0.28f, hal = 0.35f, glow = 0.50f,
            halColor = v(1f, 0.55f, 0.08f), soft = 0.14f),
        g(FilmGrades.COLD_HARBOR, "porto nublado", c(45, 90, 125), grain = 0.24f, hal = 0.05f),
        g(FilmGrades.PEACH_MILK, "doce e leitoso", c(250, 200, 180), grain = 0.06f, hal = 0.10f, glow = 0.30f,
            halColor = v(1f, 0.60f, 0.45f), soft = 0.06f),
        g(FilmGrades.RUST_AND_FOG, "ferro velho e névoa", c(160, 85, 50), grain = 0.45f, hal = 0.08f, glow = 0.22f,
            grainSize = 1.2f, soft = 0.06f),
        g(FilmGrades.ELECTRIC_ORCHID, "neon roxo e ciano", c(200, 60, 215), grain = 0.24f, hal = 0.70f, glow = 0.40f,
            halColor = v(0.90f, 0.10f, 0.85f)),
        g(FilmGrades.ROCK_N_ROLL, "palco, suor e anos 70", c(180, 45, 30), grain = 0.85f, hal = 0.45f, glow = 0.15f,
            grainSize = 1.4f),
        // ---- no fim da lista para não mudar os índices salvos; a aba mostra estes primeiro ----
        g(Obsidiana.asGrade("Obsidiana", Obsidiana.Mode.LOOK), "cinema, altas luzes suaves", c(70, 70, 80), grain = 0f, hal = 0f),
        g(Toned.ASFALTO.let { Toned.asGrade(it) }, "street frio, laranja vivo", c(225, 120, 45), grain = 0f, hal = 0f),
        g(Toned.PENUMBRA.let { Toned.asGrade(it) }, "escuro, verde-petróleo", c(35, 70, 60), grain = 0f, hal = 0f),
        g(Obsidiana.asGrade("Obsidiana Flat", Obsidiana.Mode.FLAT), "log para editar", c(120, 115, 110), grain = 0f, hal = 0f)
    ) + FilmCinemaLooks.stocks

    /** Quantos filmes entraram no fim da lista. */
    const val APPENDED = 4 + FilmCinemaLooks.COUNT

    val fpsOptions: List<FilmFps> = listOf(
        FilmFps("Automático", "pelo estilo da câmera", -1),
        FilmFps("Normal", "igual ao app", 0),
        FilmFps("12 fps", "stop-motion", 12),
        FilmFps("15 fps", "filme caseiro", 15),
        FilmFps("18 fps", "8 mm vintage", 18),
        FilmFps("24 fps", "cinema", 24)
    )

    /** O que vale quando o item é desligado no painel (toque de novo): sem nenhum efeito daquela categoria. */
    val noBody = FilmBody("Nenhuma", "sem câmera", vig = 0f, dust = 0f)
    val noLens = FilmLens("Nenhuma", "sem lente", glow = 0f)
    val noFilm = FilmStock("Sem filme", "cor original", c(150, 150, 150), grain = 0f, chroma = 0f, hal = 0f)

    /** Base neutra usada quando o "filme" escolhido é uma LUT importada (a cor vem toda da LUT). */
    val lutBase = FilmStock("LUT", "color grading importado", c(120, 120, 120), grain = 0.10f, grainSize = 0.8f, chroma = 0.1f, hal = 0.0f)

    val frames: List<FilmFrame> = listOf(
        FilmFrame("Sem moldura", "foto inteira", 0),
        FilmFrame("Instantânea clássica", "cartão instantâneo", 1, 88f / 107f, floatArrayOf(4.5f / 88f, 0.2197f, 79f / 88f, 79f / 107f)),
        FilmFrame("Instantânea compacta", "cartão vertical", 2, 54f / 86f, floatArrayOf(4f / 54f, 0.221f, 46f / 54f, 62f / 86f)),
        FilmFrame("Quadrado 1:1", "corte quadrado", 3, 1f, floatArrayOf(0f, 0f, 1f, 1f)),
        FilmFrame("Quadrado c/ borda", "quadrado e papel", 4, 1f, floatArrayOf(0.05f, 0.05f, 0.9f, 0.9f)),
        FilmFrame("Borda fina", "papel branco", 5),
        FilmFrame("Negativo 35mm", "tira com furos", 6, 1.086f, floatArrayOf(0.026f, 0.157f, 0.947f, 0.686f)),
        FilmFrame("Cinema 2.39", "barras de cinema", 7),
        FilmFrame("Widescreen 1.85", "cinema clássico", 8),
        FilmFrame("Cinema 2:1", "tela larga moderna", 9)
    )

    /** ids: 1 pele, 2 clareza, 3 noite, 4 documento, 5 miniatura, 6 VHS, 7 glitch, 8 espelho, 9 pixel. */
    val fxs: List<FilmFx> = listOf(
        FilmFx("Nenhum", "só o filme", 0),
        FilmFx("Pele suave", "alisa sem borrar", 1),
        FilmFx("Clareza", "contraste e nitidez", 2),
        FilmFx("Noite", "sombras e menos ruído", 3),
        FilmFx("Documento", "papel branco, texto preto", 4),
        FilmFx("Miniatura", "efeito maquete", 5),
        FilmFx("VHS", "fita de videocassete", 6),
        FilmFx("Glitch", "falha digital", 7),
        FilmFx("Espelho", "metade refletida", 8),
        FilmFx("Pixel", "mosaico 8-bit", 9)
    )

    /** Força global dos tons de sombra/realce dos filmes (os valores por filme ficam pequenos e legíveis). */
    private const val TINT_GAIN = 2.4f

    /** Junta corpo + lente + filme no que o shader precisa. [frameSeed] muda a cada foto (vazamento e poeira). */
    fun build(
        body: FilmBody, lens: FilmLens, film: FilmStock, frame: FilmFrame, fx: FilmFx, intensity: Float, frameSeed: Float,
        lut: Lut? = null, lutEdge: Int = 33
    ): FilmParams {
        val rnd = java.util.Random(frameSeed.toBits().toLong() * 2654435761L)
        val leakOn = rnd.nextFloat() < body.leakProb
        val leak = if (leakOn) body.leakAmt * (0.6f + 0.6f * rnd.nextFloat()) else 0f
        return FilmParams(
            crop = lens.crop, dist = lens.dist, ca = lens.ca + film.ca, soft = lens.soft + body.soft + film.soft, glow = lens.glow + film.glow,
            streak = lens.streak, vig = (body.vig + lens.vig + film.vig).coerceAtMost(0.95f),
            exp = film.exp + body.exp, contrast = film.contrast * body.contrast * lens.contrast, contrastRgb = film.contrastRgb,
            sat = film.sat * body.sat, fade = film.fade + body.fade, white = film.white,
            mix = film.mix, shadowTint = film.shadowTint.map { it * TINT_GAIN }.toFloatArray(), hiTint = film.hiTint.map { it * TINT_GAIN }.toFloatArray(),
            bw = film.bw, bwWeights = film.bwWeights,
            grain = film.grain * body.grain, grainSize = film.grainSize, chroma = film.chroma,
            hal = film.hal, halColor = film.halColor,
            leak = leak, dust = body.dust, stampKind = if (fx.id == 6) 2 else if (body.stamp) 1 else 0,
            intensity = intensity, frameSeed = frameSeed,
            frameType = frame.type, cardK = frame.cardK, win = frame.win, fx = fx.id,
            weave = body.weave, flicker = body.flicker, gate = body.gate,
            // uma LUT importada tem prioridade sobre o grading do filme
            lut = lut ?: film.grade?.let { FilmGrades.ready(it,lutEdge) },
            grade = if (lut == null) film.grade else null,
            sharp = film.sharp, texture = film.texture, clarity = film.clarity
        ).also { it.lutEdge = lutEdge }
    }
}

/** Quartos de volta do aparelho (sentido horário), usados para a moldura acompanhar a rotação. */
internal object FrameTurn { @Volatile var quarter = 0 }

/** Instantânea clássica e instantânea compacta deitam o cartão em paisagem, mantendo a borda larga embaixo. */
internal fun orientedCard(type: Int, k: Float, win: FloatArray, landscape: Boolean): Pair<Float, FloatArray> =
    if (landscape && (type == 1 || type == 2))
        1f / k to floatArrayOf(win[0] * k, win[1], 1f - (1f - win[2]) * k, win[3])
    else k to win
