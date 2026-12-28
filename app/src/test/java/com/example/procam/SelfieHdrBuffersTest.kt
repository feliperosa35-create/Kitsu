package com.example.procam
import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class SelfieHdrBuffersTest {
    @Test fun paddedStridesAndOffsets() {
        val y=ByteBuffer.wrap(byteArrayOf(99,1,0,2,0,3,0,4,0,0,0,5,0,6,0,7,0,8)).apply { position(1) }
        val u=ByteBuffer.wrap(byteArrayOf(99,21,99,22)).apply { position(1) }
        val v=ByteBuffer.wrap(byteArrayOf(99,11,99,12)).apply { position(1) }
        val dst=ByteBuffer.allocateDirect(12)
        val pack=HdrNv21Packer(4,2)
        pack.pack(dst,y,10,2,u,4,2,v,4,2)
        val got=ByteArray(12);dst.get(got)
        assertArrayEquals(byteArrayOf(1,2,3,4,5,6,7,8,11,21,12,22),got)
        assertEquals(1,y.position());assertEquals(1,u.position());assertEquals(1,v.position())
        pack.pack(dst,y,10,2,u,4,2,v,4,2)
        dst.get(got)
        assertArrayEquals(byteArrayOf(1,2,3,4,5,6,7,8,11,21,12,22),got)
    }
    @Test fun planar() {
        val dst=ByteBuffer.allocateDirect(12)
        HdrNv21Packer(4,2).pack(dst,ByteBuffer.wrap(byteArrayOf(1,2,3,4,5,6,7,8)),4,1,
            ByteBuffer.wrap(byteArrayOf(21,22)),2,1,ByteBuffer.wrap(byteArrayOf(11,12)),2,1)
        val got=ByteArray(12);dst.get(got)
        assertArrayEquals(byteArrayOf(1,2,3,4,5,6,7,8,11,21,12,22),got)
    }
    @Test(expected=IllegalArgumentException::class) fun shortPlane() {
        HdrNv21Packer(4,2).pack(ByteBuffer.allocateDirect(12),ByteBuffer.allocate(7),4,1,
            ByteBuffer.allocate(2),2,1,ByteBuffer.allocate(2),2,1)
    }
}
