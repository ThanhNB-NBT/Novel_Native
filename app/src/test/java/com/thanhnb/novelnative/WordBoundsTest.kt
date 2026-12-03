package com.thanhnb.novelnative

import org.junit.Assert.assertEquals
import org.junit.Test

class WordBoundsTest {
    @Test fun demTheoRanhGioiTu() {
        // cùng luật với _replace_word: "em" trong "xem"/"Đem" không tính
        assertEquals(2, WordBounds.count("Đem em đi, xem em", "em"))
        assertEquals(1, WordBounds.count("“Lâm Phong” nói.", "Lâm Phong"))
    }

    @Test fun chuNfdKhongBiCatGiuaChu() {
        val s = "học sinh" // "học" dạng NFD
        assertEquals(0 to 4, WordBounds.selectAt(s, 1))
    }

    @Test fun botTungTuOHaiDau() {
        val s = "Lâm Phong cười lạnh"
        assertEquals(4, WordBounds.shrinkLeft(s, 0, 9))
        assertEquals(0, WordBounds.shrinkLeft(s, 0, 3)) // còn một từ → giữ
        assertEquals(14, WordBounds.shrinkRight(s, 0, 19))
        assertEquals(3, WordBounds.shrinkRight(s, 0, 3))
    }
}
