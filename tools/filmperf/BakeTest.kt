import com.example.procam.*
import java.io.File
fun main() {
    // half-float
    val ins = File("half_in.txt").readLines().map { it.toFloat() }
    val ref = File("half_ref.txt").readLines().map { it.toInt() }
    var bad = 0
    for (i in ins.indices) { val h = (toHalfBitsPublic(ins[i]).toInt() and 0xffff); if (h != ref[i]) { bad++; if (bad < 5) println("diff ${ins[i]} -> $h vs ${ref[i]}") } }
    println("half-float: ${ins.size} valores, $bad diferentes do numpy.float16")
    // parse + bake
    val lut = CubeParser.parse("synth", File("synth.cube").readLines().asSequence())
    println("parse ok size=${lut.size} half=${lut.half?.size} linear=${lut.linear}")
    val lin = CubeParser.parse("l", sequenceOf("# kitsu:space=linear", "LUT_3D_SIZE 2") + (0 until 8).map { "0 0 0" }.asSequence())
    println("linear flag: ${lin.linear}")
    val r = ApplyRecipe(shadows = 0.2f, mids = 0.8f, highs = 1.3f, saturation = 0.6f, skin = 0.7f)
    File("baked.cube").writeText(r.bake(lut, "teste"))
    println("bake escrito")
}
