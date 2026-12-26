package com.example.procam
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.*

fun main(args:Array<String>) {
    val w=320;val h=256;val n=w*h
    val opt=SelfieOptions(w,h,0,1200,SelfieRegion(),40,65,true,true,false)
    val a=ByteArray(n*3/2) { if(it<n) 88 else if(it%w<w/2) 90 else 165.toByte() }
    val b=a.copyOf()
    SelfieChroma.apply(a,opt)
    check(a.contentEquals(b))
    val rng=kotlin.random.Random(21)
    for(i in n until a.size) a[i]=(a[i]+rng.nextInt(-5,6)).toByte()
    val noisy=a.copyOf()
    SelfieChroma.apply(a,opt.copy(colorNoise=0))
    check(a.contentEquals(noisy))
    SelfieChroma.apply(a,opt)
    check((n until a.size).sumOf {abs(a[it]-b[it])} < (n until a.size).sumOf {abs(noisy[it]-b[it])}*.7)
    for(input in listOf(true,false)) for(style in 0..2) {
        val lut=RetinalFilm.bake(RetinalTuning(style=style),input).rgba
        var last=-1
        for(i in 0..16) {
            val p=(i*17*17+i*17+i)*4
            val l=lut[p].toInt() and 255
            check(l>=last && abs(l-(lut[p+1].toInt() and 255))<=1 && abs(l-(lut[p+2].toInt() and 255))<=1)
            last=l
        }
        val plain=RetinalFilm.bake(RetinalTuning(intensity=0),input).rgba
        for(i in 0 until 17*17*17) {
            check((plain[i*4].toInt() and 255)==(i%17*255/16.0).roundToInt())
            check((plain[i*4+1].toInt() and 255)==(i/289*255/16.0).roundToInt())
            check((plain[i*4+2].toInt() and 255)==(i/17%17*255/16.0).roundToInt())
        }
    }
    if(args.isEmpty()) return
    val root=File(args[0])
    val files=File(root,"originais").listFiles()!!.filter{it.name.endsWith("_SELFIE.jpg")}.sorted()
    val targets=File(root,"filtro_de_cor").listFiles()!!.filter{it.extension=="jpg"}.sorted()
    require(files.size==2 && targets.size==2)
    for(index in files.indices) {
        fun decode(file:File):ByteArray {
            val im=ImageIO.read(file)
            val w=2448;val h=3264
            val pixels=IntArray(w*h)
            im.getRGB(0,0,im.width,im.height,pixels,0,im.width)
            val data=ByteArray(w*h*3/2)
            for(y in 0 until h step 2) for(x in 0 until w step 2) {
                var u=0;var v=0
                for(j in y..y+1) for(i in x..x+1) {
                    val c=pixels[if(im.width==w) j*w+i else (w-1-i)*h+h-1-j]
                    val r=c shr 16 and 255;val g=c shr 8 and 255;val b=c and 255
                    data[j*w+i]=(16+((66*r+129*g+25*b+128) shr 8)).toByte()
                    v+=112*r-94*g-18*b;u+=112*b-38*r-74*g
                }
                val p=w*h+y/2*w+x
                data[p]=(128+((v+512) shr 10)).toByte()
                data[p+1]=(128+((u+512) shr 10)).toByte()
            }
            return data
        }
        val src=decode(files[index]);val target=decode(targets[index])
        val original=src.copyOf()
        val base=2448*3264
        val start=System.nanoTime()
        SelfieChroma.apply(src,opt.copy(w=2448,h=3264,mode=if(index==0)3 else 2))
        println("pair "+index+" ms="+(System.nanoTime()-start)/1000000)
        check((0 until base).all { original[it]==src[it] })
        fun grain(data:ByteArray):Double {
            var total=0L
            for(y in 480 until 925)for(x in 700 until 1378) {
                val i=base+y*2448+x
                total+=abs((data[i].toInt() and 255)-(data[i+2].toInt() and 255))
            }
            return total.toDouble()/445/678
        }
        println(listOf(original,src,target).map{grain(it)})
        check(grain(src)<=grain(original))
    }
}
