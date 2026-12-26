import com.example.procam.*
import java.io.File
fun main() {
    val lut = CubeParser.parse("synth", File("synth.cube").readLines().asSequence())
    val rnd = java.util.Random(7)
    val px = IntArray(100_000) { rnd.nextInt() or (0xff shl 24) }
    // casos de borda
    px[0] = 0xff000000.toInt(); px[1] = 0xffffffff.toInt(); px[2] = 0xff808080.toInt(); px[3] = 0xfffe0001.toInt()
    val out = LutSamplerPublic.map(lut, px)
    File("px.bin").writeBytes(java.nio.ByteBuffer.allocate(px.size * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).also { b -> px.forEach { b.putInt(it) } }.array())
    File("kt_out.bin").writeBytes(java.nio.ByteBuffer.allocate(out.size * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).also { b -> out.forEach { b.putInt(it) } }.array())
    File("lut.bin").writeBytes(lut.rgba)
    println("kotlin: ${px.size} pixels, lut n=${lut.size}")
}
