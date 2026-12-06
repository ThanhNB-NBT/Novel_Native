package com.thanhnb.novelnative

/**
 * Truyện mẫu cho hành trình đo/sinh baseline profile (module :baselineprofile): mở màn đọc không cần đăng nhập,
 * không gọi server prod. Chỉ bản debug nhận id này — bản phát hành không có đường vào.
 * shortcut: cổng theo BuildConfig.DEBUG vì profile đang sinh từ bản debug; sinh từ release (plugin baselineprofile) thì đổi sang build type benchmark.
 */
const val DEMO_NOVEL = -1
const val DEMO_CHAPTERS = 3

fun isDemo(novelId: Int) = BuildConfig.DEBUG && novelId == DEMO_NOVEL

internal val demoTerms = listOf("Lâm Phong", "Thanh Vân Tông", "Trúc Cơ", "Linh Khí")

private val sentences = listOf(
    "Gió núi thổi qua rừng trúc, lá xào xạc như tiếng người thì thầm.",
    "Lâm Phong ngồi xếp bằng trên tảng đá xanh, hai mắt khép hờ, cảm nhận Linh Khí trong trời đất chậm rãi tụ về đan điền.",
    "Xa xa, chuông sớm của Thanh Vân Tông vọng lại từng hồi trầm đục.",
    "Hắn biết, muốn bước vào Trúc Cơ thì một năm nay không thể lơ là dù chỉ một ngày.",
    "Mặt trời nhô lên khỏi biển mây, nhuộm cả dãy núi một màu vàng nhạt.",
    "Bên dưới thung lũng, đám đệ tử ngoại môn đã bắt đầu gánh nước, bổ củi, tiếng cười nói rộn ràng.",
    "Một con hạc trắng lượn vòng trên đỉnh núi rồi đáp xuống cành tùng già.",
    "Trong lòng hắn chợt dâng lên một cảm giác khó tả, như thể có thứ gì đó đang chờ hắn ở cuối con đường.",
)

private val lines = listOf(
    "“Sư huynh, trưởng lão gọi huynh lên đại điện!”",
    "“Ta biết rồi.” Lâm Phong mở mắt, khẽ gật đầu.",
    "“Lần này là chuyện gì?”",
    "“Nghe nói… có người của Huyết Sát Môn xuất hiện ở chân núi.”",
)

/** Chương mẫu: đoạn dài ngắn khác nhau xen thoại, đủ để chạy nhánh xuống dòng, chia trang, gạch chân thuật ngữ. */
fun demoChapter(index: Int): Chapter? {
    if (index !in 1..DEMO_CHAPTERS) return null
    val paras = List(42) { i ->
        if (i % 5 == 3) lines[(i / 5 + index) % lines.size]
        else List(1 + (i * 7 + index) % 6) { k -> sentences[(i + k + index) % sentences.size] }.joinToString(" ")
    }
    return Chapter(index, "Chương $index: Gió sớm trên núi Thanh Vân", "done", paras)
}

fun demoToc() = List(DEMO_CHAPTERS) { ChapterRef(it + 1, "Chương ${it + 1}: Gió sớm trên núi Thanh Vân", true) }
