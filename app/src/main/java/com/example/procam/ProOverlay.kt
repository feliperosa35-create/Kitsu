package com.example.procam

import android.content.Context
import android.graphics.*
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.View
import kotlin.math.*

/** Guias de enquadramento. [ratio] = largura/altura como o usuário segura o celular; 0 = nenhuma. */
enum class FrameGuide(val label: String, val ratio: Float) {
    NONE("Sem moldura", 0f), SCOPE("2.39:1", 2.39f), UNIVISIUM("2:1", 2f), FLAT("1.85:1", 1.85f),
    HD("16:9", 16f / 9f), FEED("4:5", 4f / 5f), STORY("9:16", 9f / 16f)
}

/**
 * Camada só de tela (nunca vai para o arquivo): falsa cor, moldura, área segura, horizonte,
 * forma de onda e tempo restante. [picture] é a view que ocupa exatamente a área da imagem.
 */
class ProOverlay(context: Context) : View(context), SensorEventListener {
    var picture: View? = null
    var guide = FrameGuide.NONE
    var safeArea = false
    var level = false
        set(value) { field = value; updateSensor() }
    var turned = false // celular deitado
    var falseColor: Bitmap? = null
    var waveform: Bitmap? = null
    var info = ""

    private val dp = resources.displayMetrics.density
    private val sensors = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private var listening = false
    private var roll = 0f
    private var flat = true
    private val area = RectF()
    private val box = RectF()
    private val image = Paint().apply { isFilterBitmap = true }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fill = Paint()
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = -1; textSize = 11 * dp; typeface = Typeface.MONOSPACE
        setShadowLayer(3f * dp, 0f, 0f, 0xCC000000.toInt())
    }

    private fun updateSensor() {
        val want = level && isShown
        if (want == listening) return
        listening = want
        if (want) {
            val sensor = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            if (sensor != null) sensors.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI)
        } else sensors.unregisterListener(this)
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        updateSensor()
    }

    override fun onDetachedFromWindow() {
        sensors.unregisterListener(this)
        listening = false
        super.onDetachedFromWindow()
    }

    override fun onSensorChanged(e: SensorEvent) {
        val x = e.values[0]
        val y = e.values[1]
        flat = hypot(x, y) < 3f // apontando para o chão ou o teto: não há horizonte
        val now = Math.toDegrees(atan2(x.toDouble(), y.toDouble())).toFloat()
        var step = now - roll
        if (step > 180) step -= 360
        if (step < -180) step += 360
        roll += step * 0.25f
        invalidate()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onDraw(c: Canvas) {
        val p = picture
        if (p != null && p.width > 0) area.set(p.left.toFloat(), p.top.toFloat(), p.right.toFloat(), p.bottom.toFloat())
        else area.set(0f, 0f, width.toFloat(), height.toFloat())

        falseColor?.let { c.drawBitmap(it, null, area, image) }

        if (guide != FrameGuide.NONE) {
            // razão vista na tela, que está sempre em retrato
            val screen = if (turned) 1f / guide.ratio else guide.ratio
            var w = area.width()
            var h = w / screen
            if (h > area.height()) { h = area.height(); w = h * screen }
            box.set(area.centerX() - w / 2, area.centerY() - h / 2, area.centerX() + w / 2, area.centerY() + h / 2)
            fill.color = 0x8C000000.toInt()
            c.drawRect(area.left, area.top, area.right, box.top, fill)
            c.drawRect(area.left, box.bottom, area.right, area.bottom, fill)
            c.drawRect(area.left, box.top, box.left, box.bottom, fill)
            c.drawRect(box.right, box.top, area.right, box.bottom, fill)
            line.color = 0xCCFFFFFF.toInt(); line.strokeWidth = dp
            c.drawRect(box, line)
        } else box.set(area)

        if (safeArea) {
            line.color = 0x99FFFFFF.toInt(); line.strokeWidth = dp
            c.drawRect(box.left + box.width() * 0.05f, box.top + box.height() * 0.05f,
                box.right - box.width() * 0.05f, box.bottom - box.height() * 0.05f, line)
        }

        if (level && !flat) {
            val quarter = (roll / 90f).roundToInt() * 90
            val straight = abs(roll - quarter) < 1f
            val half = min(area.width(), area.height()) * 0.2f
            val gap = half * 0.35f
            val x = area.centerX()
            val y = area.centerY()
            line.strokeWidth = 2 * dp
            // marcas fixas: onde o horizonte deve ficar
            line.color = 0x99FFFFFF.toInt()
            c.save(); c.rotate(quarter.toFloat(), x, y)
            c.drawLine(x - half - gap, y, x - half, y, line)
            c.drawLine(x + half, y, x + half + gap, y, line)
            c.restore()
            line.color = if (straight) 0xFF4CD964.toInt() else 0xFFFFD60A.toInt()
            c.save(); c.rotate(if (straight) quarter.toFloat() else roll, x, y)
            c.drawLine(x - half, y, x + half, y, line)
            c.restore()
        }

        waveform?.let {
            val w = min(150 * dp, area.width() * 0.45f)
            box.set(area.left + 8 * dp, area.bottom - w * 0.6f - 8 * dp, area.left + 8 * dp + w, area.bottom - 8 * dp)
            fill.color = 0x99000000.toInt()
            c.drawRect(box, fill)
            fill.color = 0x40FFFFFF
            for (n in 0..4) c.drawRect(box.left, box.top + box.height() * n / 4, box.right, box.top + box.height() * n / 4 + 1, fill)
            c.drawBitmap(it, null, box, image)
        }

        if (info.isNotEmpty()) c.drawText(info, area.right - text.measureText(info) - 8 * dp, area.bottom - 8 * dp, text)
    }
}
