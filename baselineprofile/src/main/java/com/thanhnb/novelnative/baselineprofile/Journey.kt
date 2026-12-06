package com.thanhnb.novelnative.baselineprofile

import android.content.Intent
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until

const val PACKAGE = "com.thanhnb.novelnative"

/**
 * Hành trình chỉ ĐỌC: app chạy trên server prod nên tuyệt đối không mở chương (ghi tiến độ + xếp hàng dịch),
 * không vào Tu Tiên (gọi RPC tu luyện). Tủ truyện → Khám phá (cuộn, mở Detail) → Lịch âm.
 * Màn đọc thì đi qua truyện mẫu cứng ([readDemo]) — không chạm server.
 */
fun MacrobenchmarkScope.browse() {
    device.wait(Until.hasObject(By.text("Khám phá")), 15_000)
    tab("Khám phá")
    device.waitForIdle()
    scrollMain()
    // Detail chỉ GET. Nhấn thẻ truyện ("702 chương"), KHÔNG nhấn "Đọc ngay" ở banner (mở chương)
    // bìa thu lên khi cuộn → Compose dựng lại nút, UiObject2 cũ hay StaleObjectException: chờ yên rồi tìm lại, thử 3 lần
    device.waitForIdle()
    if ((1..3).any { runCatching { device.findObject(By.textEndsWith(" chương"))!!.click() }.isSuccess }) {
        device.waitForIdle()
        scrollMain()
        device.pressBack()
        device.waitForIdle()
    }
    tab("Lịch âm")
    scrollMain()
    tab("Tủ truyện")
}

/**
 * Màn đọc với truyện mẫu cứng (Demo.kt, chỉ bản debug): không cần đăng nhập, không gọi server.
 * Cuộn hết chương 1 sang chương 2 (nối chương), rồi đổi sang lật trang lật vài trang, trả lại chế độ cuộn.
 */
fun MacrobenchmarkScope.readDemo() {
    startActivityAndWait(
        Intent(Intent.ACTION_MAIN).setClassName(PACKAGE, "$PACKAGE.MainActivity")
            .putExtra("novel", -1).putExtra("read_index", 1).putExtra("read_title", "Truyện mẫu"),
    )
    device.wait(Until.hasObject(By.textContains("Lâm Phong")), 10_000)
    val x = device.displayWidth / 2
    val (top, bottom) = device.displayHeight * 2 / 10 to device.displayHeight * 8 / 10
    // 40 bước ≈ 200 ms: vuốt nhanh hơn (5 bước ≈ 25 ms) màn đọc không nhận thành cử chỉ cuộn
    repeat(8) { device.swipe(x, bottom, x, top, 40); device.waitForIdle() }
    if (readMode("Lật trang")) {
        val y = device.displayHeight / 2
        repeat(6) { device.swipe(device.displayWidth * 8 / 10, y, device.displayWidth * 2 / 10, y, 30); device.waitForIdle() }
        readMode("Cuộn")
    }
}

/** Mở Cài đặt đọc → chọn chế độ. Header ẩn khi cuộn xuống nên vuốt ngược một chút cho nó hiện. */
private fun MacrobenchmarkScope.readMode(name: String): Boolean {
    val x = device.displayWidth / 2
    if (!device.hasObject(By.desc("Cài đặt đọc"))) { device.swipe(x, device.displayHeight * 4 / 10, x, device.displayHeight * 6 / 10, 10); device.waitForIdle() }
    if (!device.hasObject(By.desc("Cài đặt đọc"))) { device.click(x, device.displayHeight / 2); device.waitForIdle() }
    device.findObject(By.desc("Cài đặt đọc"))?.click() ?: return false
    device.wait(Until.hasObject(By.text(name)), 3_000)
    device.findObject(By.text(name))?.click() ?: return false
    device.pressBack()
    device.waitForIdle()
    return true
}

private fun MacrobenchmarkScope.tab(name: String) {
    device.findObject(By.text(name))?.click()
    device.wait(Until.hasObject(By.text(name)), 3_000)
    device.waitForIdle()
}

private fun MacrobenchmarkScope.scrollMain() {
    // Vuốt theo toạ độ: Compose dựng lại nút cuộn (bìa thu lên) nên UiObject2.fling hay dính StaleObjectException
    val x = device.displayWidth / 2
    val (top, bottom) = device.displayHeight * 3 / 10 to device.displayHeight * 7 / 10
    repeat(2) { device.swipe(x, bottom, x, top, 8); device.waitForIdle() }
    device.swipe(x, top, x, bottom, 8)
    device.waitForIdle()
}
