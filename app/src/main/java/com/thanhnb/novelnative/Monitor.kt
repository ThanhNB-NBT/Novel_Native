package com.thanhnb.novelnative

import android.app.ActivityManager
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.StatFs
import android.os.SystemClock
import android.net.TrafficStats
import android.view.FrameMetrics
import android.view.Display
import android.view.Window
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/** Thanh mức dưới một dòng: Load = cao là xấu (CPU, RAM, nhiệt), Level = thấp là xấu (pin, sóng), Plain = chỉ so tỉ lệ. */
internal enum class Tone { Load, Level, Plain }
internal class Bar(val frac: Float, val tone: Tone = Tone.Load)

/** Một nhóm thông số: tiêu đề + các dòng (tên → giá trị); [badge] tóm tắt ở góc thẻ, [bars] vẽ thanh dưới dòng cùng tên. */
internal class MGroup(
    val title: String, val rows: List<Pair<String, String>>,
    val badge: String? = null, val warn: Boolean = false, val bars: Map<String, Bar> = emptyMap(),
)

private class Dial(val label: String, val frac: Float?, val sub: String?, val invert: Boolean = false)

private class Sample(
    val cpuApp: Float, val ramMb: Float, val netKbs: Float, val groups: List<MGroup>,
    val gauges: List<Dial>, val thermal: String, val hot: Boolean,
)

/** Đếm khung hình thật sự được vẽ (không ép vẽ) — chỉ có số khi màn hình đang chuyển động/cuộn. */
private class Frames {
    private var n = 0; private var jank = 0; private var worst = 0f; private var sum = 0f
    @Synchronized fun add(ms: Float, budget: Float) { n++; sum += ms; if (ms > worst) worst = ms; if (ms > budget) jank++ }
    @Synchronized fun take(): String? = if (n == 0) null else
        "$n khung · TB ${"%.1f".format(sum / n)} ms · tệ nhất ${"%.1f".format(worst)} ms · giật $jank".also { n = 0; jank = 0; worst = 0f; sum = 0f }
}

private fun fmtBytes(b: Long): String = when {
    b >= 1L shl 30 -> "%.2f GB".format(b / 1073741824.0)
    b >= 1L shl 20 -> "%.1f MB".format(b / 1048576.0)
    b >= 1L shl 10 -> "%.0f KB".format(b / 1024.0)
    else -> "$b B"
}

private fun fmtDur(ms: Long): String {
    val s = ms / 1000
    return when { s >= 86400 -> "${s / 86400}n ${s % 86400 / 3600}g"; s >= 3600 -> "${s / 3600}g ${s % 3600 / 60}p"; else -> "${s / 60}p ${s % 60}s" }
}

private fun dirSize(f: File?): Long = when {
    f == null || !f.exists() -> 0
    f.isFile -> f.length()
    else -> f.listFiles()?.sumOf(::dirSize) ?: 0
}

private val thermalNames = listOf("Bình thường", "Hơi nóng", "Vừa", "Nóng", "Rất nóng", "Nguy hiểm", "Tắt máy")

/** Lấy mẫu mọi số đo mà app thường (không cần quyền nguy hiểm) đọc được; giữ trạng thái trước đó để tính tốc độ. */
/**
 * Sức khỏe pin, dò theo chuỗi nguồn thay vì gắn cứng một mẫu máy: mỗi nguồn thử độc lập, nguồn nào máy trả lời thì hiện
 * (ghi tên nguồn để biết độ tin cậy), nguồn im lặng thì ghi ✗ ở dòng cuối.
 *   1. hãng báo — BATTERY_PROPERTY_STATE_OF_HEALTH (Android 14+, tuỳ HAL của hãng)
 *   2. nhân — /sys/class/power_supply: charge_full ÷ charge_full_design (hoặc energy_*); nhiều máy chặn app đọc
 *   3. ước tính — điện tích còn ÷ mức pin, so với dung lượng thiết kế trong PowerProfile (API ẩn); lệch theo hãng
 */
private fun batteryHealth(ctx: Context, bm: BatteryManager, pct: Int, cycles: Int): List<Pair<String, String>> {
    val out = mutableListOf<Pair<String, String>>()
    fun sys(vararg names: String): Long? {
        for (d in listOf("battery", "bms", "main", "Battery")) for (n in names) {
            val v = runCatching { File("/sys/class/power_supply/$d/$n").readText().trim().toLong() }.getOrNull()
            if (v != null && v > 0) return v
        }
        return null
    }
    val cyc = if (cycles >= 0) cycles.toLong() else sys("cycle_count")
    out += "Số lần sạc" to (cyc?.let { if (cycles >= 0) "$it" else "$it · đọc từ nhân" } ?: "máy không báo")

    // 10 = BATTERY_PROPERTY_STATE_OF_HEALTH: hằng số ẩn khỏi SDK công khai nên gọi bằng số
    val soh = if (Build.VERSION.SDK_INT >= 34) runCatching { bm.getIntProperty(10) }.getOrNull()?.takeIf { it in 1..100 } else null
    if (soh != null) out += "Độ chai · hãng báo" to "${100 - soh}% (còn $soh% dung lượng)"

    val full = sys("charge_full"); val design = sys("charge_full_design")
    val eFull = sys("energy_full"); val eDesign = sys("energy_full_design")
    var kernel = false
    if (full != null && design != null) {
        kernel = true
        out += "Dung lượng đầy · nhân" to "%.0f%% thiết kế (%d/%d mAh)".format(100.0 * full / design, full / 1000, design / 1000)
    } else if (eFull != null && eDesign != null) {
        kernel = true
        out += "Dung lượng đầy · nhân" to "%.0f%% thiết kế".format(100.0 * eFull / eDesign)
    }

    val counter = runCatching { bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER) }.getOrDefault(0)
    val designMah = runCatching {
        val c = Class.forName("com.android.internal.os.PowerProfile")
        c.getMethod("getBatteryCapacity").invoke(c.getConstructor(Context::class.java).newInstance(ctx)) as Double
    }.getOrNull()?.takeIf { it > 100 }
    var est = false
    if (counter > 0 && pct in 15..95 && designMah != null) {
        est = true
        val now = counter / 1000.0 / (pct / 100.0)
        out += "Dung lượng đầy · ước tính" to "%.0f mAh / thiết kế %.0f (~%.0f%%), chỉ tham khảo".format(now, designMah, 100 * now / designMah)
    }
    fun mark(ok: Boolean) = if (ok) "✓" else "✗"
    out += "Nguồn đọc được" to "hãng báo ${mark(soh != null)} · nhân ${mark(kernel)} · ước tính ${mark(est)}"
    if (soh == null && !kernel && !est) out += "Độ chai" to "máy không cho app đọc — xem trong menu pin của hãng"
    return out
}

private class Sampler(val ctx: Context) {
    private val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
    private val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val cores = Runtime.getRuntime().availableProcessors()
    private var lastCpu = Process.getElapsedCpuTime(); private var lastWall = SystemClock.elapsedRealtime()
    private var lastRx = TrafficStats.getTotalRxBytes(); private var lastTx = TrafficStats.getTotalTxBytes()
    private var lastSys: Pair<Long, Long>? = null // (tổng, rảnh) của /proc/stat
    val frameSink = Frames()
    var frames = "—"
    var storage = ""

    private fun sysCpu(): Float? = runCatching {
        val p = File("/proc/stat").bufferedReader().use { it.readLine() }.split(Regex("\\s+")).drop(1).map { it.toLong() }
        val total = p.sum(); val idle = p[3] + p.getOrElse(4) { 0 }
        val prev = lastSys; lastSys = total to idle
        if (prev == null || total == prev.first) null else 100f * (1 - (idle - prev.second).toFloat() / (total - prev.first))
    }.getOrNull()

    private fun freqs(): String? = (0 until cores).mapNotNull { i ->
        runCatching { File("/sys/devices/system/cpu/cpu$i/cpufreq/scaling_cur_freq").readText().trim().toLong() / 1000 }.getOrNull()
    }.takeIf { it.isNotEmpty() }?.joinToString(" · ")?.plus(" MHz")

    fun read(): Sample {
        val now = SystemClock.elapsedRealtime(); val cpu = Process.getElapsedCpuTime()
        val dt = (now - lastWall).coerceAtLeast(1)
        val cpuApp = 100f * (cpu - lastCpu) / dt / cores // % tổng sức CPU của máy
        lastCpu = cpu; lastWall = now

        val mi = ActivityManager.MemoryInfo().also(am::getMemoryInfo)
        val pmi = am.getProcessMemoryInfo(intArrayOf(Process.myPid())).first()
        val rt = Runtime.getRuntime()
        val pssMb = pmi.totalPss / 1024f
        val used = mi.totalMem - mi.availMem

        val rx = TrafficStats.getTotalRxBytes(); val tx = TrafficStats.getTotalTxBytes()
        val down = (rx - lastRx) * 1000f / dt; val up = (tx - lastTx) * 1000f / dt
        lastRx = rx; lastTx = tx
        val uid = Process.myUid()
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        val link = when {
            caps == null -> "Không có mạng"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Dữ liệu di động"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            else -> "Khác"
        }

        val b = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = b?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = b?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val status = when (b?.getIntExtra(BatteryManager.EXTRA_STATUS, 0)) {
            BatteryManager.BATTERY_STATUS_CHARGING -> "Đang sạc"; BatteryManager.BATTERY_STATUS_DISCHARGING -> "Đang xả"
            BatteryManager.BATTERY_STATUS_FULL -> "Đầy"; BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "Không sạc"; else -> "?"
        }
        val plug = when (b?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) { 1 -> "sạc AC"; 2 -> "USB"; 4 -> "không dây"; 0 -> "không cắm"; else -> "khác" }
        val health = when (b?.getIntExtra(BatteryManager.EXTRA_HEALTH, 0)) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "Tốt"; BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Quá nóng"; BatteryManager.BATTERY_HEALTH_DEAD -> "Hỏng"
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Quá áp"; BatteryManager.BATTERY_HEALTH_COLD -> "Quá lạnh"; else -> "?"
        }
        val volt = (b?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0) / 1000f
        val ma = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) / 1000 // dấu tuỳ hãng
        val cycles = b?.getIntExtra("android.os.extra.CYCLE_COUNT", -1) ?: -1

        val thermal = if (Build.VERSION.SDK_INT >= 29) thermalNames.getOrElse(pm.currentThermalStatus) { "?" } else "—"
        val headroom = if (Build.VERSION.SDK_INT >= 30) pm.getThermalHeadroom(10).takeIf { !it.isNaN() }?.let { "%.2f (1.0 = bắt đầu bóp xung)".format(it) } else null

        val fs = StatFs(Environment.getDataDirectory().path)
        val dm = ctx.resources.displayMetrics
        val hz = ctx.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate ?: 0f

        val sys = sysCpu()
        val levelPct = 100 * level / scale
        val diskUsed = 1f - fs.availableBytes.toFloat() / fs.totalBytes
        val hot = Build.VERSION.SDK_INT >= 29 && pm.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
        val gb = 1073741824.0
        val gauges = listOf(
            if (sys != null) Dial("CPU máy", sys / 100f, "$cores nhân") else Dial("CPU app", cpuApp / 100f, "$cores nhân"),
            Dial("RAM", used.toFloat() / mi.totalMem, "%.1f/%.1f GB".format(used / gb, mi.totalMem / gb)),
            Dial("Pin", levelPct / 100f, "%.0f °C".format((b?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f), invert = true),
            Dial("Bộ nhớ", diskUsed, "%.0f/%.0f GB".format((fs.totalBytes - fs.availableBytes) / gb, fs.totalBytes / gb)),
        )

        return Sample(cpuApp, pssMb, down / 1024,
            listOf(
                MGroup("App này", listOf(
                    "CPU app" to "%.1f%% tổng máy · %.0f%% một nhân".format(Locale.US, cpuApp, cpuApp * cores),
                    "RAM (PSS)" to "%.0f MB".format(pssMb),
                    "Java heap" to "${fmtBytes(rt.totalMemory() - rt.freeMemory())} / ${fmtBytes(rt.maxMemory())}",
                    "Native heap" to fmtBytes(Debug.getNativeHeapAllocatedSize()),
                    "Đồ hoạ" to (pmi.getMemoryStat("summary.graphics")?.toLongOrNull()?.let { fmtBytes(it * 1024) } ?: "—"),
                    "Luồng · fd mở" to "${File("/proc/self/status").readLines().firstOrNull { it.startsWith("Threads") }?.substringAfter(':')?.trim() ?: "?"} · ${File("/proc/self/fd").list()?.size ?: "?"}",
                    "Chạy được" to fmtDur(now - Process.getStartElapsedRealtime()),
                    "CPU đã dùng" to fmtDur(cpu.toLong()),
                    "Mạng app (từ khi bật máy)" to "↓ ${fmtBytes(TrafficStats.getUidRxBytes(uid))} · ↑ ${fmtBytes(TrafficStats.getUidTxBytes(uid))}",
                    "Dung lượng app" to storage.ifEmpty { "đang tính…" },
                    "Vẽ khung hình" to frames,
                )),
                MGroup("CPU toàn máy", badge = thermal, warn = hot, bars = sys?.let { mapOf("Tải toàn máy" to Bar(it / 100f)) }.orEmpty(), rows = listOfNotNull(
                    "Số nhân" to "$cores",
                    "Tải toàn máy" to (sys?.let { "%.0f%%".format(it) } ?: "Android chặn app đọc"),
                    freqs()?.let { "Xung từng nhân" to it },
                    "Kiến trúc" to Build.SUPPORTED_ABIS.joinToString(", "),
                    "Nhiệt (hệ thống)" to thermal,
                    headroom?.let { "Dư địa nhiệt" to it },
                )),
                MGroup("RAM máy", badge = if (mi.lowMemory) "Thiếu RAM" else null, warn = true, bars = mapOf("Đang dùng" to Bar(used.toFloat() / mi.totalMem)), rows = listOf(
                    "Tổng" to fmtBytes(mi.totalMem),
                    "Đang dùng" to "${fmtBytes(used)} (${100 * used / mi.totalMem}%)",
                    "Còn trống" to fmtBytes(mi.availMem),
                    "Ngưỡng báo thiếu" to fmtBytes(mi.threshold),
                    "Trạng thái" to if (mi.lowMemory) "THIẾU RAM" else "Ổn",
                    "Giới hạn heap app" to "${am.memoryClass} MB (tối đa ${am.largeMemoryClass} MB)",
                )),
                MGroup("Pin", badge = status, warn = levelPct <= 15, bars = mapOf("Mức" to Bar(levelPct / 100f, Tone.Level)), rows = listOf(
                    "Mức" to "${100 * level / scale}%",
                    "Trạng thái" to "$status · $plug",
                    "Dòng" to "$ma mA (âm = đang xả trên đa số máy)",
                    "Công suất ≈" to "%.2f W".format(kotlin.math.abs(ma) * volt / 1000),
                    "Điện áp" to "%.2f V".format(volt),
                    "Nhiệt độ" to "%.1f °C".format((b?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f),
                    "Sức khoẻ" to health,
                    "Công nghệ" to (b?.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY) ?: "?"),
                    "Điện tích còn" to "${bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER) / 1000} mAh",
                    "Tiết kiệm pin" to if (pm.isPowerSaveMode) "Bật" else "Tắt",
                ) + batteryHealth(ctx, bm, 100 * level / scale, cycles)),
                MGroup("Mạng", badge = link, rows = listOf(
                    "Kết nối" to link,
                    "Băng thông báo cáo" to (caps?.let { "↓ ${it.linkDownstreamBandwidthKbps / 1000} · ↑ ${it.linkUpstreamBandwidthKbps / 1000} Mbps" } ?: "—"),
                    "Tốc độ tức thời" to "↓ ${fmtBytes(down.toLong())}/s · ↑ ${fmtBytes(up.toLong())}/s",
                    "Tổng từ khi bật máy" to "↓ ${fmtBytes(rx)} · ↑ ${fmtBytes(tx)}",
                    "Mạng tính cước" to if (cm.isActiveNetworkMetered) "Có" else "Không",
                )),
                MGroup("Bộ nhớ trong", bars = mapOf("Đã dùng" to Bar(diskUsed)), rows = listOf(
                    "Tổng" to fmtBytes(fs.totalBytes),
                    "Đã dùng" to "${fmtBytes(fs.totalBytes - fs.availableBytes)} (${(100 * diskUsed).toInt()}%)",
                    "Còn trống" to fmtBytes(fs.availableBytes),
                )),
                MGroup("Thiết bị", listOf(
                    "Máy" to "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}",
                    "Chip" to (if (Build.VERSION.SDK_INT >= 31) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else Build.HARDWARE),
                    "Android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · vá ${Build.VERSION.SECURITY_PATCH}",
                    "Kernel" to (System.getProperty("os.version") ?: "?"),
                    "Màn hình" to "${dm.widthPixels}×${dm.heightPixels} · ${dm.densityDpi} dpi · %.0f Hz".format(hz),
                    "Bật máy được" to fmtDur(now),
                    "Máy RAM thấp" to if (am.isLowRamDevice) "Có" else "Không",
                )),
            ),
            gauges, thermal, hot,
        )
    }
}

private val tabs = listOf("Tổng quan", "Mạng", "Cảm biến", "Thiết bị", "Dùng máy")

/** Nhóm nào nằm tab nào; nhóm lạ rơi về "Thiết bị". */
private val groupTab = mapOf(
    "App này" to 0, "CPU toàn máy" to 0, "RAM máy" to 0, "Pin" to 0, "Bộ nhớ trong" to 0,
    "Mạng" to 1, "Wi-Fi" to 1, "Mạng di động" to 1, "GPS · vệ tinh" to 1,
    "Cảm biến" to 2, "GPU · nhiệt linh kiện" to 2,
    "Thiết bị" to 3, "Màn hình · âm thanh" to 3,
    "Dùng máy hôm nay" to 4,
)

private val groupIcon: Map<String, ImageVector> = mapOf(
    "App này" to Icons.Rounded.AutoStories, "CPU toàn máy" to Icons.Rounded.Memory, "RAM máy" to Icons.Rounded.DeveloperBoard,
    "Pin" to Icons.Rounded.BatteryChargingFull, "Bộ nhớ trong" to Icons.Rounded.SdStorage, "Mạng" to Icons.Rounded.SwapVert,
    "Wi-Fi" to Icons.Rounded.Wifi, "Mạng di động" to Icons.Rounded.SignalCellularAlt, "GPS · vệ tinh" to Icons.Rounded.SatelliteAlt,
    "Cảm biến" to Icons.Rounded.Sensors, "GPU · nhiệt linh kiện" to Icons.Rounded.Thermostat, "Thiết bị" to Icons.Rounded.PhoneAndroid,
    "Màn hình · âm thanh" to Icons.Rounded.BrightnessMedium, "Dùng máy hôm nay" to Icons.Rounded.Timelapse,
)

@Composable
private fun toneColor(b: Bar): Color = when (b.tone) {
    Tone.Load -> levelColor(b.frac, MaterialTheme.colorScheme.live)
    Tone.Level -> levelColor(1f - b.frac, MaterialTheme.colorScheme.live)
    Tone.Plain -> MaterialTheme.colorScheme.primary
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MonitorScreen() {
    val view = LocalView.current
    val sampler = remember { Sampler(view.context.applicationContext) }
    var cur by remember { mutableStateOf<Sample?>(null) }
    val cpuH = remember { mutableStateListOf<Float>() }
    val ramH = remember { mutableStateListOf<Float>() }
    val netH = remember { mutableStateListOf<Float>() }
    val extra = remember { MonitorExtra(view.context.applicationContext) }
    var extraGroups by remember { mutableStateOf(emptyList<MGroup>()) }
    var tick by remember { mutableIntStateOf(0) }
    // tính trong vòng lấy mẫu (luồng nền) thay vì mỗi lần dựng lại; LocationManager là Binder
    var liveKey by remember { mutableStateOf(extra.liveKey()) }
    DisposableEffect(liveKey) { extra.start(); onDispose { extra.stop() } }

    DisposableEffect(view) {
        val w = (view.context as Activity).window
        val budget = 1000f / (view.display?.refreshRate ?: 60f)
        val l = Window.OnFrameMetricsAvailableListener { _, m, _ -> sampler.frameSink.add(m.getMetric(FrameMetrics.TOTAL_DURATION) / 1e6f, budget) }
        val h = Handler(Looper.getMainLooper())
        w.addOnFrameMetricsAvailableListener(l, h)
        onDispose { w.removeOnFrameMetricsAvailableListener(l) }
    }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            sampler.storage = "files ${fmtBytes(dirSize(sampler.ctx.filesDir))} · cache ${fmtBytes(dirSize(sampler.ctx.cacheDir))}"
        }
        while (true) {
            sampler.frames = sampler.frameSink.take() ?: "không có khung mới (màn đứng yên) — cuộn để đo"
            val s = withContext(Dispatchers.Default) { sampler.read() }
            extraGroups = withContext(Dispatchers.Default) { extra.groups() }
            liveKey = withContext(Dispatchers.Default) { extra.liveKey() }
            cur = s
            tick++
            fun <T> MutableList<T>.push(x: T) { add(x); if (size > SLOTS) removeAt(0) }
            cpuH.push(s.cpuApp); ramH.push(s.ramMb); netH.push(s.netKbs)
            delay(1000)
        }
    }

    var tab by rememberSaveable { mutableIntStateOf(0) }

    Column(Modifier.fillMaxSize()) {
        PageHeader("CPU · RAM · pin · mạng · GPS · cảm biến", "Theo dõi máy", "測", back = true)
        // hàng chip đứng yên ngoài danh sách cuộn: đổi nhóm không phải cuộn ngược lên đầu
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) { tabs.forEachIndexed { i, label -> FilterChip(tab == i, { tab = i }, { Text(label) }) } }
        val s = cur
        if (s == null) { CenterSpinner(); return@Column }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item(key = "perms") { MonitorPermsCard(tick) }
            if (tab == 0) {
                item(key = "hero") { HeroCard(s) }
                item(key = "cpu") { StreamCard("CPU app", "%.1f%%".format(s.cpuApp), cpuH, { "%.1f%%".format(it) }, 10f, MaterialTheme.colorScheme.primary, Modifier.fillMaxWidth(), 72.dp) }
                item(key = "ramnet") {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        StreamCard("RAM app", "%.0f MB".format(s.ramMb), ramH, { "%.0f MB".format(it) }, 64f, MaterialTheme.colorScheme.tertiary, Modifier.weight(1f))
                        StreamCard("Mạng ↓", "%.0f KB/s".format(s.netKbs), netH, { "%.0f KB/s".format(it) }, 32f, MaterialTheme.colorScheme.secondary, Modifier.weight(1f))
                    }
                }
            }
            items((s.groups + extraGroups).filter { (groupTab[it.title] ?: 3) == tab }, key = { it.title }) { GroupCard(it) }
        }
    }
}

/** Đầu tab Tổng quan: tình trạng một dòng (màu + chữ, không chỉ màu), viên nhiệt hệ thống, 4 vòng đo chính. */
@Composable
private fun HeroCard(s: Sample) {
    val cs = MaterialTheme.colorScheme
    val (label, color) = when {
        s.cpuApp < 35f -> "App đang chạy nhẹ" to cs.live
        s.cpuApp < 70f -> "App đang bận" to cs.legible(Color(0xFFD9962B))
        else -> "App đang quá tải" to cs.error
    }
    PaperCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).background(color, CircleShape))
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("CPU %.1f%% · RAM %.0f MB".format(s.cpuApp, s.ramMb), style = monoStyle(11), maxLines = 1)
                }
                if (s.thermal != "—") StatusPill("Nhiệt ${s.thermal.lowercase()}", if (s.hot) cs.error else cs.live)
            }
            Row(Modifier.fillMaxWidth()) {
                s.gauges.forEach { g -> RingGauge(g.label, g.frac, g.sub, Modifier.weight(1f), diameter = 70.dp, invert = g.invert, ok = MaterialTheme.colorScheme.live) }
            }
        }
    }
}

@Composable
private fun GroupCard(g: MGroup) {
    val cs = MaterialTheme.colorScheme
    // cùng nền LocalTextStyle với cột nhãn để hai cột thẳng hàng; tnum: chữ số đều cột, số đổi mỗi giây không nhảy
    val value = LocalTextStyle.current.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum", textAlign = TextAlign.End)
    PaperCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(34.dp).background(cs.primary.copy(alpha = .12f), CircleShape), Alignment.Center) {
                    Icon(groupIcon[g.title] ?: Icons.Rounded.Info, null, Modifier.size(18.dp), tint = cs.primary)
                }
                Text(g.title, Modifier.weight(1f).padding(horizontal = 12.dp), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                g.badge?.let { StatusPill(it, if (g.warn) cs.error else cs.primary) }
            }
            Spacer(Modifier.height(6.dp))
            g.rows.forEachIndexed { i, (k, v) ->
                if (i > 0) HorizontalDivider(color = cs.outlineVariant.copy(alpha = .35f))
                Column(Modifier.padding(vertical = 9.dp)) {
                    Row(verticalAlignment = Alignment.Top) {
                        Text(k, Modifier.weight(.42f), fontSize = 13.sp, color = cs.onSurfaceVariant)
                        Text(v, Modifier.weight(.58f), style = value, color = cs.onSurface)
                    }
                    g.bars[k]?.let { MeterBar(it) }
                }
            }
        }
    }
}

/** Thanh mức mảnh dưới một dòng; trượt mềm khi số đổi mỗi giây thay vì giật. */
@Composable
private fun MeterBar(b: Bar) {
    val f by animateFloatAsState(b.frac.coerceIn(0f, 1f), tween(400), label = "meter")
    val track = MaterialTheme.colorScheme.onSurface.copy(alpha = .08f)
    Box(Modifier.padding(top = 8.dp).fillMaxWidth().height(6.dp).background(track, RoundedCornerShape(50))) {
        Box(Modifier.fillMaxWidth(f).fillMaxHeight().background(toneColor(b), RoundedCornerShape(50)))
    }
}

/**
 * Biểu đồ dòng: số hiện tại to nhất, vùng diện tích gradient trên trục bắt đầu từ 0, lưới mảnh, chấm ở điểm mới nhất,
 * chân thẻ ghi trung bình/đỉnh của 60 giây. 60 ô cố định nên đường chạy dần từ phải sang trái như đồng hồ.
 * [floor]: trần tối thiểu của trục (tránh nhiễu nhỏ bị phóng thành đỉnh cao).
 */
@Composable
private fun StreamCard(
    label: String, value: String, h: List<Float>, fmt: (Float) -> String, floor: Float,
    tint: Color, modifier: Modifier, chartH: androidx.compose.ui.unit.Dp = 56.dp,
) {
    val cs = MaterialTheme.colorScheme
    PaperCard(modifier) {
        Column(Modifier.padding(14.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1)
            val grid = cs.onSurface.copy(alpha = .08f)
            Canvas(Modifier.fillMaxWidth().height(chartH).padding(top = 8.dp)) {
                for (f in listOf(0f, .5f, 1f)) drawLine(grid, Offset(0f, size.height * f), Offset(size.width, size.height * f), 1.dp.toPx())
                if (h.size < 2) return@Canvas
                val top = maxOf(h.max() * 1.2f, floor)
                fun x(i: Int) = size.width * (SLOTS - h.size + i) / (SLOTS - 1f)
                fun y(v: Float) = size.height * (1f - (v / top).coerceIn(0f, 1f))
                val line = Path().apply { h.forEachIndexed { i, v -> if (i == 0) moveTo(x(i), y(v)) else lineTo(x(i), y(v)) } }
                val area = Path().apply { addPath(line); lineTo(x(h.lastIndex), size.height); lineTo(x(0), size.height); close() }
                drawPath(area, Brush.verticalGradient(listOf(tint.copy(alpha = .32f), tint.copy(alpha = 0f))))
                drawPath(line, tint, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                val end = Offset(x(h.lastIndex), y(h.last()))
                drawCircle(tint.copy(alpha = .25f), 7.dp.toPx(), end)
                drawCircle(tint, 3.5.dp.toPx(), end)
            }
            if (h.isNotEmpty()) Text(
                "TB ${fmt(h.average().toFloat())} · đỉnh ${fmt(h.max())}",
                Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1,
            )
        }
    }
}

private const val SLOTS = 60

/** Màu theo ngưỡng dùng chung cho đồng hồ: dưới 70% = màu gốc, 70–85% = cảnh báo (vàng), từ 85% = nguy hiểm. */
@Composable
fun levelColor(frac: Float, base: Color): Color = when {
    frac >= .85f -> MaterialTheme.colorScheme.error
    frac >= .7f -> MaterialTheme.colorScheme.legible(Color(0xFFD9962B))
    else -> base
}

/** Viên thuốc trạng thái: nền nhạt cùng tông với chữ, nên luôn có chữ đi kèm màu (không chỉ dựa vào màu). */
@Composable
fun StatusPill(text: String, color: Color, modifier: Modifier = Modifier) = Text(
    text, modifier.background(color.copy(alpha = .14f), androidx.compose.foundation.shape.RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 3.dp),
    style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = color, maxLines = 1,
)

/** Đồng hồ vòng: số phần trăm ở giữa, nhãn và chi tiết bên dưới. [frac] null = chưa có số liệu (vòng trống, dấu —). */
@Composable
fun RingGauge(label: String, frac: Float?, sub: String?, modifier: Modifier = Modifier, diameter: Dp = 84.dp, invert: Boolean = false, ok: Color = MaterialTheme.colorScheme.primary) {
    val cs = MaterialTheme.colorScheme
    val tint = levelColor(if (invert) 1f - (frac ?: 1f) else frac ?: 0f, ok) // invert: thấp mới là xấu (pin)
    Column(modifier, horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
        Box(Modifier.size(diameter), androidx.compose.ui.Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val w = 9.dp.toPx(); val inset = w / 2
                val arc = androidx.compose.ui.geometry.Size(size.width - w, size.height - w)
                drawArc(cs.onSurface.copy(alpha = .08f), 0f, 360f, false, Offset(inset, inset), arc, style = Stroke(w))
                if (frac != null) drawArc(tint, -90f, 360f * frac.coerceIn(0f, 1f), false, Offset(inset, inset), arc, style = Stroke(w, cap = StrokeCap.Round))
            }
            Text(if (frac == null) "—" else "%.0f%%".format(frac * 100), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
        Text(label, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        if (sub != null) Text(sub, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}
