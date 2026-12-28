package com.incxy.xiaoji

import org.junit.Assert.*
import org.junit.Test

class NotebookTest {
    private val first = VoiceRecord("2026-01-03 10:00", 1, "第一条", "TEST", id = "one")
    private val last = VoiceRecord("2026-01-04 12:00", 2, "第二条", "", id = "two")
    private val book = Notebook(listOf(first, last), setOf("two"))

    @Test fun matchesOriginalBodyAndDate() {
        assertEquals(listOf(first), book.filter(" test ", false))
        assertEquals(listOf(last), book.filter("第二", false))
        assertEquals(listOf(first), book.filter("01-03", false))
    }
    @Test fun pendingIsAnIntersection() {
        assertTrue(book.filter("test", true).isEmpty())
        assertEquals(listOf(last), book.filter("", true))
        assertEquals(listOf(last, first), book.filter(" ", false))
    }
}
