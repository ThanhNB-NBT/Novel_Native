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
}
