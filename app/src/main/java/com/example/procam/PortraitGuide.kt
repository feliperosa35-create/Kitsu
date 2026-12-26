package com.example.procam

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Rect
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraCaptureSession
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View

internal data class MeterTarget(
    val session: CameraCaptureSession,
    val bounds: Rect,
    val crop: Rect?,
    val time: Long
)

internal fun MainActivity.meterActive() = false // Light Meter removido

internal fun MainActivity.togglePortraitGuide() {
    val enable = !meterActive()
    if (enable && !isPhotoMode()) {
        if (recording || countdownRunning || photoBusy) {
            toast("Aguarde o fim da captura para ativar o medidor.")
            return
        }
        chooseCaptureKind(false)
    }
    if (enable && filmPreviewActive()) filmPanelCollapsed = true
    swPortraitMeter.isChecked = enable
    closeCameraSettings()
    refreshChrome()
}

// Ajusta o recorte do resultado Camera2 ao fluxo e depois ao enquadramento do visor.
internal fun MainActivity.meterArea(): FaceArea? {
    if (session == null || !isPreviewSizeReady || deviceOri != 0) return null
    val width = texture.width.toFloat()
    val height = texture.height.toFloat()
    if (width <= 0 || height <= 0 || faceMode < 0) return null
    val target = meterTarget ?: return null
    if (target.session !== session || SystemClock.elapsedRealtime() - target.time > METER_HOLD_MS) return null
    val crop = target.crop?.takeUnless { it.isEmpty }
        ?: chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return null
    val aspect = previewSize.width.toFloat() / previewSize.height
    val cw = minOf(crop.width().toFloat(), crop.height() * aspect)
    val ch = cw / aspect
    val face = target.bounds
    val x = (face.exactCenterX() - crop.exactCenterX()) / cw
    val y = (face.exactCenterY() - crop.exactCenterY()) / ch
    val fw = face.width() / cw
    val fh = face.height() / ch
    val front = isFrontCam()
    val sensor = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
    val rotation = (sensor + (if (front) displayDegrees() else -displayDegrees()) + 360) % 360
    return projectFace(x, y, fw, fh, rotation, front, previewImgW / width, previewImgH / height)
}

internal fun MainActivity.showMeter(area: FaceArea?, reading: LightReading?, detected: Boolean = false) {
    val upright = deviceOri == 0
    val guide = if (meterEnabled && upright) area ?: centerGuide(texture.width, texture.height) else null
    portraitGuide.update(guide, reading, detected)
    val text = when {
        !upright -> "Segure o celular na vertical"
        session == null -> "Preparando o visor…"
        area == null -> "Enquadre um rosto"
        reading == null && (area.x < .02f || area.y < .02f || area.x + area.width > .98f ||
            area.y + area.height > .98f) -> "Centralize o rosto"
        reading == null -> "Ajuste a distância do rosto"
        else -> buildString {
            if (!detected) append("Guia central · ")
            append(reading.direction)
            append("\nE ").append(reading.left).append("%   ·   D ").append(reading.right).append("%")
            append("\nContraste ").append(reading.contrast)
            if (reading.foreheadBright) append("\nLuz alta na testa")
            when {
                reading.leftEyeDark && reading.rightEyeDark -> append("\nSombra nos olhos")
                reading.leftEyeDark -> append("\nSombra no olho esquerdo")
                reading.rightEyeDark -> append("\nSombra no olho direito")
            }
        }
    }
    if (portraitLabel.text != text) portraitLabel.displayText = text
}

class PortraitGuide(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        style = Paint.Style.STROKE
    }
    private var area: FaceArea? = null
    private var light: LightReading? = null
    private var detected = false
    private val dashed = DashPathEffect(floatArrayOf(5f * density, 5f * density), 0f)

    internal fun follow(face: FaceArea) = update(face, if (detected) light else null, true)

    internal fun update(face: FaceArea?, reading: LightReading?, tracked: Boolean) {
        if (face == area && reading == light && tracked == detected) return
        area = face
        light = reading
        detected = tracked
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val face = area ?: return
        val x = face.x * width
        val y = face.y * height
        val w = face.width * width
        val h = face.height * height
        val reading = light
        paint.strokeWidth = 1.3f * density
        paint.style = Paint.Style.STROKE
        paint.pathEffect = if (detected) null else dashed
        paint.color = if (detected) 0xFFF3FAFF.toInt() else 0xAAFFFFFF.toInt()
        paint.setShadowLayer(3f, 0f, 1f, 0x99000000.toInt())
        canvas.drawOval(x, y, x + w, y + h, paint)
        paint.pathEffect = null
        if (detected) {
            paint.style = Paint.Style.FILL
            paint.color = 0xBB132332.toInt()
            canvas.drawCircle(x + w / 2, y + h / 2, 5f * density, paint)
            paint.color = 0xFFC6E5FF.toInt()
            canvas.drawCircle(x + w / 2, y + h / 2, 3.5f * density, paint)
            paint.style = Paint.Style.STROKE
        }
        if (reading == null) return
        val center = x + w / 2
        val base = y + h + 9 * density
        val length = w * .45f
        paint.strokeWidth = 4 * density
        for (side in listOf(-1, 1)) {
            val start = center + side * 4 * density
            val level = if (side < 0) reading.left else reading.right
            paint.color = 0x99000000.toInt()
            canvas.drawLine(start, base, start + side * length, base, paint)
            paint.color = 0xFFC6E5FF.toInt()
            canvas.drawLine(start, base, start + side * length * level / 100, base, paint)
        }
        paint.color = 0xFFFFB260.toInt()
        if (reading.foreheadBright) canvas.drawLine(x + .32f*w, y + .2f*h, x + .68f*w, y + .2f*h, paint)
        if (reading.leftEyeDark) canvas.drawLine(x + .18f*w, y + .4f*h, x + .4f*w, y + .4f*h, paint)
        if (reading.rightEyeDark) canvas.drawLine(x + .6f*w, y + .4f*h, x + .82f*w, y + .4f*h, paint)
    }
}
