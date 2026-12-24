package com.thanhnb.novelnative

import org.junit.Assert.assertEquals
import org.junit.Test

class ParseTest {
    @Test fun geminiModelsFallBackToWorkerDefaults() {
        val m = parseGeminiModels(" gemini-a 10/1000/50 , gemini-b 1/x/2 ,, gemini-c")
        assertEquals(listOf("gemini-a", "gemini-b", "gemini-c"), m.map { it.name })
        assertEquals(listOf(10, 1000, 50), m[0].let { listOf(it.rpm, it.tpm, it.rpd) })
        assertEquals(listOf(5, 250000, 20), m[1].let { listOf(it.rpm, it.tpm, it.rpd) }) // trần hỏng → mặc định như worker
        assertEquals(listOf(5, 250000, 20), m[2].let { listOf(it.rpm, it.tpm, it.rpd) })
    }

    @Test fun releaseLinesStripsMarkdown() {
        val body = "## What's Changed\n- Sửa **nhảy chương** sớm\n* `Detail` cuộn được\n\n### Ghi chú\n**Full Changelog**: x"
        assertEquals(listOf("• Sửa nhảy chương sớm", "• Detail cuộn được", "Ghi chú"), releaseLines(body))
    }

    @Test fun sourceDateReadsVietnamese() {
        assertEquals("05/09/2026", Api.ngayViet("2026-09-05"))
        assertEquals("05/09/2026", Api.ngayViet("2026-09-05T10:00:00+00:00"))
        assertEquals("hôm qua", Api.ngayViet("hôm qua"))
    }

    @Test fun friendlyErrors() {
        assertEquals("Không kết nối được máy chủ — kiểm tra mạng", friendly(java.net.SocketTimeoutException()))
        assertEquals("Lỗi không rõ", friendly(null))
    }

    @Test fun allPagesReadsPastThePostgrestCap() = kotlinx.coroutines.runBlocking {
        for (n in listOf(0, 3, 1000, 2000, 5965)) {
            val rows = List(n) { it }
            assertEquals(rows, allPages { off -> rows.drop(off).take(1000) })
        }
    }

    @Test fun progressKeptOnlyForTemporaryErrors() {
        assertEquals(listOf(401, 408, 429, 500, 503), listOf(400, 401, 403, 404, 408, 409, 429, 500, 503).filter(::retryLater))
    }
}
