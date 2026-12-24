package com.thanhnb.novelnative

import com.thanhnb.novelnative.ContinueWidget.Look
import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetLookTest {
    @Test fun moiCoOCoBoCucRieng() {
        listOf(
            Triple(160f, 90f, Look.Row), Triple(380f, 70f, Look.Row),
            Triple(170f, 200f, Look.Tall), Triple(170f, 400f, Look.Tall), Triple(360f, 420f, Look.Tall),
            Triple(380f, 120f, Look.Wide), Triple(380f, 210f, Look.Wide), Triple(380f, 300f, Look.Large),
            Triple(0f, 0f, Look.Wide),
        ).forEach { (w, h, want) -> assertEquals("$w x $h", want, ContinueWidget.look(w, h)) }
    }

    @Test fun mauTheoBangMauTrongApp() {
        val (sang, toi) = ContinueWidget.tones(1, 2, 0)
        assertEquals(papers[2].surface, sang.bg)
        assertEquals(papers[2].dSurface, toi.bg)
        ContinueWidget.tones(1, 2, 1).let { (a, b) -> assertEquals(sang.bg, a.bg); assertEquals(sang.bg, b.bg) } // ép Sáng
        ContinueWidget.tones(1, 2, 2).let { (a, b) -> assertEquals(toi.bg, a.bg); assertEquals(toi.bg, b.bg) } // ép Tối
        assertEquals(papers[0].surface, ContinueWidget.tones(999, 999, 0).first.bg)
    }
}
