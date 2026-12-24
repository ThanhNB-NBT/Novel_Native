package com.thanhnb.novelnative

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.content.res.ResourcesCompat
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import android.os.Handler
import android.os.Looper

/** Một đoạn đã lưu: giữ nguyên văn đoạn để vẫn hiện đúng khi bản dịch chương đổi. */
data class SavedNote(val novelId: Int, val title: String, val chapter: Int, val idx: Int, val text: String, val note: String, val at: Long)

// shortcut: chỉ lưu trên máy, chưa đồng bộ; cần đồng bộ thì thêm bảng server có RLS theo user
object Notes {
    const val MAX_NOTE = 500
    const val MAX_ITEMS = 2000
    private val items = mutableStateListOf<SavedNote>()
    private var loaded = false

    private fun file(ctx: Context) = File(ctx.filesDir, "notes.json")

    private val main = Handler(Looper.getMainLooper())
    private val writer = Executors.newSingleThreadExecutor() // một luồng: các lần ghi giữ đúng thứ tự

    private fun read(ctx: Context): List<SavedNote> = buildList {
        runCatching {
            val a = JSONArray(file(ctx).takeIf { it.exists() }?.readText() ?: "[]")
            for (i in 0 until a.length()) a.getJSONObject(i).let {
                add(SavedNote(it.getInt("n"), it.optString("t"), it.getInt("c"), it.getInt("i"), it.optString("x"), it.optString("m"), it.optLong("at")))
            }
        }
    }

    /** Đọc file trên luồng nền lúc mở app (như HanViet); all() trên Main chỉ tự đọc nếu bị gọi trước khi nạp xong. */
    fun preload(ctx: Context) {
        val app = ctx.applicationContext
        writer.execute { val l = read(app); main.post { if (!loaded) { loaded = true; items += l } } }
    }

    /** Danh sách là state của Compose nên màn nào đọc nó đều tự vẽ lại khi lưu/xoá. Chỉ gọi trên Main. */
    fun all(ctx: Context): List<SavedNote> {
        if (!loaded) { loaded = true; items += read(ctx) }
        return items
    }

    fun find(ctx: Context, novelId: Int, chapter: Int, idx: Int) = all(ctx).firstOrNull { it.novelId == novelId && it.chapter == chapter && it.idx == idx }

    /** Thêm hoặc cập nhật theo (truyện, chương, đoạn). Trả về lời báo lỗi, null = xong; ghi đĩa lỗi thì hoàn lại và báo qua [onErr]. */
    fun put(ctx: Context, e: SavedNote, onErr: (String) -> Unit = {}): String? {
        val list = all(ctx)
        val at = list.indexOfFirst { it.novelId == e.novelId && it.chapter == e.chapter && it.idx == e.idx }
        if (at < 0 && list.size >= MAX_ITEMS) return "Đã đủ $MAX_ITEMS mục, hãy xoá bớt ở màn Ghi chú"
        val prev = items.toList()
        val n = e.copy(note = e.note.take(MAX_NOTE))
        if (at < 0) items.add(0, n) else items[at] = n
        save(ctx, prev, onErr)
        return null
    }

    fun remove(ctx: Context, e: SavedNote) {
        all(ctx)
        val prev = items.toList()
        items.removeAll { it.novelId == e.novelId && it.chapter == e.chapter && it.idx == e.idx }
        save(ctx, prev) {}
    }

    // ghi bản chụp trên luồng nền; ghi file tạm rồi đổi tên: mất điện giữa chừng vẫn còn bản cũ nguyên vẹn
    private fun save(ctx: Context, prev: List<SavedNote>, onErr: (String) -> Unit) {
        val snap = items.toList()
        val f = file(ctx)
        writer.execute {
            val ok = runCatching {
                val a = JSONArray()
                snap.forEach { a.put(JSONObject().put("n", it.novelId).put("t", it.title).put("c", it.chapter).put("i", it.idx).put("x", it.text).put("m", it.note).put("at", it.at)) }
                val tmp = File(f.parentFile, "notes.json.tmp")
                tmp.writeText(a.toString())
                check(tmp.renameTo(f))
            }.isSuccess
            // hoàn lại chỉ khi chưa có thay đổi mới hơn đè lên
            if (!ok) main.post { if (items.toList() == snap) { items.clear(); items.addAll(prev) }; onErr("Không ghi được ghi chú vào máy") }
        }
    }
}

/** Menu giữ-lâu một đoạn: sửa bản dịch · lưu/bỏ lưu trích dẫn · ghi chú · chia sẻ ảnh. [onEdit] mở form sửa bản dịch sẵn có. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ParaSheet(novelId: Int, title: String, chapter: Int, idx: Int, text: String, onEdit: () -> Unit, close: () -> Unit, hit: Int = -1, toast: (String) -> Unit) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val cur = Notes.find(ctx, novelId, chapter, idx)
    var noting by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf(cur?.note.orEmpty()) }
    // từ dưới ngón tay lúc nhấn giữ (cả cụm tên riêng) — hiện to ở đầu sheet, tô trong đoạn trích
    val word = if (hit >= 0) WordBounds.selectAt(text, hit) else null
    fun save(note: String, msg: String) {
        val err = Notes.put(ctx, SavedNote(novelId, title, chapter, idx, text, note, cur?.at ?: System.currentTimeMillis()), toast)
        toast(err ?: msg); close()
    }
    ModalBottomSheet(close, containerColor = cs.raised) {
        Column(Modifier.imePadding().padding(horizontal = 20.dp).padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            word?.let { (a, b) -> Text(text.substring(a, b), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = cs.primary) }
            Row(Modifier.height(IntrinsicSize.Min)) {
                Box(Modifier.width(3.dp).fillMaxHeight().clip(RoundedCornerShape(50)).background(cs.primary.copy(alpha = 0.5f)))
                Text(
                    buildAnnotatedString {
                        append(text)
                        word?.let { (a, b) -> addStyle(SpanStyle(color = cs.primary, fontWeight = FontWeight.SemiBold), a, b) }
                    },
                    Modifier.padding(start = 12.dp), maxLines = 3, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium, fontStyle = FontStyle.Italic, color = cs.onSurfaceVariant,
                )
            }
            if (noting) {
                OutlinedTextField(
                    draft, { if (it.length <= Notes.MAX_NOTE) draft = it }, Modifier.fillMaxWidth(), placeholder = { Text("Ghi chú của bạn") },
                    supportingText = { Text("${draft.length}/${Notes.MAX_NOTE}") }, maxLines = 5, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                )
                Button({ save(draft.trim(), "Đã lưu ghi chú") }, Modifier.align(Alignment.End).heightIn(min = 48.dp)) { Text("Lưu ghi chú") }
            } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionTile(Icons.Rounded.EditNote, if (word != null) "Sửa từ" else "Sửa bản dịch", true) { onEdit() }
                if (cur == null) ActionTile(Icons.Rounded.BookmarkAdd, "Trích dẫn") { save("", "Đã lưu trích dẫn") }
                else ActionTile(Icons.Rounded.BookmarkRemove, "Bỏ lưu") { Notes.remove(ctx, cur); toast("Đã bỏ lưu"); close() }
                ActionTile(Icons.Rounded.StickyNote2, if (cur?.note.isNullOrBlank()) "Ghi chú" else "Sửa ghi chú") { noting = true }
                ActionTile(Icons.Rounded.Share, "Chia sẻ") { if (!shareQuote(ctx, text, title, chapter)) toast("Không tạo được ảnh"); close() }
            }
        }
    }
}

/** Ô thao tác: biểu tượng trong vòng tròn + nhãn ngắn; [main] = thao tác chính, tô màu nhấn. */
@Composable
private fun RowScope.ActionTile(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, main: Boolean = false, click: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(
        Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).clickable(onClick = click).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier.size(52.dp).clip(RoundedCornerShape(50)).background(if (main) cs.primary else cs.surfaceContainerHighest),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, Modifier.size(24.dp), tint = if (main) cs.onPrimary else cs.onSurface) }
        Text(label, style = MaterialTheme.typography.labelMedium, color = if (main) cs.primary else cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Màn danh sách: nhóm theo truyện, chạm để mở chương, nút thùng rác xoá kèm "Hoàn tác". */
@Composable
fun NotesScreen() {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    val groups = Notes.all(ctx).groupBy { it.novelId }.values.sortedByDescending { g -> g.maxOf { it.at } }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            PageHeader("Trích dẫn và ghi chú của bạn", "Ghi chú", "记", back = true) {
                if (groups.isNotEmpty()) IconButton({
                    val send = Intent(Intent.ACTION_SEND).setType("text/markdown").putExtra(Intent.EXTRA_SUBJECT, "Ghi chú Gác Truyện").putExtra(Intent.EXTRA_TEXT, notesMarkdown(groups.flatten()))
                    runCatching { ctx.startActivity(Intent.createChooser(send, "Xuất ghi chú (Markdown)")) }
                }) { Icon(Icons.Rounded.IosShare, "Xuất ghi chú ra Markdown") }
            }
            if (groups.isEmpty()) Empty("Chưa có gì được lưu.\nGiữ lâu một đoạn khi đọc để lưu.", "Mở Tủ truyện", Nav::shelf)
            else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                groups.forEach { g ->
                    item(key = "h${g[0].novelId}", contentType = "h") { Eyebrow(g[0].title, Modifier.padding(start = 4.dp, top = 8.dp)) }
                    items(g.sortedBy { it.chapter * 10000 + it.idx }, key = { "${it.novelId}:${it.chapter}:${it.idx}" }, contentType = { "n" }) { n ->
                        PaperCard(onClick = { Nav.push(Screen.Read(n.novelId, n.title, n.chapter)) }) {
                            Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(n.text, maxLines = 4, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, fontStyle = FontStyle.Italic)
                                    if (n.note.isNotBlank()) Text(n.note, color = cs.primary, style = MaterialTheme.typography.bodyMedium)
                                    Text("Chương ${n.chapter}", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                                }
                                IconButton({
                                    Notes.remove(ctx, n)
                                    scope.launch {
                                        snack.currentSnackbarData?.dismiss()
                                        if (snack.showSnackbar("Đã xoá", "Hoàn tác", duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) Notes.put(ctx, n)
                                    }
                                }, Modifier.size(48.dp)) { Icon(Icons.Rounded.DeleteOutline, "Xoá ghi chú", tint = cs.onSurfaceVariant) }
                            }
                        }
                    }
                }
            }
        }
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
    }
}

/** Toàn bộ ghi chú dạng Markdown: mỗi truyện một mục, trích dẫn là blockquote, ghi chú riêng in sau. */
fun notesMarkdown(notes: List<SavedNote>): String = buildString {
    append("# Ghi chú Gác Truyện\n")
    notes.groupBy { it.novelId }.values.forEach { g ->
        append("\n## ").append(g[0].title).append('\n')
        g.sortedBy { it.chapter * 10000 + it.idx }.forEach { n ->
            append("\n### Chương ").append(n.chapter).append("\n\n")
            n.text.lines().forEach { append("> ").append(it).append('\n') }
            if (n.note.isNotBlank()) append('\n').append(n.note.trim()).append('\n')
        }
    }
}

/** Vẽ trích dẫn ra ảnh PNG 1080 rộng rồi mở share sheet; true = đã mở được. */
fun shareQuote(ctx: Context, text: String, novelTitle: String, chapter: Int): Boolean = runCatching {
    val w = 1080
    val pad = 96
    val serif = ResourcesCompat.getFont(ctx, R.font.noto_serif_bold) ?: Typeface.SERIF
    val ink = 0xFF2B2118.toInt()
    val accent = 0xFF9C3B2E.toInt()
    val body = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = serif; textSize = 46f; color = ink }
    val cut = if (text.length > 520) text.take(520).trimEnd() + "…" else text // đoạn quá dài thì cắt cho ảnh không dài lê thê
    val lay = StaticLayout.Builder.obtain(cut, 0, cut.length, body, w - pad * 2).setLineSpacing(0f, 1.45f).setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
    val small = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = serif; textSize = 34f; color = ink }
    val top = 330 // chừa chỗ cho dấu ngoặc kép lớn
    val h = top + lay.height + 260
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    c.drawColor(0xFFF7F0E1.toInt())
    val mark = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = serif; textSize = 300f; color = accent }
    c.drawText("“", pad.toFloat(), 300f, mark)
    c.save(); c.translate(pad.toFloat(), top.toFloat()); lay.draw(c); c.restore()
    val y = (top + lay.height + 90).toFloat()
    c.drawRect(pad.toFloat(), y, pad + 90f, y + 4f, Paint().apply { color = accent })
    c.drawText(TextUtils.ellipsize(novelTitle, small, (w - pad * 2).toFloat(), TextUtils.TruncateAt.END).toString(), pad.toFloat(), y + 60f, small)
    small.textSize = 28f; small.alpha = 150
    c.drawText("Chương $chapter · Gác Truyện", pad.toFloat(), y + 108f, small)
    // dùng thư mục updates/ đã khai trong update_paths.xml nên khỏi sửa manifest
    val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
    val f = File(dir, "quote.png")
    f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.updates", f)
    val send = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    ctx.startActivity(Intent.createChooser(send, "Chia sẻ trích dẫn").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}.isSuccess
