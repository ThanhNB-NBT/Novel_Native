package com.thanhnb.novelnative

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShareSearchTest {
    @Test fun sharedTitleKeepsOnlyTheName() {
        val url = "https://www.69shuba.com/book/123.htm"
        assertEquals("凡人修仙传", sharedTitle("凡人修仙传最新章节_凡人修仙传全文阅读_忘语_69书吧", url))
        assertEquals("凡人修仙传", sharedTitle("《凡人修仙传》忘语 著-起点中文网", url))
        assertEquals("诡秘之主", sharedTitle("诡秘之主-爱潜水的乌贼", url))
        assertEquals("Phàm Nhân Tu Tiên", sharedTitle("Đọc truyện Phàm Nhân Tu Tiên - TruyenFull", url))
        assertEquals("Quỷ Bí Chi Chủ", sharedTitle("Trang nào đó", "“Quỷ Bí Chi Chủ”\n $url")) // đoạn bôi đen thắng tiêu đề trang
        assertEquals("", sharedTitle(null, url)) // chỉ có link → để trống cho người dùng gõ
        assertEquals(100, sharedTitle("a".repeat(300), null).length)
    }

    @Test fun likePatternEscapesAndLoosensAccents() {
        assertEquals("%Tr__ng%", likePattern("Trươ" + "ng"))
        assertEquals("%50\\%\\_a%", likePattern("50%_a"))
    }

    @Test fun snippetPointsAtTheMatch() {
        val text = "Mở đầu. ".repeat(20) + "Đan Điền của hắn\nnóng lên. " + "Hết. ".repeat(40)
        val (s, at) = snippet(text, "đan điền")!!
        assertEquals("Đan Điền", s.substring(at, at + 8))
        assertEquals(true, s.startsWith("…") && s.endsWith("…") && '\n' !in s)
        assertEquals("abc" to 0, snippet("abc", "ABC"))
        assertEquals(12, findWord("ánh quang, “Quan” tới", "quan")) // trọn tiếng: bỏ qua "quang"
        assertNull(snippet("dan dien", "đan điền"))
    }
}
