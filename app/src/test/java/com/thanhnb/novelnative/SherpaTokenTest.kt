package com.thanhnb.novelnative

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SherpaTokenTest {
    @Test fun giuAmViMotKyTu() {
        assertTrue(sherpaToken("a 14"))
        assertTrue(sherpaToken("ɪ 74"))
        assertTrue(sherpaToken("  3")) // khoảng trắng cũng là một âm vị
    }

    @Test fun boNguyenAmDoi() = assertFalse(sherpaToken("aɪ 161"))
}
