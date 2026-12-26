package com.example.procam
import kotlin.math.abs
import kotlin.random.Random

fun main() {
    val rng=Random(654)
    val w=352; val h=258; val n=w*h
    val opt=SelfieOptions(w,h,270,500,SelfieRegion(),0,100,true,true,false)
    fun frame(id:Int,f:(Int,Int)->Int)=SelfieFrame(id.toLong(),ByteArray(n*3/2) {
        if(it<n) f(it%w,it/w).toByte() else if(it%2==0) 147.toByte() else 103.toByte()
    })
    check(SelfieFusion.count(3,1600,50000000,false,false,false)==10)
    check(SelfieFusion.count(3,1600,50000000,false,false,true)==1)
    check(SelfieFusion.count(2,400,10000000,true,false,false)==1)
    val flat=frame(0){_,_->125}
    check(SelfieFusion.merge(listOf(flat,flat),opt).data.contentEquals(flat.data))
    val burst=List(6){frame(it){_,_->125+rng.nextInt(-7,8)}}
    val out=SelfieFusion.merge(burst,opt)
    fun mae(a:ByteArray)=(0 until n).sumOf {abs((a[it].toInt() and 255)-125)}.toDouble()/n
    println("MAE: "+mae(out.ref.data)+" -> "+mae(out.data))
    check(mae(out.data)<mae(out.ref.data)*.8)
    check((n until n*3/2).all {out.data[it]==flat.data[it]})
    val move=frame(1){x,y->if(x in 120..215 && y in 80..175) 205 else 125}
    val merged=SelfieFusion.merge(listOf(flat,move,flat),opt)
    check(merged.data[130*w+161]==merged.ref.data[130*w+161])
    for (angle in listOf(0,90,180,270)) {
        val odd=frame(2){x,y->(x+y)%221+15}
        val dark=frame(3){x,y->(x+y)%221/2+16}
        val result=SelfieFusion.merge(listOf(odd,odd,dark),opt.copy(ori=angle,hdr=true))
        check(result.data.size==n*3/2)
        check(result.bracket)
    }
    // Disable HDR and check that a clipped frame does not contaminate a neutral field.
    val white=frame(10){_,_->235}
    val safe=SelfieFusion.merge(listOf(flat,white,flat),opt)
    check(safe.used==2 && safe.data.contentEquals(flat.data))
    check(SelfieFusion.count(1,100,8000000,false,false,false)==3)
    check(SelfieFusion.count(1,100,8000000,false,true,false)==5)
    check(SelfieFusion.count(3,800,30000000,true,true,false)==2)
    check(SelfieFusion.count(0,800,30000000,true,true,false)==1)
    val near=frame(11){x,y->if(x in 97..140 && y in 94..130) 210 else 125}
    val far=frame(12){x,y->if(x in 197..240 && y in 90..130) 210 else 125}
    val eyes=SelfieFusion.merge(listOf(near,far,near),opt)
    for(i in listOf(112*w+116,112*w+217)) check(eyes.data[i]==eyes.ref.data[i])
    val w2=1920;val h2=1080
    val noise=List(4){ k->SelfieFrame(k.toLong(),ByteArray(w2*h2*3/2) { if(it<w2*h2) rng.nextInt(110,123).toByte() else 128.toByte() }) }
    val large=SelfieFusion.merge(noise,opt.copy(w=w2,h=h2,texture=40))
    check(large.used==4 && large.data.size==w2*h2*3/2)
    check((w2*h2 until large.data.size).all {large.data[it]==128.toByte()})
    val darkFace=frame(30){_,_->46}
    val lifted=SelfieFusion.merge(listOf(darkFace),opt.copy(tone=true))
    check((lifted.data[n/2+w/2].toInt() and 255)>46)
    check(lifted.coverage==0)
    check(out.coverage in 20..85)
    for(pattern in 0..3) {
        val camera=BayerCamera(pattern,IntArray(4){64},1023,FloatArray(4){1f},
            floatArrayOf(1f,0f,0f,0f,1f,0f,0f,0f,1f),.002f,.00001f)
        fun raw(id:Int,col:IntArray):SelfieFrame {
            val input=ByteArray(n*2)
            for(y in 0 until h) for(x in 0 until w) {
                val k=((y and 1)*2+(x and 1)) xor pattern
                val z=64+col[k]
                input[2*(y*w+x)]=z.toByte()
                input[2*(y*w+x)+1]=(z shr 8).toByte()
            }
            return SelfieFrame(id.toLong(),input)
        }
        val neutral=List(3){raw(it,IntArray(4){132})}
        val developed=BayerSelfie.merge(neutral,opt,camera,true,3)
        check(developed.used==3 && developed.coverage in 60..70)
        check((n until n*3/2).all { developed.data[it]==128.toByte() })
        val red=BayerSelfie.merge(listOf(raw(4,intArrayOf(180,90,90,30))),opt,camera,true,1)
        check((red.data[n].toInt() and 255)>128 && (red.data[n+1].toInt() and 255)<128)
        val black=BayerSelfie.merge(listOf(raw(5,IntArray(4))),opt,camera,false,1)
        check((0 until n).all { black.data[it]==16.toByte() })
        check((n until n*3/2).all { black.data[it]==128.toByte() })
    }
    println("OK")
}
