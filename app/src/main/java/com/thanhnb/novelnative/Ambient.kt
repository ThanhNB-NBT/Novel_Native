package com.thanhnb.novelnative

import android.graphics.Color as AColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Màu "khí quyển" lấy từ bìa truyện (bản native của ambient.dart): màu chủ đạo, ưu tiên điểm ảnh bão hoà
 * để bìa trắng-đen không ra màu bùn. null khi chưa tải xong / lỗi → giao diện giữ nền thường.
 */
@Composable
fun rememberAmbient(cover: String?): Color? = rememberCover(cover) { dominant(it) }

/**
 * 9 màu cho nền mesh gradient trang Chi tiết: màu chủ đạo của từng ô lưới 3×3 trên bìa (hàng trước, cột sau),
 * ô nào toàn đen/trắng thì lấy màu chủ đạo cả bìa. null khi chưa tải xong / bìa không có màu.
 */
@Composable
fun rememberCoverMesh(cover: String?): List<Color>? = rememberCover(cover) { b ->
    val all = dominant(b) ?: return@rememberCover null
    List(9) { i -> dominant(b, i % 3, i / 3) ?: all }
}

@Composable
private fun <T> rememberCover(cover: String?, pick: (android.graphics.Bitmap) -> T?): T? {
    val ctx = LocalContext.current
    val c by produceState<T?>(null, cover) {
        value = null
        if (cover.isNullOrEmpty()) return@produceState
        value = runCatching {
            val req = ImageRequest.Builder(ctx).data(Api.thumb(cover, 96)).size(48).allowHardware(false).build()
            val bmp = (SingletonImageLoader.get(ctx).execute(req) as? SuccessResult)?.image?.toBitmap() ?: return@runCatching null
            withContext(Dispatchers.Default) { pick(bmp) }
        }.getOrNull()
    }
    return c
}

/** Màu chủ đạo của cả bìa, hoặc của ô ([cx], [cy]) trong lưới 3×3 khi truyền vào. */
private fun dominant(b: android.graphics.Bitmap, cx: Int = -1, cy: Int = -1): Color? {
    var r = 0.0; var g = 0.0; var bl = 0.0; var w = 0.0
    val hsv = FloatArray(3)
    val xs = if (cx < 0) 0 until b.width else (b.width * cx / 3) until (b.width * (cx + 1) / 3)
    val ys = if (cy < 0) 0 until b.height else (b.height * cy / 3) until (b.height * (cy + 1) / 3)
    for (y in ys) for (x in xs) {
        val p = b.getPixel(x, y)
        AColor.colorToHSV(p, hsv)
        if (hsv[2] < .15f || (hsv[1] < .08f && hsv[2] > .9f)) continue // bỏ gần đen và gần trắng
        val wt = (hsv[1] * hsv[1] + .02).toDouble()
        r += AColor.red(p) * wt; g += AColor.green(p) * wt; bl += AColor.blue(p) * wt; w += wt
    }
    if (w == 0.0) return null
    return Color((r / w).toInt(), (g / w).toInt(), (bl / w).toInt())
}
