package com.thanhnb.novelnative

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.paint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.MeshGradientPainter
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month

/** Số liệu một năm đọc, tính từ nhật ký đọc trên máy (ReadLog: số chương mỗi ngày). */
data class Wrap(
    val chapters: Int, val activeDays: Int, val longestStreak: Int,
    val bestDay: Pair<LocalDate, Int>?, val bestMonth: Pair<Month, Int>?, val bestWeekday: DayOfWeek?,
)

fun wrapOf(days: Map<LocalDate, Int>, year: Int): Wrap {
    val y = days.filter { (d, n) -> d.year == year && n > 0 }
    var longest = 0; var run = 0; var prev: LocalDate? = null
    for (d in y.keys.sorted()) {
        run = if (prev != null && d == prev.plusDays(1)) run + 1 else 1
        longest = maxOf(longest, run); prev = d
    }
    return Wrap(
        chapters = y.values.sum(), activeDays = y.size, longestStreak = longest,
        bestDay = y.maxByOrNull { it.value }?.toPair(),
        bestMonth = y.entries.groupBy { it.key.month }.mapValues { e -> e.value.sumOf { it.value } }.maxByOrNull { it.value }?.toPair(),
        bestWeekday = y.entries.groupBy { it.key.dayOfWeek }.mapValues { e -> e.value.sumOf { it.value } }.maxByOrNull { it.value }?.key,
    )
}

private val weekday = mapOf(
    DayOfWeek.MONDAY to "Thứ Hai", DayOfWeek.TUESDAY to "Thứ Ba", DayOfWeek.WEDNESDAY to "Thứ Tư", DayOfWeek.THURSDAY to "Thứ Năm",
    DayOfWeek.FRIDAY to "Thứ Sáu", DayOfWeek.SATURDAY to "Thứ Bảy", DayOfWeek.SUNDAY to "Chủ nhật",
)
private const val CHARS_PER_CHAPTER = 3500f // shortcut: ước lượng độ dài chương dịch; muốn chính xác thì ghi số ký tự thật vào ReadLog

/** Tổng kết năm kiểu "Wrapped": các thẻ vuốt ngang trên nền mesh gradient màu nhấn, thẻ nào cũng chia sẻ được thành ảnh. */
@Composable
fun WrappedScreen() {
    val uid = Session.user?.id
    val year = LocalDate.now().let { if (it.monthValue == 1 && it.dayOfMonth <= 15) it.year - 1 else it.year } // nửa đầu tháng 1 vẫn xem năm cũ
    val w = remember { wrapOf(ReadLog.days(), year) }
    val prof = load("profile", uid) { Api.profile() }.res?.getOrNull()
    val shelf = load("library", uid) { Api.library() }.res?.getOrNull().orEmpty()
    val far = remember(shelf) { shelf.filter { (it.curChapter ?: 0) > 0 }.sortedByDescending { it.curChapter }.take(3) }
    val genres = remember(shelf) { Api.topGenres(shelf, 3) }
    val hours = w.chapters * CHARS_PER_CHAPTER / ReadSpeed.cpm / 60f

    val cards = buildList<@Composable () -> Unit> {
        add { Big("Năm $year", "của ${prof?.name ?: "bạn"} ở Gác Truyện", "Vuốt sang để xem lại một năm đọc truyện") }
        if (w.chapters == 0) add { Big("Chưa có số liệu", "Nhật ký đọc trên máy này còn trống", "Đọc vài chương, cuối năm quay lại nhé") }
        else {
            add { Big("${w.chapters}", "chương đã đọc", if (hours >= 1) "≈ ${"%.0f".format(hours)} giờ đắm chìm trong truyện" else "≈ ${"%.0f".format(hours * 60)} phút đọc truyện") }
            add { Big("${w.activeDays}", "ngày có đọc", "Chuỗi dài nhất: ${w.longestStreak} ngày liền") }
            w.bestDay?.let { (d, n) ->
                add {
                    Big("$n", "chương trong ngày ${d.dayOfMonth}/${d.monthValue}", listOfNotNull(
                        w.bestMonth?.let { (m, c) -> "Tháng ${m.value} đọc nhiều nhất ($c chương)" },
                        w.bestWeekday?.let { "Bạn hay đọc vào ${weekday[it]}" },
                    ).joinToString("\n"))
                }
            }
        }
        if (far.isNotEmpty()) add { Novels(far) }
        if (genres.isNotEmpty()) add { Big(genres[0].first, "thể loại bạn mê nhất", genres.drop(1).joinToString(" · ") { it.first }.ifEmpty { " " }) }
        add { Big("Hẹn ${year + 1}", "Gác Truyện vẫn để đèn chờ bạn", "Bấm chia sẻ để khoe năm đọc của mình") }
    }

    val pager = rememberPagerState { cards.size }
    val layers = List(cards.size) { rememberGraphicsLayer() }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    val palette = listOf(cs.primary, cs.secondary, cs.tertiary).map { lerp(it, Color.Black, .35f) }
    Box(Modifier.fillMaxSize()) {
        HorizontalPager(pager, Modifier.fillMaxSize()) { i ->
            val mesh = remember(i, palette) {
                MeshGradientPainter(2, 2, true) {
                    for (r in 0..2) for (c in 0..2) {
                        val p = if (r == 1 && c == 1) Offset(.35f + .1f * (i % 3), .6f - .08f * (i % 4)) else Offset(c / 2f, r / 2f)
                        setVertex(r, c, p, palette[(r + c + i) % palette.size])
                    }
                }
            }
            // vẽ thẻ vào layer để chia sẻ đúng cái đang thấy (trừ nút đóng/chia sẻ nằm ngoài layer)
            Box(
                Modifier.fillMaxSize().drawWithContent { layers[i].record { this@drawWithContent.drawContent() }; drawLayer(layers[i]) }
                    .paint(mesh, contentScale = ContentScale.FillBounds),
            ) {
                Column(Modifier.fillMaxSize().systemBarsPadding().padding(28.dp, 72.dp, 28.dp, 96.dp), verticalArrangement = Arrangement.Center) { cards[i]() }
                Text("Gác Truyện · $year", Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 28.dp), color = Color.White.copy(.7f), style = monoStyle(12, Color.White.copy(.7f)))
            }
        }
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(Nav::pop) { Icon(Icons.Rounded.Close, "Đóng", tint = Color.White) }
            Text("${pager.currentPage + 1}/${cards.size}", Modifier.weight(1f), color = Color.White.copy(.8f), textAlign = TextAlign.Center)
            IconButton({
                scope.launch {
                    val bmp = layers[pager.currentPage].toImageBitmap().asAndroidBitmap()
                    if (!shareImage(ctx, bmp, "wrapped_$year.png")) Mascot.say("Không chia sẻ được ảnh", OrbMood.Sad)
                }
            }) { Icon(Icons.Rounded.Share, "Chia sẻ thẻ này", tint = Color.White) }
        }
    }
}

@Composable
private fun Big(value: String, label: String, note: String) {
    Text(value, color = Color.White, fontFamily = Jakarta, fontWeight = FontWeight.ExtraBold, fontSize = if (value.length > 8) 44.sp else 76.sp, lineHeight = 80.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Text(label, color = Color.White, fontFamily = Jakarta, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 28.sp)
    Spacer(Modifier.height(18.dp))
    Text(note, color = Color.White.copy(.82f), style = MaterialTheme.typography.bodyLarge)
}

@Composable
private fun Novels(list: List<Novel>) {
    Text("Những truyện bạn đi xa nhất", color = Color.White, fontFamily = Jakarta, fontWeight = FontWeight.ExtraBold, fontSize = 28.sp, lineHeight = 34.sp)
    Spacer(Modifier.height(20.dp))
    list.forEachIndexed { i, n ->
        Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${i + 1}", Modifier.width(32.dp), color = Color.White.copy(.7f), fontFamily = Jakarta, fontWeight = FontWeight.Bold, fontSize = 22.sp)
            Cover(n.cover, 56.dp, 78.dp, label = n.title)
            Column(Modifier.padding(start = 14.dp)) {
                Text(n.title, color = Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("Chương ${n.curChapter}", color = Color.White.copy(.75f), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

/** Lưu ảnh vào cache/updates (thư mục FileProvider đã khai) rồi mở share sheet; true = đã mở được. */
suspend fun shareImage(ctx: Context, bmp: Bitmap, name: String): Boolean = runCatching {
    val f = withContext(Dispatchers.IO) {
        File(File(ctx.cacheDir, "updates").apply { mkdirs() }, name).also { f -> f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }
    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.updates", f)
    val send = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    ctx.startActivity(Intent.createChooser(send, "Chia sẻ").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}.isSuccess
