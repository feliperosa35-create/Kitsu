package com.example.procam

import kotlin.math.*

internal const val TEMPLATE_H = 1.25f
internal const val FREE_TEMPLATE = "free"
internal const val TEMPLATE_MAX_SLOTS = 12
internal const val TEMPLATE_MAX_PAGES = 4
internal data class TemplateSlot(val x:Float,val y:Float,val w:Float,val h:Float,
    val tilt:Float=0f,val round:Float=0f,val frame:Float=.018f)
internal data class TemplateSpec(val id:String,val pt:String,val en:String,val pages:Int,
    val style:Int,val colors:List<Int>,val slots:List<TemplateSlot>) {
    val name get()=if(UiLanguage.english) en else pt
}
internal object TemplateCatalog {
    private fun s(x:Double,y:Double,w:Double,h:Double,t:Int=0,r:Double=0.0,f:Double=.018)=
        TemplateSlot(x.toFloat(),y.toFloat(),w.toFloat(),h.toFloat(),t.toFloat(),r.toFloat(),f.toFloat())
    private fun p(vararg c:Long)=c.map{it.toInt() or 0xff000000.toInt()}
    private val paper=p(0xf5f3ef,0xadb6bd,0x263039,0xffffff)
    val photographic=listOf(
        TemplateSpec("columns2","Duas colunas","Two columns",1,-1,paper,listOf(
            s(.018,.018,.475,1.214,f=.0),s(.507,.018,.475,1.214,f=.0))),
        TemplateSpec("rows2","Duas linhas","Two rows",1,-1,paper,listOf(
            s(.018,.018,.964,.598,f=.0),s(.018,.634,.964,.598,f=.0))),
        TemplateSpec("grid4","Grade 2 × 2","2 × 2 grid",1,-1,paper,listOf(
            s(.018,.018,.475,.598,f=.0),s(.507,.018,.475,.598,f=.0),
            s(.018,.634,.475,.598,f=.0),s(.507,.634,.475,.598,f=.0))),
        TemplateSpec("columns3","Três colunas","Three columns",1,-1,paper,
            (0 until 3).map{i->s(.018+i*.328,.018,.308,1.214,f=.0)}),
        TemplateSpec("rows3","Três linhas","Three rows",1,-1,paper,
            (0 until 3).map{i->s(.018,.018+i*.409,.964,.396,f=.0)}),
        TemplateSpec("duo","Divisão","Split",1,-1,paper,listOf(
            s(.035,.035,.52,1.18,f=.0),s(.57,.035,.395,.57,f=.0),s(.57,.62,.395,.595,f=.0))),
        TemplateSpec("quad","Mosaico","Mosaic",1,-1,paper,listOf(
            s(.035,.035,.45,.70,f=.0),s(.50,.035,.465,.52,f=.0),
            s(.035,.75,.45,.465,f=.0),s(.50,.57,.465,.645,f=.0))),
        TemplateSpec("strips","Sequência vertical","Vertical sequence",1,-1,paper,listOf(
            s(.0,.0,1.0,.43,f=.0),s(.0,.43,1.0,.38,f=.0),s(.0,.81,1.0,.44,f=.0))),
        TemplateSpec("cinema","Sequência larga","Wide sequence",2,-1,paper,listOf(
            s(.025,.045,.75,.72,f=.0),s(.80,.045,.61,.72,f=.0),
            s(1.435,.045,.54,.72,f=.0),s(.025,.795,1.18,.41,f=.0),s(1.23,.795,.745,.41,f=.0))),
        TemplateSpec("gallery","Galeria","Gallery",2,-1,paper,listOf(
            s(.06,.08,.67,.97,f=.014),s(.78,.24,.46,.70,f=.022),s(1.29,.08,.65,.97,f=.014))),
        TemplateSpec("layered","Sobreposição","Layered",2,-1,paper,listOf(
            s(.0,.0,2.0,1.25,f=.0),s(.15,.19,.46,.77,-4,f=.014),
            s(.72,.28,.52,.68,3,f=.02),s(1.39,.15,.45,.83,-2,f=.014))),
        TemplateSpec("portrait","Retrato em camadas","Layered portrait",1,-1,paper,listOf(
            s(.0,.0,1.0,1.25,f=.0),s(.19,.16,.62,.89,0,f=.025))),
        TemplateSpec("band","Faixa fotográfica","Photo band",3,-1,paper,listOf(
            s(.0,.0,3.0,1.25,f=.0),s(.14,.32,.51,.61,0,f=.018),s(.70,.32,.53,.61,0,f=.018),
            s(1.28,.32,.59,.61,0,f=.018),s(1.92,.32,.51,.61,0,f=.018),s(2.48,.32,.38,.61,0,f=.018))),
        TemplateSpec("triptych","Tríptico","Triptych",3,-1,paper,listOf(
            s(.0,.0,1.36,1.25,f=.0),s(1.38,.0,.70,1.25,f=.0),s(2.10,.0,.90,1.25,f=.0))),
        TemplateSpec("gridwide","Grade contínua","Continuous grid",3,-1,paper,
            (0 until 3).flatMap{i->listOf(s(i+.025,.025,.46,.59,f=.0),s(i+.50,.025,.475,.59,f=.0),
                s(i+.025,.635,.46,.59,f=.0),s(i+.50,.635,.475,.59,f=.0))})
    )
    val creative=listOf(
        TemplateSpec("solaris","Solaris","Solaris",3,0,p(0xffd466,0xf25c36,0x253ea1,0xfff0d4),listOf(
            s(.10,.14,.68,.85,-7,.03),s(.62,.66,.69,.49,6,.02),s(1.23,.10,.63,.66,-5,.28),
            s(1.73,.55,.64,.57,6,.02),s(2.39,.13,.49,.64,-5,.02),s(2.11,.86,.51,.30,4,.02))),
        TemplateSpec("film","Fotograma","Filmstrip",3,1,p(0x201e28,0xf1d4a6,0xf45156,0xffffff),listOf(
            s(.13,.17,.71,.48,-3),s(.39,.72,.67,.40,2),s(1.04,.18,.67,.49,-2),
            s(1.13,.75,.62,.38,3),s(1.80,.14,.52,.42,3),s(1.83,.61,.61,.47,-3),
            s(2.44,.15,.45,.46,1),s(2.51,.69,.37,.40,-2))),
        TemplateSpec("editorial","Editorial","Editorial",3,2,p(0xece7de,0x1a2731,0xaa482f,0xffffff),listOf(
            s(.10,.15,.78,.99,0,0.0,0.0),s(1.03,.14,.60,.72,0,0.0,0.0),
            s(1.66,.48,.62,.61,0,0.0,0.0),s(2.33,.10,.54,.43,0,0.0,0.0),s(2.41,.62,.46,.52,0,0.0,0.0))),
        TemplateSpec("memories","Memórias","Memories",3,3,p(0xf0c6ba,0xa23a42,0x477b76,0xfff8e9),listOf(
            s(.12,.13,.54,.57,-9),s(.48,.69,.63,.40,7),s(.77,.18,.55,.47,5),
            s(1.29,.14,.54,.64,-7),s(1.24,.84,.51,.28,4),s(1.92,.45,.56,.65,8),
            s(2.37,.11,.48,.44,-6),s(2.52,.74,.35,.37,-5))),
        TemplateSpec("chaos","Caos","Chaos",3,4,p(0x5b45c9,0xfaff68,0xff7cbe,0xffffff),listOf(
            s(.08,.12,.40,.53,-6,.16),s(.54,.20,.51,.40,7),s(.30,.75,.57,.35,-8),
            s(1.05,.11,.43,.45,-5),s(1.49,.18,.36,.51,8,.16),s(.98,.70,.59,.39,4),
            s(1.65,.72,.50,.40,-7),s(2.27,.10,.54,.49,5),s(2.19,.65,.37,.44,-7,.16),s(2.62,.63,.29,.49,5))),
        TemplateSpec("minimal","Minimal","Minimal",2,5,p(0xe4e8df,0x324d48,0xc58450,0xffffff),listOf(
            s(.12,.17,.62,.94,0,0.0,0.0),s(.83,.25,.59,.71,0,0.0,0.0),s(1.52,.10,.35,.46,0,0.0,0.0),s(1.52,.67,.35,.46,0,0.0,0.0))),
        TemplateSpec("diary","Diário","Diary",4,6,p(0xffecca,0x276b63,0xe17a4e,0xffffff),
            (0 until 4).flatMap { i -> listOf(s(i+.11,.13,.47,.50,-3),s(i+.59,.23,.30,.39,5),
                s(i+.24,.70,.62,.42,-4)) }),
        TemplateSpec("contact","Contato","Contact sheet",3,7,p(0x26242c,0xf0e7ca,0xc99349,0xf5f2ef),
            (0 until 3).flatMap { i -> (0 until 4).map { j -> s(i+.10+(j%2)*.43,.16+(j/2)*.52,.37,.43,0,0.0,.008) } })
    )
    val all=photographic+creative
    fun find(id:String?)=all.firstOrNull{it.id==id}
    fun free(pages:Int,slots:List<TemplateSlot>)=TemplateSpec(FREE_TEMPLATE,"Livre","Free layout",pages,-1,paper,slots)
}
internal data class TemplatePhoto(val uri:String="",val zoom:Float=1f,val x:Float=0f,val y:Float=0f,
    val turns:Int=0,val grade:Int=-2)
internal data class TemplateDraft(val id:String,val photos:List<TemplatePhoto>,val palette:Int=0,val grade:Int=-1,
    val freePages:Int=1,val freeSlots:List<TemplateSlot> = emptyList()) {
    val isFree get()=id==FREE_TEMPLATE
    val spec get()=if(isFree)TemplateCatalog.free(freePages,freeSlots) else requireNotNull(TemplateCatalog.find(id))
    fun editSlot(i:Int,s:TemplateSlot)=copy(freeSlots=freeSlots.toMutableList().apply{set(i,TemplateMath.bound(s,freePages))})
    fun addSlot(s:TemplateSlot):TemplateDraft {
        if(!isFree||photos.size>=TEMPLATE_MAX_SLOTS)return this
        return copy(freeSlots=freeSlots+TemplateMath.bound(s,freePages),photos=photos+TemplatePhoto())
    }
    fun removeSlot(i:Int):TemplateDraft {
        if(!isFree||i !in photos.indices)return this
        return copy(freeSlots=freeSlots.filterIndexed{index,_->index!=i},photos=photos.filterIndexed{index,_->index!=i})
    }
    fun moveLayer(i:Int,to:Int):TemplateDraft {
        if(!isFree||i !in photos.indices||to !in photos.indices||i==to)return this
        val slots=freeSlots.toMutableList();val imgs=photos.toMutableList()
        slots.add(to,slots.removeAt(i));imgs.add(to,imgs.removeAt(i))
        return copy(freeSlots=slots,photos=imgs)
    }
    fun withPages(n:Int):TemplateDraft {
        if(!isFree)return this
        val pages=n.coerceIn(1,TEMPLATE_MAX_PAGES)
        return copy(freePages=pages,freeSlots=freeSlots.map{TemplateMath.bound(it,pages)})
    }
    fun edit(i:Int,p:TemplatePhoto)=copy(photos=photos.toMutableList().apply{set(i,p)})
    fun createAt(i:Int,uri:String)=edit(i,TemplatePhoto(uri=uri,grade=photos[i].grade))
    fun effectiveGrade(i:Int)=photos[i].grade.let{if(it == -2) grade else it}
    fun filled()=photos.count{it.uri.isNotBlank()}
    companion object {
        fun new(s:TemplateSpec)=TemplateDraft(s.id,List(s.slots.size){TemplatePhoto()},freePages=s.pages,
            freeSlots=if(s.id==FREE_TEMPLATE)s.slots else emptyList())
        fun free()=TemplateDraft(FREE_TEMPLATE,emptyList())
    }
}
internal object TemplateMath {
    /** Layout geometry is independent of image crop. Keep the unrotated frame in the continuous canvas. */
    fun bound(s:TemplateSlot,pages:Int):TemplateSlot {
        val maxW=pages.coerceIn(1,TEMPLATE_MAX_PAGES).toFloat()
        val w=s.w.coerceIn(.12f,maxW);val h=s.h.coerceIn(.12f,TEMPLATE_H)
        return s.copy(w=w,h=h,x=s.x.coerceIn(0f,maxW-w),y=s.y.coerceIn(0f,TEMPLATE_H-h),
            tilt=s.tilt.coerceIn(-180f,180f),round=s.round.coerceIn(0f,min(w,h)/2),frame=s.frame.coerceIn(0f,.04f))
    }
    fun move(s:TemplateSlot,dx:Float,dy:Float,pages:Int)=bound(s.copy(x=s.x+dx,y=s.y+dy),pages)
    fun size(s:TemplateSlot,w:Float,h:Float,pages:Int):TemplateSlot {
        val nw=w.coerceIn(.12f,pages.toFloat());val nh=h.coerceIn(.12f,TEMPLATE_H)
        return bound(s.copy(x=s.x+(s.w-nw)/2,y=s.y+(s.h-nh)/2,w=nw,h=nh),pages)
    }
    fun localPoint(s:TemplateSlot,x:Float,y:Float):Pair<Float,Float>{
        val a=-s.tilt*PI/180;val dx=x-(s.x+s.w/2);val dy=y-(s.y+s.h/2)
        return (dx*cos(a)-dy*sin(a)).toFloat() to (dx*sin(a)+dy*cos(a)).toFloat()
    }
    fun knobHit(s:TemplateSlot,x:Float,y:Float,r:Float):Boolean {
        val (u,v)=localPoint(s,x,y)
        return hypot(u-s.w/2,v-s.h/2)<=r
    }
    data class Crop(val scale:Float,val dx:Float,val dy:Float,val excessX:Float,val excessY:Float)
    fun cover(srcW:Int,srcH:Int,w:Float,h:Float,p:TemplatePhoto):Crop {
        val rotated=(p.turns and 1)!=0
        val sw=if(rotated) srcH else srcW
        val sh=if(rotated) srcW else srcH
        val scale=max(w/sw.coerceAtLeast(1),h/sh.coerceAtLeast(1))*p.zoom.coerceIn(1f,3f)
        val ex=max(0f,(sw*scale-w)/2)
        val ey=max(0f,(sh*scale-h)/2)
        return Crop(scale,ex*p.x.coerceIn(-1f,1f),ey*p.y.coerceIn(-1f,1f),ex,ey)
    }
    fun hit(s:TemplateSlot,x:Float,y:Float):Boolean {
        val cx=s.x+s.w/2;val cy=s.y+s.h/2
        val a=-s.tilt*PI/180;val dx=x-cx;val dy=y-cy
        val u=dx*cos(a)-dy*sin(a);val v=dx*sin(a)+dy*cos(a)
        return abs(u)<=s.w/2 && abs(v)<=s.h/2
    }
    fun intersects(s:TemplateSlot,page:Int,count:Int=1):Boolean {
        val a=s.tilt*PI/180
        val extent=(abs(cos(a))*s.w+abs(sin(a))*s.h)/2+s.frame*2
        val center=s.x+s.w/2
        return center+extent>page && center-extent<page+count
    }
    fun available(d:TemplateDraft,selected:Int)=listOf(selected).filter{it in d.photos.indices && d.photos[it].uri.isBlank()}+
        d.photos.indices.filter{it!=selected && d.photos[it].uri.isBlank()}
}
