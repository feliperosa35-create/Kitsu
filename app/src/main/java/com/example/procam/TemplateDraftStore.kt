package com.example.procam

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

internal object TemplateDraftStore {
    private fun prefs(c:Context)=c.getSharedPreferences("template_editor",Context.MODE_PRIVATE)
    private fun file(c:Context,free:Boolean)=AtomicFile(File(c.filesDir,if(free)"template-free-draft.json" else "template-draft.json"))
    private fun num(o:JSONObject,k:String,default:Float,lo:Float,hi:Float)=
        o.optDouble(k,default.toDouble()).toFloat().let{if(it.isFinite())it.coerceIn(lo,hi)else default}
    @Synchronized fun load(c:Context,id:String?=null):TemplateDraft? {
        val free=if(id==null)prefs(c).getBoolean("last_free",false) else id==FREE_TEMPLATE
        return try {
            val j=JSONObject(String(file(c,free).readFully(),Charsets.UTF_8))
            val name=j.optString("id");val a=j.optJSONArray("photos") ?: JSONArray()
            val d=if(free){
                if(name!=FREE_TEMPLATE)return null
                val pages=j.optInt("pages",1).coerceIn(1,TEMPLATE_MAX_PAGES)
                val slots=j.optJSONArray("slots") ?: JSONArray()
                val spec=(0 until minOf(slots.length(),TEMPLATE_MAX_SLOTS)).map{i->
                    val o=slots.optJSONObject(i) ?: JSONObject()
                    TemplateMath.bound(TemplateSlot(num(o,"x",0f,0f,pages.toFloat()),num(o,"y",0f,0f,TEMPLATE_H),
                        num(o,"w",.45f,.12f,pages.toFloat()),num(o,"h",.45f,.12f,TEMPLATE_H),
                        num(o,"tilt",0f,-180f,180f),num(o,"round",0f,0f,.5f),num(o,"frame",0f,0f,.04f)),pages)
                }
                TemplateDraft.new(TemplateCatalog.free(pages,spec))
            }else TemplateDraft.new(TemplateCatalog.find(name) ?: return null)
            d.copy(palette=j.optInt("palette").coerceIn(0,2),grade=j.optInt("grade",-1),
                photos=d.photos.indices.map{i->
                    val o=a.optJSONObject(i) ?: JSONObject()
                    val u=o.optString("uri").takeIf{it.startsWith("content://")} ?: ""
                    TemplatePhoto(u,num(o,"zoom",1f,1f,3f),num(o,"x",0f,-1f,1f),
                        num(o,"y",0f,-1f,1f),Math.floorMod(o.optInt("turns"),4),o.optInt("grade",-2))
                })
        } catch (_:Exception){null}
    }
    @Synchronized fun save(c:Context,d:TemplateDraft) {
        val j=JSONObject().put("id",d.id).put("palette",d.palette).put("grade",d.grade)
        val a=JSONArray()
        d.photos.forEach{p->a.put(JSONObject().put("uri",p.uri).put("zoom",p.zoom.toDouble())
            .put("x",p.x.toDouble()).put("y",p.y.toDouble()).put("turns",p.turns).put("grade",p.grade))}
        j.put("photos",a)
        if(d.isFree){
            val slots=JSONArray()
            d.freeSlots.forEach{s->slots.put(JSONObject().put("x",s.x.toDouble()).put("y",s.y.toDouble())
                .put("w",s.w.toDouble()).put("h",s.h.toDouble()).put("tilt",s.tilt.toDouble())
                .put("round",s.round.toDouble()).put("frame",s.frame.toDouble()))}
            j.put("pages",d.freePages).put("slots",slots)
        }
        val previous=load(c,d.id)
        val other=load(c,if(d.isFree)"preset" else FREE_TEMPLATE)
        val f=file(c,d.isFree);val out=f.startWrite()
        try{out.write(j.toString().toByteArray(Charsets.UTF_8));f.finishWrite(out)}
        catch(e:Exception){f.failWrite(out);throw e}
        prefs(c).edit().putBoolean("last_free",d.isFree).apply()
        val current=(d.photos+other?.photos.orEmpty()).map{it.uri}.toSet()
        for(old in previous?.photos.orEmpty().map{it.uri}.distinct()){
            if(old.isNotBlank()&&old !in current)runCatching {
                c.contentResolver.releasePersistableUriPermission(Uri.parse(old),Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
    }
    @Synchronized fun captured(c:Context,id:String,slot:Int,uri:Uri):Boolean {
        val d=load(c,id) ?: return false
        if(d.id!=id||slot !in d.photos.indices)return false
        save(c,d.createAt(slot,uri.toString()));return true
    }
}
