package com.example.procam

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.*
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AlertDialog
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import java.util.concurrent.Executors
import kotlin.math.*

private fun t(pt:String,en:String)=if(UiLanguage.english)en else pt
internal class TemplateMini(context:Context,private val spec:TemplateSpec):View(context){
    private val draft=TemplateDraft.new(spec)
    override fun onDraw(c:Canvas){
        val w=minOf(width.toFloat()/spec.pages,height/TEMPLATE_H)
        if(w<=0)return
        c.save();c.translate((width-w*spec.pages)/2,(height-w*TEMPLATE_H)/2)
        TemplateRender.draw(c,draft,0,spec.pages,w){null};c.restore()
    }
}
internal class TemplateCanvas(context:Context):View(context){
    var draft:TemplateDraft=TemplateDraft.new(TemplateCatalog.all.first())
    var page=0
    var selected=-1
    var overview=false
        set(v){if(field!=v){field=v;requestLayout();invalidate()}}
    var layoutMode=false
    var placing=false
    var previewOnly=false
    var bitmap:(Int)->Bitmap?={null}
    var onSelect:(Int)->Unit={}
    var onEdit:(TemplatePhoto,Boolean)->Unit={_,_->}
    var onFrame:(TemplateSlot,Boolean)->Unit={_,_->}
    var onPlace:(Float,Float)->Unit={_,_->}
    private var lastX=0f;private var lastY=0f
    private var dragging=false;private var resizing=false
    private val count get()=if(overview)draft.spec.pages else 1
    private val startPage get()=if(overview)0 else page
    private val scale get()=width.toFloat()/count
    private val detector=ScaleGestureDetector(context,object:ScaleGestureDetector.SimpleOnScaleGestureListener(){
        override fun onScale(g:ScaleGestureDetector):Boolean {
            if(selected !in draft.photos.indices || !dragging)return false
            if(layoutMode){
                val s=draft.spec.slots[selected]
                onFrame(TemplateMath.size(s,s.w*g.scaleFactor,s.h*g.scaleFactor,draft.spec.pages),false)
            }else{
                val p=draft.photos[selected]
                onEdit(p.copy(zoom=(p.zoom*g.scaleFactor).coerceIn(1f,3f)),false)
            }
            return true
        }
    })
    override fun onMeasure(w:Int,h:Int){
        val width=MeasureSpec.getSize(w)
        setMeasuredDimension(width,(width*TEMPLATE_H/count).roundToInt().coerceAtLeast(1))
    }
    override fun onDraw(c:Canvas){
        if(width<=0)return
        TemplateRender.draw(c,draft,startPage,count,scale,-1,image=bitmap)
        val p=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        if(!previewOnly && overview && count>1){
            p.color=0xff00a8bb.toInt();p.strokeWidth=1.5f
            p.pathEffect=android.graphics.DashPathEffect(floatArrayOf(8f,6f),0f)
            for(i in 1 until count)c.drawLine(i*scale,0f,i*scale,height.toFloat(),p)
            p.pathEffect=null
        }
        if(!previewOnly && layoutMode && draft.photos.isEmpty()){
            p.color=0xff45545c.toInt();p.textAlign=android.graphics.Paint.Align.CENTER
            p.textSize=14f*resources.displayMetrics.scaledDensity
            c.drawText(t("Toque em + Quadro","Tap + Frame"),width/2f,height/2f,p)
        }
        if(previewOnly)return
        val s=draft.spec.slots.getOrNull(selected) ?: return
        val r=android.graphics.RectF((s.x-startPage)*scale,s.y*scale,(s.x+s.w-startPage)*scale,(s.y+s.h)*scale)
        c.save();c.rotate(s.tilt,r.centerX(),r.centerY())
        p.color=0xff087b91.toInt();p.style=android.graphics.Paint.Style.STROKE
        p.strokeWidth=2.8f*resources.displayMetrics.density
        c.drawRoundRect(r,s.round*scale,s.round*scale,p)
        if(layoutMode){
            p.style=android.graphics.Paint.Style.FILL;p.color=0xffdaf8ff.toInt()
            val rad=7f*resources.displayMetrics.density
            c.drawCircle(r.right,r.bottom,rad,p);p.style=android.graphics.Paint.Style.STROKE;p.color=0xff087b91.toInt();p.strokeWidth=2f
            c.drawCircle(r.right,r.bottom,rad,p)
        }
        c.restore()
    }
    override fun onTouchEvent(e:MotionEvent):Boolean {
        if(width<=0||!isEnabled||previewOnly)return false
        when(e.actionMasked){
            MotionEvent.ACTION_DOWN->{
                parent.requestDisallowInterceptTouchEvent(true)
                val x=startPage+e.x/scale;val y=e.y/scale
                if(layoutMode&&placing){
                    onPlace(x,y);dragging=false;resizing=false
                }else{
                    val active=draft.spec.slots.getOrNull(selected)
                    resizing=layoutMode && active!=null && TemplateMath.knobHit(active,x,y,18f*resources.displayMetrics.density/scale)
                    val hit=if(resizing)selected else draft.spec.slots.indices.reversed().firstOrNull{TemplateMath.hit(draft.spec.slots[it],x,y)}
                    if(hit!=null)onSelect(hit)
                    dragging=hit!=null
                }
                lastX=e.x;lastY=e.y
            }
        }
        detector.onTouchEvent(e)
        when(e.actionMasked){
            MotionEvent.ACTION_MOVE->{
                if(e.pointerCount==1&&!detector.isInProgress&&dragging&&selected in draft.photos.indices){
                    val s=draft.spec.slots[selected]
                    val dx=(e.x-lastX)/scale;val dy=(e.y-lastY)/scale
                    val a=-s.tilt*PI/180
                    val x=(dx*cos(a)-dy*sin(a)).toFloat();val y=(dx*sin(a)+dy*cos(a)).toFloat()
                    if(layoutMode){
                        val next=if(resizing)TemplateMath.size(s,s.w+2*x,s.h+2*y,draft.spec.pages)
                            else TemplateMath.move(s,dx,dy,draft.spec.pages)
                        onFrame(next,false)
                    }else{
                        val b=bitmap(selected)
                        if(b!=null){
                            val p=draft.photos[selected];val crop=TemplateMath.cover(b.width,b.height,s.w,s.h,p)
                            onEdit(p.copy(x=if(crop.excessX>.00001f)(p.x+x/crop.excessX).coerceIn(-1f,1f) else 0f,
                                y=if(crop.excessY>.00001f)(p.y+y/crop.excessY).coerceIn(-1f,1f) else 0f),false)
                        }
                    }
                };lastX=e.x;lastY=e.y
            }
            MotionEvent.ACTION_POINTER_UP->dragging=false
            MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL->{
                parent.requestDisallowInterceptTouchEvent(false)
                if(selected in draft.photos.indices){
                    if(layoutMode)onFrame(draft.spec.slots[selected],true)else onEdit(draft.photos[selected],true)
                }
                resizing=false;dragging=false
                if(e.actionMasked==MotionEvent.ACTION_UP)performClick()
            }
        }
        return true
    }
    override fun performClick():Boolean {super.performClick();return true}
}
class TemplateActivity:AppCompatActivity(){
    companion object {internal const val REQUEST=6160;internal const val PICK=6161}
    private lateinit var d:TemplateDraft
    private lateinit var canvas:TemplateCanvas
    private lateinit var status:TextView
    private lateinit var title:TextView
    private lateinit var slotLabel:TextView
    private lateinit var pageRow:LinearLayout
    private lateinit var zoom:SeekBar
    private lateinit var photoGrade:TextView
    private lateinit var globalGrade:TextView
    private lateinit var paletteLabel:TextView
    private lateinit var buttons:LinearLayout
    private lateinit var layoutButtons:LinearLayout
    private lateinit var layoutTabs:LinearLayout
    private lateinit var previewButton:TextView
    private lateinit var presetTab:TextView
    private lateinit var freeTab:TextView
    private lateinit var buildTab:TextView
    private lateinit var fillTab:TextView
    private lateinit var frameLabel:TextView
    private lateinit var addFrameButton:TextView
    private var layoutMode=false;private var overview=false;private var placing=false;private var viewing=false
    private lateinit var export:TextView
    private lateinit var progress:TextView
    private var selected=-1;private var page=0
    private var busy=false;private var syncing=false
    private var pickerBulk=false;private var pickerSlot=0
    private val worker=Executors.newSingleThreadExecutor()
    @Volatile private var generation=0
    private var wanted:List<Pair<String,Int>> = emptyList()
    private val cache=LinkedHashMap<Pair<String,Int>,Bitmap>()
    private var failed=emptySet<Pair<String,Int>>()
    @Volatile private var destroyed=false
    private val ice=0xffe9f3f8.toInt()
    private val panel=0xff20252b.toInt()
    private val border=0xff3a444b.toInt()
    override fun attachBaseContext(newBase:Context){super.attachBaseContext(UiLanguage.context(newBase))}
    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        WindowCompat.setDecorFitsSystemWindows(window,false)
        window.statusBarColor=Color.TRANSPARENT;window.navigationBarColor=Color.TRANSPARENT
        val requestedId=state?.getString("draftId") ?: intent.getStringExtra("template")
        val requested=TemplateCatalog.find(requestedId)
        val existing=TemplateDraftStore.load(this,requestedId)
        d=existing ?: if(requestedId==FREE_TEMPLATE)TemplateDraft.free() else TemplateDraft.new(requested ?: TemplateCatalog.all.first())
        val auto=intent.getBooleanExtra("autoNext",false)
        val pick=if(auto)intent.getIntExtra("nextSlot",-1) else -1
        selected=(state?.getInt("slot")?:if(pick>=0)pick else d.photos.indices.firstOrNull{d.photos[it].uri.isBlank()} ?: 0).let{if(d.photos.isEmpty())-1 else it.coerceIn(d.photos.indices)}
        page=(state?.getInt("page")?:d.spec.slots.getOrNull(selected)?.let{(it.x+it.w/2).toInt()}?:0).coerceIn(0,d.spec.pages-1)
        layoutMode=state?.getBoolean("layoutMode") ?: (d.isFree && !auto)
        overview=state?.getBoolean("overview") ?: false
        viewing=state?.getBoolean("viewing") ?: false
        pickerBulk=state?.getBoolean("bulk")?:false;pickerSlot=state?.getInt("pickerSlot")?:0
        build();refresh();persist()
        if(state==null && requested!=null && requested.id!=d.id)change(requested)
        else if(state==null && requestedId=="presets")chooseTemplate()
    }
    override fun onSaveInstanceState(out:Bundle){
        out.putString("draftId",d.id);out.putInt("slot",selected);out.putInt("page",page)
        out.putBoolean("layoutMode",layoutMode);out.putBoolean("overview",overview);out.putBoolean("viewing",viewing)
        out.putBoolean("bulk",pickerBulk);out.putInt("pickerSlot",pickerSlot)
        super.onSaveInstanceState(out)
    }
    private fun dp(n:Int)=(n*resources.displayMetrics.density+.5f).toInt()
    private fun bg(color:Int)=android.graphics.drawable.GradientDrawable().apply{setColor(color);cornerRadius=dp(10).toFloat();setStroke(dp(1),border)}
    private fun label(s:String,size:Float=14f)=TextView(this).apply{ text=s;textSize=size;setTextColor(ice);gravity=Gravity.CENTER_VERTICAL}
    private fun button(s:String,action:()->Unit)=label(s).apply{
        gravity=Gravity.CENTER;minHeight=dp(48);setPadding(dp(9),dp(5),dp(9),dp(5));background=bg(panel)
        isClickable=true;isFocusable=true;setOnClickListener{if(!busy)action()}
    }
    private fun row()=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
    private fun addRow(root:LinearLayout,vararg views:View){
        val r=row()
        for(v in views)r.addView(v,LinearLayout.LayoutParams(0,-2,1f).apply{setMargins(dp(3),dp(3),dp(3),dp(3))})
        root.addView(r,LinearLayout.LayoutParams(-1,-2))
    }
    private fun build(){
        val base=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setBackgroundColor(0xff12171c.toInt());setPadding(dp(10),0,dp(10),0)}
        ViewCompat.setOnApplyWindowInsetsListener(base){v,ins->
            val p=ins.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(dp(10)+p.left,p.top,dp(10)+p.right,p.bottom);ins
        }
        val top=row()
        top.addView(button(t("Voltar","Back")){finish()},LinearLayout.LayoutParams(dp(78),-2))
        title=label("",18f).apply{gravity=Gravity.CENTER;typeface=Typeface.DEFAULT_BOLD}
        top.addView(title,LinearLayout.LayoutParams(0,-2,1f))
        previewButton=button(t("Prévia","Preview")){viewing=!viewing;placing=false;refresh(false)}
        top.addView(previewButton,LinearLayout.LayoutParams(dp(78),-2))
        base.addView(top)
        presetTab=button(t("Predefinições","Presets")){chooseTemplate()}
        freeTab=button(t("Livre","Free")){switchFree()}
        addRow(base,presetTab,freeTab)
        layoutTabs=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        buildTab=button(t("Montar quadros","Arrange frames")){layoutMode=true;placing=false;viewing=false;refresh(false)}
        fillTab=button(t("Preencher fotos","Fill photos")){if(d.photos.isEmpty())message(t("Adicione pelo menos um quadro.","Add at least one frame."))else{layoutMode=false;placing=false;viewing=false;refresh(false)}}
        addRow(layoutTabs,buildTab,fillTab);base.addView(layoutTabs)
        val scroll=ScrollView(this).apply{isFillViewport=true}
        val root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        scroll.addView(root);base.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        status=label("",13f).apply{gravity=Gravity.CENTER;minHeight=dp(32)}
        root.addView(status)
        canvas=TemplateCanvas(this).apply{
            contentDescription=t("Composição. Toque para selecionar; arraste e use dois dedos para ampliar.","Composition. Tap to select; drag and pinch to zoom.")
            bitmap={i->cache[key(i)]}
            onSelect={i->selected=i;refresh(false)}
            onEdit={p,commit->if(selected in d.photos.indices){d=d.edit(selected,p);this.draft=d;invalidate();syncZoom();if(commit)persist()}}
            onFrame={s,commit->if(d.isFree&&selected in d.photos.indices){d=d.editSlot(selected,s);this.draft=d;invalidate();if(commit){persist();refresh(false)}}}
            onPlace={x,y->placeFrame(x,y)}
        }
        root.addView(canvas,LinearLayout.LayoutParams(-1,-2))
        pageRow=row();root.addView(pageRow)
        layoutButtons=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL};root.addView(layoutButtons)
        addFrameButton=button(t("+ Quadro","+ Frame")){if(d.photos.size>=TEMPLATE_MAX_SLOTS)message(t("Limite: 12 quadros","Limit: 12 frames"))else{placing=!placing;refresh(false)}}
        addRow(layoutButtons,addFrameButton,button(t("Fundo","Background")){addBackground()},button(t("Páginas","Pages")){choosePages()})
        frameLabel=label("",15f).apply{gravity=Gravity.CENTER;minHeight=dp(36)}
        addRow(layoutButtons,button("‹"){step(-1)},frameLabel,button("›"){step(1)})
        addRow(layoutButtons,button(t("Formato","Shape")){chooseShape()},button(t("Moldura","Border")){modifyFrame{it.copy(frame=when{it.frame<.005f->.014f;it.frame<.02f->.03f;else->0f})}},button(t("Girar 15°","Rotate 15°")){modifyFrame{it.copy(tilt=if(it.tilt>=165f)-180f else it.tilt+15f)}})
        addRow(layoutButtons,button(t("Para trás","Send back")){reorderLayer(false)},button(t("Para frente","Bring front")){reorderLayer(true)},button(t("Excluir quadro","Delete frame")){removeFrame()})
        addRow(layoutButtons,button(t("Paleta do fundo","Canvas palette")){d=d.copy(palette=(d.palette+1)%3);persist();refresh(false)})
        buttons=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL};root.addView(buttons)
        addRow(buttons,button(t("Adicionar fotos","Add photos")){pick(true)},button(t("Fotografar","Take photo")){capture()})
        slotLabel=label("",15f).apply{gravity=Gravity.CENTER;minHeight=dp(36)}
        addRow(buttons,button("‹"){step(-1)},slotLabel,button("›"){step(1)})
        addRow(buttons,button(t("Trocar foto","Replace photo")){pick(false)},button(t("Reordenar","Swap")){swap()},button(t("Remover","Remove")){changePhoto(TemplatePhoto())})
        addRow(buttons,button(t("Girar 90°","Rotate 90°")){val p=d.photos.getOrNull(selected) ?: return@button;changePhoto(p.copy(turns=(p.turns+1)%4,x=0f,y=0f))},
            button(t("Centralizar","Reset crop")){val p=d.photos.getOrNull(selected) ?: return@button;changePhoto(p.copy(zoom=1f,x=0f,y=0f,turns=0))})
        val zrow=row();zrow.addView(label("Zoom"),LinearLayout.LayoutParams(dp(55),-2))
        zoom=SeekBar(this).apply{max=200;setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
            override fun onProgressChanged(b:SeekBar,p:Int,user:Boolean){if(user&&!syncing&&selected in d.photos.indices){d=d.edit(selected,d.photos[selected].copy(zoom=1f+p/100f));canvas.draft=d;canvas.invalidate()}}
            override fun onStartTrackingTouch(b:SeekBar){}
            override fun onStopTrackingTouch(b:SeekBar){persist()}
        })}
        zrow.addView(zoom,LinearLayout.LayoutParams(0,dp(48),1f));buttons.addView(zrow)
        photoGrade=button(""){chooseGrade(false)};globalGrade=button(""){chooseGrade(true)}
        addRow(buttons,globalGrade,photoGrade)
        paletteLabel=button(""){d=d.copy(palette=(d.palette+1)%3);persist();refresh(false)}
        addRow(buttons,paletteLabel)
        progress=label("",13f).apply{gravity=Gravity.CENTER};root.addView(progress)
        export=button(t("Exportar","Export")){if(layoutMode){if(d.photos.isEmpty())message(t("Adicione pelo menos um quadro.","Add at least one frame."))else{layoutMode=false;placing=false;refresh(false)}}else exportDialog()}.apply{setTextColor(0xff12171c.toInt());background=bg(ice);typeface=Typeface.DEFAULT_BOLD}
        base.addView(export,LinearLayout.LayoutParams(-1,dp(52)).apply{topMargin=dp(5);bottomMargin=dp(5)})
        setContentView(base)
    }
    private fun key(i:Int)=d.photos[i].uri to d.effectiveGrade(i)
    private fun select(i:Int){if(i !in d.photos.indices)return;selected=i;val s=d.spec.slots[i]
        if(!overview)page=(s.x+s.w/2).toInt().coerceIn(0,d.spec.pages-1);refresh(false)}
    private fun step(delta:Int){if(d.photos.isNotEmpty())select(Math.floorMod(selected+delta,d.photos.size))}
    private fun syncZoom(){syncing=true;zoom.progress=(((d.photos.getOrNull(selected)?.zoom ?: 1f)-1)*100).roundToInt();syncing=false}
    private fun gradeName(g:Int)=when(g){-2->t("Da composição","Inherit");-1->t("Original","Original");else->FilmCatalog.films.getOrNull(g)?.name ?: t("Original","Original")}
    private fun tab(v:TextView,active:Boolean){v.setTextColor(if(active)0xff12171c.toInt()else ice);v.background=bg(if(active)ice else panel)}
    private fun refresh(images:Boolean=true){
        if(d.photos.isEmpty())selected=-1 else if(selected !in d.photos.indices)selected=0
        title.text=d.spec.name
        status.text=if(placing)t("Toque onde deseja colocar o quadro","Tap where the frame should go") else if(layoutMode)t("Arraste os quadros · ajuste pelo canto ou pinça","Drag frames · resize by corner or pinch") else "${d.filled()}/${d.photos.size} "+t("fotos · ","photos · ")+"${d.spec.pages} "+t("páginas","pages")
        slotLabel.text=if(selected>=0)t("Foto","Photo")+" ${selected+1} / ${d.photos.size}" else t("Sem quadros","No frames")
        frameLabel.text=if(selected>=0)t("Quadro","Frame")+" ${selected+1} / ${d.photos.size}" else t("Sem quadros","No frames")
        addFrameButton.text=if(placing)t("Cancelar","Cancel")else t("+ Quadro","+ Frame")
        tab(presetTab,!d.isFree);tab(freeTab,d.isFree);tab(buildTab,layoutMode);tab(fillTab,!layoutMode)
        layoutTabs.visibility=if(d.isFree)View.VISIBLE else View.GONE
        previewButton.text=if(viewing)t("Editar","Edit")else t("Prévia","Preview")
        layoutButtons.visibility=if(d.isFree&&layoutMode&&!viewing)View.VISIBLE else View.GONE
        buttons.visibility=if(!layoutMode&&d.photos.isNotEmpty()&&!viewing)View.VISIBLE else View.GONE
        canvas.draft=d;canvas.selected=selected;canvas.page=page;canvas.overview=overview;canvas.layoutMode=layoutMode;canvas.placing=placing;canvas.previewOnly=viewing
        canvas.requestLayout();canvas.invalidate();syncZoom()
        pageRow.removeAllViews()
        if(d.spec.pages>1)pageRow.addView(button(t("Todas","All")){overview=true;refresh(false)}.apply{tab(this,overview)},LinearLayout.LayoutParams(0,-2,1.35f).apply{setMargins(dp(2),dp(4),dp(2),dp(4))})
        for(i in 0 until d.spec.pages)pageRow.addView(button("${i+1}"){page=i;overview=false
            selected=d.spec.slots.indices.firstOrNull{TemplateMath.intersects(d.spec.slots[it],page)} ?: selected;refresh(false)
        }.apply{tab(this,!overview&&page==i)},LinearLayout.LayoutParams(0,-2,1f).apply{setMargins(dp(2),dp(4),dp(2),dp(4))})
        photoGrade.text=t("Cor da foto","Photo color")+"\n"+gradeName(d.photos.getOrNull(selected)?.grade?:-2)
        globalGrade.text=t("Cor geral","Global color")+"\n"+gradeName(d.grade)
        paletteLabel.text=t("Paleta","Palette")+" ${d.palette+1}/3"
        export.text=if(layoutMode)t("Preencher fotos","Fill photos")else t("Exportar","Export")
        if(images)loadImages()
    }
    private fun switchFree(){
        if(d.isFree)return
        if(!persist())return
        d=TemplateDraftStore.load(this,FREE_TEMPLATE) ?: TemplateDraft.free()
        selected=if(d.photos.isEmpty())-1 else 0;page=0;overview=false;layoutMode=true;placing=false;viewing=false
        persist();refresh()
    }
    private fun placeFrame(x:Float,y:Float){
        if(!layoutMode||!d.isFree||d.photos.size>=TEMPLATE_MAX_SLOTS)return
        d=d.addSlot(TemplateSlot(x-.23f,y-.23f,.46f,.46f,frame=0f))
        selected=d.photos.lastIndex;placing=false;persist();refresh()
    }
    private fun modifyFrame(f:(TemplateSlot)->TemplateSlot){
        if(!d.isFree||selected !in d.photos.indices){message(t("Selecione um quadro.","Select a frame."));return}
        d=d.editSlot(selected,f(d.freeSlots[selected]));persist();refresh(false)
    }
    private fun addBackground(){
        if(d.photos.size>=TEMPLATE_MAX_SLOTS){message(t("Limite: 12 quadros","Limit: 12 frames"));return}
        val w=d.spec.pages.toFloat()
        d=d.addSlot(TemplateSlot(0f,0f,w,TEMPLATE_H,frame=0f)).moveLayer(d.photos.size,0)
        selected=0;placing=false;persist();refresh()
    }
    private fun choosePages(){
        val choices=(1..TEMPLATE_MAX_PAGES).map{it.toString()}.toTypedArray()
        AlertDialog.Builder(this).setTitle(t("Páginas da composição","Composition pages"))
            .setSingleChoiceItems(choices,d.freePages-1){dlg,i->
                val n=i+1;dlg.dismiss()
                if(d.freeSlots.any{it.x+it.w>n+.001f}){message(t("Mova os quadros para dentro das páginas antes de reduzir.","Move frames inside the pages before reducing."));return@setSingleChoiceItems}
                d=d.withPages(n);page=page.coerceIn(0,n-1);overview=n>1;persist();refresh(false)
            }.setNegativeButton(t("Cancelar","Cancel"),null).show()
    }
    private fun chooseShape(){
        if(selected !in d.photos.indices){message(t("Selecione um quadro.","Select a frame."));return}
        val names=arrayOf("1:1","4:5","3:2","9:16",t("Página inteira","Full page"))
        val ratios=floatArrayOf(1f,.8f,1.5f,9f/16f)
        AlertDialog.Builder(this).setTitle(t("Proporção do quadro","Frame ratio")).setItems(names){_,i->
            if(i==4)modifyFrame{it.copy(x=page.toFloat(),y=0f,w=1f,h=TEMPLATE_H,tilt=0f)}
            else modifyFrame{val area=sqrt(it.w*it.h);val r=sqrt(ratios[i]);TemplateMath.size(it,area*r,area/r,d.freePages)}
        }.show()
    }
    private fun reorderLayer(front:Boolean){
        if(selected !in d.photos.indices)return
        val to=if(front)d.photos.lastIndex else 0
        d=d.moveLayer(selected,to);selected=to;persist();refresh()
    }
    private fun removeFrame(){
        if(selected !in d.photos.indices)return
        val i=selected
        fun remove(){d=d.removeSlot(i);selected=minOf(i,d.photos.lastIndex);persist();refresh()}
        if(d.photos[i].uri.isNotBlank())AlertDialog.Builder(this).setTitle(t("Excluir quadro?","Delete frame?"))
            .setMessage(t("A foto original permanece na galeria.","The original photo remains in the gallery."))
            .setNegativeButton(t("Cancelar","Cancel"),null).setPositiveButton(t("Excluir","Delete")){_,_->remove()}.show()
        else remove()
    }
    private fun persist():Boolean=try{TemplateDraftStore.save(this,d);true}catch(_:Exception){message(t("Não foi possível salvar o rascunho.","Could not save draft."));false}
    private fun message(s:String){Toast.makeText(this,s,Toast.LENGTH_LONG).show()}
    private fun changePhoto(p:TemplatePhoto){if(selected !in d.photos.indices)return;d=d.edit(selected,p);persist();refresh()}
    private fun chooseTemplate(){
        val list=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(8),dp(4),dp(8),dp(12))}
        val sc=ScrollView(this).apply{addView(list)}
        val dialog=AlertDialog.Builder(this).setTitle(t("Predefinições","Presets")).setView(sc)
            .setNegativeButton(t("Fechar","Close"),null).create()
        fun group(title:String,models:List<TemplateSpec>){
            list.addView(label(title,15f).apply{typeface=Typeface.DEFAULT_BOLD;setPadding(dp(6),dp(10),0,dp(4))})
            for(pair in models.chunked(2)){
                val r=row()
                for(spec in pair){
                    val tile=LinearLayout(this).apply{
                        orientation=LinearLayout.VERTICAL;setPadding(dp(6),dp(6),dp(6),dp(6));background=bg(panel)
                        addView(TemplateMini(this@TemplateActivity,spec),LinearLayout.LayoutParams(-1,dp(90)))
                        addView(label(spec.name,13f).apply{gravity=Gravity.CENTER;minHeight=dp(28)})
                        addView(label("${spec.slots.size} "+t("fotos","photos")+" · ${spec.pages} "+t("pág.","pages"),11f).apply{gravity=Gravity.CENTER})
                        isFocusable=true;isClickable=true;contentDescription=spec.name
                        setOnClickListener{dialog.dismiss();change(spec)}
                    }
                    r.addView(tile,LinearLayout.LayoutParams(0,-2,1f).apply{setMargins(dp(3),dp(3),dp(3),dp(3))})
                }
                if(pair.size==1)r.addView(View(this),LinearLayout.LayoutParams(0,1,1f))
                list.addView(r)
            }
        }
        group(t("Fotográficos","Photographic"),TemplateCatalog.photographic)
        group(t("Criativos","Creative"),TemplateCatalog.creative)
        dialog.show()
    }
    private fun change(s:TemplateSpec){
        if(!d.isFree&&s.id==d.id)return
        val existing=if(d.isFree)TemplateDraftStore.load(this,"preset")else d
        fun apply(){
            if(!persist())return
            d=if(existing?.id==s.id)existing else TemplateDraft.new(s)
            selected=0;page=0;overview=false;layoutMode=false;placing=false;viewing=false;persist();refresh()
        }
        if(existing!=null&&existing.id!=s.id&&existing.filled()>0)AlertDialog.Builder(this).setTitle(t("Trocar modelo?","Change layout?"))
            .setMessage(t("O rascunho da predefinição será substituído. O modo Livre e as fotos originais serão mantidos.","The preset draft will be replaced. Free layout and original photos are retained."))
            .setNegativeButton(t("Cancelar","Cancel"),null).setPositiveButton(t("Trocar","Change")){_,_->apply()}.show() else apply()
    }
    private fun swap(){
        if(selected !in d.photos.indices)return
        val choices=d.photos.indices.filter{it!=selected}
        AlertDialog.Builder(this).setTitle(t("Trocar posição com","Swap with"))
            .setItems(choices.map{t("Foto","Photo")+" ${it+1}"}.toTypedArray()){_,j->
                val i=choices[j];val a=d.photos.toMutableList();val p=a[i];a[i]=a[selected];a[selected]=p
                d=d.copy(photos=a);persist();refresh()
            }.show()
    }
    private fun chooseGrade(global:Boolean){
        if(!global&&selected !in d.photos.indices)return
        val grades=(if(global)listOf(-1)else listOf(-2,-1))+FilmCatalog.films.indices.filter{FilmCatalog.films[it].grade!=null}
        AlertDialog.Builder(this).setTitle(if(global)t("Cor geral","Global color")else t("Cor da foto","Photo color"))
            .setSingleChoiceItems(grades.map{gradeName(it)}.toTypedArray(),grades.indexOf(if(global)d.grade else d.photos[selected].grade)){dialog,i->
                d=if(global)d.copy(grade=grades[i])else d.edit(selected,d.photos[selected].copy(grade=grades[i]))
                dialog.dismiss();persist();refresh()
            }.setNegativeButton(t("Cancelar","Cancel"),null).show()
    }
    private fun pick(bulk:Boolean){
        if(selected !in d.photos.indices)return
        if(bulk&&TemplateMath.available(d,selected).isEmpty()){message(t("Todos os espaços estão preenchidos. Use Trocar foto.","All slots are filled. Use Replace photo."));return}
        pickerBulk=bulk;pickerSlot=selected
        try{startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{
            type="image/*";addCategory(Intent.CATEGORY_OPENABLE);putExtra(Intent.EXTRA_ALLOW_MULTIPLE,bulk)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        },PICK)}catch(_:Exception){message(t("Galeria indisponível.","Gallery unavailable."))}
    }
    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req:Int,result:Int,data:Intent?){
        super.onActivityResult(req,result,data)
        if(req!=PICK||result!=Activity.RESULT_OK||data==null)return
        val indices=if(pickerBulk)TemplateMath.available(d,pickerSlot)else listOf(pickerSlot).filter{it in d.photos.indices}
        val uris=mutableListOf<Uri>()
        data.clipData?.let{clip->for(i in 0 until minOf(clip.itemCount,indices.size)){clip.getItemAt(i).uri?.let{uris.add(it)}}}
        if(uris.isEmpty())data.data?.let{uris.add(it)}
        var rejected=0
        for((i,u) in indices.zip(uris)){
            if(u.scheme!="content"){rejected++;continue}
            try{contentResolver.takePersistableUriPermission(u,Intent.FLAG_GRANT_READ_URI_PERMISSION)}
            catch(_:Exception){rejected++;continue}
            d=d.createAt(i,u.toString())
        }
        if(rejected>0)message(t("Algumas fotos não permitem acesso persistente. Escolha outro provedor.","Some photos do not allow persistent access. Choose another provider."))
        persist();refresh()
    }
    private fun capture(){
        if(selected !in d.photos.indices||!persist())return
        setResult(Activity.RESULT_OK,Intent().putExtra("captureId",d.id).putExtra("captureSlot",selected));finish()
    }
    private fun loadImages(){
        val keys=d.photos.indices.map{key(it)}.filter{it.first.isNotBlank()}.distinct()
        if(keys==wanted && failed.isEmpty())return
        wanted=keys;val gen=++generation
        for(k in cache.keys.toList())if(k !in keys)cache.remove(k)?.recycle()
        val missing=keys.filter{it !in cache}
        failed=emptySet()
        if(missing.isEmpty()){progress.text="";return}
        progress.text=t("Preparando prévia…","Preparing preview…")
        worker.execute{
            if(gen!=generation||destroyed)return@execute
            val output=LinkedHashMap<Pair<String,Int>,Bitmap>()
            val errors=mutableSetOf<Pair<String,Int>>()
            for(k in missing){
                if(Thread.currentThread().isInterrupted || gen!=generation || destroyed)break
                try{output[k]=TemplateImages.decode(applicationContext,k.first,480,k.second)}
                catch(_:Exception){errors.add(k)}catch(_:OutOfMemoryError){errors.add(k);break}
            }
            runOnUiThread{
                if(destroyed||gen!=generation){output.values.forEach{it.recycle()};return@runOnUiThread}
                cache.putAll(output);failed=errors
                progress.text=if(errors.isEmpty()&&missing.all{it in cache})"" else t("Uma ou mais fotos não abriram. Troque a foto ou tente novamente.","One or more photos could not open. Replace or retry.")
                canvas.invalidate()
            }
        }
    }
    private fun exportDialog(){
        if(d.photos.isEmpty()||d.filled()!=d.photos.size){message(t("Preencha todos os espaços antes de exportar.","Fill every slot before exporting."));return}
        if(wanted.any{it !in cache}){message(t("Aguarde a prévia ou substitua as fotos que não abriram.","Wait for preview or replace photos that could not open."));loadImages();return}
        AlertDialog.Builder(this).setTitle(t("Exportar JPEG","Export JPEG"))
            .setItems(arrayOf(t("Carrossel · 1080 × 1350 por página","Carousel · 1080 × 1350 per page"),
                t("Imagem contínua · ${d.spec.pages*1080} × 1350","Continuous image · ${d.spec.pages*1080} × 1350"),
                t("Carrossel alta resolução · 2160 × 2700","High-resolution carousel · 2160 × 2700"))){_,i->performExport(i!=1,i==2)}.show()
    }
    private fun performExport(carousel:Boolean,high:Boolean){
        val snapshot=d;busy=true;export.text=t("Exportando…","Exporting…")
        canvas.isEnabled=false;buttons.alpha=.5f
        worker.execute{
            val result=runCatching{TemplateExport.save(applicationContext,snapshot,carousel,high)}
            runOnUiThread{
                if(destroyed)return@runOnUiThread
                busy=false;canvas.isEnabled=true;buttons.alpha=1f;export.text=t("Exportar","Export")
                if(result.isSuccess) {
                    val uris=result.getOrThrow()
                    AlertDialog.Builder(this).setTitle(t("Exportado","Exported"))
                        .setMessage("${uris.size} JPEG · Pictures/Kitsu Templates")
                        .setNegativeButton("OK",null)
                        .setPositiveButton(t("Compartilhar","Share")){_,_->share(uris)}.show()
                }
                else message(t("Exportação falhou. Verifique espaço e acesso às fotos; tente 1080.","Export failed. Check storage and photo access; try 1080."))
            }
        }
    }
    private fun share(uris:List<Uri>){
        if(uris.isEmpty())return
        val intent=Intent(if(uris.size==1)Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply{
            type="image/jpeg"
            if(uris.size==1)putExtra(Intent.EXTRA_STREAM,uris[0])
            else putParcelableArrayListExtra(Intent.EXTRA_STREAM,ArrayList(uris))
            clipData=android.content.ClipData.newRawUri("Kitsu",uris[0]).apply{
                for(u in uris.drop(1))addItem(android.content.ClipData.Item(u))
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try{startActivity(Intent.createChooser(intent,t("Compartilhar","Share")))}
        catch(_:Exception){message(t("Nenhum aplicativo disponível para compartilhar.","No sharing application available."))}
    }
    @Deprecated("Deprecated in Java")
    override fun onBackPressed(){if(!busy)super.onBackPressed()else message(t("Aguarde a exportação.","Wait for export."))}
    override fun onDestroy(){destroyed=true;generation++;worker.shutdownNow();cache.values.forEach{it.recycle()};cache.clear();super.onDestroy()}
}
