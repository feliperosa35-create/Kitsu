package com.example.procam

import com.example.procam.MotionPreview.Step
import kotlin.math.abs

private fun near(a: Float, b: Float) = check(abs(a - b) < .0001f) { "$a != $b" }

fun main() {
    // Não abrir sobre uma sessão em troca. Uma retomada no máximo, sem espera indefinida.
    val gate = MotionPreview(100)
    check(gate.check(100, false, true) == Step.WAIT)
    check(gate.check(500, true, false) == Step.WAIT)
    check(gate.check(2600, true, false) == Step.RESTART)
    check(gate.check(3100, true, false) == Step.WAIT)
    check(gate.check(3600, true, true) == Step.READY)
    check(MotionPreview(0).check(6500, false, false) == Step.TIMEOUT)
    check(MotionPreview(0).check(0, true, true) == Step.READY)

    // A posição é relativa ao visor. A lente frontal espelha apenas a horizontal.
    for (rotation in listOf(0, 90, 180, 270)) {
        val back = checkNotNull(projectFace(.15f, -.17f, .25f, .3f, rotation, false, 1f, 1f))
        val front = checkNotNull(projectFace(.15f, -.17f, .25f, .3f, rotation, true, 1f, 1f))
        near(front.x + back.x + back.width, 1f)
        near(front.y, back.y)
        near(back.width, if (rotation % 180 == 0) .25f else .3f)
        if (rotation == 90) {
            near(back.x + back.width / 2, .67f)
            near(back.y + back.height / 2, .65f)
        }
    }
    check(projectFace(1f, 1f, .2f, .2f, 90, true, 1f, 1f) == null)
    check(projectFace(0f, 0f, 0f, .2f, 270, false, 1f, 1f) == null)
    check(centerGuide(0, 0) == null)
    check(faceFromEyes(96f, 100f, 0f, 192, 256) == null)
    val face = checkNotNull(faceFromEyes(96f, 100f, 32f, 192, 256))
    near(face.x + face.width / 2, .5f)
    near(face.y + face.height * .4f, 100f / 256)
    for (sx in listOf(.75f, 1f)) for (sy in listOf(.75f, 1f)) {
        val buffer = face.toBuffer(1f / sx, 1f / sy).toBuffer(sx, sy)
        near(buffer.x, face.x)
        near(buffer.y, face.y)
        near(buffer.width, face.width)
        near(buffer.height, face.height)
    }
    val w = 192
    val h = 256
    val pixels = IntArray(w * h) { if (it % w < w / 2) 200 else 80 }
    val light = checkNotNull(measurePortrait(pixels, w, h, face))
    check(light.left == 78 && light.right == 31)
    check(measurePortrait(pixels, w, h, face.copy(x = -.1f)) == null)
    check(measurePortrait(pixels, w, h, face.copy(width = .01f)) == null)
    val central = checkNotNull(centerGuide(w, h))
    val even = checkNotNull(measurePortrait(IntArray(w * h) { 128 }, w, h, central))
    check(even.left == even.right && even.left == 50)
    val smoother = MeterSmoother()
    check(smoother.next(light)!!.left == light.left)
    smoother.reset()
    check(smoother.next(even) == even)
    println("OK - Motion, rotação, espelho, recorte e medição de luz nas duas bochechas")
}
