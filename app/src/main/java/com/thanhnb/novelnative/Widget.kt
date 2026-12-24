package com.thanhnb.novelnative

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Widget "Đọc tiếp": chỉ vẽ lại từ snapshot trong SharedPreferences, không tự gọi API. */
object ContinueWidget {
    const val EXTRA_INDEX = "read_index" // MainActivity đọc cùng Notify.EXTRA_NOVEL để mở thẳng chương
    const val EXTRA_TITLE = "read_title"

    private const val PREF = "widget"
    private val io = Executors.newSingleThreadExecutor() // một luồng: tải bìa và vẽ lại không giẫm nhau
    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()
    }

    /** Truyện đọc gần nhất; null = chưa đọc hoặc đã đăng xuất. */
    fun last(ctx: Context): Screen.Read? = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).run {
        Screen.Read(getInt("novel", 0), getString("title", "").orEmpty(), getInt("chapter", 0)).takeIf { it.novelId > 0 && it.index > 0 }
    }

    /** chapter = số chương như Screen.Read.index (đếm từ 1); gọi từ luồng nào cũng được. */
    fun update(ctx: Context, novelId: Int, title: String, chapter: Int, total: Int, coverUrl: String?) {
        val c = ctx.applicationContext
        val sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val same = sp.getInt("novel", 0) == novelId // vào từ chính widget thì nơi gọi chưa biết bìa/tổng chương → giữ số đã lưu của cùng truyện
        sp.edit().putInt("novel", novelId).putString("title", title).putInt("chapter", chapter)
            .putInt("total", if (total > 0 || !same) total else sp.getInt("total", 0))
            .putString("cover", coverUrl ?: if (same) sp.getString("cover", null) else null).apply()
        refresh(c)
        val cover = sp.getString("cover", null)
        io.execute { runCatching { shortcut(c, novelId, title, chapter, cover) } }
    }

    /**
     * Lối tắt khi nhấn giữ icon app: "Đọc tiếp" các truyện vừa đọc, mở thẳng chương như chạm widget.
     * push = truyện vừa đọc lên đầu, đầy thì hệ thống tự đẩy mục cũ nhất ra; id theo truyện nên đọc lại chỉ cập nhật chương.
     */
    private fun shortcut(c: Context, novelId: Int, title: String, chapter: Int, cover: String?) {
        val open = Intent(c, MainActivity::class.java).setAction(Intent.ACTION_VIEW).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(Notify.EXTRA_NOVEL, novelId).putExtra(EXTRA_INDEX, chapter).putExtra(EXTRA_TITLE, title)
        val icon = cover?.let { coverBitmap(c, it) }?.let { b ->
            val side = minOf(b.width, b.height) // launcher cắt icon tròn: lấy ô vuông giữa bìa
            IconCompat.createWithBitmap(Bitmap.createBitmap(b, (b.width - side) / 2, (b.height - side) / 2, side, side))
        } ?: IconCompat.createWithResource(c, R.mipmap.ic_launcher)
        val info = ShortcutInfoCompat.Builder(c, "novel_$novelId")
            .setShortLabel(title.take(24)).setLongLabel("Đọc tiếp: $title · chương $chapter")
            .setIcon(icon).setIntent(open).build()
        ShortcutManagerCompat.pushDynamicShortcut(c, info)
    }

    fun clear(ctx: Context) {
        val c = ctx.applicationContext
        ShortcutManagerCompat.removeAllDynamicShortcuts(c) // đăng xuất: không để lộ truyện đang đọc trên icon
        c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().clear().apply()
        refresh(c)
    }

    internal fun refresh(ctx: Context) {
        val c = ctx.applicationContext
        io.execute {
            runCatching {
                val mgr = AppWidgetManager.getInstance(c)
                val ids = mgr.getAppWidgetIds(ComponentName(c, ContinueWidgetProvider::class.java))
                if (ids.isEmpty()) return@runCatching
                val sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                val bmp = sp.getString("cover", null)?.let { coverBitmap(c, it) }?.let(::frame)
                val fs = c.resources.configuration.fontScale // chữ phóng to thì coi như ô nhỏ lại
                ids.forEach { id ->
                    val o = mgr.getAppWidgetOptions(id)
                    fun at(w: String, h: String) = build(c, sp, bmp, o.getInt(w) / fs, o.getInt(h) / fs)
                    // máy dọc: rộng = MIN, cao = MAX; máy ngang thì ngược lại
                    mgr.updateAppWidget(id, RemoteViews(
                        at(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT),
                        at(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT),
                    ))
                }
            }
        }
    }

    /** Bố cục theo cỡ ô (dp). */
    internal enum class Look(val layout: Int) {
        Row(R.layout.widget_row), // một hàng: 2x1 … 5x1
        Wide(R.layout.widget_wide), // 4x2: bìa cao hết ô, chữ bên phải
        Tall(R.layout.widget_tall), // 2x2, 2x3, 4x4: bìa trên, chữ dưới
        Large(R.layout.widget_large), // 4x3: bìa + tên, tiến độ và nút trải ngang bên dưới
    }

    internal fun look(w: Float, h: Float) = when {
        w <= 0 || h <= 0 -> Look.Wide // launcher không báo cỡ
        h < 110 -> Look.Row
        w < 220 || h > w -> Look.Tall
        h < 250 -> Look.Wide
        else -> Look.Large
    }

    internal fun build(c: Context, sp: SharedPreferences, cover: Bitmap?, w: Float, h: Float): RemoteViews {
        val look = look(w, h)
        val rv = RemoteViews(c.packageName, look.layout)
        val id = sp.getInt("novel", 0)
        val open = Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        fun show(v: Int, on: Boolean) = rv.setViewVisibility(v, if (on) View.VISIBLE else View.GONE)
        // ô rộng rãi mới có nút; có nút rồi thì nhãn cùng chữ là thừa
        val btn = id > 0 && when (look) { Look.Row -> false; Look.Wide -> h >= 190; Look.Tall -> w >= 220; Look.Large -> true }
        show(R.id.w_btn, btn)
        show(R.id.w_label, id > 0 && !btn && h >= 130)
        // luôn đặt lại đủ: kéo đổi cỡ mà giữ nguyên bố cục thì launcher áp chồng lên view cũ
        val (lines, size) = when (look) {
            Look.Row -> (if (h >= 86) 2 else 1) to 15f
            Look.Wide -> (if (h >= 205) 4 else if (h >= 160) 3 else 2) to (if (w >= 300 && h >= 160) 19f else 17f)
            Look.Tall -> (if (h >= 200) 2 else 1) to (if (w >= 220) 20f else 15f)
            Look.Large -> 5 to 20f
        }
        rv.setInt(R.id.w_title, "setMaxLines", lines)
        rv.setTextViewTextSize(R.id.w_title, TypedValue.COMPLEX_UNIT_SP, size)
        show(R.id.w_cover, look != Look.Row || w - h * .75f >= 100) // hàng gần vuông: bìa 3:4 sẽ lấn hết chỗ của chữ
        paint(c, rv, tinted = id <= 0 || cover == null)
        if (id <= 0) { // chưa có snapshot / chưa đăng nhập: chỉ mời mở app
            rv.setTextViewText(R.id.w_title, c.getString(R.string.widget_continue_empty))
            show(R.id.w_progress, false)
            rv.setInt(R.id.w_title, "setMaxLines", ((h - 16) / 21).toInt().coerceIn(1, 3))
        } else {
            val idx = sp.getInt("chapter", 0)
            val total = sp.getInt("total", 0)
            val pct = if (total > 0) (idx * 100 / total).coerceIn(0, 100) else 0
            open.putExtra(Notify.EXTRA_NOVEL, id).putExtra(EXTRA_INDEX, idx).putExtra(EXTRA_TITLE, sp.getString("title", ""))
            rv.setTextViewText(R.id.w_title, sp.getString("title", ""))
            show(R.id.w_progress, h <= 0 || h >= 54) // thấp hơn nữa chỉ vừa tên truyện
            rv.setTextViewText(R.id.w_sub, if (total > 0 && w >= (if (look == Look.Row || look == Look.Wide) 300 else 220)) "Chương $idx/$total" else "Chương $idx")
            rv.setTextViewText(R.id.w_pct, "$pct%")
            show(R.id.w_pct, total > 0)
            show(R.id.w_bar, total > 0 && (h <= 0 || h >= 68)) // hàng quá thấp: còn chỗ cho tên và phần trăm thôi
            rv.setInt(R.id.w_fill, "setImageLevel", pct.coerceAtLeast(2) * 100) // truyện dài đọc mấy chương đầu vẫn thấy vạch
        }
        if (id > 0 && cover != null) rv.setImageViewBitmap(R.id.w_cover, cover) else rv.setImageViewResource(R.id.w_cover, R.drawable.widget_cover_empty)
        rv.setOnClickPendingIntent(
            android.R.id.background,
            PendingIntent.getActivity(c, 0, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE),
        )
        return rv
    }

    internal class Tone(val bg: Color, val text: Color, val sub: Color, val accent: Color, val track: Color, val onAccent: Color)

    /** Màu widget (khi máy sáng, khi máy tối) theo bảng màu chọn trong app; ép Sáng/Tối trong app thì hai bên như nhau. */
    internal fun tones(accent: Int, paper: Int, mode: Int): Pair<Tone, Tone> {
        fun of(dark: Boolean) = schemeFor(accents.getOrElse(accent) { accents[0] }, papers.getOrElse(paper) { papers[0] }, dark).first.let {
            val card = it.surfaceContainerLow
            Tone(card, it.onSurface, it.onSurfaceVariant, it.primary, it.primary.copy(alpha = .22f).compositeOver(card), it.onPrimary)
        }
        return of(mode == 2) to of(mode != 1)
    }

    /** [tinted] = đang hiện bìa thế (nhuộm màu nhấn); bìa thật thì gỡ màu nhuộm cũ. */
    private fun paint(c: Context, rv: RemoteViews, tinted: Boolean) {
        val sp = c.getSharedPreferences("app", Context.MODE_PRIVATE) // đọc thẳng: widget có thể chạy khi Prefs chưa init
        val (day, night) = tones(sp.getInt("accent", 0), sp.getInt("paper", 0), sp.getInt("theme_mode", 0))
        val dark = c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        fun set(method: String, vararg ids: Int, pick: (Tone) -> Color) = ids.forEach {
            if (Build.VERSION.SDK_INT >= 31) rv.setColorInt(it, method, pick(day).toArgb(), pick(night).toArgb())
            // shortcut: trước Android 12 không gửi được cặp sáng/tối, máy đổi chế độ thì widget đổi theo ở lần vẽ sau (mở app là vẽ lại)
            else rv.setInt(it, method, pick(if (dark) night else day).toArgb())
        }
        set("setColorFilter", R.id.w_bg) { it.bg }
        set("setColorFilter", R.id.w_track) { it.track }
        set("setColorFilter", R.id.w_fill, R.id.w_btn_bg) { it.accent }
        set("setColorFilter", R.id.w_cover) { if (tinted) it.accent else Color.Transparent }
        set("setTextColor", R.id.w_title) { it.text }
        set("setTextColor", R.id.w_sub) { it.sub }
        set("setTextColor", R.id.w_label, R.id.w_pct) { it.accent }
        set("setTextColor", R.id.w_btn_text) { it.onAccent }
    }

    /** Cắt bìa về 3:4 và bo góc ngay trong ảnh: RemoteViews không bo được ImageView trước Android 12. */
    private fun frame(b: Bitmap): Bitmap {
        val w = minOf(b.width, b.height * 3 / 4)
        val h = w * 4 / 3
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply { setTranslate(-(b.width - w) / 2f, -(b.height - h) / 2f) })
        }
        Canvas(out).drawRoundRect(0f, 0f, w.toFloat(), h.toFloat(), w * .08f, w * .08f, paint)
        return out
    }

    // bìa ~400px lưu cacheDir, tên theo hash URL: đổi bìa thì tải lại, cùng bìa thì dùng file; lỗi → null (nền màu)
    private fun coverBitmap(c: Context, url: String): Bitmap? = runCatching {
        val dir = File(c.cacheDir, "widget").apply { mkdirs() }
        val f = File(dir, "b${url.hashCode()}.jpg")
        if (!f.exists()) {
            val bytes = http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                if (!r.isSuccessful) return@runCatching null
                r.body.bytes()
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0) return@runCatching null
            val opt = BitmapFactory.Options().apply { inSampleSize = (bounds.outWidth / 400).coerceAtLeast(1) }
            val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opt) ?: return@runCatching null
            val small = if (raw.width > 400) Bitmap.createScaledBitmap(raw, 400, raw.height * 400 / raw.width, true) else raw
            dir.listFiles()?.forEach { it.delete() } // chỉ giữ bìa hiện tại
            f.outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        }
        BitmapFactory.decodeFile(f.path)
    }.getOrNull()
}

class ContinueWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        ContinueWidget.refresh(context)
    }

    override fun onAppWidgetOptionsChanged(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle) {
        ContinueWidget.refresh(context) // kéo đổi cỡ → chọn lại bố cục
    }
}
