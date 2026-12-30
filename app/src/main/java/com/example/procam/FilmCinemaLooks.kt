package com.example.procam

import kotlin.math.cbrt

/**
 * Coleção Filme: os parâmetros de cada referência são dados, não shaders individuais.
 * Curvas publicadas em valores de cinza display (sRGB); convertemos ambos os eixos para L OKLab.
 * Não são LUTs oficiais/medidas de filmes. As cores são interpretações originais do Kitsu.
 */
internal object FilmCinemaLooks {
    const val COUNT = 8

    /** Nomes anteriores só para migrar preferências de aplicação; nunca são cartões do catálogo. */
    val previousNames = mapOf(
        "Penumbra Amarela" to "Âmbar Velado",
        "Licorice Pizza" to "Verão Analógico",
        "Wes" to "Seda Pastel",
        "Amélie Poulain" to "Jardim Rubro",
        "Duna" to "Horizonte Mineral",
        "Harry Potter" to "Veludo Noturno",
        "Walter Mitty" to "Vento Livre"
    )

    private fun curve(vararg y: Float): FloatArray {
        val x = floatArrayOf(0f, .10f, .25f, .50f, .75f, .90f, 1f)
        require(y.size == x.size)
        return FloatArray(x.size * 2) { i ->
            cbrt(LutColor.linear(if (i % 2 == 0) x[i / 2] else y[i / 2]))
        }
    }

    private fun tone(hue: Int, amount: Float) = Tone(hue.toFloat(), amount)
    private fun band(hue: Int, width: Int, to: Int = hue, pull: Float = 0f,
                     sat: Float = 1f, light: Float = 0f) =
        Band(hue.toFloat(), width.toFloat(), to.toFloat(), pull, sat, light)
    private fun rgb(r: Float, g: Float, b: Float) = floatArrayOf(r, g, b)
    private fun stock(grade: Grade, tag: String, color: Int, grain: Float, hal: Float,
                      bloom: Float, vig: Float, size: Float = 1f,
                      halColor: FloatArray = rgb(1f, .35f, .12f),
                      texture: Float = 0f, clarity: Float = 0f) =
        FilmStock(grade.name, tag, color or (0xff shl 24), grade = grade,
            // Mesma escala de amplitude usada pelos presets anteriores; grão principalmente luma.
            grain = grain * .24f, chroma = .08f, grainSize = size,
            hal = hal * .28f, halColor = halColor, glow = bloom * .25f,
            vig = vig, texture = texture, clarity = clarity)

    val stocks = listOf(
        stock(Grade("Âmbar Velado",
            curve(.01f,.045f,.115f,.32f,.65f,.85f,.96f), .85f,
            tone(125,.048f), tone(81,.072f), tone(95,.036f),
            bands = listOf(band(28,45,42,.16f,1.02f), band(105,55,86,.45f,1.08f),
                band(145,60,112,.55f,.77f,-.02f), band(195,55,170,.25f,.60f),
                band(260,80,230,.20f,.48f), band(330,55,sat=.75f)),
            densityStrength=.23f, neutralTone=.72f),
            "penumbra, âmbar e oliva", 0xc49d4d, .12f,.15f,.08f,.12f,
            halColor=rgb(1f,.48f,.16f)),

        stock(Grade("Verão Analógico",
            curve(.035f,.12f,.24f,.52f,.78f,.90f,.97f), .95f,
            tone(107,.025f), tone(68,.047f), tone(83,.027f),
            bands = listOf(band(28,45,37,.20f,1.17f,-.014f), band(105,55,91,.30f,1.03f),
                band(145,60,116,.55f,.82f), band(260,75,224,.33f,.83f,.01f)),
            densityStrength=.16f, neutralTone=.62f),
            "negativo 35 mm, verão", 0xb98563, .22f,.18f,.08f,.05f,
            size=1.12f, halColor=rgb(1f,.29f,.09f)),

        stock(Grade("Seda Pastel",
            curve(.065f,.17f,.29f,.55f,.77f,.87f,.95f), .90f,
            tone(170,.025f), tone(46,.020f), tone(88,.024f),
            bands = listOf(band(28,45,4,.46f,.98f,.05f), band(105,45,91,.44f,1.11f,.025f),
                band(145,55,153,.28f,.74f,.045f), band(195,45,203,.28f,.87f,.05f),
                band(260,70,223,.51f,.80f,.045f), band(330,45,355,.34f,.95f,.035f)),
            densityStrength=.18f, neutralTone=.54f),
            "pastel, coral e sálvia", 0xd8a4a2, .06f,.03f,.05f,0f,
            size=.90f, halColor=rgb(1f,.55f,.43f), clarity=-.10f),

        stock(Grade("Jardim Rubro",
            curve(.015f,.065f,.17f,.49f,.79f,.92f,.98f), 1.08f,
            tone(143,.060f), tone(84,.076f), tone(90,.053f),
            bands = listOf(band(28,44,26,.27f,1.48f,-.018f), band(105,50,92,.36f,1.14f),
                band(145,62,125,.48f,1.22f,-.035f), band(195,50,155,.34f,.48f),
                band(260,80,221,.30f,.33f), band(330,45,15,.32f,.95f)),
            densityStrength=.22f, neutralTone=.72f),
            "vermelho, musgo e ouro", 0xa42d25, .12f,.10f,.12f,.10f,
            halColor=rgb(1f,.46f,.19f)),

        stock(Grade("Horizonte Mineral",
            curve(.005f,.04f,.13f,.47f,.81f,.94f,.99f), .70f,
            tone(194,.027f), tone(76,.053f), tone(91,.026f),
            bands = listOf(band(28,50,56,.38f,.88f), band(105,55,81,.56f,.94f),
                band(145,60,112,.31f,.49f), band(195,50,220,.25f,.60f),
                band(260,75,239,.30f,.52f), band(330,50,sat=.60f)),
            densityStrength=.36f, neutralTone=.64f),
            "areia, bronze e minerais", 0xad8d61, .10f,.03f,.05f,.05f,
            size=.95f, texture=.16f, clarity=.12f),

        stock(Grade("Veludo Noturno",
            curve(.01f,.05f,.13f,.36f,.69f,.86f,.97f), .75f,
            tone(205,.056f), tone(106,.024f), tone(80,.058f),
            bands = listOf(band(28,45,15,.48f,.72f,-.026f), band(105,55,89,.30f,.92f),
                band(145,60,168,.38f,.68f,-.025f), band(195,50,218,.36f,.78f),
                band(260,75,231,.25f,.66f,-.022f), band(330,50,10,.26f,.65f)),
            densityStrength=.24f, neutralTone=.66f),
            "névoa, petróleo e velas", 0x596054, .15f,.18f,.12f,.15f,
            halColor=rgb(1f,.39f,.12f)),

        stock(Grade("Vento Livre",
            curve(.02f,.105f,.23f,.53f,.80f,.93f,.99f), 1.03f,
            tone(220,.028f), tone(170,.010f), tone(87,.018f),
            bands = listOf(band(28,45,36,.10f,1.02f), band(105,45,96,.12f,1.06f),
                band(145,58,146,.16f,1.16f,.008f), band(195,50,204,.18f,1.09f),
                band(260,75,242,.30f,1.12f,-.005f)),
            densityStrength=.13f, neutralTone=.50f),
            "paisagem, liberdade e cor natural", 0x69845b, .05f,.02f,.03f,0f,
            size=.90f, texture=.12f, clarity=.08f),

        // A tabela integrada é a LUT SDR testada; não reconstruir a cor por aproximação OKLab.
        stock(Grade("Vale Encantado",
            curve(.105f,.155f,.268f,.519f,.740f,.814f,.864f), 1f,
            tone(0,0f), tone(0,0f), tone(0,0f),
            fixedTable = ValeEncantadoTable::build),
            "céu petróleo, campos dourados", 0x7ba72d, .13f,.02f,.03f,.06f,
            size=.90f, clarity=-.12f)
    )
}
