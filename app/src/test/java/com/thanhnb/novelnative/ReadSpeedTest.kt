package com.thanhnb.novelnative

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReadSpeedTest {
    @Test fun learnsBlendedSpeed() = assertEquals(900f * .7f + 1200f * .3f, ReadSpeed.next(900f, 3600f, 180_000)!!, .01f)
    @Test fun skipsTooShort() = assertNull(ReadSpeed.next(900f, 3600f, 20_000))
    @Test fun skipsImplausible() = assertNull(ReadSpeed.next(900f, 600f, 600_000)) // 60 ký tự/phút: bỏ máy đó
    @Test fun labels() {
        assertEquals("1 phút", ReadSpeed.label(100f, 900f))
        assertEquals("6 phút", ReadSpeed.label(5400f, 900f))
        assertEquals("2h05", ReadSpeed.label(900f * 125, 900f))
        assertEquals("125h", ReadSpeed.label(900f * (125 * 60 + 23), 900f))
    }
}

class NotesMarkdownTest {
    @Test fun groupsByNovelAndQuotes() {
        val md = notesMarkdown(listOf(
            SavedNote(1, "Truyện A", 3, 0, "Dòng một\nDòng hai", "hay", 0),
            SavedNote(1, "Truyện A", 1, 2, "Mở đầu", "", 0),
        ))
        assertEquals("# Ghi chú Gác Truyện\n\n## Truyện A\n\n### Chương 1\n\n> Mở đầu\n\n### Chương 3\n\n> Dòng một\n> Dòng hai\n\nhay\n", md)
    }
}
