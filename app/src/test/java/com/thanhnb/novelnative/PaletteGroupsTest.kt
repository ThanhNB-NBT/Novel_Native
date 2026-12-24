package com.thanhnb.novelnative

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Bảng màu chỉ hiện màu nhấn qua [accentGroups]: thiếu hoặc sai tên là màu đó không chọn được nữa. */
class PaletteGroupsTest {
    @Test fun everyAccentIsInExactlyOneGroup() =
        assertEquals(accents.map { it.name }.sorted(), accentGroups.flatMap { it.second }.sorted())

    @Test fun presetsPointAtRealColors() =
        assertTrue(presets.all { (_, a, p) -> a in accents.indices && p in papers.indices })
}
