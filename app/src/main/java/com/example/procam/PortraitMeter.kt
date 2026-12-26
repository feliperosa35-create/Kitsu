package com.example.procam

import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.roundToInt

internal data class FaceArea(val x: Float, val y: Float, val width: Float, val height: Float)

internal const val METER_HOLD_MS = 750L

internal fun FaceArea.visibleOnScreen() = width > 0 && height > 0 && width.isFinite() && height.isFinite() &&
    x < 1f && y < 1f && x + width > 0f && y + height > 0f

internal fun centerGuide(width: Int, height: Int): FaceArea? {
    if (width <= 0 || height <= 0) return null
    val w = minOf(width * .52f, height * .34f)
    val h = w * 1.28f
    return FaceArea((1 - w / width) / 2, (1 - h / height) / 2, w / width, h / height)
}

// Ponto médio entre os olhos no quadro de análise, já orientado e espelhado como o visor.
internal fun faceFromEyes(x: Float, y: Float, distance: Float, width: Int, height: Int): FaceArea? {
    if (distance < 5f || width <= 0 || height <= 0) return null
    val w = 2.25f * distance
    val h = 1.28f * w
    return FaceArea((x - .5f * w) / width, (y - .4f * h) / height, w / width, h / height)
        .takeIf { it.visibleOnScreen() }
}

internal fun projectFace(
    x: Float, y: Float, fw: Float, fh: Float, rotation: Int, front: Boolean, scaleX: Float, scaleY: Float
): FaceArea? {
    val u = when (rotation) { 90 -> -y; 180 -> -x; 270 -> y; else -> x }
    val v = when (rotation) { 90 -> x; 180 -> -y; 270 -> -x; else -> y }
    val w = (if (rotation % 180 == 0) fw else fh) * scaleX
    val h = (if (rotation % 180 == 0) fh else fw) * scaleY
    return FaceArea(.5f + (if (front) -u else u) * scaleX - w / 2, .5f + v * scaleY - h / 2, w, h)
        .takeIf { it.visibleOnScreen() }
}

internal data class LightReading(
    val left: Int,
    val right: Int,
    val foreheadBright: Boolean,
    val leftEyeDark: Boolean,
    val rightEyeDark: Boolean
) {
    val difference get() = abs(left - right)
    // Diferença aproximada em pontos de luz (EV), supondo gama 2,2 no visor
    val stops get() = abs(2.2f * log2((left + 1f) / (right + 1f)))
    val contrast get() = when {
        stops < .3f -> "baixo"
        stops < 1f -> "moderado"
        else -> "alto"
    }
    val direction get() = when {
        stops < .3f -> "Luz equilibrada"
        left > right -> "Mais luz à esquerda"
        else -> "Mais luz à direita"
    }
}

// Os valores são percentuais do sinal do visor, sem conversão para EV.
internal fun measurePortrait(luma: IntArray, width: Int, height: Int, face: FaceArea): LightReading? {
    val w = face.width * width
    val h = face.height * height
    if (w < 16 || h < 20) return null
    val startX = face.x * width
    val startY = face.y * height
    if (startX < 0 || startY < 0 || startX + w > width + 0.01f || startY + h > height + 0.01f) return null

    fun sample(x1: Float, y1: Float, x2: Float, y2: Float, highlights: Boolean = false, upper: Boolean = false): Int {
        val xMin = (startX + w * x1).roundToInt()
        val xMax = (startX + w * x2).roundToInt()
        val yMin = (startY + h * y1).roundToInt()
        val yMax = (startY + h * y2).roundToInt()
        var sum = 0
        for (y in yMin until yMax) {
            for (x in xMin until xMax) {
                val value = luma[y * width + x]
                sum += if (highlights) {
                    if (value >= 245) 255 else 0
                } else value
            }
        }
        val count = (xMax - xMin) * (yMax - yMin)
        if (upper) { // percentil 75: sobrancelha, íris e armação quase não pesam
            val values = IntArray(count) { luma[(yMin + it / (xMax - xMin)) * width + xMin + it % (xMax - xMin)] }
            values.sort()
            return (values[count * 3 / 4] * 100 / 255f).roundToInt()
        }
        return (sum * 100.0 / (count * 255.0)).roundToInt()
    }

    val left = sample(.14f, .50f, .40f, .72f)
    val right = sample(.60f, .50f, .86f, .72f)
    val forehead = sample(.27f, .10f, .73f, .29f, highlights = true)
    val leftEye = sample(.17f, .32f, .42f, .47f, upper = true)
    val rightEye = sample(.58f, .32f, .83f, .47f, upper = true)
    return LightReading(left, right, forehead >= 5,
        leftEye < left * .60f && left - leftEye >= 8,
        rightEye < right * .60f && right - rightEye >= 8)
}

/** Converte a área da tela para o quadro inteiro lido por getBitmap(), que vem sem o corte do visor. */
internal fun FaceArea.toBuffer(scaleX: Float, scaleY: Float) =
    FaceArea(.5f + (x - .5f) * scaleX, .5f + (y - .5f) * scaleY, width * scaleX, height * scaleY)

/** Média entre leituras; um aviso só aparece se vier em duas seguidas. */
internal class MeterSmoother {
    private var left = 0f
    private var right = 0f
    private var last: LightReading? = null

    fun next(raw: LightReading?): LightReading? {
        val old = last
        last = raw
        if (raw == null) return null
        left = if (old == null) raw.left.toFloat() else left * .6f + raw.left * .4f
        right = if (old == null) raw.right.toFloat() else right * .6f + raw.right * .4f
        return LightReading(left.roundToInt(), right.roundToInt(),
            raw.foreheadBright && old?.foreheadBright == true,
            raw.leftEyeDark && old?.leftEyeDark == true,
            raw.rightEyeDark && old?.rightEyeDark == true)
    }

    fun reset() { last = null }
}
