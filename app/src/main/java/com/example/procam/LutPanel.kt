package com.example.procam

import android.app.Activity
import android.app.AlertDialog
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.*
import android.widget.*
import kotlin.math.*

internal class LutPanel(val act:Activity) {
    val d=act.resources.displayMetrics.density
    fun dp(x:Int)=(x*d).roundToInt()
    fun background(color:Int,radius:Int=12,stroke:Int?=null)=GradientDrawable().apply {
        setColor(color); cornerRadius=dp(radius).toFloat()
        if(stroke!=null) setStroke(dp(2),stroke)
    }
    fun stack()=LinearLayout(act).apply { orientation=LinearLayout.VERTICAL }
    fun row()=LinearLayout(act).apply { gravity=Gravity.CENTER_VERTICAL }
    fun label(s:String,sp:Float=13f,color:Int=INK)=TextView(act).apply {
        displayText=s; textSize=sp; setTextColor(color); gravity=Gravity.CENTER
        includeFontPadding=false
        setPadding(dp(8),dp(5),dp(8),dp(5))
    }
    fun action(s:String,selected:Boolean=false,click:()->Unit)=label(s,13f,if(selected) INK else MUTED).apply {
        minHeight=dp(44)
        setPadding(dp(12),dp(6),dp(12),dp(6))
        typeface=Typeface.DEFAULT_BOLD
        isSelected=selected
        setBackgroundResource(R.drawable.tab_bg)
        setOnClickListener { click() }
        setHelpTip(s,"Toque para abrir ou aplicar este controle.",true)
    }
    fun rowOf(parent:LinearLayout,buttons:List<View>,focus:Int=-1) {
        val strip=row()
        for(item in buttons) strip.addView(item,LinearLayout.LayoutParams(-2,-2).apply { marginEnd=dp(5) })
        val scroll=HorizontalScrollView(act).apply {
            isHorizontalScrollBarEnabled=false
            addView(strip)
            if(focus in buttons.indices) post { scrollTo((buttons[focus].left-width/3).coerceAtLeast(0),0) }
        }
        parent.addView(scroll,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(4); bottomMargin=dp(4) })
    }
    fun colors(parent:LinearLayout,selected:Int,recipe:LutRecipe,choose:(Int)->Unit) {
        val strip=row()
        for(i in LutTools.names.indices) {
            val edited=LutTools.bands[i].any { it.key in recipe.values }
            val view=label(if(edited) "•" else "",20f,INK).apply {
                displayDescription=LutTools.names[i]
                setHelpTip(LutTools.names[i],"Ajustar esta faixa de cor.",true)
                gravity=Gravity.CENTER
                setPadding(0,0,0,0)
                isSelected=i==selected
                background=background(LutTools.swatches[i] or -0x1000000,22,if(isSelected) INK else null)
                setOnClickListener { choose(i) }
            }
            strip.addView(view,LinearLayout.LayoutParams(dp(36),dp(36)).apply { marginEnd=dp(7) })
        }
        parent.addView(HorizontalScrollView(act).apply {
            isHorizontalScrollBarEnabled=false; addView(strip)
            post { scrollTo((strip.getChildAt(selected).left-width/2).coerceAtLeast(0),0) }
        },LinearLayout.LayoutParams(-1,dp(40)))
    }

    fun number(dial:Dial,value:Int,apply:(Int)->Unit) {
        val input=EditText(act).apply {
            inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(dial.number(value))
            selectAll()
            isSingleLine=true
        }
        val prompt=AlertDialog.Builder(act).setUiTitle(dial.title)
            .setUiMessage(dial.display(dial.low)+"  a  "+dial.display(dial.high)).setView(input)
            .setUiNegativeButton("Cancelar",null).setUiNeutralButton("Zerar"){ _,_->apply(dial.initial) }
            .setUiPositiveButton("Aplicar",null).create()
        prompt.setOnShowListener {
            prompt.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val parsed=input.text.toString().trim().replace(',','.').toFloatOrNull()
                if(parsed==null || !parsed.isFinite() || parsed*dial.scale !in dial.low.toFloat()..dial.high.toFloat())
                    input.displayError="Valor fora da faixa"
                else { apply((parsed*dial.scale).roundToInt()); prompt.dismiss() }
            }
        }
        prompt.show()
    }
    fun palette(dial:Dial,channel:Int,point:Int):IntArray {
        val k=dial.key
        val c=when {
            k.startsWith("point") && point>=0 -> {
                val h=FloatArray(3)
                LutColor.lab(point,h)
                h[2]
            }
            else -> LutTools.hues[channel].toFloat()
        }
        val hue=Regex("h[0-7]([hsl])").matches(k) || k.startsWith("point")
        return when {
            k=="temp" -> intArrayOf(0xff549ffd.toInt(),PALE,0xffffad42.toInt())
            k=="tint" -> intArrayOf(0xff56c174.toInt(),PALE,0xffe878d6.toInt())
            k=="hue" || dial.high==3599 -> IntArray(37){ LutColor.swatch(it*10f) }
            hue && k.endsWith("h") -> IntArray(9){ LutColor.swatch(c+(it-4)*(if(k.startsWith("point")) 15f else 7.5f)) }
            hue && k.endsWith("s") -> intArrayOf(0xff999999.toInt(),LutColor.swatch(c,.72f,.22f))
            hue && k.endsWith("l") -> intArrayOf(0xff202326.toInt(),LutColor.swatch(c),PALE)
            k=="sat" || k=="vib" -> intArrayOf(0xff999999.toInt(),0xffe8ba68.toInt(),0xfffc6a52.toInt())
            else -> intArrayOf(0xffb2c9db.toInt(),0xff728ca5.toInt(),EDITOR_BLUE)
        }
    }
}
