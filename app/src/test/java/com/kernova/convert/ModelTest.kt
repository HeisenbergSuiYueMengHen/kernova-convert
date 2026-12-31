package com.kernova.convert

import org.junit.Assert.*
import org.junit.Test

class ModelTest {
    @Test
    fun ranges() {
        assertEquals(listOf(1, 3, 4, 5, 8), pages("8，1,3-5,4", 8))
        assertEquals("1,3-5,8", compact(pages("8,1,3-5", 8)))
        assertEquals(listOf(1, 2, 3), pages("", 3))
        listOf("0", "2-1", "a", "1,", "10", "1-999999999999", "2,,4").forEach {
            assertTrue(it, runCatching { pages(it, 9) }.isFailure)
        }
    }

    @Test
    fun layoutAndRotation() {
        val s = Source("a", "a", 100, 200)
        val o = Options(paper = Paper.A4, margin = 10)
        val p = sheet(s, o)
        assertEquals(595, p.w)
        assertEquals(842, sheet(s.copy(turn = 1), o).w)
        assertEquals(2f, p.imageH / p.imageW, 0.0001f)
        assertEquals(28.346f, p.y, 0.01f)
        assertEquals(1190, sheet(s, Options()).h)
        assertTrue(runCatching { sheet(s.copy(height = 10000), Options()) }.isFailure)
    }

    @Test
    fun names() {
        assertEquals(
            listOf("1", "2", "10"),
            listOf("2", "10", "1").map { Source(it, it, 2, 2) }.sortedBy(::natural).map { it.name },
        )
        val d = Draft(Tool.PAGES, listOf(Source("报告.pdf", "key", 1, 2, 8)))
        assertEquals("报告_003.png", d.outputName(2))
        assertFalse(cleanStem("../out/x").contains('/'))
    }
}
