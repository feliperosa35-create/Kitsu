package com.example.procam

import android.graphics.Bitmap
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.RggbChannelVector
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.*

/** Estado das ferramentas profissionais. Tudo começa desligado; a escolha fica salva. */
class ProTools {
    var audioMeter = false
    var level = false
    var falseColor = false
    var waveform = false
    var timecode = false
    var timeLeft = false
    var safeArea = false
    var guide = FrameGuide.NONE
    lateinit var overlay: ProOverlay
    val isReady get() = ::overlay.isInitialized

    // Balanço em Kelvin (não é salvo ligado: a câmera sempre abre no automático)
    var kelvinOn = false
    var kelvin = 5600
    var tint = 0
    /** Ganhos medidos num cinza; substituem a conta do Kelvin até o controle ser mexido. */
    var picked: DoubleArray? = null
    var sent: DoubleArray? = null
    var reference: DoubleArray? = null
}

private const val PREFS = "pro_tools"

internal fun MainActivity.setupProTools() {
    val p = getSharedPreferences(PREFS, 0)
    pro.audioMeter = p.getBoolean("audioMeter", false)
    pro.level = p.getBoolean("level", false)
    pro.falseColor = p.getBoolean("falseColor", false)
    pro.waveform = p.getBoolean("waveform", false)
    pro.timecode = p.getBoolean("timecode", false)
    pro.timeLeft = p.getBoolean("timeLeft", false)
    pro.safeArea = p.getBoolean("safeArea", false)
    pro.guide = FrameGuide.entries.getOrElse(p.getInt("guide", 0)) { FrameGuide.NONE }
    pro.kelvin = p.getInt("kelvin", 5600)
    pro.tint = p.getInt("tint", 0)

    val frame = findViewById<ViewGroup>(R.id.previewContainer)
    pro.overlay = ProOverlay(this)
    pro.overlay.picture = findViewById<View>(R.id.grid)
    frame.addView(pro.overlay, frame.indexOfChild(findViewById<View>(R.id.grid)) + 1,
        FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

    addProCard()
    addKelvinCard()
    refreshPro()
}

private fun MainActivity.proPrefs() = getSharedPreferences(PREFS, 0).edit()

private fun MainActivity.card(section: Int): LinearLayout {
    val box = LinearLayout(this)
    box.orientation = LinearLayout.VERTICAL
    box.setBackgroundResource(R.drawable.float_card)
    val pad = dpPx(12)
    box.setPadding(pad, pad, pad, pad)
    val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
    lp.topMargin = pad
    findViewById<ViewGroup>(section).addView(box, lp)
    return box
}

private fun MainActivity.label(box: LinearLayout, value: String): TextView = TextView(this).also {
    it.displayText = value
    it.textSize = 12f
    it.setTextColor(getColor(R.color.text_primary))
    box.addView(it)
}

private val proHelp = mapOf(
    "Medidor de áudio durante a gravação" to "Mostra o nível do microfone enquanto grava. Se bater no topo, reduza o ganho.",
    "Horizonte (nível)" to "Linha que indica se o aparelho está reto.",
    "Tempo restante de gravação" to "Estimativa pelo espaço livre e pelo bitrate.",
    "Falsa cor (exposição)" to "Pinta o visor conforme a claridade. Não vai para o arquivo.",
    "Forma de onda" to "Gráfico da claridade da imagem, da esquerda para a direita.",
    "Timecode HH:MM:SS:quadro" to "Mostra o tempo de gravação com o número do quadro.",
    "Área segura (90%)" to "Margem para manter textos e rostos longe das bordas.",
    "Balanço de branco em Kelvin" to "Ajusta a temperatura de cor à mão. Exige câmera com controle manual de cor.",
)

private fun MainActivity.toggle(box: LinearLayout, value: String, on: Boolean, change: (Boolean) -> Unit): Switch =
    Switch(this).also {
        it.displayText = value
        it.textSize = 13f
        it.minHeight = dpPx(44)
        it.setTextColor(getColor(R.color.text_primary))
        it.isChecked = on
        it.setOnCheckedChangeListener { _, checked -> change(checked) }
        proHelp[value]?.let { body -> it.setHelpTip(value, body) }
        box.addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

private fun MainActivity.addProCard() {
    val box = card(R.id.secFerr)
    label(box, "MONITOR PROFISSIONAL · só na tela, não vai para o arquivo")
    fun item(name: String, key: String, on: Boolean, set: (Boolean) -> Unit) = toggle(box, name, on) {
        set(it)
        proPrefs().putBoolean(key, it).apply()
        refreshPro()
        startAnalysis()
    }
    item("Medidor de áudio durante a gravação", "audioMeter", pro.audioMeter) { pro.audioMeter = it }
    item("Horizonte (nível)", "level", pro.level) { pro.level = it }
    item("Tempo restante de gravação", "timeLeft", pro.timeLeft) { pro.timeLeft = it }
    item("Falsa cor (exposição)", "falseColor", pro.falseColor) { pro.falseColor = it }
    label(box, "Roxo/azul: sombra perdida · verde: cinza 18% · rosa: pele clara · amarelo/vermelho: estourando")
    item("Forma de onda", "waveform", pro.waveform) { pro.waveform = it }
    item("Timecode HH:MM:SS:quadro", "timecode", pro.timecode) { pro.timecode = it }
    item("Área segura (90%)", "safeArea", pro.safeArea) { pro.safeArea = it }
    label(box, "Moldura de enquadramento")
    val spinner = Spinner(this)
    spinner.adapter = LocalizedArrayAdapter(this, R.layout.spinner_item, FrameGuide.entries.map { it.label }.toTypedArray())
    spinner.setSelection(pro.guide.ordinal)
    spinner.onItemSelectedListener = onPick {
        pro.guide = FrameGuide.entries[spinner.selectedItemPosition]
        proPrefs().putInt("guide", pro.guide.ordinal).apply()
        refreshPro()
    }
    spinner.setHelpTip("Moldura de enquadramento", "Desenha no visor o formato escolhido. Não recorta o arquivo.")
    box.addView(spinner)
}

private fun MainActivity.addKelvinCard() {
    val box = card(R.id.secCor)
    // label() já adiciona à caixa; este texto entra abaixo da chave, no addView mais adiante.
    val value = TextView(this).apply {
        textSize = 12f
        setTextColor(getColor(R.color.text_primary))
    }
    fun show() {
        value.displayText = if (pro.picked != null) "Branco medido no cinza · tinta %+d".format(pro.tint)
            else "%d K · tinta %+d".format(pro.kelvin, pro.tint)
    }
    val kelvinBar = SeekBar(this)
    val tintBar = SeekBar(this)
    toggle(box, "Balanço de branco em Kelvin", pro.kelvinOn) { on ->
        if (on && !manualPost) {
            toast("Esta câmera não permite balanço de branco manual")
            pro.kelvinOn = false
        } else {
            pro.kelvinOn = on
            pro.picked = null
            pro.reference = lastGains?.let { doubleArrayOf(it.red.toDouble(), 1.0, it.blue.toDouble()) }
            if (on && (postProfile.active || film.logLook != null)) toast("O Kelvin não se aplica ao perfil atual (Pós ou Log)")
        }
        show()
        updateRepeating()
    }
    box.addView(value)
    label(box, "Temperatura (${WhiteBalance.MIN_K}–${WhiteBalance.MAX_K} K)")
    kelvinBar.max = (WhiteBalance.MAX_K - WhiteBalance.MIN_K) / 100
    kelvinBar.progress = (pro.kelvin - WhiteBalance.MIN_K) / 100
    kelvinBar.setOnSeekBarChangeListener(onSeek {
        pro.kelvin = WhiteBalance.MIN_K + kelvinBar.progress * 100
        pro.picked = null
        proPrefs().putInt("kelvin", pro.kelvin).apply()
        show()
        if (pro.kelvinOn) updateRepeating()
    })
    kelvinBar.setHelpTip("Temperatura", "Informe a temperatura da luz. Valor baixo para luz amarelada, alto para luz azulada.")
    box.addView(kelvinBar)
    label(box, "Tinta (verde ↔ magenta)")
    tintBar.max = 100
    tintBar.progress = pro.tint + 50
    tintBar.setOnSeekBarChangeListener(onSeek {
        pro.tint = tintBar.progress - 50
        proPrefs().putInt("tint", pro.tint).apply()
        show()
        if (pro.kelvinOn) updateRepeating()
    })
    tintBar.setHelpTip("Tinta", "Corrige o desvio para verde ou magenta.")
    box.addView(tintBar)
    val pick = Button(this)
    pick.displayText = "Medir cinza no centro"
    pick.setOnClickListener {
        val message = pickGray()
        if (message != null) toast(message)
        show()
    }
    pick.setHelpTip("Medir cinza no centro", "Com o Kelvin ligado, aponte o centro para um cinza ou branco para neutralizar a cor.")
    box.addView(pick)
    show()
}

/** Lê o centro do visor e ajusta os ganhos para aquela área ficar neutra. Devolve o aviso a mostrar. */
private fun MainActivity.pickGray(): String? {
    if (!pro.kelvinOn) return "Ligue o balanço em Kelvin primeiro"
    if (film.isShown && film.showLook) return "Desligue o filtro para medir o branco"
    val current = pro.sent ?: return "Aguarde a câmera e tente de novo"
    val source: android.view.TextureView = if (film.cameraAttached && film.isShown) film else texture
    if (!source.isAvailable) return "Visor indisponível"
    val small = source.getBitmap(90, 160) ?: return "Visor indisponível"
    var r = 0L; var g = 0L; var b = 0L; var n = 0
    for (y in 72 until 88) for (x in 37 until 53) {
        val c = small.getPixel(x, y)
        r += (c shr 16) and 255; g += (c shr 8) and 255; b += c and 255; n++
    }
    small.recycle()
    val gains = WhiteBalance.fromGray(current, r / (255.0 * n), g / (255.0 * n), b / (255.0 * n))
        ?: return "Aponte para um cinza ou branco sem estourar nem escurecer demais"
    pro.picked = gains
    pro.tint = 0
    updateRepeating()
    return "Branco medido. Toque de novo para refinar."
}

private fun ColorSpaceTransform.toArray() = DoubleArray(9) { getElement(it % 3, it / 3).toDouble() }

/** Temperatura, em kelvin, dos iluminantes de referência do DNG. */
private fun illuminantKelvin(code: Int) = when (code) {
    CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_STANDARD_A, 3 -> 2856.0
    CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_D50, 23 -> 5003.0
    CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_D55, 20 -> 5503.0
    CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_D75, 22 -> 7504.0
    else -> 6504.0
}

/** Aplica o Kelvin ao pedido de captura. Falso = segue o balanço normal. */
internal fun MainActivity.applyKelvin(b: CaptureRequest.Builder): Boolean {
    if (!pro.kelvinOn || !manualPost || postProfile.active || film.logLook != null) return false
    val transform = lockedTransform ?: lastTransform ?: return false
    val base = pro.picked ?: run {
        val m1 = chars.get(CameraCharacteristics.SENSOR_COLOR_TRANSFORM1)
        val first = chars.get(CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT1)
        val m2 = chars.get(CameraCharacteristics.SENSOR_COLOR_TRANSFORM2)
        val second = chars.get(CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT2)
        val fromSensor = if (m1 != null && first != null) WhiteBalance.fromSensor(
            pro.kelvin.toDouble(), m1.toArray(), illuminantKelvin(first),
            m2?.toArray(), illuminantKelvin(second?.toInt() ?: first)) else null
        fromSensor ?: pro.reference?.let { WhiteBalance.approximate(pro.kelvin.toDouble(), it) } ?: return false
    }
    val g = WhiteBalance.finish(base, pro.tint)
    pro.sent = g
    b.set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_OFF)
    b.set(CaptureRequest.COLOR_CORRECTION_MODE, CameraMetadata.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX)
    b.set(CaptureRequest.COLOR_CORRECTION_GAINS,
        RggbChannelVector(g[0].toFloat(), g[1].toFloat(), g[1].toFloat(), g[2].toFloat()))
    b.set(CaptureRequest.COLOR_CORRECTION_TRANSFORM, transform)
    return true
}

/** Atualiza a camada de monitor e reagenda o relógio dela. */
internal fun MainActivity.refreshPro() {
    ui.removeCallbacks(proTick)
    proTick.run()
}

/** Chamado uma vez por quadro analisado, já fora da thread principal. */
internal fun MainActivity.proImages(lum: IntArray, w: Int, h: Int): Pair<Bitmap?, Bitmap?> {
    val colors = if (pro.falseColor) Bitmap.createBitmap(
        IntArray(w * h) { Monitor.falseColor(lum[it]) }, w, h, Bitmap.Config.ARGB_8888) else null
    val wave = if (pro.waveform) Bitmap.createBitmap(
        Monitor.waveform(lum, w, h, 128, 72), 128, 72, Bitmap.Config.ARGB_8888) else null
    return colors to wave
}

internal fun MainActivity.showProImages(images: Pair<Bitmap?, Bitmap?>) {
    pro.overlay.falseColor = if (pro.falseColor && !cleanView) images.first else null
    pro.overlay.waveform = if (pro.waveform && !cleanView) images.second else null
    pro.overlay.invalidate()
}

internal fun MainActivity.proTickOnce(): Long {
    val o = pro.overlay
    o.visibility = if (cleanView) View.GONE else View.VISIBLE
    o.guide = pro.guide
    o.safeArea = pro.safeArea
    o.level = pro.level && !cleanView
    o.turned = deviceOri == 90 || deviceOri == 270
    if (!pro.falseColor) o.falseColor = null
    if (!pro.waveform) o.waveform = null
    o.info = if (pro.timeLeft && !isPhotoMode()) try {
        val free = android.os.StatFs(android.os.Environment.getExternalStorageDirectory().path).availableBytes
        val rate = if (recording && recBitrate > 0) recBitrate else bitrate
        val minutes = Monitor.minutesLeft(free, rate, AudioTools.bitrate)
        if (minutes >= 60) "≈ %dh%02d restantes".format(minutes / 60, minutes % 60) else "≈ $minutes min restantes"
    } catch (_: Exception) { "" } else ""
    o.invalidate()
    if (recording && shutterRecording && pendingClipStop == null && pro.timecode) {
        tvRecTimer.displayText = klog.timer + Monitor.timecode(SystemClock.elapsedRealtimeNanos() - recStartElapsedNs, recFps) + previewRateSuffix
        return 33L
    }
    return 1000L
}
