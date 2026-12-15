package com.thanhnb.novelnative

import org.junit.Assert.assertEquals
import org.junit.Test

class DialogSplitTest {
    @Test fun tachLoiDanVaLoiThoai() = assertEquals(
        listOf("Hắn cười: " to false, "“Ngươi tới rồi.”" to true, " Nàng gật đầu." to false),
        dialogSplit("Hắn cười: “Ngươi tới rồi.” Nàng gật đầu."),
    )

    @Test fun ngoacThangVaNgoacGoc() {
        assertEquals(listOf("\"Đi!\"" to true), dialogSplit("\"Đi!\""))
        assertEquals(listOf("「Dừng tay」" to true, "hắn quát." to false), dialogSplit("「Dừng tay」hắn quát."))
    }

    @Test fun ngoacLechThiPhanSauLaLoiDan() = assertEquals(
        listOf("“A”" to true, " rồi “B chưa đóng" to false),
        dialogSplit("“A” rồi “B chưa đóng"),
    )

    @Test fun boKhucChiCoDauCau() = assertEquals(listOf("“Được.”" to true), dialogSplit("“Được.” ."))
}
