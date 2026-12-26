package com.example.procam

/** Como a câmera frontal aparece no visor e sai no arquivo. */
internal object SelfieMirror {
    const val DEFAULT = 0   // visor espelhado; foto espelhada; vídeo sem espelho (comportamento de sempre)
    const val MIRRORED = 1  // visor, foto e vídeo espelhados
    const val REAL = 2      // visor, foto e vídeo como as outras pessoas veem
    val labels = arrayOf("Padrão", "Espelhada", "Real")
    val help = arrayOf(
        "Visor e foto espelhados; o vídeo sai sem espelho. É o caminho mais leve.",
        "Visor, foto e vídeo saem espelhados. No vídeo a imagem passa pela GPU, o que pesa mais.",
        "Inverte o visor: foto e vídeo saem iguais ao que as outras pessoas veem, sem custo extra.",
    )
}

internal var MainActivity.selfieMirror: Int
    get() = getSharedPreferences("selfie_mirror", 0).getInt("mode", SelfieMirror.DEFAULT)
    set(value) = getSharedPreferences("selfie_mirror", 0).edit().putInt("mode", value).apply()

/** Se as fotos frontais devem continuar sendo espelhadas. */
internal fun MainActivity.mirrorPhotoFiles() = selfieMirror != SelfieMirror.REAL

internal fun MainActivity.videoMirrorActive() =
    !isPhotoMode() && useFront && videoCropAllowed() && !postProfile.active && selfieMirror == SelfieMirror.MIRRORED

/** No modo Real, desvira o que o sistema entrega espelhado no visor. */
internal fun MainActivity.applyPreviewMirror() {
    val sx = if (useFront && selfieMirror == SelfieMirror.REAL) -1f else 1f
    texture.scaleX = sx
    film.scaleX = sx
    zebraView.scaleX = sx
    peakView.scaleX = sx
}
