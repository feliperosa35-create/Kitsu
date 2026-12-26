package com.example.procam

import android.graphics.Bitmap
import android.graphics.PointF
import android.media.FaceDetector
import android.os.SystemClock

/** Restrito ao executor de análise. Reutiliza o quadro pequeno do medidor e o detector do Android. */
internal class MeterFaceFinder {
    private var input: Bitmap? = null
    private var detector: FaceDetector? = null
    private val faces = arrayOfNulls<FaceDetector.Face>(3)
    private val eyes = PointF()
    private var disabled = false
    private var generation = -1
    private var nextScan = 0L
    private var lastFace: FaceArea? = null
    private var lastSeen = 0L

    fun find(pixels: IntArray, width: Int, height: Int, epoch: Int): FaceArea? {
        if (disabled || width % 2 != 0) return null
        val now = SystemClock.elapsedRealtime()
        if (generation != epoch || input?.width != width || input?.height != height) {
            generation = epoch
            lastFace = null
            nextScan = 0L
        }
        if (now >= nextScan) {
            nextScan = now + 500L
            try {
                val buffer = input?.takeIf { it.width == width && it.height == height } ?: run {
                    detector = FaceDetector(width, height, faces.size)
                    Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565).also { input = it }
                }
                buffer.setPixels(pixels, 0, width, 0, 0, width, height)
                val count = detector!!.findFaces(buffer, faces)
                val face = (0 until count).mapNotNull { faces[it] }
                    .filter { it.confidence() >= FaceDetector.Face.CONFIDENCE_THRESHOLD }
                    .maxByOrNull { it.eyesDistance() }
                if (face != null) {
                    face.getMidPoint(eyes)
                    faceFromEyes(eyes.x, eyes.y, face.eyesDistance(), width, height)?.let {
                        lastFace = it
                        lastSeen = now
                    }
                }
            } catch (e: RuntimeException) {
                disable(e)
            } catch (e: LinkageError) {
                disable(e)
            } catch (e: OutOfMemoryError) {
                disable(e)
            }
        }
        return lastFace?.takeIf { now - lastSeen <= METER_HOLD_MS }
    }

    private fun disable(error: Throwable) {
        disabled = true
        lastFace = null
        input = null
        detector = null

    }
}
