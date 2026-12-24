package com.thanhnb.novelnative

import androidx.compose.material3.LinearWavyProgressIndicator
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Bản offline: chương đã dịch lưu SQLite. Api.novel/toc/chapter tự rơi về đây khi mất mạng,
 * và chương đọc online của truyện đã tải được ghi đè xuống để bản offline không cũ.
 */
object Offline {
    // mở lười ở lần truy vấn đầu (luôn trong io{}/scope IO) → onCreate khỏi mở SQLite trên main
    private val db: SQLiteDatabase by lazy {
        object : SQLiteOpenHelper(app, "offline.db", null, 1) {
            override fun onCreate(d: SQLiteDatabase) {
                // json = nguyên dòng novels từ server, để Api.novel() dựng lại Novel khi mất mạng
                d.execSQL("create table novels(novel_id integer primary key, json text not null, downloaded_at integer not null)")
                d.execSQL(
                    "create table chapters(novel_id integer not null, chapter_index integer not null, title_vi text, " +
                        "content_vi text, updated_at text, primary key(novel_id, chapter_index))",
                )
            }
            override fun onUpgrade(d: SQLiteDatabase, old: Int, new: Int) = Unit
        }.writableDatabase
    }
    private lateinit var file: File
    private lateinit var app: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Đổi mỗi khi dữ liệu offline đổi — làm key cho load() để màn hình tự nạp lại. */
    var version by mutableIntStateOf(0)
        private set

    /** Truyện đang tải: novelId → (đã tải, cần tải). Sống ngoài màn hình nên rời trang vẫn tải tiếp. */
    var running by mutableStateOf(mapOf<Int, Pair<Int, Int>>())
        private set

    private val jobs = ConcurrentHashMap<Int, Job>()
    private val names = ConcurrentHashMap<Int, String>()
    fun name(novelId: Int) = names[novelId] ?: "Đang tải truyện"
    fun cancelAll() = jobs.values.forEach { it.cancel() }

    // hai truyện tải song song cùng sửa map này từ luồng IO
    private fun progress(novelId: Int, p: Pair<Int, Int>?) {
        synchronized(this) { running = if (p == null) running - novelId else running + (novelId to p) }
        DownloadService.sync(app)
    }

    fun init(c: Context) {
        if (::app.isInitialized) return
        app = c.applicationContext
        file = app.getDatabasePath("offline.db")
    }

    private suspend fun <T> io(block: () -> T) = withContext(Dispatchers.IO) { block() }

    suspend fun has(novelId: Int) = io {
        db.rawQuery("select 1 from novels where novel_id = ?", arrayOf("$novelId")).use { it.moveToFirst() }
    }

    suspend fun count(novelId: Int) = io {
        db.rawQuery("select count(*) from chapters where novel_id = ?", arrayOf("$novelId")).use { it.moveToFirst(); it.getInt(0) }
    }

    suspend fun novelJson(novelId: Int): JSONObject? = io {
        db.rawQuery("select json from novels where novel_id = ?", arrayOf("$novelId")).use { if (it.moveToFirst()) JSONObject(it.getString(0)) else null }
    }

    /** Một chương, cùng dạng cột với REST để Api.chapter dùng chung một đường parse. */
    suspend fun chapter(novelId: Int, index: Int): JSONObject? = io {
        db.rawQuery("select title_vi, content_vi from chapters where novel_id = ? and chapter_index = ?", arrayOf("$novelId", "$index")).use {
            if (!it.moveToFirst()) null
            else JSONObject().put("chapter_index", index).put("title_vi", it.getString(0)).put("content_vi", it.getString(1)).put("translation_status", "done")
        }
    }

    suspend fun toc(novelId: Int): List<ChapterRef> = io {
        db.rawQuery("select chapter_index, title_vi from chapters where novel_id = ? order by chapter_index", arrayOf("$novelId")).use { c ->
            buildList { while (c.moveToNext()) add(ChapterRef(c.getInt(0), c.getString(1)?.trimStart('#', ' ')?.ifBlank { null } ?: "Chương ${c.getInt(0)}", true)) }
        }
    }

    /** Ghi các dòng chương (chapter_index, title_vi, content_vi, updated_at) — đè bản cũ. */
    suspend fun save(novelId: Int, rows: List<JSONObject>) = io {
        db.beginTransaction()
        try {
            rows.forEach { r ->
                db.insertWithOnConflict("chapters", null, ContentValues().apply {
                    put("novel_id", novelId)
                    put("chapter_index", r.getInt("chapter_index"))
                    put("title_vi", r.optString("title_vi"))
                    put("content_vi", r.optString("content_vi"))
                    put("updated_at", r.optString("updated_at"))
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    class Item(val novel: Novel, val chapters: Int)

    suspend fun list(): List<Item> = io {
        db.rawQuery(
            "select n.json, (select count(*) from chapters c where c.novel_id = n.novel_id) from novels n order by n.downloaded_at desc", null,
        ).use { c -> buildList { while (c.moveToNext()) add(Item(Api.novel(JSONObject(c.getString(0))), c.getInt(1))) } }
    }

    class Hit(val novelId: Int, val index: Int, val title: String, val snippet: String, val at: Int)

    /**
     * Tìm chữ trong mọi chương đã tải, xếp theo truyện rồi theo chương.
     * shortcut: quét cả bảng mỗi lần tìm, đổi sang FTS khi kho offline lên hàng trăm MB và thấy chậm.
     */
    suspend fun search(q: String): List<Hit> = withContext(Dispatchers.IO) {
        db.rawQuery(
            "select novel_id, chapter_index, title_vi, content_vi from chapters where content_vi like ?1 escape '\\' or title_vi like ?1 escape '\\' order by novel_id, chapter_index",
            arrayOf(likePattern(q)),
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    ensureActive() // gõ tiếp thì bỏ lượt tìm cũ
                    val title = c.getString(2)?.trimStart('#', ' ')?.ifBlank { null } ?: "Chương ${c.getInt(1)}"
                    val (s, at) = snippet(c.getString(3).orEmpty(), q) ?: if (findWord(title, q) >= 0) "" to 0 else continue
                    add(Hit(c.getInt(0), c.getInt(1), title, s, at))
                }
            }
        }
    }

    fun sizeMb() = file.length() / (1024f * 1024f)

    suspend fun delete(novelId: Int) {
        io {
            db.delete("chapters", "novel_id = ?", arrayOf("$novelId"))
            db.delete("novels", "novel_id = ?", arrayOf("$novelId"))
        }
        version++
    }

    suspend fun deleteAll() {
        io { db.delete("chapters", null, null); db.delete("novels", null, null); db.execSQL("vacuum") }
        version++
    }

    private suspend fun rows(path: String) = JSONArray(Api.raw("GET", "rest/v1/$path")).let { a -> List(a.length()) { a.getJSONObject(it) } }

    /**
     * Tải/cập nhật mọi chương ĐÃ DỊCH. Hỏi danh sách (index, updated_at) trước — vài chục KB — rồi chỉ kéo thân
     * chương còn thiếu hoặc server đã đổi (dịch lại, sửa, vá thuật ngữ). Bấm lại = đồng bộ, không tải lại cả truyện.
     */
    fun start(novelId: Int) {
        if (novelId in running) return
        progress(novelId, 0 to 0)
        DownloadService.start(app)
        jobs[novelId] = scope.launch {
            val r = runCatching {
                val novel = rows("novels?select=*,sources(name,label)&id=eq.$novelId").first()
                names[novelId] = Api.novel(novel).title
                // ghi truyện trước: tải dở (mất mạng, tắt app) vẫn thấy phần đã có và bấm tiếp được
                io {
                    db.insertWithOnConflict("novels", null, ContentValues().apply {
                        put("novel_id", novelId); put("json", novel.toString()); put("downloaded_at", System.currentTimeMillis())
                    }, SQLiteDatabase.CONFLICT_REPLACE)
                }
                val server = mutableListOf<JSONObject>()
                while (true) {
                    val page = rows(
                        "chapters?select=chapter_index,updated_at&novel_id=eq.$novelId&translation_status=eq.done" +
                            "&order=chapter_index.asc&offset=${server.size}&limit=1000",
                    )
                    server += page
                    if (page.size < 1000) break
                }
                val local = io {
                    db.rawQuery("select chapter_index, updated_at from chapters where novel_id = ?", arrayOf("$novelId")).use { c ->
                        buildMap { while (c.moveToNext()) put(c.getInt(0), c.getString(1)) }
                    }
                }
                val need = server.filter { local[it.getInt("chapter_index")] != it.optString("updated_at") }.map { it.getInt("chapter_index") }
                need.chunked(100).forEachIndexed { i, part ->
                    progress(novelId, i * 100 to need.size)
                    save(novelId, rows("chapters?select=chapter_index,title_vi,content_vi,updated_at&novel_id=eq.$novelId&chapter_index=in.(${part.joinToString(",")})"))
                }
                server.size to need.size
            }
            withContext(NonCancellable + Dispatchers.Main) { // bấm Dừng vẫn phải dọn trạng thái
                jobs -= novelId
                progress(novelId, null)
                version++
                val text = r.fold(
                    { (all, got) -> if (all == 0) "Truyện chưa có chương nào dịch xong" else if (got == 0) "Bản offline đã mới nhất · $all chương" else "Đã tải $got chương · có $all chương offline" },
                    { if (it is CancellationException) "Đã dừng tải · bấm lại để tải tiếp" else "Tải offline dừng: ${friendly(it)}" },
                )
                if (!DownloadService.done(app, novelId, name(novelId), text)) Toast.makeText(app, text, Toast.LENGTH_SHORT).show()
            }
        }
    }
}

/** LIKE của SQLite chỉ gộp hoa/thường với ASCII ("đ" ≠ "Đ") → chữ có dấu thay bằng "_" để lọc thô, [snippet] so lại cho đúng. */
internal fun likePattern(q: String) = buildString {
    append('%')
    q.codePoints().forEach { c ->
        if (c > 127) append('_') else { if (c.toChar() in "%_\\") append('\\'); append(c.toChar()) }
    }
    append('%')
}

/** Vị trí khớp trọn tiếng đầu tiên, không phân biệt hoa thường ("quan" không khớp "quang"); -1 = không có. */
internal fun findWord(text: String, q: String): Int {
    var i = text.indexOf(q, ignoreCase = true)
    while (i >= 0) {
        if (text.getOrNull(i - 1)?.isLetterOrDigit() != true && text.getOrNull(i + q.length)?.isLetterOrDigit() != true) return i
        i = text.indexOf(q, i + 1, ignoreCase = true)
    }
    return -1
}

/** Đoạn chữ quanh chỗ khớp đầu tiên và vị trí khớp trong đoạn; null = không có. */
internal fun snippet(text: String, q: String): Pair<String, Int>? {
    val i = findWord(text, q)
    if (i < 0) return null
    val from = if (i <= 40) 0 else text.indexOf(' ', i - 40).let { if (it in 0 until i) it + 1 else i }
    val to = (i + q.length + 80).coerceAtMost(text.length)
    val head = if (from > 0) "…" else ""
    return head + text.substring(from, to).replace('\n', ' ') + (if (to < text.length) "…" else "") to head.length + i - from
}

/** Thẻ trên trang chi tiết: tải / cập nhật / xoá bản offline của một truyện. */
@Composable
fun OfflineCard(n: Novel) {
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val have = load("offcount", n.id, Offline.version) { if (Offline.has(n.id)) Offline.count(n.id) else null }.res?.getOrNull()
    val prog = Offline.running[n.id]
    var confirm by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().bounceClick { if (prog == null && (have != null || n.chaptersTranslated > 0)) Offline.start(n.id) }) {
        Row(Modifier.padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(cs.primary.copy(.12f)), Alignment.Center) {
                Icon(if (have != null) Icons.Rounded.DownloadDone else Icons.Rounded.Download, null, Modifier.size(20.dp), cs.primary)
            }
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text("Đọc offline", style = MaterialTheme.typography.titleMedium)
                Text(
                    when {
                        prog != null -> if (prog.second == 0) "Đang kiểm tra…" else "Đang tải ${prog.first}/${prog.second} chương…"
                        have != null -> "Đã tải $have chương · chạm để cập nhật"
                        n.chaptersTranslated == 0 -> "Chưa có chương nào dịch xong để tải"
                        else -> "Tải ${n.chaptersTranslated} chương đã dịch về máy"
                    },
                    style = MaterialTheme.typography.labelMedium,
                )
                if (prog != null) LinearWavyProgressIndicator( // sóng chạy = đang tải; tới đâu sóng tới đó
                    { if (prog.second == 0) 0f else prog.first.toFloat() / prog.second },
                    Modifier.fillMaxWidth().padding(top = 6.dp),
                )
            }
            if (have != null && prog == null) IconButton({ confirm = true }) { Icon(Icons.Rounded.DeleteOutline, "Xoá bản offline", tint = cs.error) }
            else Spacer(Modifier.width(12.dp))
        }
    }
    if (confirm) AlertDialog(
        { confirm = false },
        confirmButton = { TextButton({ confirm = false; scope.launch { Offline.delete(n.id) } }) { Text("Xoá") } },
        dismissButton = { TextButton({ confirm = false }) { Text("Huỷ") } },
        title = { Text("Xoá bản offline?") },
        text = { Text("Xoá các chương đã tải của truyện này khỏi máy.") },
    )
}

@Composable
private fun HitRow(h: Offline.Hit, q: String, novel: String) {
    val cs = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().clickable { Nav.push(if (Session.user == null) Screen.Login else Screen.Read(h.novelId, novel, h.index)) }.padding(20.dp, 10.dp),
        Arrangement.spacedBy(2.dp),
    ) {
        Text(if (h.title.startsWith("Chương")) h.title else "Chương ${h.index} · ${h.title}", style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (h.snippet.isNotEmpty()) Text(
            buildAnnotatedString {
                append(h.snippet)
                addStyle(SpanStyle(cs.primary, fontWeight = FontWeight.Bold), h.at, h.at + q.length)
            },
            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Quản lý truyện đã tải: dung lượng, dọn tất cả, xoá từng truyện. */
@Composable
fun OfflineScreen() {
    val l = load("offline", Offline.version) { Offline.list() }
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    var q by rememberSaveable { mutableStateOf("") }
    val find = java.text.Normalizer.normalize(q.trim(), java.text.Normalizer.Form.NFC) // bàn phím có thể gõ dấu rời
    var hits by remember { mutableStateOf<Result<List<Offline.Hit>>?>(null) }
    var open by remember(find) { mutableStateOf(emptySet<Int>()) } // truyện đang mở hết kết quả
    LaunchedEffect(find, Offline.version) {
        hits = null
        if (find.length < 2) return@LaunchedEffect
        delay(300)
        hits = runCatching { Offline.search(find) }.onFailure { if (it is CancellationException) throw it }
    }
    BackHandler(q.isNotEmpty()) { q = "" }
    BlurHeaderPage({ PageHeader("Đọc không cần mạng", "Bản offline", "存", back = true) }) { top ->
        Loaded(l) { list ->
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = top, bottom = 24.dp)) {
                if (list.isEmpty()) return@LazyColumn item { Empty("Chưa tải truyện nào về máy.\nMở một truyện → Đọc offline.", "Chọn trong Tủ truyện", Nav::shelf) }
                item(key = "find") {
                    TextField(
                        q, { q = it.take(60) }, Modifier.fillMaxWidth().padding(16.dp, 8.dp),
                        placeholder = { Text("Tìm chữ trong chương đã tải") },
                        leadingIcon = { Icon(Icons.Rounded.Search, null) },
                        trailingIcon = { if (q.isNotEmpty()) IconButton({ q = "" }) { Icon(Icons.Rounded.Clear, "Xoá") } },
                        singleLine = true, shape = RoundedCornerShape(28.dp),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = cs.card, unfocusedContainerColor = cs.card,
                            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                        ),
                    )
                }
                if (find.length >= 2) {
                    val r = hits ?: return@LazyColumn item { Box(Modifier.fillMaxWidth().padding(32.dp), Alignment.Center) { CircularProgressIndicator(strokeWidth = 3.dp) } }
                    val byNovel = r.getOrElse { e -> return@LazyColumn item { Empty(friendly(e)) } }.groupBy { it.novelId }
                    if (byNovel.isEmpty()) return@LazyColumn item { Empty("Không thấy “$find” trong các chương đã tải.") }
                    list.forEach { i ->
                        val found = byNovel[i.novel.id] ?: return@forEach
                        val all = byNovel.size == 1 || i.novel.id in open
                        item(key = "h${i.novel.id}") { Eyebrow("${i.novel.title} · ${found.size} chương", Modifier.padding(20.dp, 12.dp, 20.dp, 4.dp)) }
                        items(if (all) found else found.take(3), key = { "${it.novelId}:${it.index}" }) { h -> HitRow(h, find, i.novel.title) }
                        if (!all && found.size > 3) item(key = "m${i.novel.id}") {
                            TextButton({ open = open + i.novel.id }, Modifier.padding(horizontal = 8.dp)) { Text("Xem cả ${found.size} chương") }
                        }
                    }
                    return@LazyColumn
                }
                item {
                    Column(Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(20.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Storage, null, tint = cs.primary)
                            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                                Text("Dung lượng đã tải", style = MaterialTheme.typography.labelMedium)
                                Text("%.1f MB · %d truyện".format(Offline.sizeMb(), list.size), style = MaterialTheme.typography.titleMedium)
                            }
                            OutlinedButton({ confirm = true }, colors = ButtonDefaults.outlinedButtonColors(contentColor = cs.error)) { Text("Dọn dẹp") }
                        }
                    }
                }
                items(list, key = { it.novel.id }) { it ->
                    val n = it.novel
                    Row(
                        Modifier.fillMaxWidth().bounceClick { openNovel(n, "off") }.padding(start = 16.dp, top = 10.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Cover(n.cover, 48.dp, 65.dp, label = n.title, share = "off:${n.id}")
                        Column(Modifier.weight(1f).padding(start = 14.dp)) {
                            Text(n.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            val p = Offline.running[n.id]
                            Text(if (p != null) "Đang tải ${p.first}/${p.second}…" else "${it.chapters} chương đã tải", style = monoStyle(12, cs.primary))
                        }
                        IconButton({ Offline.start(n.id) }) { Icon(Icons.Rounded.Sync, "Cập nhật", tint = cs.onSurfaceVariant) }
                        IconButton({ scope.launch { Offline.delete(n.id) } }) { Icon(Icons.Rounded.DeleteOutline, "Xoá", tint = cs.error) }
                    }
                }
            }
        }
    }
    if (confirm) AlertDialog(
        { confirm = false },
        confirmButton = { TextButton({ confirm = false; scope.launch { Offline.deleteAll() } }) { Text("Xoá tất cả") } },
        dismissButton = { TextButton({ confirm = false }) { Text("Huỷ") } },
        title = { Text("Dọn dẹp bộ nhớ offline?") },
        text = { Text("Xoá toàn bộ truyện đã tải về máy để giải phóng dung lượng.") },
    )
}
