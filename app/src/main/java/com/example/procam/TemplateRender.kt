package com.example.procam

import android.content.ContentValues
import android.content.Context
import android.graphics.*
import android.net.Uri
import android.provider.MediaStore
import kotlin.math.*

/** One continuous coordinate space: the same artwork is clipped for each exported page. */
internal object TemplateRender {
    fun colors(d:TemplateDraft):List<Int> {
        val c=d.spec.colors
        if(d.spec.style==-1)return when(d.palette){
            1 -> listOf(0xff20252b.toInt(),0xff5b6771.toInt(),0xffd9e0e6.toInt(),0xffeff3f5.toInt())
            2 -> listOf(0xffe5dbcc.toInt(),0xffa29a8c.toInt(),0xff3a3832.toInt(),0xfffff7eb.toInt())
            else -> c
        }
        return when(d.palette) {
            1 -> listOf(c[2],c[0],c[1],0xfffff9ec.toInt())
            2 -> listOf(0xffeee9df.toInt(),c[2],0xff262b32.toInt(),0xffffffff.toInt())
            else -> c
        }
    }
    fun draw(canvas:Canvas,d:TemplateDraft,start:Int,count:Int,width:Float,selected:Int=-1,
        strict:Boolean=false,release:Boolean=false, image:(Int)->Bitmap?) {
        val spec=d.spec;val c=colors(d);val p=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.save()
        try {
            canvas.clipRect(0f,0f,width*count,width*TEMPLATE_H)
            canvas.scale(width,width);canvas.translate(-start.toFloat(),0f)
            canvas.drawColor(c[0])
            fun line(x:Float,y:Float,x2:Float,y2:Float,color:Int,sz:Float=.012f) {
                p.color=color;p.strokeWidth=sz;p.style=Paint.Style.STROKE
                canvas.drawLine(x,y,x2,y2,p);p.style=Paint.Style.FILL
            }
            fun star(x:Float,y:Float,r:Float,color:Int) {
                val path=Path()
                for(i in 0..7){val a=(i*PI/4-PI/2);val rr=if(i%2==0)r else r*.25f
                    val xx=x+cos(a).toFloat()*rr;val yy=y+sin(a).toFloat()*rr
                    if(i==0)path.moveTo(xx,yy)else path.lineTo(xx,yy)}
                path.close();p.color=color;canvas.drawPath(path,p)
            }
            when(spec.style){
                0 -> {
                    val wave=Path().apply{moveTo(-.1f,.83f);cubicTo(.6f,.21f,1.4f,1.59f,2.1f,.79f)
                        cubicTo(2.5f,.28f,2.9f,.24f,3.2f,.33f);lineTo(3.2f,1.3f);lineTo(-.1f,1.3f);close()}
                    p.color=c[1];canvas.drawPath(wave,p)
                    for(i in 0 until spec.pages){star(i+.87f,.17f,.095f,c[2]);star(i+.13f,1.12f,.07f,c[3])}
                }
                1 -> {
                    p.color=c[1];canvas.drawRect(0f,.06f,spec.pages.toFloat(),.10f,p)
                    canvas.drawRect(0f,1.16f,spec.pages.toFloat(),1.20f,p)
                    for(i in 0 until spec.pages*12){p.color=c[3];val x=i/12f+.02f
                        canvas.drawRoundRect(x,.025f,x+.052f,.065f,.009f,.009f,p)
                        canvas.drawRoundRect(x,1.19f,x+.052f,1.23f,.009f,.009f,p)}
                }
                2 -> for(i in 0 until spec.pages){line(i+.08f,.08f,i+.92f,.08f,c[1]);line(i+.08f,1.19f,i+.92f,1.19f,c[1]);p.color=c[2];canvas.drawRect(i+.86f,.1f,i+.92f,.22f,p)}
                3 -> for(i in 0 until spec.pages){for(j in 0..8){p.color=c[3];canvas.drawCircle(i+.05f+j*.11f,.06f,.016f,p)};star(i+.83f,1.10f,.09f,c[1])}
                4 -> for(i in 0 until spec.pages){p.color=c[2];canvas.drawCircle(i+.79f,.39f,.27f,p);star(i+.12f,1.08f,.11f,c[1]);line(i+.06f,.65f,i+.92f,.55f,c[1],.03f)}
                5 -> for(i in 0 until spec.pages){line(i+.07f,.08f,i+.93f,.08f,c[1],.006f);p.color=c[2];canvas.drawCircle(i+.87f,1.18f,.024f,p)}
                6 -> for(i in 0 until spec.pages){for(j in 0..9)line(i+.05f,.09f+j*.115f,i+.95f,.09f+j*.115f,c[3],.006f);star(i+.88f,.95f,.08f,c[2])}
                7 -> for(i in 0 until spec.pages){line(i+.05f,.08f,i+.95f,.08f,c[2],.005f);line(i+.05f,1.18f,i+.95f,1.18f,c[2],.005f)}
            }
            for((i,s) in spec.slots.withIndex()){
                if(!TemplateMath.intersects(s,start,count))continue
                val photo=d.photos[i];val b=image(i)
                if(strict && b==null)error("Photo ${i+1}")
                val rect=RectF(s.x,s.y,s.x+s.w,s.y+s.h)
                canvas.save()
                try {
                    canvas.rotate(s.tilt,rect.centerX(),rect.centerY())
                    if(s.frame>0f){
                        p.color=c[3]
                        val f=RectF(rect).apply{inset(-s.frame,-s.frame)}
                        canvas.drawRoundRect(f,s.round+s.frame,s.round+s.frame,p)
                    }
                    canvas.save()
                    try{
                        val path=Path().apply { addRoundRect(rect,s.round,s.round,Path.Direction.CW) }
                        canvas.clipPath(path)
                        if(b!=null){
                            val crop=TemplateMath.cover(b.width,b.height,s.w,s.h,photo)
                            // Opaque matte behind transparent imported images.
                            p.color=c[3];canvas.drawRect(rect,p)
                            canvas.translate(rect.centerX()+crop.dx,rect.centerY()+crop.dy)
                            canvas.rotate(photo.turns*90f)
                            canvas.scale(crop.scale,crop.scale)
                            canvas.drawBitmap(b,-b.width/2f,-b.height/2f,p)
                        }else{
                            p.color=if(spec.style==-1)c[1] else c[(i%2)+1];canvas.drawRect(rect,p)
                            if(spec.style==-1){
                                val r=minOf(s.w,s.h)*.08f
                                p.color=c[3];p.strokeWidth=.009f
                                canvas.drawLine(rect.centerX()-r,rect.centerY(),rect.centerX()+r,rect.centerY(),p)
                                canvas.drawLine(rect.centerX(),rect.centerY()-r,rect.centerX(),rect.centerY()+r,p)
                                p.textSize=minOf(.045f,s.w*.14f,s.h*.14f);p.textAlign=Paint.Align.LEFT;p.typeface=Typeface.DEFAULT_BOLD
                                canvas.drawText((i+1).toString(),rect.left+.02f,rect.top+p.textSize+.013f,p)
                            }else{
                                p.color=c[3];p.alpha=180
                                canvas.drawCircle(rect.centerX(),rect.centerY(),minOf(s.w,s.h)*.16f,p)
                                p.alpha=255;p.color=c[0];p.textAlign=Paint.Align.CENTER;p.textSize=.09f
                                p.typeface=Typeface.DEFAULT_BOLD
                                canvas.drawText((i+1).toString(),rect.centerX(),rect.centerY()+.032f,p)
                            }
                        }
                    }finally{canvas.restore()}
                    if(spec.style==3 || spec.style==6){
                        p.color=c[1];p.alpha=175
                        canvas.drawRect(rect.centerX()-.09f,rect.top-.024f,rect.centerX()+.09f,rect.top+.024f,p);p.alpha=255
                    }
                    if(i==selected){
                        p.color=0xff70f1ff.toInt();p.style=Paint.Style.STROKE;p.strokeWidth=.012f
                        canvas.drawRoundRect(rect,s.round,s.round,p);p.style=Paint.Style.FILL
                    }
                }finally{canvas.restore();if(release)b?.recycle()}
            }
        }finally{canvas.restore()}
    }
}
internal object TemplateImages {
    fun decode(c:Context,uri:String,maxSide:Int,grade:Int):Bitmap {
        val b=ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver,Uri.parse(uri))){
            decoder,info,_->
            val w=info.size.width;val h=info.size.height
            val scale=minOf(1f,maxSide.toFloat()/maxOf(w,h).coerceAtLeast(1))
            decoder.setTargetSize(maxOf(1,(w*scale).roundToInt()),maxOf(1,(h*scale).roundToInt()))
            decoder.allocator=ImageDecoder.ALLOCATOR_SOFTWARE;decoder.isMutableRequired=true
            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
        }
        try {
            val g=FilmCatalog.films.getOrNull(grade)?.grade ?: return b
            val lut=FilmGrades.lut(g, if(c.packageName.endsWith(".beta")) 49 else 33);val w=b.width
            var y=0
            while(y<b.height){
                val rows=minOf(64,b.height-y);val src=IntArray(w*rows)
                b.getPixels(src,0,w,0,y,w,rows)
                val mapped=LutSampler.map(lut,src)
                for(i in mapped.indices)mapped[i]=(mapped[i] and 0xffffff) or (src[i] and 0xff000000.toInt())
                b.setPixels(mapped,0,w,0,y,w,rows);y+=rows
            }
            return b
        } catch(e:Throwable){b.recycle();throw e}
    }
}
internal object TemplateExport {
    fun save(c:Context,d:TemplateDraft,carousel:Boolean,high:Boolean):List<Uri> {
        require(d.photos.isNotEmpty() && d.filled()==d.photos.size)
        val width=if(high && carousel)2160 else 1080
        val n=if(carousel)d.spec.pages else 1
        val count=if(carousel)1 else d.spec.pages
        val out=mutableListOf<Uri>()
        val stamp=System.currentTimeMillis()
        val resolver=c.contentResolver
        try{
            for(i in 0 until n){
                if(Thread.currentThread().isInterrupted)throw InterruptedException()
                val bitmap=Bitmap.createBitmap(width*count,width*5/4,Bitmap.Config.ARGB_8888)
                try {
                    TemplateRender.draw(Canvas(bitmap),d,i,count,width.toFloat(),strict=true,release=true){slot->
                        if(Thread.currentThread().isInterrupted)throw InterruptedException()
                        TemplateImages.decode(c,d.photos[slot].uri,if(high)3072 else 2160,d.effectiveGrade(slot))
                    }
                    val values=ContentValues().apply{
                        put(MediaStore.Images.Media.DISPLAY_NAME,"KITSU_${d.id}_${stamp}_${(i+1).toString().padStart(2,'0')}.jpg")
                        put(MediaStore.Images.Media.MIME_TYPE,"image/jpeg")
                        put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/Kitsu Templates")
                        put(MediaStore.Images.Media.IS_PENDING,1)
                    }
                    val uri=resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values) ?: error("MediaStore")
                    out.add(uri)
                    resolver.openOutputStream(uri)?.use { check(bitmap.compress(Bitmap.CompressFormat.JPEG,95,it)) } ?: error("Output")
                }finally{bitmap.recycle()}
            }
            for(uri in out){
                if(Thread.currentThread().isInterrupted)throw InterruptedException()
                check(resolver.update(uri,ContentValues().apply{put(MediaStore.Images.Media.IS_PENDING,0)},null,null)>0)
            }
            return out
        }catch(e:Throwable){
            for(uri in out)runCatching{resolver.delete(uri,null,null)}
            throw e
        }
    }
}
