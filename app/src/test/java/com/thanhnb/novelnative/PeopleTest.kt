package com.thanhnb.novelnative

import org.junit.Assert.assertEquals
import org.junit.Test

class PeopleTest {
    @Test fun gomTheoTenKhongPhanBietHoaThuong() {
        val p = peopleOf(listOf(
            ChapterRecap(12, "", listOf("Hàn Lập" to "đột phá", "Mặc Đại Phu" to "bày kế")),
            ChapterRecap(11, "", listOf("hàn lập" to "luyện đan")),
            ChapterRecap(10, "", listOf("Hàn Lập" to "vào cốc", " " to "bỏ")),
        ))
        assertEquals(listOf("Hàn Lập", "Mặc Đại Phu"), p.map { it.name })
        assertEquals(10, p[0].first)
        assertEquals(3, p[0].count)
        assertEquals(listOf(12 to "đột phá", 11 to "luyện đan", 10 to "vào cốc"), p[0].recent)
    }
}

class CardsTest {
    @org.junit.Test
    fun `ho so truoc, nguoi chi co trong tom tat chuong noi sau, khop ten khong phan biet hoa thuong`() {
        val people = peopleOf(listOf(ChapterRecap(3, "x", listOf("lôi trì" to "xây tháp", "Harley" to "canh"))))
        val cards = cardsOf(listOf(CharProfile("Lôi Trì", "Nhân vật chính", "Người chơi kẹt", "dựng tháp")), people)
        org.junit.Assert.assertEquals(listOf("Lôi Trì", "Harley"), cards.map { it.name })
        org.junit.Assert.assertEquals(3, cards[0].person?.first)
        org.junit.Assert.assertNull(cards[1].profile)
    }
}
