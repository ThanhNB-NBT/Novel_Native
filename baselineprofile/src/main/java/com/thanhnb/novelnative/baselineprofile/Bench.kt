package com.thanhnb.novelnative.baselineprofile

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.TraceSectionMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Số đo trước/sau tối ưu (TOI_UU_HIEU_NANG.md, Đợt 0): khởi động lạnh + khung hình khi duyệt và khi đọc truyện mẫu.
 * Chạy: tools/bench.ps1. Chạy trên build type benchmark của :app (như release, không debuggable).
 */
@OptIn(ExperimentalMetricApi::class)
@RunWith(AndroidJUnit4::class)
class Bench {
    @get:Rule val rule = MacrobenchmarkRule()

    // Tổng/số lần recompose: tách phần việc của Compose khỏi tốc độ vẽ (máy ảo vẽ chậm làm khung hình nào cũng ~25 ms)
    private val frames = listOf(
        FrameTimingMetric(),
        TraceSectionMetric("Recomposer:recompose", TraceSectionMetric.Mode.Sum),
    )

    @Test fun startup() = rule.measureRepeated(PACKAGE, listOf(StartupTimingMetric()), CompilationMode.DEFAULT, StartupMode.COLD, iterations = 5) {
        pressHome()
        startActivityAndWait()
    }

    @Test fun browse() = rule.measureRepeated(PACKAGE, frames, CompilationMode.DEFAULT, StartupMode.WARM, iterations = 3) {
        startActivityAndWait()
        browse()
    }

    @Test fun read() = rule.measureRepeated(PACKAGE, frames, CompilationMode.DEFAULT, StartupMode.WARM, iterations = 3) {
        readDemo()
    }
}
