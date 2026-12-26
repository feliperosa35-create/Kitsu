package com.example.procam

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.widget.AppCompatSeekBar

/** Compact viewfinder controls. The activity supplies and applies the camera values. */
class CameraSettingsPanel(context: Context, attrs: AttributeSet) : LinearLayout(context, attrs) {
    private val ink = context.getColor(R.color.ice_ink)
    private val chipColors = context.getColorStateList(R.color.camera_button_ink)
    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()

    fun chip(
        label: String,
        selected: Boolean = false,
        enabled: Boolean = true,
        opensControls: Boolean = false,
        helpId: Int = View.NO_ID,
        action: () -> Unit
    ): TextView =
        TextView(context).apply {
            displayText = label
            gravity = Gravity.CENTER
            textSize = 13f
            minHeight = dp(44)
            setPadding(dp(8), 0, dp(8), 0)
            setTextColor(chipColors)
            setBackgroundResource(R.drawable.camera_segment)
            isSelected = selected
            isEnabled = enabled
            alpha = if (enabled) 1f else 0.5f
            if (helpId != View.NO_ID) HelpTexts.attachControl(this, helpId, opensControls)
            else HelpTexts.floating(label)?.let { setHelpTip(it.title, it.body, opensControls || it.opensControls) }
            setOnClickListener { action() }
        }

    fun note(message: String): TextView {
        val messageView = TextView(context).apply {
            displayText = message
            setPadding(0, dp(8), 0, dp(5))
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(ink)
        }
        addView(messageView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        return messageView
    }

    fun actions(vararg buttons: TextView) {
        val row = LinearLayout(context).apply { gravity = Gravity.CENTER }
        buttons.forEach {
            row.addView(it, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(2)
                marginEnd = dp(2)
            })
        }
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    fun ruler(
        label: String,
        maximum: Int,
        position: Int,
        format: (Int) -> String,
        enabled: Boolean = true,
        showLimits: Boolean = true,
        update: (Int) -> Unit
    ) {
        val value = TextView(context).apply {
            displayText = format(position.coerceIn(0, maximum))
            gravity = Gravity.CENTER
            textSize = 14f
            typeface = Typeface.MONOSPACE
            setTextColor(ink)
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val bar = object : AppCompatSeekBar(context) {
            private val marks = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = context.getColor(R.color.ice_rule)
                strokeWidth = dp(1).toFloat()
            }

            override fun onDraw(canvas: Canvas) {
                val center = height / 2f
                val trackWidth = width - paddingLeft - paddingRight
                for (mark in 0..16) {
                    val x = paddingLeft + trackWidth * mark / 16f
                    val length = dp(if (mark % 4 == 0) 8 else 4)
                    canvas.drawLine(x, center + dp(7), x, center + dp(7) + length, marks)
                }
                super.onDraw(canvas)
            }
        }.apply {
            max = maximum
            progress = position
            isEnabled = enabled && maximum > 0
            displayDescription = label
            HelpTexts.floating(label)?.let { setHelpTip(it.title, it.body) }
            androidx.core.view.ViewCompat.setStateDescription(this, value.text)
            thumbTintList = ColorStateList.valueOf(ink)
            progressTintList = ColorStateList.valueOf(context.getColor(R.color.accent))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    update(progress)
                    value.displayText = format(progress)
                    androidx.core.view.ViewCompat.setStateDescription(bar, value.text)
                }
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
            })
        }
        addView(bar, LayoutParams(LayoutParams.MATCH_PARENT, dp(44)))
        val labels = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        fun limit(text: String, alignment: Int) = TextView(context).apply {
            this.displayText = text
            textSize = 10f
            setTextColor(context.getColor(R.color.ice_note))
            gravity = alignment
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        if (showLimits && maximum > 0) {
            labels.addView(limit(format(0), Gravity.START), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        }
        labels.addView(value, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1.5f))
        if (showLimits && maximum > 0) {
            labels.addView(limit(format(maximum), Gravity.END), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        }
        addView(labels, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }
}


/** Leaves space above long lists to see the framing and dismiss by tapping the preview. */
class QuickSettingsScroll(context: Context, attrs: AttributeSet) : android.widget.ScrollView(context, attrs) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val available = MeasureSpec.getSize(heightMeasureSpec)
        val limit = (resources.displayMetrics.heightPixels * 0.41f).toInt()
        val height = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED)
            limit else minOf(available, limit)
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(height, MeasureSpec.AT_MOST))
    }
}
