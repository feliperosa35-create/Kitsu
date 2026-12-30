package com.example.procam

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.*
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import kotlin.math.*

internal class LutEditor(private val act:Activity,private val film:FilmView,private val onChange:()->Unit) {
    companion object { val DOC_CODES=7302..7304 }
    private val prefs=act.getSharedPreferences("meulut2",Context.MODE_PRIVATE)
    private var state=prefs.getString("recipe",null)?.let { runCatching { LutRecipe.decode(it) }.getOrNull() }
        ?: LutRecipe.migrate(prefs.all)
    var active=prefs.getBoolean("active",false)
        set(v) { field=v; prefs.edit().putBoolean("active",v).apply() }
    private val preview=LutRender(onChange).also { it.economy=prefs.getBoolean("lightPreview",false) }
    private val files=LutStorage(act) { apply(it) }
    private val ui=LutPanel(act)
    private val main=Handler(Looper.getMainLooper())
    private var attached=false
    private var tab=0
    private var band=0
    private var curve=0
    private var zone=0
    private var scope=0
    private val selected=IntArray(LutTools.tabs.size)
    private val past=ArrayDeque<LutRecipe>()
    private val future=ArrayDeque<LutRecipe>()
    private var before:LutRecipe?=null
    private var panel:LinearLayout?=null
    val opened get() = panel != null
    private var buttons:LinearLayout?=null
    private var box:LinearLayout?=null
    private var scroll:ScrollView?=null
    private var sampling:Dialog?=null
    private var visit=0
    private var undo:TextView?=null
    private var redo:TextView?=null
    private var back:OnBackPressedCallback?=null
    private var closing=false
    private var currentDial:Dial?=null
    private var valueView:TextView?=null
    private var slider:ColorSlider?=null
    private var wheel:ColorWheel?=null
    private val t get()=LutTools
    val lut get()=preview.lut
    fun pendingRecipe()=preview.pending()
    fun ensureReady() {
        if(!attached || preview.finalSize!=film.lutEdge) {
            attached=true
            preview.finalSize=film.lutEdge
            preview.request(state,true)
        }
    }
    fun stock():FilmStock {
        fun v(key:String)=LutColor.response(state.unit(key))
        return FilmStock("Meu LUT","",Color.WHITE,grain=v("grain"),grainSize=state.unit("size"),
            chroma=.2f, glow=v("glow")*.6f,hal=v("hal")*.75f,vig=v("vig")*.9f,
            sharp=v("sharp"),texture=v("texture"),clarity=v("clarity"))
    }
    private fun begin() { if(before==null) before=state }
    private fun edit(next:LutRecipe) {
        if(next==state) return
        begin()
        val spatialOnly=next.colorOnly()==state.colorOnly()
        state=next
        if(spatialOnly) onChange() else preview.request(state,film.encoderAttached)
        updateValue()
    }
    private fun finish() {
        val old=before ?: return
        before=null
        if(old!=state) {
            past.addLast(old)
            if(past.size>40) past.removeFirst()
            future.clear()
        }
        saveAndUpdate()
    }
    private fun apply(next:LutRecipe) {
        finish()
        if(!active) active=true
        begin()
        state=next
        finish()
        fill()
    }
    private fun history(restore:Boolean) {
        finish()
        val from=if(restore) future else past
        val to=if(restore) past else future
        if(from.isEmpty()) return
        to.addLast(state)
        state=from.removeLast()
        saveAndUpdate()
        fill()
    }
    private fun saveAndUpdate() {
        prefs.edit().putString("recipe",state.encode()).apply()
        preview.request(state,true)
        onChange()
        historyButtons()
    }
    private fun historyButtons() {
        undo?.apply { isEnabled=past.isNotEmpty(); alpha=if(isEnabled) 1f else .4f }
        redo?.apply { isEnabled=future.isNotEmpty(); alpha=if(isEnabled) 1f else .4f }
    }
    private fun msg(text:String) = localizedToast(act,text,Toast.LENGTH_SHORT).show()
    private fun reset() {
        AlertDialog.Builder(act).setUiTitle("Zerar o Meu LUT?")
            .setUiMessage("Seus presets continuam salvos. Você pode desfazer esta alteração.")
            .setUiNegativeButton("Cancelar",null).setUiPositiveButton("Zerar"){_,_->apply(LutRecipe())}.show()
    }
    @SuppressLint("ClickableViewAccessibility")
    fun open() {
        if(panel!=null) return
        active=true
        film.editorFps=preview.editorFps
        ensureReady()
        val root=ui.stack().apply {
            background=ui.background(act.getColor(R.color.ice_sheet),0)
            isClickable=true
            setPadding(ui.dp(10),ui.dp(5),ui.dp(10),ui.dp(9))
            elevation=ui.dp(24).toFloat()
        }
        panel=root
        val header=ui.row()
        fun top(text:String,access:String,action:()->Unit):TextView {
            val b=ui.label(text,14f).apply {
                displayDescription=access
                minHeight=ui.dp(42)
                setOnClickListener { action() }
                setHelpTip(access,access,true)
            }
            header.addView(b,LinearLayout.LayoutParams(0,-2,if(text.length>2) 1.65f else 1f))
            return b
        }
        undo=top("↶","Desfazer"){history(false)}
        redo=top("↷","Refazer"){history(true)}
        historyButtons()
        if((film.params?.intensity ?: 1f)<.01f) {
            msg("A intensidade do filme está zerada. Aumente a intensidade em Filme para ver a edição.")
        }
        top("Zerar","Restaurar todos os ajustes"){reset()}
        top("Antes","Segure para ver o original"){}.apply {
            background=ui.background(0xffd4e3ef.toInt())
            setOnTouchListener { v,e ->
                when(e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { film.compareOriginal=true; v.alpha=.55f }
                    MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL -> { film.compareOriginal=false; v.alpha=1f }
                }
                true
            }
        }
        top("Pronto","Salvar e fechar o editor"){ close() }.setTextColor(EDITOR_BLUE)
        root.addView(header)
        buttons=ui.stack().also { root.addView(it) }
        box=ui.stack()
        scroll=ScrollView(act).apply { addView(box); isVerticalScrollBarEnabled=true }
        root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        val height=act.window.decorView.height.takeIf { it>0 } ?: act.resources.displayMetrics.heightPixels
        val size=min(ui.dp(350),(height*.62f).roundToInt()).coerceAtLeast(min(ui.dp(240),height))
        act.addContentView(root,FrameLayout.LayoutParams(-1,size,Gravity.BOTTOM))
        root.setOnApplyWindowInsetsListener { v,insets ->
            @Suppress("DEPRECATION")
            v.setPadding(ui.dp(10),ui.dp(5),ui.dp(10),max(ui.dp(9),insets.systemWindowInsetBottom))
            insets
        }
        root.requestApplyInsets()
        back=object:OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { close() }
        }.also { (act as? AppCompatActivity)?.onBackPressedDispatcher?.addCallback(it) }
        fill()
        onChange()
    }
    fun close() {
        if(panel==null || closing) return
        closing=true
        film.editorFps=0
        film.compareOriginal=false
        stopSampling()
        finish()
        back?.remove(); back=null
        panel?.let { (it.parent as? ViewGroup)?.removeView(it) }
        panel=null; buttons=null; box=null; scroll=null; undo=null; redo=null
        wheel=null; valueView=null; slider=null
        closing=false
    }
    fun release() { close(); preview.release(); files.close() }
    fun document(code:Int,uri:Uri?)=files.result(code,uri)

    private fun stopSampling() {
        visit++
        main.removeCallbacksAndMessages(null)
        film.cancelSample()
        sampling?.dismiss()
        sampling=null
    }
    private fun note(parent:LinearLayout,s:String) {
        parent.addView(ui.label(s,12f,MUTED),LinearLayout.LayoutParams(-1,-2))
    }
    private fun choose(parent:LinearLayout,labels:List<String>,i:Int,select:(Int)->Unit) {
        ui.rowOf(parent,labels.mapIndexed { k,title->ui.action(title,k==i) { select(k); fill() } },i)
    }
    private fun fill() {
        val parent=box ?: return
        stopSampling()
        buttons?.let { bar->
            bar.removeAllViews()
            choose(bar,t.tabs,tab) { tab=it }
        }
        slider=null; valueView=null; currentDial=null; wheel=null
        parent.removeAllViews()
        scroll?.scrollTo(0,0)
        when(tab) {
            0->dials(parent,t.light)
            1->dials(parent,t.color)
            2->{
                ui.colors(parent,band,state) { band=it; fill() }
                dials(parent,t.bands[band],t.names[band]+" · ")
            }
            3->{
                val picked=state["picked"]
                val swatch=ui.action(if(picked<0) "Conta-gotas" else "#%06X".format(picked),true) { pick() }
                if(picked>=0) swatch.background=ui.background(0xff232326.toInt(),12,picked or -0x1000000)
                if(picked>=0) swatch.setTextColor(PALE)
                ui.rowOf(parent,listOf(swatch,ui.action("Ver seleção") { pick(true) },
                    ui.action("Limpar") {
                        var result=state.set("picked",-1)
                        for(d in t.point) result=result.set(d.key,d.initial)
                        apply(result)
                    }))
                if(picked>=0) dials(parent,t.point)
                else note(parent,"Toque no conta-gotas para escolher uma cor no visor. A seleção vale para toda a imagem.")
            }
            4->{
                choose(parent,t.curves,curve) { curve=it }
                val index=curve
                val pad=CurvePad(act,index,state.points(index),::begin,
                    { points->edit(state.curve(index,points)) },::finish)
                parent.addView(pad,LinearLayout.LayoutParams(-1,ui.dp(160)))
                ui.rowOf(parent,listOf(ui.action("Zerar curva"){apply(state.curve(index,t.defaults(index)))},
                    ui.label("Toque para criar · duplo toque para remover",12f,MUTED)))
            }
            5->{
                choose(parent,t.zones,zone) {zone=it}
                val controls=t.wheels[zone]
                val h=controls[0].key; val a=controls[1].key
                val content=ui.row()
                wheel=ColorWheel(act,state[h],state[a],::begin,{ hue,amount->
                    edit(state.set(h,hue).set(a,amount))
                },::finish)
                content.addView(wheel,LinearLayout.LayoutParams(ui.dp(132),ui.dp(142)))
                val side=ui.stack()
                content.addView(side,LinearLayout.LayoutParams(0,-2,1f))
                parent.addView(content)
                dials(side,controls)
                note(parent,"A distância ao centro controla a força. Equilíbrio e transição afetam as três zonas.")
            }
            6->dials(parent,t.details)
            7->dials(parent,t.effects)
            8->showScope(parent)
            else->{
                ui.rowOf(parent,listOf(ui.action("Salvar preset",true){files.saveNamed(state)},
                    ui.action("Meus presets"){files.choose()}))
                ui.rowOf(parent,listOf(ui.action("Importar .kitsu"){files.pick(7302,state)},
                    ui.action("Exportar .kitsu"){files.pick(7303,state)}))
                ui.rowOf(parent,listOf(ui.action("Exportar .cube"){files.pick(7304,state)}))
                note(parent,"O .kitsu guarda os ajustes do Meu LUT. A LUT .cube leva a cor sRGB em intensidade total. Detalhes, grão, vinheta e halos ficam no preset.")
            }
        }
    }
    private fun updateValue() {
        val d=currentDial ?: return
        val value=state[d.key]
        valueView?.displayText=d.display(value)
        slider?.let {
            it.progress=value-d.low
            it.displayDescription=d.title+" "+d.display(value)
        }
        wheel?.let {
            val controls=t.wheels[zone]
            it.hue=state[controls[0].key]
            it.power=state[controls[1].key]
            it.invalidate()
        }
    }
    private fun dials(parent:LinearLayout,controls:List<Dial>,prefix:String="") {
        val index=selected[tab].coerceIn(controls.indices)
        val dial=controls[index]
        currentDial=dial
        choose(parent,controls.map { if(it.key in state.values) it.title+" •" else it.title },index) {selected[tab]=it}
        val row=ui.row()
        val title=ui.label(prefix+dial.title,13f,MUTED).apply {
            gravity=Gravity.START or Gravity.CENTER_VERTICAL
            setOnClickListener { apply(state.set(dial.key,dial.initial)) }
            setHelpTip(dial.title,"Toque no nome para restaurar somente este controle.")
        }
        row.addView(title,LinearLayout.LayoutParams(0,-2,1f))
        valueView=ui.action(dial.display(state[dial.key])) {
            ui.number(dial,state[dial.key]) { apply(state.set(dial.key,it)) }
        }.apply { setTextColor(EDITOR_BLUE) }
        row.addView(valueView)
        parent.addView(row)
        slider=ColorSlider(act,dial,state[dial.key],ui.palette(dial,band,state["picked"]),
            ::begin,{ value->edit(state.set(dial.key,value)) },::finish)
        parent.addView(slider,LinearLayout.LayoutParams(-1,ui.dp(48)))
        if(tab!=5) note(parent,when(dial.key) {
            "skin"->"Reduz a vibração nas cores próximas à pele. Também pode atingir objetos de cor parecida."
            "pivot"->"Define o ponto da escala de luz em torno do qual o contraste muda."
            "size"->"Ajuste o grão para ver a diferença de tamanho."
            "range","chroma","lightness","feather"->"Ver seleção mostra em laranja a área afetada."
            else->"Segure para ajuste fino · Toque duplo para zerar · Toque no valor para digitar"
        })
    }
    private fun showScope(parent:LinearLayout) {
        choose(parent,listOf("Histograma RGB","Forma de onda","Vetorscópio"),scope) { scope=it }
        val plot=LutScope(act,scope)
        parent.addView(plot,LinearLayout.LayoutParams(-1,ui.dp(143)))
        ui.rowOf(parent,listOf(
            ui.action("Automática",!preview.economy){ setEconomy(false) },
            ui.action("Leve",preview.economy){ setEconomy(true) },
            ui.label("Arraste ${preview.size}³  ·  Final ${film.lutEdge}³",12f,MUTED)))
        note(parent,"Amostra SDR do visor. O modo leve limita o visor durante a edição. A gravação mantém a taxa escolhida.")
        val token=visit
        val refresh=object:Runnable {
            override fun run() {
                if(token!=visit || !plot.isAttachedToWindow || act.isDestroyed) return
                if(film.isAvailable && !film.encoderAttached && film.isShown) {
                    film.sampleFrame(false,preview.scopeSize) { frame ->
                        if(token==visit && plot.isAttachedToWindow) plot.update(frame) else frame.recycle()
                    }
                }
                main.postDelayed(this,preview.scopePeriod)
            }
        }
        main.postDelayed(refresh,100L)
    }

    private fun setEconomy(enabled:Boolean) {
        preview.economy=enabled
        prefs.edit().putBoolean("lightPreview",enabled).apply()
        film.editorFps=preview.editorFps
        fill()
    }

    private fun pick(masked:Boolean=false) {
        if(!film.isAvailable || film.encoderAttached) {
            msg("Abra o visor antes de selecionar a cor.")
            return
        }
        if(masked && state["picked"]<0) {
            msg("Escolha uma cor primeiro.")
            return
        }
        stopSampling()
        val token=visit
        val timeLimit=Runnable {
            if(visit==token) {
                film.cancelSample()
                visit++
                msg("O visor não enviou a amostra. Tente novamente.")
            }
        }
        main.postDelayed(timeLimit,2200)
        val frozen=state
        val selectedDial=currentDial?.takeIf { it.key in listOf("pointh","points","pointl") } ?: t.point[1]
        film.sampleFrame(true,preview.sampleSize) { frame ->
            if(token!=visit || panel==null || act.isDestroyed || act.isFinishing) {
                frame.recycle()
                return@sampleFrame
            }
            main.removeCallbacks(timeLimit)
            val dialog=Dialog(act,android.R.style.Theme_Material_NoActionBar)
            sampling=dialog
            val list=ui.stack().apply {
                setBackgroundColor(act.getColor(R.color.ice_paper))
                setPadding(ui.dp(12),ui.dp(27),ui.dp(12),ui.dp(24))
            }
            note(list,"Toque na amostra para selecionar. Arraste para cima ou para baixo para ajustar "+selectedDial.title.lowercase()+".")
            val value=ui.label("",15f,EDITOR_BLUE)
            fun update(s:LutRecipe) {
                value.displayText=if(s["picked"]<0) "Selecione uma cor" else
                    "#%06X".format(s["picked"])+"   ·   "+selectedDial.title+"  "+selectedDial.display(s[selectedDial.key])
            }
            lateinit var image:TargetImage
            var busy=false
            var displayed:LutRecipe?=null
            fun paintSelection(s:LutRecipe) {
                update(s)
                if(busy || displayed==s || token!=visit) return
                busy=true
                preview.sample(s,image.pixels) { colors->
                    busy=false
                    if(dialog.isShowing && token==visit) {
                        displayed=s
                        image.update(colors)
                        if(s!=image.result()) main.postDelayed({ paintSelection(image.result()) },32L)
                    }
                }
            }
            image=TargetImage(act,frame,frozen,selectedDial,::paintSelection)
            update(frozen)
            if(masked) image.toggle()
            list.addView(image,LinearLayout.LayoutParams(-1,0,1f))
            list.addView(value)
            ui.rowOf(list,listOf(ui.action("Cancelar"){dialog.dismiss()},
                ui.action("Máscara"){image.toggle()},
                ui.action("Aplicar",true) {
                    val picked=image.result()
                    if(picked["picked"]>=0) {
                        dialog.dismiss()
                        apply(picked)
                    } else msg("Toque em uma cor da imagem.")
                }))
            dialog.setContentView(list)
            film.editorFps=5
            dialog.setOnDismissListener {
                if(sampling===dialog) sampling=null
                if(sampling==null) film.editorFps=if(panel==null || closing) 0 else preview.editorFps
            }
            dialog.show()
            dialog.window?.setLayout(-1,-1)
            paintSelection(frozen)
        }
    }
}
