package com.thanhnb.novelnative

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URL
import java.net.URLEncoder
import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

data class Novel(
    val id: Int,
    val title: String,
    val author: String,
    val cover: String?,
    val status: String,
    val chaptersSource: Int,
    val chaptersTranslated: Int,
    val genres: List<String>,
    val source: String,
    val description: String? = null,
    val curChapter: Int? = null, // chỉ có ở Tủ truyện
    val facts: List<String> = emptyList(), // số liệu do nguồn Trung công bố (chỉ trang chi tiết)
)

/** Kết quả gợi ý AI: [thay] = cụm AI xét, [dung] = bản dịch hiện tại đã đúng, [items] = (cách dịch, ý). */
class Suggest(val thay: String, val dung: Boolean, val items: List<Pair<String, String>>)
/** Thuật ngữ của truyện (hoặc toàn cục); [approved] = false là gợi ý LLM chờ duyệt. */
class Term(
    val id: Long, val zh: String?, val wrong: String?, val correct: String, val type: String,
    val scope: String?, val approved: Boolean, val narrator: String?,
)
/** Job vá chương cũ gần nhất: [status] pending/running/done/failed, [result] "N/M chương". */
class PatchJob(val status: String, val result: String?)
data class ChapterRef(val index: Int, val title: String, val done: Boolean, val queued: Boolean = false)
/** Vị trí trong mục lục (xếp tăng dần) của chương [n]; không có thì lấy chương kế sau, quá cuối thì chương cuối. */
fun chapterPos(chapters: List<ChapterRef>, n: Int) =
    chapters.indexOfFirst { it.index >= n }.let { if (it < 0) chapters.lastIndex else it }.coerceAtLeast(0)
data class Chapter(val index: Int, val title: String, val status: String, val paragraphs: List<String>)
data class Bookmark(val id: Int, val chapter: Int, val percent: Double, val excerpt: String?)
data class Notif(val novelId: Int, val title: String, val cover: String?, val chapters: List<Int>, val latestAt: String)
data class Filter(
    val q: String = "",
    val minChapters: Int = 0,
    val genre: String? = null,
    val status: String? = null,
    val sources: Set<Int> = emptySet(),
) : java.io.Serializable // rememberSaveable giữ bộ lọc khi mở truyện rồi quay lại

enum class Section(val title: String) {
    Latest("Mới cập nhật"), Featured("Nổi bật"), Recommended("Đề cử"), Completed("Đã hoàn thành")
}

class ApiError(val code: Int, body: String) : Exception(
    runCatching { JSONObject(body).let { it.optString("msg").ifEmpty { it.optString("message") }.ifEmpty { it.optString("error_description") } } }
        .getOrNull().orEmpty().ifEmpty { "HTTP $code" },
)

/** Lỗi đọc được cho người dùng (thay chuỗi exception thô). */
fun friendly(e: Throwable?): String = when {
    e is ApiError && e.message.orEmpty().contains("Invalid login", true) -> "Sai email hoặc mật khẩu"
    e is ApiError -> e.message.orEmpty()
    e is java.io.IOException -> "Không kết nối được máy chủ — kiểm tra mạng"
    else -> e?.message ?: "Lỗi không rõ"
}

/** SharedPreferences + vài giá trị UI cần quan sát được (Compose state). */
object Prefs {
    lateinit var sp: SharedPreferences
    lateinit var cacheDir: java.io.File
    var themeMode by mutableIntStateOf(0) // 0 hệ thống · 1 sáng · 2 tối
    var notifSeenAt by mutableStateOf("")
    var accent by mutableIntStateOf(0) // chỉ số trong accents (Theme.kt)
    var paper by mutableIntStateOf(0)
    // màu tự chọn (ARGB) cho dị tượng dị căn và trận pháp dưới chân: màu 1 (0 = mặc định), màu 2 (0 = không trôi màu)
    var auraColor by mutableIntStateOf(0)
    var aura2 by mutableIntStateOf(0)
    var formColor by mutableIntStateOf(0)
    var form2 by mutableIntStateOf(0)
    var auraGrad by mutableIntStateOf(0) // dải màu chạy dựng sẵn (AuraGradients, chỉ số + 1), 0 = không; đè lên 2 màu trên
    var formGrad by mutableIntStateOf(0)

    fun init(c: Context) {
        sp = c.getSharedPreferences("app", Context.MODE_PRIVATE)
        cacheDir = c.cacheDir
        themeMode = sp.getInt("theme_mode", 0)
        accent = sp.getInt("accent", 0)
        paper = sp.getInt("paper", 0)
        auraColor = sp.getInt("aura_color", 0)
        aura2 = sp.getInt("aura_color2", 0)
        formColor = sp.getInt("form_color", 0)
        form2 = sp.getInt("form_color2", 0)
        auraGrad = sp.getInt("aura_grad", 0)
        formGrad = sp.getInt("form_grad", 0)
        notifSeenAt = sp.getString("notify_seen_at", null) ?: Instant.now().toString().also { setSeen(it) }
        rp = c.getSharedPreferences("reading_pct", Context.MODE_PRIVATE)
        if (!sp.getBoolean("pct_moved", false)) movePercents()
    }

    fun setTheme(m: Int) { themeMode = m; sp.edit().putInt("theme_mode", m).apply() }
    fun pickAccent(i: Int) { accent = i; sp.edit().putInt("accent", i).apply() }
    fun pickPaper(i: Int) { paper = i; sp.edit().putInt("paper", i).apply() }
    fun pickFx(key: String, c: Int) {
        when (key) { "aura_color" -> auraColor = c; "aura_color2" -> aura2 = c; "form_color" -> formColor = c; "form_color2" -> form2 = c; "aura_grad" -> auraGrad = c; "form_grad" -> formGrad = c }
        sp.edit().putInt(key, c).apply()
    }
    fun setSeen(at: String) { notifSeenAt = at; sp.edit().putString("notify_seen_at", at).apply() }

    // % đọc trong chương: prefs riêng, mỗi truyện chỉ giữ chương gần nhất (c_<truyện>, p_<truyện>) → "app" không phình theo số chương đã đọc
    private lateinit var rp: SharedPreferences
    fun percent(novel: Int, ch: Int) = if (rp.getInt("c_$novel", 0) == ch) rp.getFloat("p_$novel", 0f) else 0f
    fun setPercent(novel: Int, ch: Int, p: Float) = rp.edit().putInt("c_$novel", ch).putFloat("p_$novel", p.coerceIn(0f, 1f)).apply()
    fun dropPercent(novel: Int) = rp.edit().remove("c_$novel").remove("p_$novel").apply()

    /** Một lần: chuyển khoá rp_<truyện>_<chương> cũ (khoá Flutter) từ "app" sang prefs riêng rồi xoá khỏi "app". */
    private fun movePercents() {
        val old = sp.all.filterKeys { it.startsWith("rp_") }
        rp.edit().apply { pickRp(old) { sp.getInt("last_$it", 0) }.forEach { (n, cp) -> putInt("c_$n", cp.first).putFloat("p_$n", cp.second) } }.apply()
        sp.edit().apply { old.keys.forEach(::remove) }.putBoolean("pct_moved", true).apply()
    }


    var dismissed: Set<String>
        get() = sp.getStringSet("notify_dismissed", emptySet())!!
        set(v) = sp.edit().putStringSet("notify_dismissed", v).apply()
}

/** Khoá rp_<truyện>_<chương> cũ → mỗi truyện một (chương, %): chương đang đọc ([last]) nếu có, không thì chương lớn nhất. */
internal fun pickRp(old: Map<String, Any?>, last: (Int) -> Int): Map<Int, Pair<Int, Float>> = old.mapNotNull { (k, v) ->
    val parts = k.removePrefix("rp_").split('_')
    val n = parts.getOrNull(0)?.toIntOrNull()
    val ch = parts.getOrNull(1)?.toIntOrNull()
    if (parts.size != 2 || n == null || ch == null || v !is Float) null else Triple(n, ch, v)
}.groupBy { it.first }.mapValues { (n, l) -> (l.firstOrNull { it.second == last(n) } ?: l.maxBy { it.second }).let { it.second to it.third } }

data class User(val id: String, val email: String)

/** profiles: tên hiển thị, avatar (emoji), chuỗi ngày đọc. */
/** Một chương trong hàng đợi dịch. status: translating | downloading | queued | source_unavailable. */
class QJob(val novelId: Int, val index: Int, val title: String?, val status: String, val novelTitle: String, val cover: String?, val done: Int, val total: Int)
class QDone(val novelId: Int, val index: Int, val novelTitle: String, val cover: String?)
/** [pendingTotal] = tổng job chờ THẬT; [active] chỉ là cửa sổ 200 job đầu hàng đợi. */
class Queue(val active: List<QJob>, val recent: List<QDone>, val pendingTotal: Int)

class Profile(val name: String?, val avatar: String?, val streak: Int, val lastRead: String?)

/** Phiên GoTrue (email + mật khẩu) qua REST trần — đủ cho app đọc, khỏi kéo supabase-kt. */
object Session {
    var user by mutableStateOf<User?>(null)
    var token: String? = null
    private var refreshToken: String? = null
    private var expiresAt = 0L
    private val lock = Mutex()

    fun load() {
        val sp = Prefs.sp
        val id = sp.getString("auth_uid", null) ?: return
        token = sp.getString("auth_access", null)
        refreshToken = sp.getString("auth_refresh", null)
        expiresAt = sp.getLong("auth_exp", 0)
        user = User(id, sp.getString("auth_email", "").orEmpty())
    }

    private fun save(j: JSONObject) {
        val u = j.getJSONObject("user")
        token = j.getString("access_token")
        refreshToken = j.getString("refresh_token")
        expiresAt = System.currentTimeMillis() / 1000 + j.optLong("expires_in", 3600)
        user = User(u.getString("id"), u.optString("email"))
        Prefs.sp.edit().putString("auth_uid", user!!.id).putString("auth_email", user!!.email)
            .putString("auth_access", token).putString("auth_refresh", refreshToken).putLong("auth_exp", expiresAt).apply()
    }

    fun signOut() {
        user = null; token = null; refreshToken = null
        Api.clearCache() // bản lưu đĩa có dữ liệu riêng của người cũ (vài truy vấn không mang user_id trong URL)
        Prefs.sp.edit().remove("auth_uid").remove("auth_email").remove("auth_access").remove("auth_refresh").remove("auth_exp")
            .apply { Prefs.sp.all.keys.filter { it.startsWith("dirty_") }.forEach(::remove) } // tiến độ chưa đẩy của người cũ không được lên tài khoản người sau
            .apply()
    }

    suspend fun signIn(email: String, password: String) = save(
        JSONObject(Api.raw("POST", "auth/v1/token?grant_type=password", JSONObject(mapOf("email" to email, "password" to password)), auth = false)),
    )

    /** Làm mới token khi sắp hết hạn (hoặc bị 401). Refresh token hỏng → đăng xuất.
     *  [stale] = token request vừa bị 401 đã gửi: nhiều request 401 cùng lúc thì chỉ người đầu refresh,
     *  người sau thấy token đã đổi là thôi — khỏi đốt hạn mức /token (30 lần/5 phút/IP từ 01/11). */
    suspend fun refresh(force: Boolean = false, stale: String? = null) = lock.withLock {
        val rt = refreshToken ?: return@withLock
        if (force && stale != null && token != stale) return@withLock
        if (!force && System.currentTimeMillis() / 1000 < expiresAt - 60) return@withLock
        try {
            // NonCancellable: server xoay refresh token ngay khi nhận request; bỏ dở lúc chờ trả lời = mất token mới, token cũ bị thu hồi → đăng xuất
            save(JSONObject(withContext(NonCancellable) { Api.raw("POST", "auth/v1/token?grant_type=refresh_token", JSONObject(mapOf("refresh_token" to rt)), auth = false) }))
        } catch (e: ApiError) {
            // Chỉ refresh token hỏng (400/401/403) mới đăng xuất; 429 = bị giới hạn tần suất → giữ phiên, lát thử lại.
            when (e.code) {
                400, 401, 403 -> signOut()
                429 -> Unit
                else -> throw e
            }
        }
    }
}

/**
 * Dấu "chỉ đọc bản lưu đĩa" gắn vào coroutine context: [load] chạy block một lượt với dấu này để hiện ngay
 * dữ liệu của lần mở trước, rồi mới gọi mạng. [miss] = có request không có bản lưu (hoặc là lệnh ghi) → bỏ kết quả lượt đó.
 */
class CacheOnly : kotlin.coroutines.AbstractCoroutineContextElement(Key) {
    companion object Key : kotlin.coroutines.CoroutineContext.Key<CacheOnly>
    @Volatile var miss = false
}

/** Đọc hết các trang: PostgREST cắt mỗi query ở 1000 dòng mà không báo lỗi. Query phải có order với khoá duy nhất, không thì các trang trùng/sót dòng. */
internal suspend fun <T> allPages(size: Int = 1000, page: suspend (offset: Int) -> List<T>): List<T> {
    val all = ArrayList<T>()
    while (true) {
        val rows = page(all.size)
        all += rows
        if (rows.size < size) return all
    }
}

/** Lỗi tạm (hết phiên, quá giờ, quá tải, server hỏng) → giữ tiến độ để đẩy lại; 4xx khác (truyện đã xoá…) thì thử lại cũng vô ích. */
internal fun retryLater(code: Int) = code >= 500 || code == 401 || code == 408 || code == 429

/** PostgREST + RPC trần: cùng query với app Flutter (lib/data/ trong Flutter). */
object Api {
    private const val COLS = "id,title_vi,title_zh,author_vi,author_zh,cover_url,status,chapter_count_source," +
        "chapter_count_translated,genres,last_chapter_at,source_rank,source_id,sources(name,label)"
    private const val VISIBLE = "hidden=eq.false&is_canonical=eq.true"

    /** Một client cho cả app: HTTP/2 ghép nhiều truy vấn trên một kết nối TLS, pool giữ kết nối nóng giữa các màn. */
    private val http by lazy { okhttp3.OkHttpClient.Builder()
        .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
        .connectionPool(okhttp3.ConnectionPool(8, 5, java.util.concurrent.TimeUnit.MINUTES))
        // Mọi GET 200 được lưu đĩa (LRU 30MB). Request thường vẫn luôn hỏi mạng (FORCE_NETWORK); bản lưu chỉ được đọc ở lượt CacheOnly.
        .cache(okhttp3.Cache(java.io.File(Prefs.cacheDir, "http"), 30L * 1024 * 1024))
        .build() }
    private val JSON = "application/json".toMediaType()

    fun clearCache() { Thread { runCatching { http.cache?.evictAll() } }.start() }

    suspend fun raw(method: String, path: String, body: Any? = null, prefer: String? = null, auth: Boolean = true, retry: Boolean = true, headerOut: MutableMap<String, String>? = null): String =
        withContext(Dispatchers.IO) {
            val cached = coroutineContext[CacheOnly]
            if (cached != null && method != "GET") { cached.miss = true; throw IOException("chưa có bản lưu") }
            if (cached == null) {
                Endpoint.await()
                if (auth) Session.refresh()
            }
            val sent = if (auth) Session.token else null
            val req = okhttp3.Request.Builder().url("${Endpoint.url}/$path")
                .method(method, if (method == "GET" || method == "HEAD") null else (body?.toString() ?: "").toRequestBody(JSON))
                .header("apikey", Endpoint.anon)
                .header("Authorization", "Bearer ${sent ?: Endpoint.anon}")
                .apply { prefer?.let { header("Prefer", it) } }
                .cacheControl(if (cached != null) okhttp3.CacheControl.FORCE_CACHE else okhttp3.CacheControl.FORCE_NETWORK)
                .build()
            val call = http.newCall(req)
            // execute() chặn luồng, không biết coroutine đã huỷ: rời màn/lướt chương thì cắt request luôn, khỏi giữ kết nối tới hết timeout
            val stop = coroutineContext[kotlinx.coroutines.Job]?.invokeOnCompletion { if (it != null) call.cancel() }
            try { call.execute().use { resp ->
                val code = resp.code
                if (cached != null && code == 504) { cached.miss = true; throw IOException("chưa có bản lưu") } // 504 = OkHttp báo không có trong cache
                if (code == 401 && auth && retry && Session.token != null) {
                    Session.refresh(force = true, stale = sent)
                    return@withContext raw(method, path, body, prefer, auth, retry = false, headerOut = headerOut)
                }
                val text = resp.body?.string().orEmpty()
                if (code !in 200..299) throw ApiError(code, text)
                headerOut?.put("range", resp.header("Content-Range").orEmpty())
                text
            } } catch (e: IOException) {
                // bị cắt vì huỷ → báo đúng là huỷ, nơi gọi (load/prefetch) bỏ qua thay vì hiện "Canceled" thành lỗi mạng
                if (call.isCanceled()) throw kotlinx.coroutines.CancellationException("đã huỷ").apply { initCause(e) } else throw e
            } finally { stop?.dispose() }
        }

    // parse trong IO: nơi gọi thường ở Main, mục lục/chương có thể vài trăm KB
    internal suspend fun get(path: String) = raw("GET", "rest/v1/$path").let { withContext(Dispatchers.IO) { JSONArray(it) } }
    internal suspend fun getAll(path: String) = allPages { off -> get("$path&limit=1000&offset=$off").objs() }
    internal suspend fun rpc(name: String, vararg params: Pair<String, Any?>) = raw("POST", "rest/v1/rpc/$name", JSONObject(mapOf(*params)))
    private suspend fun insert(table: String, row: Map<String, Any?>, upsert: Boolean = false) = raw(
        "POST", "rest/v1/$table", JSONObject(row),
        prefer = if (upsert) "resolution=merge-duplicates,return=minimal" else "return=minimal",
    )
    internal suspend fun delete(path: String) = raw("DELETE", "rest/v1/$path")

    internal fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    private fun JSONArray.objs() = List(length()) { getJSONObject(it) }
    private fun JSONObject.str(k: String) = optString(k).takeIf { !isNull(k) && it.isNotEmpty() }
    private fun uid() = Session.user?.id

    /** Bỏ dấu + hạ chữ thường, khớp `public.vn_norm()` (cột search_norm). */
    fun boDau(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "").replace('đ', 'd')

    /** Ảnh bìa thu nhỏ phía Storage; URL ngoài Storage giữ nguyên. Dump DB giữ host cũ → đổi host. */
    fun thumb(url: String?, width: Int = 240): String? {
        val marker = "/storage/v1/object/"
        val at = url?.indexOf(marker) ?: return null
        if (at < 0) return url
        return "${Endpoint.url}/storage/v1/render/image/${url.substring(at + marker.length)}" +
            "?width=$width&resize=contain&quality=70"
    }

    private fun sourceLabel(s: JSONObject?): String {
        s ?: return ""
        s.str("label")?.let { return it }
        return when (val code = s.str("name").orEmpty()) {
            "qidian" -> "Khởi Điểm"; "jjwxc" -> "Tấn Giang"; "shuhaige" -> "Thư Hải Các"; "ddxs" -> "Đỉnh Điểm"
            "quanben5" -> "Toàn Bản"; "faloo" -> "Phi Lư"; "ptwxz" -> "Phiêu Thiên"; "69shuba" -> "69 Thư Ba"
            "xslou" -> "Tiểu Thuyết Lâu"; "qiushubang" -> "Cầu Thư Bang"; "123bqg" -> "Bút Thú Các"
            else -> code.replaceFirstChar { it.uppercase() }
        }
    }

    fun novel(j: JSONObject) = Novel(
        id = j.getInt("id"),
        title = j.str("title_vi") ?: j.str("title_zh").orEmpty(),
        author = j.str("author_vi") ?: j.str("author_zh").orEmpty(),
        cover = j.str("cover_url"),
        status = j.str("status") ?: "ongoing",
        chaptersSource = j.optInt("chapter_count_source"),
        chaptersTranslated = j.optInt("chapter_count_translated"),
        genres = j.optJSONArray("genres")?.let { a -> List(a.length()) { a.getString(it) } }.orEmpty(),
        source = sourceLabel(j.optJSONObject("sources")),
        description = j.str("description_vi"),
        facts = facts(j),
    )

    /** 25930710 → "25,9 triệu" · 32685 → "33 nghìn" · 8500 → "8,5 nghìn" · 215 → "215". */
    private fun short(v: Double): String {
        fun f(x: Double, d: Int) = "%.${d}f".format(java.util.Locale.US, x).replace('.', ',')
        return when {
            v >= 1_000_000 -> "${f(v / 1_000_000, 1)} triệu"
            v >= 10_000 -> "${f(v / 1000, 0)} nghìn"
            v >= 1000 -> "${f(v / 1000, 1)} nghìn"
            else -> v.toLong().toString()
        }
    }

    /** "2026-09-05…" → "05/09/2026"; dạng khác thì giữ nguyên. */
    internal fun ngayViet(s: String) = Regex("""^(\d{4})-(\d{2})-(\d{2}).*""").replace(s, "$3/$2/$1")

    /** Chỉ hiện dòng nào nguồn thật sự khai (novels.word_count + novels.source_stats, migration 099). */
    private fun facts(j: JSONObject): List<String> {
        val st = j.optJSONObject("source_stats")
        fun num(k: String) = st?.takeIf { it.has(k) && !it.isNull(k) }?.optDouble(k)?.takeIf { !it.isNaN() }
        return listOfNotNull(
            if (j.has("word_count") && !j.isNull("word_count")) "${short(j.optDouble("word_count"))} chữ Trung" else null,
            num("reads")?.let { "${short(it)} lượt đọc" },
            num("favorites")?.let { "${short(it)} lưu" },
            num("recommends")?.let { "${short(it)} đề cử" },
            num("flowers")?.let { "${short(it)} hoa" },
            st?.optString("updated_at")?.takeIf { it.isNotEmpty() }?.let { "cập nhật ${ngayViet(it)}" },
        )
    }

    fun statusLabel(s: String) = when (s) { "ongoing" -> "Đang ra"; "completed" -> "Hoàn thành"; "hiatus" -> "Tạm ngưng"; else -> s }

    // ---------- Khám phá ----------

    suspend fun section(s: Section, offset: Int, limit: Int): List<Novel> {
        var f = "$VISIBLE&meta_translated=eq.true"
        if (s == Section.Completed) f += "&status=eq.completed"
        if (s == Section.Latest || s == Section.Recommended) f += "&status=neq.completed"
        if (s == Section.Latest || s == Section.Completed) {
            return get("novels?select=$COLS&$f&order=last_chapter_at.desc.nullslast,id.desc&offset=$offset&limit=$limit").objs().map(::novel)
        }
        // Nổi bật/Đề cử: server trộn nguồn + xoay ngày và trả đủ cột trong một vòng mạng (RPC section_mixed, mig 149)
        try {
            return get("rpc/section_mixed?p_ongoing=${s == Section.Recommended}&p_offset=$offset&p_limit=$limit").objs().map(::novel)
        } catch (e: ApiError) {
            if (e.code != 404) throw e // server chưa có RPC → tự làm hai vòng như cũ
        }
        // lấy "hồ" cột tối thiểu, trộn nguồn round-robin, xoay theo ngày (xem novels.dart)
        val pool = get("novels?select=id,source_id,source_rank,last_chapter_at&$f&order=source_rank.asc.nullslast,last_chapter_at.desc.nullslast,id.desc&limit=240").objs()
        var mixed = roundRobin(pool)
        if (mixed.size > 6) {
            val off = (ChronoUnit.DAYS.between(LocalDate.of(2024, 1, 1), LocalDate.now(ZoneOffset.UTC)) % mixed.size).toInt()
            mixed = mixed.drop(off) + mixed.take(off)
        }
        return hydrate(mixed.drop(offset).take(limit).map { it.getInt("id") })
    }

    private fun roundRobin(pool: List<JSONObject>): List<JSONObject> {
        val groups = pool.groupBy { it.optInt("source_id") }.values.sortedWith(
            compareBy<List<JSONObject>> { if (it[0].isNull("source_rank")) Int.MAX_VALUE else it[0].getInt("source_rank") }
                .thenByDescending { it[0].optString("last_chapter_at") },
        )
        return (0 until (groups.maxOfOrNull { it.size } ?: 0)).flatMap { i -> groups.mapNotNull { it.getOrNull(i) } }
    }

    /** Nạp đủ cột cho các id, giữ thứ tự truyền vào (PostgREST trả theo thứ tự của nó). */
    private suspend fun hydrate(ids: List<Int>): List<Novel> {
        if (ids.isEmpty()) return emptyList()
        val byId = get("novels?select=$COLS&id=in.(${ids.joinToString(",")})").objs().map(::novel).associateBy { it.id }
        return ids.mapNotNull { byId[it] }
    }

    const val SEARCH_PAGE = 60

    suspend fun search(f: Filter, offset: Int = 0): List<Novel> {
        // Có từ khoá → RPC search_novels (mig 163/164): dưới RLS ilike không dùng được index trigram, câu PostgREST quét cả bảng 120–150 ms; RPC ~6 ms.
        if (f.q.isNotBlank()) {
            val p = StringBuilder("rpc/search_novels?p_query=").append(enc(boDau(f.q.trim()).replace(',', ' ')))
            if (f.minChapters > 0) p.append("&p_min_chapters=${f.minChapters}")
            f.status?.let { p.append("&p_status=").append(enc(it)) }
            f.genre?.let { p.append("&p_genre=").append(enc(it)) }
            if (f.sources.isNotEmpty()) p.append("&p_sources=").append(enc("{${f.sources.joinToString(",")}}"))
            return get("$p&p_limit=$SEARCH_PAGE&p_offset=$offset").objs().map(::novel)
        }
        val p = StringBuilder("novels?select=$COLS&$VISIBLE")
        if (f.q.isNotBlank()) p.append("&search_norm=ilike.").append(enc("*${boDau(f.q.trim()).replace(',', ' ')}*"))
        if (f.minChapters > 0) p.append("&chapter_count_source=gte.${f.minChapters}")
        f.status?.let { p.append("&status=eq.$it") }
        f.genre?.let { p.append("&genres=cs.").append(enc("{\"$it\"}")) }
        if (f.sources.isNotEmpty()) p.append("&source_id=in.(${f.sources.joinToString(",")})")
        // id.desc phá thế hoà (last_chapter_at trùng/null) để các trang không lặp hay sót truyện
        return get("$p&order=last_chapter_at.desc.nullslast,id.desc&limit=$SEARCH_PAGE&offset=$offset").objs().map(::novel)
    }

    /** Thể loại có ≥ 20 truyện, phổ biến trước (RPC genre_list, mig 148). Server chưa có RPC → lấy mẫu 300 truyện như cũ (thiếu nhiều thể loại). */
    suspend fun genres(): List<String> = runCatching { JSONArray(rpc("genre_list")).let { a -> List(a.length()) { a.getString(it) } } }.getOrElse {
        get("novels?select=genres&genres=not.is.null&limit=300").objs()
            .flatMap { o -> o.optJSONArray("genres")?.let { a -> List(a.length()) { a.getString(it).trim() } }.orEmpty() }
            .filter { it.isNotEmpty() }.toSortedSet().toList()
    }

    suspend fun sources(): List<Pair<Int, String>> =
        get("sources?select=id,name,label&enabled=eq.true&order=name").objs().map { it.getInt("id") to sourceLabel(it) }

    // ---------- Truyện + chương ----------

    // Lỗi mạng (IOException) → bản offline nếu có; lỗi server (ApiError) vẫn báo như cũ.
    suspend fun novel(id: Int): Novel = novel(
        try { get("novels?select=*,sources(name,label)&id=eq.$id").getJSONObject(0) } catch (e: IOException) { Offline.novelJson(id) ?: throw e },
    )

    /** Mục lục đủ hết, kéo theo trang vượt trần 1000 dòng/query của PostgREST. */
    suspend fun toc(novelId: Int): List<ChapterRef> = if (isDemo(novelId)) demoToc() else try { tocOnline(novelId) } catch (e: IOException) {
        Offline.toc(novelId).ifEmpty { throw e }
    }

    private suspend fun tocOnline(novelId: Int): List<ChapterRef> = withContext(Dispatchers.IO) { // parse + dựng ChapterRef khỏi Main
        val q = "chapters?select=chapter_index,title_vi,title_zh,translation_status&novel_id=eq.$novelId&order=chapter_index.asc&limit=1000&offset="
        fun refs(a: JSONArray) = a.objs().map {
            val i = it.getInt("chapter_index")
            ChapterRef(i, it.str("title_vi") ?: it.str("title_zh") ?: "Chương $i", it.optString("translation_status") == "done", it.optString("translation_status") == "queued")
        }
        // Trang đầu kèm count=exact (Content-Range "0-999/3149") → các trang sau tải song song: truyện 3000 chương 1 vòng mạng thay vì 4 vòng nối tiếp
        val h = mutableMapOf<String, String>()
        val all = refs(JSONArray(raw("GET", "rest/v1/${q}0", prefer = "count=exact", headerOut = h))).toMutableList()
        if (all.size < 1000) return@withContext all
        val total = h["range"]?.substringAfter('/')?.toIntOrNull() ?: 0
        coroutineScope { (1000 until total step 1000).map { off -> async { refs(get("$q$off")) } }.awaitAll() }.forEach { all += it }
        // chương mới chèn giữa lúc tải (hoặc thiếu Content-Range) → tải bù nối tiếp như cũ
        while (all.size % 1000 == 0) {
            val page = refs(get("$q${all.size}"))
            all += page
            if (page.size < 1000) break
        }
        all
    }

    suspend fun chapter(novelId: Int, index: Int): Chapter? {
        if (isDemo(novelId)) return demoChapter(index)
        val row = try {
            get("chapters?select=chapter_index,title_vi,content_vi,translation_status,updated_at&novel_id=eq.$novelId&chapter_index=eq.$index&limit=1")
                .objs().firstOrNull()
                // truyện đã tải: chương vừa đọc online (có thể đã sửa/vá) đè xuống bản offline
                ?.also { if (it.optString("translation_status") == "done" && Offline.has(novelId) && kotlin.coroutines.coroutineContext[CacheOnly] == null) Offline.save(novelId, listOf(it)) }
        } catch (e: IOException) {
            Offline.chapter(novelId, index) ?: throw e
        }
        return row?.let {
                Chapter(
                    index = index,
                    title = it.str("title_vi")?.trimStart('#', ' ')?.trim()?.ifEmpty { null } ?: "Chương $index",
                    status = it.optString("translation_status"),
                    paragraphs = it.str("content_vi").orEmpty().split('\n').map(String::trim).filter(String::isNotEmpty),
                )
            }
    }

    /** Mở đọc = tín hiệu đọc thật → crawler tải mục lục đầy đủ cho truyện "lười". No-op nếu đã có. */
    suspend fun requestToc(novelId: Int) = if (isDemo(novelId)) "" else rpc("request_toc", "p_novel_id" to novelId)
    /** Xếp hàng dịch chương chưa dịch trong [from, upTo]. from ≤ 1 dùng RPC cũ; lớn hơn dùng request_translation_range (mig 139) để nhảy cóc không kéo theo cả đoạn giữa. */
    suspend fun requestTranslation(novelId: Int, upTo: Int, priority: Int = 5, from: Int = 1) =
        if (isDemo(novelId)) ""
        else if (from <= 1) rpc("request_translation", "p_novel_id" to novelId, "p_up_to" to upTo, "p_priority" to priority)
        else rpc("request_translation_range", "p_novel_id" to novelId, "p_from" to from, "p_to" to upTo, "p_priority" to priority)
    private var aheadAt = 0L
    private var aheadN = 15
    /** Số chương dịch sẵn do admin đặt (RPC translate_ahead, mig 138). Nhớ 10 phút; server chưa có RPC → 15 như bản cũ. */
    suspend fun aheadCount(): Int {
        if (System.currentTimeMillis() - aheadAt < 600_000) return aheadN
        runCatching { rpc("translate_ahead").trim().toInt() }.onSuccess { aheadN = it }
        aheadAt = System.currentTimeMillis()
        return aheadN
    }
    suspend fun retranslateAll(novelId: Int) = rpc("retranslate_all", "p_novel_id" to novelId)
    /** Cờ profiles.is_admin — server (mig 126) chỉ cho admin dịch lại chương đã dịch. */
    suspend fun isAdmin(): Boolean {
        val u = uid() ?: return false
        return runCatching { get("profiles?select=is_admin&id=eq.$u").objs().firstOrNull()?.optBoolean("is_admin") == true }.getOrDefault(false)
    }
    suspend fun retranslate(novelId: Int, index: Int) = rpc("retranslate_chapter", "p_novel_id" to novelId, "p_index" to index)
    // ---------- Sửa bản dịch (RPC SECURITY DEFINER, cùng Flutter data/chapters.dart) ----------

    /** Thay [wrong]→[correct] (theo ranh giới từ) trong đoạn [para]; [para] rỗng hoặc không còn trong chương → thay cả chương + tiêu đề. */
    suspend fun editWord(novelId: Int, index: Int, wrong: String, correct: String, para: String) =
        rpc("edit_chapter_vi", "p_novel_id" to novelId, "p_index" to index, "p_wrong" to wrong, "p_correct" to correct, "p_para" to para)

    /** Viết lại nguyên đoạn; server báo lỗi nếu đoạn cũ đã bị ai đó đổi. */
    suspend fun editPara(novelId: Int, index: Int, old: String, new: String) =
        rpc("edit_chapter_para", "p_novel_id" to novelId, "p_index" to index, "p_old" to old, "p_new" to new)

    /** Các dòng chữ Trung của chương (để AI có câu gốc); lỗi mạng → rỗng. */
    suspend fun chapterZh(novelId: Int, index: Int): List<String> = runCatching {
        get("chapters?select=content_zh&novel_id=eq.$novelId&chapter_index=eq.$index&limit=1").objs().firstOrNull()
            ?.str("content_zh").orEmpty().split('\n').map(String::trim).filter(String::isNotEmpty)
    }.getOrDefault(emptyList())

    /** Gợi ý AI (Edge Function goi-y-dich): các cách dịch khác cho [chon] trong câu [vi] có nguồn [zh]. */
    suspend fun suggest(zh: String, vi: String, chon: String): Suggest {
        val r = JSONObject(raw("POST", "functions/v1/goi-y-dich", JSONObject(mapOf("zh" to zh, "vi" to vi, "chon" to chon))))
        val items = r.optJSONArray("goi_y")?.objs().orEmpty().map { it.optString("vi") to it.optString("y") }.filter { it.first.isNotBlank() }
        return Suggest(r.optString("thay").ifBlank { chon }, r.optBoolean("dung"), items)
    }

    /** Thông tin sinh để xem tử vi của chính mình (RLS chỉ trả dòng của mình); chưa nhập → null. */
    suspend fun tuViHoSo(): HoSoSinh? = get("tu_vi_ho_so?select=ngay_sinh,gio_sinh,gioi_tinh&limit=1").objs().firstOrNull()?.let {
        HoSoSinh(LocalDate.parse(it.getString("ngay_sinh")), it.getInt("gio_sinh"), it.getString("gioi_tinh"))
    }

    suspend fun luuTuViHoSo(h: HoSoSinh) {
        rpc("tu_vi_luu_ho_so", "p_ngay" to h.ngay.toString(), "p_gio" to h.gio, "p_gioi" to h.gioi)
    }

    /** Edge Function tu-vi: lá số + cách cục + Phu Thê + Tứ Hóa của ngày [xem]. Hàm thuần, không đọc DB. */
    suspend fun tuVi(h: HoSoSinh, xem: LocalDate): JSONObject = JSONObject(
        raw("POST", "functions/v1/tu-vi", JSONObject(mapOf("ngay" to h.ngay.toString(), "gio" to h.gio, "gioi" to h.gioi, "xem" to xem.toString()))),
    )

    /**
     * Cặp sửa [wrong]→[correct] vào thuật ngữ truyện: job vá (request_patch) thay theo ranh giới từ ở mọi chương đã dịch,
     * [zh] (chữ Hán gốc, nếu dò được) để prompt dịch đúng các chương SAU. Sửa term mình được sửa đang mang bản sai
     * (RLS bỏ qua term của người khác/worker mà không báo lỗi); không có term nào như thế thì thêm term mới.
     */
    suspend fun learnTerm(novelId: Int, wrong: String, correct: String, zh: String?) {
        fun q(v: String) = "\"" + v.replace("\\", "\\\\").replace("\"", "\\\"") + "\"" // giá trị trong or=(...) của PostgREST
        val or = "(correct_vi.eq.${q(wrong)},wrong_vi.eq.${q(wrong)}" + (zh?.let { ",term_zh.eq.${q(it)}" } ?: "") + ")"
        val fix = JSONObject(mapOf("correct_vi" to correct, "wrong_vi" to wrong, "approved" to true))
        val n = JSONArray(raw("PATCH", "rest/v1/glossary_terms?novel_id=eq.$novelId&or=${enc(or)}&select=id", fix, prefer = "return=representation")).length()
        if (n > 0) return
        val row = mapOf("novel_id" to novelId, "wrong_vi" to wrong, "correct_vi" to correct, "term_type" to "other", "approved" to true, "created_by" to uid())
        try {
            insert("glossary_terms", row + mapOf("term_zh" to (zh ?: JSONObject.NULL)))
        } catch (e: ApiError) {
            if (e.code != 409 || zh == null) throw e
            insert("glossary_terms", row) // chữ Hán đã thuộc term của worker → vẫn lưu cặp sai→đúng để vá
        }
    }

    suspend fun report(novelId: Int, index: Int, reason: String) =
        insert("glossary_reports", mapOf("novel_id" to novelId, "reason" to "Chương $index: $reason", "reported_by" to uid()))

    // ---------- Thuật ngữ truyện (bảng glossary_terms, cùng Flutter data/glossary.dart) ----------

    /** Term của truyện + term toàn cục; chưa duyệt lên trước, mới tạo lên trước. */
    suspend fun terms(novelId: Int): List<Term> =
        getAll("glossary_terms?select=id,term_zh,wrong_vi,correct_vi,term_type,scope,approved,narrator_term&or=(novel_id.eq.$novelId,novel_id.is.null)&order=approved.asc,created_at.desc,id")
            .map {
                Term(it.getLong("id"), it.str("term_zh"), it.str("wrong_vi"), it.optString("correct_vi"), it.optString("term_type", "other"),
                    it.str("scope"), it.optBoolean("approved"), it.str("narrator_term"))
            }

    /** [id] null = thêm mới (đã duyệt luôn); không thì sửa. Trường rỗng ghi NULL để xoá giá trị cũ. */
    suspend fun saveTerm(novelId: Int, id: Long?, zh: String, correct: String, wrong: String, type: String, narrator: String) {
        fun v(s: String): Any = s.trim().ifEmpty { null } ?: JSONObject.NULL
        val fields = mapOf(
            "term_zh" to v(zh), "correct_vi" to correct.trim(), "wrong_vi" to v(wrong), "term_type" to type,
            "narrator_term" to if (type == "person") v(narrator) else JSONObject.NULL, // đổi khỏi nhân vật thì bỏ cách gọi
        )
        if (id == null) insert("glossary_terms", fields + mapOf("novel_id" to novelId, "approved" to true, "created_by" to uid()))
        else raw("PATCH", "rest/v1/glossary_terms?id=eq.$id", JSONObject(fields), prefer = "return=minimal")
    }

    suspend fun approveTerm(id: Long) =
        raw("PATCH", "rest/v1/glossary_terms?id=eq.$id", JSONObject(mapOf("approved" to true)), prefer = "return=minimal")

    suspend fun deleteTerms(ids: Collection<Long>) = delete("glossary_terms?id=in.(${ids.joinToString(",")})")

    /** Xếp job vá chương đã dịch bằng cặp "sai → đúng" (string-replace phía worker). */
    suspend fun requestPatch(novelId: Int) = rpc("request_patch", "p_novel_id" to novelId)

    suspend fun latestPatch(novelId: Int): PatchJob? =
        JSONArray(rpc("latest_patch_status", "p_novel_id" to novelId)).objs().firstOrNull()?.let { PatchJob(it.optString("status"), it.str("result")) }

    suspend fun reportTerm(termId: Long, novelId: Int, reason: String) =
        insert("glossary_reports", mapOf("term_id" to termId, "novel_id" to novelId, "reason" to reason, "reported_by" to uid()))

    // ---------- Tủ truyện + tiến độ ----------

    /** Tủ truyện = truyện theo dõi (library) ∪ đang đọc (reading_progress), mới động tới nhất lên đầu. */
    suspend fun library(): List<Novel> = coroutineScope {
        val u = uid() ?: return@coroutineScope emptyList()
        flushProgress(u) // "Tiếp tục đọc" lấy chương từ server → đẩy bù tiến độ offline trước
        // Hai truy vấn độc lập: chạy song song, chờ bằng cái chậm hơn thay vì cộng dồn
        val lib = async { get("library?select=added_at,novels($COLS)&user_id=eq.$u") }
        val prog = async { get("reading_progress?select=chapter_index,updated_at,novels($COLS)&user_id=eq.$u") }
        val byId = LinkedHashMap<Int, Pair<Novel, String>>()
        lib.await().objs().forEach {
            val n = novel(it.getJSONObject("novels")); byId[n.id] = n to it.optString("added_at")
        }
        prog.await().objs().forEach {
            val n = novel(it.getJSONObject("novels")).let { n -> n.copy(curChapter = fresher(n.id, it.getInt("chapter_index"), it.str("updated_at"))) }
            byId[n.id] = n to it.optString("updated_at")
        }
        byId.values.sortedByDescending { it.second }.map { it.first }
    }

    /** Thể loại xuất hiện nhiều nhất trong [novels]: (tên, số truyện), nhiều trước. */
    fun topGenres(novels: List<Novel>, n: Int): List<Pair<String, Int>> =
        novels.flatMap { it.genres.map(String::trim).filter(String::isNotEmpty).distinct() }.groupingBy { it }.eachCount().entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).take(n).map { it.key to it.value }

    /** Gợi ý theo thể loại hay đọc: mỗi thể loại một lần tìm có LIMIT sẵn của [search], bỏ truyện đã ở trong tủ, tối đa 12. */
    suspend fun forGenres(genres: List<String>, shelf: List<Novel>): List<Pair<String, List<Novel>>> = coroutineScope {
        val have = shelf.map { it.id }.toSet()
        genres.map { g -> async { g to search(Filter(genre = g)).filter { it.id !in have }.take(12) } }.awaitAll().filter { it.second.isNotEmpty() }
    }

    suspend fun inLibrary(novelId: Int): Boolean {
        val u = uid() ?: return false
        return get("library?select=novel_id&novel_id=eq.$novelId&user_id=eq.$u&limit=1").length() > 0
    }

    suspend fun setInLibrary(novelId: Int, add: Boolean) {
        val u = uid() ?: return
        if (add) insert("library", mapOf("user_id" to u, "novel_id" to novelId), upsert = true)
        else delete("library?user_id=eq.$u&novel_id=eq.$novelId")
    }

    /** Xoá khỏi tủ = bỏ theo dõi + xoá tiến độ (cả vị trí cuộn lưu máy). */
    suspend fun removeReading(novelId: Int) {
        Prefs.dropPercent(novelId)
        Prefs.sp.edit().remove("last_$novelId").remove("last_at_$novelId").remove("dirty_$novelId").apply()
        val u = uid() ?: return
        delete("reading_progress?user_id=eq.$u&novel_id=eq.$novelId")
        delete("library?user_id=eq.$u&novel_id=eq.$novelId")
    }

    /**
     * Hàng đợi dịch: job đang chạy (lấy riêng — worker chọn theo lane nên có thể ưu tiên cao hơn 200 job chờ đầu)
     * + 200 job chờ đầu xếp y như claim_next_job + chương vừa dịch xong trong 1 giờ.
     */
    suspend fun queue(): Queue {
        val cols = "priority,status,novel_id,chapter_id,created_at,chapters(chapter_index,title_vi,title_zh)," +
            "novels(title_vi,title_zh,cover_url,chapter_count_translated,chapter_count_source,sources(name,label,enabled))"
        val running = get("translation_jobs?select=$cols&type=eq.chapter&status=eq.running").objs()
        val pending = sortLikeClaim(
            get("translation_jobs?select=$cols&type=eq.chapter&status=eq.pending&order=priority.asc,created_at.asc&limit=200").objs(),
        )
        val h = mutableMapOf<String, String>()
        raw("GET", "rest/v1/translation_jobs?select=id&type=eq.chapter&status=eq.pending&limit=1", prefer = "count=exact", headerOut = h)
        val total = h["range"]?.substringAfter('/')?.toIntOrNull() ?: pending.size
        // chương chờ mà content_zh chưa tải = crawler đang lấy nguồn
        val ids = pending.map { it.optInt("chapter_id") }.filter { it > 0 }
        val noZh = if (ids.isEmpty()) emptySet() else get("chapters?select=id&id=in.(${ids.joinToString(",")})&content_zh=is.null").objs().map { it.getInt("id") }.toSet()
        val active = (running + pending).filter { !it.isNull("chapters") }.map { j ->
            val c = j.getJSONObject("chapters")
            val n = j.optJSONObject("novels")
            val srcOff = n?.optJSONObject("sources")?.let { it.has("enabled") && !it.optBoolean("enabled", true) } == true
            QJob(
                novelId = j.getInt("novel_id"), index = c.getInt("chapter_index"), title = c.str("title_vi"),
                status = when {
                    j.optString("status") == "running" -> "translating"
                    j.optInt("chapter_id") in noZh -> if (srcOff) "source_unavailable" else "downloading"
                    else -> "queued"
                },
                novelTitle = n?.str("title_vi") ?: n?.str("title_zh") ?: "Truyện", cover = n?.str("cover_url"),
                done = n?.optInt("chapter_count_translated") ?: 0, total = n?.optInt("chapter_count_source") ?: 0,
            )
        }
        val since = Instant.now().minus(1, ChronoUnit.HOURS).toString()
        val cleared = Prefs.sp.getString("queue_done_cleared_at", null) // user bấm "Xoá" lịch sử (chỉ ẩn trên máy)
        val lower = if (cleared != null && cleared > since) cleared else since
        val recent = get(
            "chapters?select=chapter_index,title_vi,novel_id,translated_at,novels(title_vi,title_zh,cover_url)" +
                "&translation_status=eq.done&translated_at=gte.${enc(lower)}&order=translated_at.desc&limit=60",
        ).objs().map {
            val n = it.optJSONObject("novels")
            QDone(it.getInt("novel_id"), it.getInt("chapter_index"), n?.str("title_vi") ?: n?.str("title_zh") ?: "Truyện", n?.str("cover_url"))
        }
        return Queue(active, recent, total)
    }

    /**
     * Dòng phụ ở màn chờ dịch: "Còn N chương phía trước · khoảng M phút".
     * null = không thấy job trong 200 job chờ đầu (đã được worker nhận, hoặc xếp quá xa).
     */
    suspend fun queueEta(novelId: Int, index: Int): String? = coroutineScope {
        val pending = async {
            sortLikeClaim(
                get("translation_jobs?select=priority,novel_id,created_at,chapters(chapter_index)&type=eq.chapter&status=eq.pending&order=priority.asc,created_at.asc&limit=200").objs(),
            )
        }
        val since = Instant.now().minus(1, ChronoUnit.HOURS).toString() // cùng cửa sổ 1 giờ với queue()
        val done = async {
            get("chapters?select=translated_at&translation_status=eq.done&translated_at=gte.${enc(since)}&order=translated_at.desc&limit=12")
                .objs().map { it.optString("translated_at") }
        }
        val ahead = pending.await().indexOfFirst { it.optInt("novel_id") == novelId && it.optJSONObject("chapters")?.optInt("chapter_index") == index }
        if (ahead < 0) null else etaText(ahead, medianGapSec(done.await()))
    }

    fun clearQueueDone() = Prefs.sp.edit().putString("queue_done_cleared_at", Instant.now().toString()).apply()

    /** Xếp y như claim_next_job (migration 117): priority → truyện có job chờ lâu nhất ở mức đó → chapter_index → created_at. MIRROR câu ORDER BY trong SQL. */
    internal fun sortLikeClaim(jobs: List<JSONObject>): List<JSONObject> {
        val since = HashMap<Pair<Int, Int>, String>()
        jobs.forEach {
            val k = it.optInt("novel_id") to it.optInt("priority")
            val c = it.optString("created_at")
            if (since[k] == null || c < since.getValue(k)) since[k] = c
        }
        fun idx(j: JSONObject) = j.optJSONObject("chapters")?.optInt("chapter_index", -1) ?: -1
        return jobs.sortedWith(
            compareBy<JSONObject>({ it.optInt("priority") }, { since.getValue(it.optInt("novel_id") to it.optInt("priority")) }, { idx(it) }, { it.optString("created_at") }),
        )
    }

    suspend fun profile(): Profile? {
        val u = uid() ?: return null
        return get("profiles?select=display_name,avatar_url,streak,last_read_date&id=eq.$u&limit=1").objs().firstOrNull()?.let {
            Profile(it.str("display_name"), it.str("avatar_url"), it.optInt("streak"), it.str("last_read_date"))
        }
    }

    /** RLS own_profile cho sửa hàng của mình; is_admin bị trigger chặn nên không lo lộ quyền. */
    suspend fun updateProfile(name: String, avatar: String) {
        val u = uid() ?: return
        raw("PATCH", "rest/v1/profiles?id=eq.$u", JSONObject(mapOf("display_name" to name, "avatar_url" to avatar)), prefer = "return=minimal")
    }

    /** (số truyện đang đọc, tổng chương đã tiến). */
    suspend fun readStats(): Pair<Int, Int> {
        val u = uid() ?: return 0 to 0
        val rows = get("reading_progress?select=chapter_index&user_id=eq.$u").objs()
        return rows.size to rows.sumOf { it.optInt("chapter_index") }
    }

    /** Chuỗi "còn sống" = đọc gần nhất là hôm nay/hôm qua; đứt thì 0. */
    fun liveStreak(p: Profile?): Int {
        val last = p?.lastRead?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() } ?: return 0
        return if (p.streak > 0 && ChronoUnit.DAYS.between(last, LocalDate.now()) <= 1) p.streak else 0
    }

    suspend fun progress(novelId: Int): Int? {
        val u = uid() ?: return null
        return try {
            flushProgress(u)
            // còn dấu = chưa đẩy được lên server → chương trên máy mới là chương đang đọc
            if (Prefs.sp.contains("dirty_$novelId")) return Prefs.sp.getInt("last_$novelId", 0).takeIf { it > 0 }
            val row = get("reading_progress?select=chapter_index,updated_at&novel_id=eq.$novelId&user_id=eq.$u&limit=1").objs().firstOrNull()
            row?.let { fresher(novelId, it.getInt("chapter_index"), it.str("updated_at")) }
        } catch (e: IOException) {
            Prefs.sp.getInt("last_$novelId", 0).takeIf { it > 0 } ?: throw e // đọc offline vẫn nhớ chương đang đọc
        }
    }

    suspend fun saveProgress(novelId: Int, index: Int) {
        if (isDemo(novelId)) return
        val u = uid() ?: return
        val at = Instant.now().toString()
        // dirty_ = "chưa lên server": ghi trước khi gửi, gửi hụt (mất mạng) thì flushProgress đẩy bù
        Prefs.sp.edit().putInt("last_$novelId", index).putString("last_at_$novelId", at).putString("dirty_$novelId", at).apply()
        ReadLog.bump(novelId, index) // shortcut: chỉ ghi trên máy từ bản này, server không lưu từng ngày; cần lịch sử đa thiết bị thì thêm bảng server
        insert(
            "reading_progress",
            mapOf("user_id" to u, "novel_id" to novelId, "chapter_index" to index, "updated_at" to at),
            upsert = true,
        )
        clearDirty(novelId, at)
        runCatching { rpc("touch_reading_streak") } // chuỗi ngày đọc — không chặn đọc
    }

    /**
     * Chương đang đọc = bản ghi MỚI HƠN giữa server và máy này. Lúc mở app, [load] hiện bản lưu đĩa của lần tải trước
     * (số chương cũ); thiếu bước này "Đọc tiếp" mở chương cũ rồi màn đọc ghi đè nó lên server. Máy khác đọc sau → server thắng.
     */
    internal fun fresher(novelId: Int, server: Int, serverAt: String?): Int {
        val local = Prefs.sp.getInt("last_$novelId", 0)
        val localAt = Prefs.sp.getString("last_at_$novelId", null)?.let { runCatching { Instant.parse(it) }.getOrNull() }
        val sAt = serverAt?.let { runCatching { java.time.OffsetDateTime.parse(it).toInstant() }.getOrNull() }
        if (local > 0 && localAt != null && (sAt == null || localAt.isAfter(sAt))) return local
        Prefs.sp.edit().putInt("last_$novelId", server).putString("last_at_$novelId", (sAt ?: Instant.now()).toString()).apply()
        return server
    }

    // chỉ xoá dấu của chính lần ghi này — lần lưu sau đó (chương mới hơn) có dấu riêng
    private fun clearDirty(novelId: Int, at: String) {
        if (Prefs.sp.getString("dirty_$novelId", null) == at) Prefs.sp.edit().remove("dirty_$novelId").apply()
    }

    /**
     * Đẩy bù tiến độ lưu hụt lúc mất mạng. Điều kiện nằm ở DB (UPDATE ... WHERE updated_at < lúc đọc):
     * máy khác đọc SAU đó thì server giữ của máy kia, không đọc-rồi-ghi trên máy.
     */
    private suspend fun flushProgress(u: String) {
        for ((k, at) in Prefs.sp.all) {
            val id = k.removePrefix("dirty_").toIntOrNull()
            if (!k.startsWith("dirty_") || id == null || at !is String) continue
            val idx = Prefs.sp.getInt("last_$id", 0)
            if (idx > 0) try {
                val row = mapOf("chapter_index" to idx, "updated_at" to at)
                raw("PATCH", "rest/v1/reading_progress?user_id=eq.$u&novel_id=eq.$id&updated_at=lt.${enc(at)}", JSONObject(row), prefer = "return=minimal")
                // chưa có dòng nào (truyện đọc lần đầu lúc offline) → tạo; có rồi thì bỏ qua
                raw("POST", "rest/v1/reading_progress", JSONObject(row + mapOf("user_id" to u, "novel_id" to id)), prefer = "resolution=ignore-duplicates,return=minimal")
            } catch (e: ApiError) {
                if (retryLater(e.code)) continue // giữ dấu, lần sau thử lại
            }
            clearDirty(id, at)
        }
    }

    suspend fun bookmarks(novelId: Int): List<Bookmark> {
        val u = uid() ?: return emptyList()
        return get("bookmarks?select=id,chapter_index,percent,excerpt&user_id=eq.$u&novel_id=eq.$novelId&order=created_at").objs()
            .map { Bookmark(it.getInt("id"), it.getInt("chapter_index"), it.optDouble("percent", 0.0), it.str("excerpt")) }
    }

    suspend fun addBookmark(novelId: Int, index: Int, percent: Float, excerpt: String?) = rpc(
        "add_bookmark", "p_novel_id" to novelId, "p_chapter_index" to index, "p_percent" to percent.toDouble(),
        "p_excerpt" to excerpt, "p_note" to null,
    )

    suspend fun deleteBookmark(id: Int) = rpc("delete_bookmark", "p_id" to id)

    /** Bản dịch đúng của thuật ngữ (truyện này + chung) để gạch chân khi đọc; trần 200 như Flutter. */
    suspend fun glossary(novelId: Int): List<String> = if (isDemo(novelId)) demoTerms else
        get("glossary_terms?select=correct_vi&or=(novel_id.eq.$novelId,novel_id.is.null)&order=novel_id.nullslast&limit=1000").objs()
            .mapNotNull { it.str("correct_vi")?.trim()?.takeIf { v -> v.length >= 2 } }.take(200)

    // ---------- Thông báo (pull-based, trạng thái đã xem/đã xoá lưu máy) ----------

    suspend fun notifications(): List<Notif> {
        val u = uid() ?: return emptyList()
        val followed = coroutineScope {
            listOf("library", "reading_progress").map { async { get("$it?select=novel_id&user_id=eq.$u").objs() } }.awaitAll().flatten()
        }.map { it.getInt("novel_id") }.toSet()
        // chương mình bấm dịch lại (notify_mine) hiện cả khi truyện nằm ngoài tủ
        val mine = Notify.mine()
        val ids = followed + mine.mapNotNull { it.substringBefore(':').toIntOrNull() }
        if (ids.isEmpty()) return emptyList()
        val since = Instant.now().minus(7, ChronoUnit.DAYS).truncatedTo(ChronoUnit.DAYS).toString() // tròn ngày: URL không đổi từng giây → dùng lại được bản lưu
        val dismissed = Prefs.dismissed
        return get(
            "chapters?select=chapter_index,translated_at,novel_id,novels(title_vi,title_zh,cover_url)" +
                "&novel_id=in.(${ids.joinToString(",")})&translation_status=eq.done&translated_at=gte.${enc(since)}" +
                "&order=translated_at.desc&limit=200",
        ).objs().filter {
            val key = "${it.getInt("novel_id")}:${it.getInt("chapter_index")}"
            key !in dismissed && (it.getInt("novel_id") in followed || key in mine)
        }
            .groupBy { it.getInt("novel_id") }
            .map { (id, rows) ->
                val n = rows[0].getJSONObject("novels")
                Notif(id, n.str("title_vi") ?: n.str("title_zh").orEmpty(), n.str("cover_url"),
                    rows.map { it.getInt("chapter_index") }.sorted(), rows[0].getString("translated_at"))
            }
    }

    fun dismiss(n: Notif) { Prefs.dismissed = Prefs.dismissed + n.chapters.map { "${n.novelId}:$it" } }
}

/**
 * Nhịp ra chương của worker (giây/chương) = trung vị khoảng cách giữa các lần dịch xong gần nhất.
 * Trung vị chứ không phải "số chương/giờ": worker nghỉ 50 phút rồi mới chạy thì quãng nghỉ không được kéo dài ước lượng.
 * shortcut: hàng đợi vừa rỗng lâu thì đây là nhịp theo nhu cầu chứ không phải công suất → báo dài hơn thực tế (đo 10/11: báo 7 phút, thực ~2 phút); cần sát hơn thì đo thời lượng từng job.
 */
internal fun medianGapSec(doneAt: List<String>): Long? {
    val t = doneAt.mapNotNull { runCatching { OffsetDateTime.parse(it).toEpochSecond() }.getOrNull() }.sortedDescending()
    val gaps = t.zipWithNext { a, b -> a - b }.sorted()
    return if (gaps.size < 3) null else gaps[gaps.size / 2] // dưới 3 khoảng: chưa đủ để tin
}

/** [ahead] = số chương xếp trước trong hàng đợi; [gapSec] null thì chỉ nói vị trí, không đoán thời gian. */
internal fun etaText(ahead: Int, gapSec: Long?): String {
    val pos = if (ahead == 0) "Sắp tới lượt" else "Còn $ahead chương phía trước"
    val min = ((ahead + 1) * (gapSec ?: return pos) + 59) / 60
    return "$pos · khoảng " + if (min < 90) "${maxOf(min, 1)} phút" else "${(min + 30) / 60} giờ"
}
