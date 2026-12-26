package com.example.procam
import kotlin.math.cbrt
object LutColor {
    fun lab(r: Float, g: Float, b: Float, o: FloatArray, off: Int) {
        val l = cbrt(0.4122214708f * r + 0.5363325363f * g + 0.0514459929f * b)
        val m = cbrt(0.2119034982f * r + 0.6806995451f * g + 0.1073969566f * b)
        val s = cbrt(0.0883024619f * r + 0.2817188376f * g + 0.6299787005f * b)
        o[off] = 0.2104542553f * l + 0.7936177850f * m - 0.0040720468f * s
        o[off + 1] = 1.9779984951f * l - 2.4285922050f * m + 0.4505937099f * s
        o[off + 2] = 0.0259040371f * l + 0.7827717662f * m - 0.8086757660f * s
    }
}
