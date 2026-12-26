package com.example.procam

/** Interpolação trilinear na amostra congelada, com o mesmo arranjo 2D da GPU. */
internal object LutSampler {
    private fun pair(bytes:ByteArray,index:Int,t:Int):Int =
        (bytes[index].toInt() and 255)*(128-t)+(bytes[index+4].toInt() and 255)*t

    /** Rust (várias threads) quando a biblioteca está no APK e o bloco é grande; senão o laço em Kotlin. Mesmo resultado, bit a bit. */
    fun map(lut:Lut,pixels:IntArray):IntArray {
        if(pixels.size>=16384) {
            val result=IntArray(pixels.size)
            if(NativeCore.lutMapped(lut.rgba,lut.size,pixels,result)) return result
        }
        return mapKotlin(lut,pixels)
    }

    internal fun mapKotlin(lut:Lut,pixels:IntArray):IntArray {
        val n=lut.size
        val q=IntArray(256){ (it*(n-1)*128+127)/255 }
        val blue=4*n
        val green=4*n*n
        val bytes=lut.rgba
        val result=IntArray(pixels.size)
        for(i in pixels.indices) {
            val p=pixels[i]
            val r=q[p shr 16 and 255]; val g=q[p shr 8 and 255]; val b=q[p and 255]
            val x=minOf(n-2,r shr 7); val y=minOf(n-2,g shr 7); val z=minOf(n-2,b shr 7)
            val u=r-128*x; val v=g-128*y; val w=b-128*z
            val offset=x*4+y*green+z*blue
            var rgb=-0x1000000
            for(k in 0..2) {
                val a=offset+k
                val left=pair(bytes,a,u)*(128-v)+pair(bytes,a+green,u)*v
                val right=pair(bytes,a+blue,u)*(128-v)+pair(bytes,a+green+blue,u)*v
                val value=(left*(128-w)+right*w+1048576) shr 21
                rgb=rgb or (value shl (16-k*8))
            }
            result[i]=rgb
        }
        return result
    }
}
