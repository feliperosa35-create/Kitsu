package com.example.procam

import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class FilmResourcesTest {
    @Test fun recyclingIsActiveFromTheFirstExchange() {
        val freed = mutableListOf<Int>()
        val pool = RetiredPasses<Int> { freed.add(it) }
        assertNull(pool.exchange(1){true})
        assertEquals(1,pool.exchange(null){it == 1})
        pool.clear()
        assertTrue(freed.isEmpty())
    }

    @Test fun reusableHalfBufferResetsOrderLimitAndPosition() {
        val original = halfUploadBuffer(null,49*49*49*8)
        original.position(20)
        val small = halfUploadBuffer(original,33*33*33*8)
        assertSame(original,small)
        assertTrue(small.isDirect)
        assertEquals(ByteOrder.nativeOrder(),small.order())
        assertEquals(0,small.position())
        assertEquals(33*33*33*8,small.remaining())
        assertEquals(original.capacity(),halfUploadBuffer(small,49*49*49*8).remaining())
        assertNotSame(original,halfUploadBuffer(small,original.capacity()+2))
    }

    @Test fun passPoolIsBoundedAndEmptiesOnRelease() {
        val freed = mutableListOf<Int>()
        val pool = RetiredPasses<Int> { freed.add(it) }
        assertNull(pool.exchange(1){true})
        for (id in 2..4) assertNull(pool.exchange(id){false})
        assertEquals(listOf(1,2),freed)
        assertEquals(3,pool.exchange(5){it==3})
        pool.clear()
        pool.clear()
        assertEquals(listOf(1,2,4,5),freed)
        assertNull(pool.exchange(null){true})
    }
}
