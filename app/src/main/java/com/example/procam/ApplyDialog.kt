package com.example.procam

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.view.Gravity
import android.view.Window
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView

/**
 * Controles de "como a LUT é aplicada" (sombras, meios-tons, realces, saturação, detalhe, pele). Cada mudança só atualiza uniforms
 * do shader (sem recompilar a tabela 3D), então o visor responde na hora, inclusive em aparelho de entrada.
 */
internal class ApplyDialog(
    private val act: Activity,
    private val onChange: (ApplyRecipe) -> Unit,
    private val onSave: (ApplyRecipe) -> Unit
) {
    private var dialog: Dialog? = null
    private fun dp(v: Int) = (v * act.resources.displayMetrics.density).toInt()

    fun show(title: String, initial: ApplyRecipe) {
        if (dialog != null) return
        var cur = initial
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(act.getColor(R.color.ice_paper))
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        fun label(t: String) = TextView(act).apply { displayText = t; setTextColor(act.getColor(R.color.ice_ink)); textSize = 13f }
        box.addView(label("Aplicação  •  $title").apply { textSize = 15f; setPadding(0, 0, 0, dp(6)) })

        val sliders = ArrayList<() -> Unit>()
        // [max]: 150 para as zonas (pode passar do efeito original), 100 para os demais; [scale]: valor do receptor = progresso / 100
        fun row(name: String, top: Int, get: () -> Float, set: (Float) -> Unit) {
            val value = TextView(act).apply { setTextColor(act.getColor(R.color.accent)); textSize = 12f; gravity = Gravity.END; minWidth = dp(44) }
            val bar = SeekBar(act).apply { setMax(top) }
            fun sync() { bar.progress = (get() * 100f).toInt(); value.displayText = "${bar.progress}%" }
            sync(); sliders.add { sync() }
            bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                    value.displayText = "$p%"
                    if (fromUser) { set(p / 100f); onChange(cur) }
                }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) { onChange(cur) }
            })
            box.addView(label(name))
            box.addView(LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                addView(bar, LinearLayout.LayoutParams(0, -2, 1f)); addView(value)
            })
        }
        row("Sombras", 150, { cur.shadows }) { cur = cur.copy(shadows = it) }
        row("Meios-tons", 150, { cur.mids }) { cur = cur.copy(mids = it) }
        row("Realces", 150, { cur.highs }) { cur = cur.copy(highs = it) }
        row("Saturação do look", 150, { cur.saturation }) { cur = cur.copy(saturation = it) }
        row("Detalhe", 100, { cur.detail }) { cur = cur.copy(detail = it) }
        val skin = Switch(act).apply {
            displayText = "Proteger pele"; setTextColor(act.getColor(R.color.ice_ink)); isChecked = cur.skin > 0.001f
            setOnCheckedChangeListener { _, on -> cur = cur.copy(skin = if (on) 0.8f else 0f); onChange(cur) }
        }
        box.addView(skin, LinearLayout.LayoutParams(-1, -2).also { it.topMargin = dp(8) })

        val buttons = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, 0) }
        buttons.addView(Button(act).apply {
            displayText = "Como a LUT veio"
            setOnClickListener { cur = ApplyRecipe.NEUTRAL; sliders.forEach { it() }; skin.isChecked = false; onChange(cur) }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        buttons.addView(Button(act).apply {
            displayText = "Salvar predefinição"
            setOnClickListener { onSave(cur) }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        box.addView(buttons)

        val d = Dialog(act)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        d.setContentView(ScrollView(act).apply { addView(box) })
        d.setOnDismissListener { dialog = null }
        dialog = d
        d.show()
        d.window?.apply {
            setGravity(Gravity.BOTTOM)
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND) // o visor continua visível para julgar o efeito
            setLayout(-1, (act.resources.displayMetrics.heightPixels * .52f).toInt())
        }
    }

    fun dismiss() { dialog?.dismiss(); dialog = null }
}
