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

    private fun roles(p: String, prev: String? = null) = dialogParts(p, prev).map { it.second }

    @Test fun gioiTheoLoiDanSau() {
        assertEquals(listOf('M', 'N'), roles("“Ngươi tới rồi.” Hắn lạnh lùng nói."))
        assertEquals(listOf('F', 'N'), roles("“Đa tạ công tử.” Thiếu nữ cúi đầu."))
    }

    @Test fun haiChamTruocUuTienChuNgu() {
        assertEquals(listOf('N', 'F'), roles("Nàng nhìn hắn, khẽ cười nói: “Chàng về rồi.”"))
        assertEquals(listOf('M', 'N', 'F'), roles("“Đi thôi.” Hắn nói, nàng gật đầu: “Được.”"))
    }

    @Test fun laoBaKhongPhaiNam() = assertEquals(listOf('N', 'F'), roles("Lão bà bà chống gậy: “Cút!”"))

    @Test fun doanChiCoThoaiLayDoanTruoc() {
        assertEquals(listOf('M'), roles("“Giết!”", prev = "Lão giả gầm lên:"))
        assertEquals(listOf('?'), roles("“Giết!”", prev = "Gió thổi qua."))
    }

    @Test fun khongNhamChuTrongTu() = assertEquals(listOf('?', 'N'), roles("“Ừ.” Không ai đáp."))
}
