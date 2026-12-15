package com.thanhnb.novelnative

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month

class WrapTest {
    private fun d(s: String) = LocalDate.parse(s)

    @Test fun tinhTheoNam() {
        val w = wrapOf(
            mapOf(d("2025-12-31") to 9, d("2026-03-01") to 2, d("2026-03-02") to 5, d("2026-03-03") to 1, d("2026-07-10") to 4, d("2026-07-11") to 0),
            2026,
        )
        assertEquals(12, w.chapters) // bỏ ngày năm khác và ngày 0 chương
        assertEquals(4, w.activeDays)
        assertEquals(3, w.longestStreak) // 1→3/3
        assertEquals(d("2026-03-02") to 5, w.bestDay)
        assertEquals(Month.MARCH to 8, w.bestMonth)
        assertEquals(DayOfWeek.MONDAY, w.bestWeekday) // 02/03/2026 là thứ Hai
    }

    @Test fun namTrong() {
        val w = wrapOf(emptyMap(), 2026)
        assertEquals(0, w.chapters); assertEquals(0, w.longestStreak); assertEquals(null, w.bestDay)
    }
}
