package com.thanhnb.novelnative

import org.junit.Assert.assertEquals
import org.junit.Test

class ReadingPctTest {
    @Test fun keepsCurrentChapterElseHighest() {
        val old = mapOf("rp_5_3" to 0.2f, "rp_5_9" to 0.7f, "rp_5_4" to 0.4f, "rp_8_1" to 0.5f, "rp_8_12" to 0.9f, "rp_-1_2" to 0.3f)
        val last = mapOf(5 to 4) // truyện 5 đang đọc chương 4; truyện 8 không có last_
        assertEquals(mapOf(5 to (4 to 0.4f), 8 to (12 to 0.9f), -1 to (2 to 0.3f)), pickRp(old) { last[it] ?: 0 })
    }

    @Test fun skipsJunkKeys() {
        assertEquals(emptyMap<Int, Pair<Int, Float>>(), pickRp(mapOf("rp_x_1" to 0.1f, "rp_3" to 0.1f, "rp_3_4" to "s")) { 0 })
    }

    @Test fun glossTermsThenRangesLongestFirst() {
        val t = glossTerms(listOf(" Lâm ", "Lâm Động", "Lâm", "x"))
        assertEquals(listOf("Lâm Động", "Lâm"), t)
        assertEquals(listOf(0 to 8, 13 to 16), glossRanges("Lâm Động gặp Lâm", t))
    }
}
