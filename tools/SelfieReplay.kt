package com.example.procam

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.imageio.ImageIO
import kotlin.math.abs

// Offline regression on the supplied uncompressed little-endian one-strip DNGs and JPEG references.
// Camera2's dynamic color matrix isn't present in this recording. Only luma is scored.
fun main(args:Array<String>) {
    val inputs=File(args.first()).listFiles()!!.sortedBy { it.name }
    val preview=args.getOrNull(1)?.let { File(it).also { dir -> dir.mkdirs() } }
    var tested=0
    for(file in inputs) {
        val raw=file.extension.equals("dng",true)
        if(!raw && !file.name.endsWith("_REF.jpg")) continue
        val w=3264;val h=2448
        val opt=SelfieOptions(w,h,270,1000,SelfieRegion(),40,65,true,true,false,true)
        val result=if(raw) {
            val buf=ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
            require(buf.getShort(0).toInt()==0x4949 && buf.getShort(2).toInt()==42)
            val start=buf.getInt(4)
            val tags=(0 until buf.getShort(start).toInt()).associate {
                val p=start+2+12*it
                (buf.getShort(p).toInt() and 65535) to buf.getInt(p+8)
            }
            require(tags[256]==w && tags[257]==h && tags[259]==1 && tags[279]==w*h*2 &&
                tags[33422]==65794 && tags[50717]==1023)
            fun ratio(id:Int,i:Int):Float {
                val p=tags.getValue(id)+8*i
                return buf.getInt(p).toFloat()/buf.getInt(p+4)
            }
            val model=BayerCamera(3,IntArray(4){ratio(50714,it).toInt()},1023,
                floatArrayOf(1f/ratio(50728,0),1f,1f,1f/ratio(50728,2)),
                floatArrayOf(1f,0f,0f,0f,1f,0f,0f,0f,1f),
                buf.getDouble(tags.getValue(51041)).toFloat(),buf.getDouble(tags.getValue(51041)+8).toFloat())
            val a=ByteArray(w*h*2)
            buf.position(tags.getValue(273))
            buf.get(a)
            BayerSelfie.merge(listOf(SelfieFrame(1L,a)),opt.copy(iso=tags.getValue(34855)),model,true,1)
        } else {
            val jpeg=ImageIO.read(file)
            require(jpeg.width==w && jpeg.height==h)
            val a=ByteArray(w*h*3/2){128.toByte()}
            for(y in 0 until h) for(x in 0 until w) {
                val rgb=jpeg.getRGB(x,y)
                a[y*w+x]=((77*(rgb shr 16 and 255)+150*(rgb shr 8 and 255)+29*(rgb and 255)) shr 8).toByte()
            }
            SelfieFusion.merge(listOf(SelfieFrame(1L,a)),opt)
        }
        var diff=0L;var clip=0
        for(i in 0 until w*h) {
            val x=result.data[i].toInt() and 255
            diff+=abs(x-(result.ref.data[i].toInt() and 255))
            if(x==255 || x==0) clip++
        }
        check(result.data.size==w*h*3/2 && diff>0 && clip<w*h/4)
        val eye=if(file.name.contains("174814")) intArrayOf(624,1656,1264,1896)
            else intArrayOf(736,1424,1480,1656)
        var local=0L
        for(y in eye[1] until eye[3]) for(x in eye[0] until eye[2]) {
            val p=(h-1-x)*w+(w-1-y)
            local+=abs((result.data[p].toInt() and 255)-(result.ref.data[p].toInt() and 255))
        }
        val mae=local.toDouble()/((eye[2]-eye[0])*(eye[3]-eye[1]))
        println(file.name+"  MAE="+diff.toDouble()/(w*h)+"  clipped="+clip+" ROI="+mae)
        if(preview!=null) {
            val pair=java.awt.image.BufferedImage(h/4,w/8,java.awt.image.BufferedImage.TYPE_INT_RGB)
            for(side in 0..1) {
                val src=if(side==0) result.ref.data else result.data
                for(y in 0 until w/8) for(x in 0 until h/8) {
                    var s=0
                    for(j in 0..7) for(i in 0..7) s+=src[(h-1-x*8-j)*w+w-1-y*8-i].toInt() and 255
                    pair.setRGB(x+side*h/8,y,(s/64)*65793)
                }
            }
            ImageIO.write(pair,"png",File(preview,file.name+".png"))
        }
        tested++
    }
    check(tested==13)
}
