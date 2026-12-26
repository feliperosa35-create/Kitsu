package com.example.procam

import java.io.File
import javax.imageio.ImageIO
import java.awt.image.BufferedImage
import kotlin.math.*

// Compare the finishing pass on the two supplied references. Does not simulate a RAW burst.
fun main(args:Array<String>) {
    val inputs=File(args.single()).listFiles()!!.filter { it.name.endsWith("_REF.jpg") }
    require(inputs.size==2)
    for(file in inputs) {
        val raw=file.name.contains("185517")
        val image=ImageIO.read(file)
        val w=image.width;val h=image.height
        val data=ByteArray(w*h*3/2)
        val face=SelfieRegion(.55f,.57f,.46f,.45f,true)
        val options=SelfieOptions(w,h,270,if(raw)2608 else 1682,face,40,65,true,true,false,true,
            mode=if(raw)3 else 2,bayer=raw)
        for(y in 0 until h) for(x in 0 until w) {
            val rgb=image.getRGB(x,y)
            val r=rgb shr 16 and 255;val g=rgb shr 8 and 255;val b=rgb and 255
            data[y*w+x]=(16+((66*r+129*g+25*b+128) shr 8)).toByte()
            if(x%2==0 && y%2==0) {
                val uv=w*h+y/2*w+x
                data[uv]=(128+((112*r-94*g-18*b) shr 8)).toByte()
                data[uv+1]=(128+((112*b-38*r-74*g) shr 8)).toByte()
            }
        }
        val original=data.copyOf()
        SelfieFinish.apply(data,options)
        check((w*h until data.size).all { (data[it].toInt() and 255) in 16..240 })
        val preview=BufferedImage(h/8,w/8,BufferedImage.TYPE_INT_RGB)
        val hist=IntArray(256)
        for(y in 0 until w) for(x in 0 until h) {
            val p=(h-1-x)*w+w-1-y
            val level=data[p].toInt() and 255
            if(x in 700 until 1400 && y in 1000 until 1900) hist[((level-16)*255/219).coerceIn(0,255)]++
            if(y%8!=0 || x%8!=0) continue
            var r=0;var g=0;var b=0
            for(j in 0..7) for(i in 0..7) {
                val q=p-i*w-j
                val diff=((data[q].toInt() and 255)-(original[q].toInt() and 255))*255/219
                val rgb=image.getRGB(w-1-y-j,h-1-x-i)
                r+=((rgb shr 16 and 255)+diff).coerceIn(0,255)
                g+=((rgb shr 8 and 255)+diff).coerceIn(0,255)
                b+=((rgb and 255)+diff).coerceIn(0,255)
            }
            preview.setRGB(x/8,y/8,((r/64) shl 16) or ((g/64) shl 8) or (b/64))
        }
        val stats=listOf(1,10,50,90,99).map { n -> var s=0;hist.indices.first {s+=hist[it];s>=n*6300} }
        println("Bayer=$raw face levels $stats")
        ImageIO.write(preview,"png",File(file.parentFile,"preview-$raw.png"))
    }
}
