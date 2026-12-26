package com.example.procam

import android.view.View
import android.widget.*

internal class RetinalPanel(private val a:MainActivity,private val changed:(RetinalTuning)->Unit) {
    val panel=LinearLayout(a).apply { orientation=LinearLayout.VERTICAL;setPadding(24,12,24,18) }
    private val prefs=a.getSharedPreferences("retinal-v2",0)
    private val names=listOf("Natural","Cinema","Expressivo")
    private val defaults=listOf(RetinalTuning(0,100,3,8,70),RetinalTuning(),RetinalTuning(2,100,25,30,70))
    private val labels=listOf("Intensidade","Contraste perceptual","Ganho de cor","Proteção de pele")
    private val limits=intArrayOf(100,35,45,100)
    private val values=IntArray(4)
    private val bars=mutableListOf<SeekBar>()
    private val captions=mutableListOf<TextView>()
    private var mode=prefs.getInt("style",1).coerceIn(0,2)
    private var comparison=0
    private fun key(i:Int)="$mode/$i"
    private fun button(text:String, parent:LinearLayout,action:()->Unit):Button {
        val b=Button(a).apply {
            this.displayText=text
            isAllCaps=false
            backgroundTintList=null
            setBackgroundResource(R.drawable.tab_bg)
            setTextColor(a.getColor(R.color.ice_ink))
            isSaveEnabled=false
            textSize=13f
            setOnClickListener { if (!a.recording) action() }
        }
        parent.addView(b,LinearLayout.LayoutParams(0,-2,1f))
        return b
    }
    private fun row()=LinearLayout(a).also { panel.addView(it,-1,-2) }
    private val styles=row()
    private val buttons=names.mapIndexed { index,name -> button(name,styles) {
        mode=index
        prefs.edit().putInt("style",index).apply()
        load()
        changed(snapshot())
    } }
    private val tools=row()
    private val split=button("Comparar",tools) { compare(1) }
    private val demo=button("Diagnóstico",tools) { compare(2) }
    private fun compare(target:Int) {
        comparison=if(comparison==target) 0 else target
        split.displayText=if(comparison==1) "Sair da divisão" else "Comparar"
        demo.displayText=if(comparison==2) "Sair do teste" else "Diagnóstico"
        changed(snapshot())
    }
    init {
        button("Restaurar",tools) {
            val edit=prefs.edit()
            for(i in values.indices) edit.remove(key(i))
            edit.apply()
            load()
            compare(0)
        }
        panel.addView(TextView(a).apply {
            displayText="Comparar divide o visor. Diagnóstico deixa a imagem magenta. Ambos ficam fora das fotos e dos vídeos. A proteção reduz alterações em tons próximos à pele."
            setTextColor(a.getColor(R.color.text_primary))
        },-1,-2)
        for(i in values.indices) {
            captions+=TextView(a).also { it.setTextColor(a.getColor(R.color.text_primary)); panel.addView(it,-1,-2) }
            bars+=SeekBar(a).apply {
                max=limits[i]
                isSaveEnabled=false
                minimumHeight=(44*resources.displayMetrics.density).toInt()
                panel.addView(this,-1,-2)
                setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
                    override fun onStartTrackingTouch(b:SeekBar) {}
                    override fun onStopTrackingTouch(b:SeekBar) { prefs.edit().putInt(key(i),values[i]).apply() }
                    override fun onProgressChanged(b:SeekBar,v:Int,user:Boolean) {
                        if(!user || a.recording) return
                        values[i]=v
                        caption(i)
                        changed(snapshot())
                    }
                })
            }
        }
        load()
    }
    private fun caption(i:Int) { captions[i].displayText=labels[i]+" · "+values[i]+"%" }
    private fun load() {
        val t=defaults[mode]
        val base=intArrayOf(t.intensity,t.contrast,t.color,t.skin)
        for(i in values.indices) {
            values[i]=prefs.getInt(key(i),base[i]).coerceIn(0,limits[i])
            bars[i].progress=values[i]
            caption(i)
        }
        buttons.forEachIndexed { i,b -> b.alpha=if(i==mode) 1f else .65f; b.isSelected=i==mode }
    }
    fun snapshot()=RetinalTuning(mode,values[0],values[1],values[2],values[3],comparison)
    fun show(visible:Boolean) {
        panel.visibility=if(visible) View.VISIBLE else View.GONE
        if (!visible && comparison!=0) compare(0)
    }
    fun report()=names[mode]+" · "+labels.indices.joinToString(" · ") { labels[it]+" "+values[it]+"%" }
}
