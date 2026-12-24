package com.thanhnb.novelnative

import android.Manifest
import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.app.usage.NetworkStatsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.provider.Settings
import android.telephony.CellIdentityNr
import android.telephony.CellInfoGsm
import android.telephony.CellInfoLte
import android.telephony.CellInfoNr
import android.telephony.CellInfoWcdma
import android.telephony.CellSignalStrengthNr
import android.telephony.TelephonyCallback
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import android.view.Display
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import java.io.File
import java.util.Calendar
import kotlin.math.sqrt

/*
 * Phần theo dõi cần quyền (Wi-Fi, trạm di động, GPS, thời gian dùng máy) và phần cảm biến sống.
 * Mỗi nguồn thiếu quyền thì ghi rõ "cần quyền …" thay vì im lặng, để biết số nào đang thiếu chứ không phải máy không có.
 */

private fun Context.has(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

/** Truy cập dữ liệu sử dụng là quyền đặc biệt (app-op), không xin bằng hộp thoại được — phải mở trang Cài đặt. */
internal fun hasUsageAccess(ctx: Context): Boolean {
    val ops = ctx.getSystemService(AppOpsManager::class.java)
    val mode = if (Build.VERSION.SDK_INT >= 29) ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
    else @Suppress("DEPRECATION") ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
    return mode == AppOpsManager.MODE_ALLOWED
}

private fun Int.ok() = takeIf { it != Int.MAX_VALUE } // CellInfo.UNAVAILABLE

private fun mb(b: Long) = if (b >= 1L shl 30) "%.2f GB".format(b / 1073741824.0) else "%.1f MB".format(b / 1048576.0)

private fun dur(ms: Long): String { val m = ms / 60000; return if (m >= 60) "${m / 60}g ${m % 60}p" else "${m}p" }

private val constellations = mapOf(1 to "GPS", 2 to "SBAS", 3 to "GLONASS", 4 to "QZSS", 5 to "BeiDou", 6 to "Galileo", 7 to "NavIC")

@RequiresApi(31)
private class DisplayCb(val on: (Int) -> Unit) : TelephonyCallback(), TelephonyCallback.DisplayInfoListener {
    override fun onDisplayInfoChanged(d: TelephonyDisplayInfo) = on(d.overrideNetworkType)
}

/** Nguồn sống (cảm biến, GPS, kiểu hiển thị 5G) bật khi mở màn và tắt khi rời; nguồn đọc theo lượt gọi trong [groups]. */
internal class MonitorExtra(val ctx: Context) : SensorEventListener {
    private val sm = ctx.getSystemService(SensorManager::class.java)
    private val lm = ctx.getSystemService(LocationManager::class.java)
    private val tm = ctx.getSystemService(TelephonyManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val vals = HashMap<Int, FloatArray>()
    @Volatile private var gnss: GnssStatus? = null
    @Volatile private var fix: Location? = null
    @Volatile private var override5g = 0
    @Volatile private var gpsOn = false
    private var displayCb: Any? = null

    private val gnssCb = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(status: GnssStatus) { gnss = status }
    }
    // Ghi đủ 4 hàm: Android 10 trở xuống các hàm này còn abstract, lambda chỉ có onLocationChanged sẽ văng lỗi
    private val locCb = object : LocationListener {
        override fun onLocationChanged(l: Location) { fix = l }
        override fun onProviderEnabled(p: String) {}
        override fun onProviderDisabled(p: String) {}
        @Deprecated("API cũ") override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
    }

    private val liveSensors = listOf(
        Sensor.TYPE_LIGHT, Sensor.TYPE_PRESSURE, Sensor.TYPE_PROXIMITY, Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_GYROSCOPE,
        Sensor.TYPE_MAGNETIC_FIELD, Sensor.TYPE_AMBIENT_TEMPERATURE, Sensor.TYPE_RELATIVE_HUMIDITY, Sensor.TYPE_STEP_COUNTER,
    )

    override fun onSensorChanged(e: SensorEvent) { synchronized(vals) { vals[e.sensor.type] = e.values.clone() } }
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    private fun stepsAllowed() = Build.VERSION.SDK_INT < 29 || ctx.has(Manifest.permission.ACTIVITY_RECOGNITION)

    @SuppressLint("MissingPermission") // có kiểm quyền ngay trước mỗi lệnh
    fun start() {
        for (t in liveSensors) {
            if (t == Sensor.TYPE_STEP_COUNTER && !stepsAllowed()) continue
            sm.getDefaultSensor(t)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
        }
        if (ctx.has(Manifest.permission.ACCESS_FINE_LOCATION) && lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) runCatching {
            lm.registerGnssStatusCallback(gnssCb, main)
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, locCb, Looper.getMainLooper())
            gpsOn = true
        }
        if (Build.VERSION.SDK_INT >= 31 && ctx.has(Manifest.permission.READ_PHONE_STATE)) runCatching {
            val cb = DisplayCb { override5g = it }
            tm.registerTelephonyCallback(ctx.mainExecutor, cb)
            displayCb = cb
        }
    }

    /** Đổi khi quyền hoặc công tắc Vị trí đổi → màn gọi lại stop/start để bật nguồn vừa mở khoá. */
    fun liveKey() = "${ctx.has(Manifest.permission.ACCESS_FINE_LOCATION)}${stepsAllowed()}${ctx.has(Manifest.permission.READ_PHONE_STATE)}${lm.isProviderEnabled(LocationManager.GPS_PROVIDER)}"

    fun stop() {
        sm.unregisterListener(this)
        if (gpsOn) { lm.unregisterGnssStatusCallback(gnssCb); lm.removeUpdates(locCb); gpsOn = false }
        if (Build.VERSION.SDK_INT >= 31) (displayCb as? TelephonyCallback)?.let { tm.unregisterTelephonyCallback(it) }
        displayCb = null
    }

    private class Meta(var badge: String? = null, val bars: MutableMap<String, Bar> = mutableMapOf())
    // nhãn/thanh của từng thẻ, các hàm đọc ghi vào khi có số; không xoá giữa các lượt vì usage() trả bản nhớ 15s
    private val meta = HashMap<String, Meta>()
    private fun meta(title: String) = meta.getOrPut(title) { Meta() }

    fun groups(): List<MGroup> = listOf(
        "Wi-Fi" to wifi(), "Mạng di động" to cell(), "GPS · vệ tinh" to gps(), "Cảm biến" to sensors(),
        "GPU · nhiệt linh kiện" to thermal(), "Màn hình · âm thanh" to screenAudio(), "Dùng máy hôm nay" to usage(),
    ).map { (title, rows) -> MGroup(title, rows, meta[title]?.badge, bars = meta[title]?.bars?.toMap().orEmpty()) }

    @Suppress("DEPRECATION") // connectionInfo vẫn chạy và là cách gọn nhất lấy RSSI/tốc độ liên kết tức thời
    private fun wifi(): List<Pair<String, String>> {
        val wm = ctx.applicationContext.getSystemService(WifiManager::class.java)
        if (!wm.isWifiEnabled) { meta("Wi-Fi").badge = "Tắt"; return listOf("Trạng thái" to "Wi-Fi đang tắt") }
        val i = wm.connectionInfo ?: return listOf("Trạng thái" to "Chưa kết nối")
        if (i.networkId == -1 && i.rssi <= -127) { meta("Wi-Fi").badge = "Chưa nối"; return listOf("Trạng thái" to "Chưa kết nối") }
        val f = i.frequency
        val band = when { f >= 5925 -> "6 GHz"; f >= 4900 -> "5 GHz"; else -> "2.4 GHz" }
        val ch = when { f >= 5925 -> (f - 5950) / 5; f >= 4900 -> (f - 5000) / 5; f == 2484 -> 14; else -> (f - 2407) / 5 }
        val loc = ctx.has(Manifest.permission.ACCESS_FINE_LOCATION)
        meta("Wi-Fi").apply { badge = band; bars["Tín hiệu"] = Bar(WifiManager.calculateSignalLevel(i.rssi, 5) / 4f, Tone.Level) }
        return listOfNotNull(
            "Tên mạng" to (if (loc) i.ssid.trim('"').takeIf { it != "<unknown ssid>" } ?: "ẩn (bật Vị trí trong máy)" else "cần quyền Vị trí"),
            "Tín hiệu" to "${i.rssi} dBm · ${WifiManager.calculateSignalLevel(i.rssi, 5)}/4 vạch",
            "Băng tần · kênh" to "$band · kênh $ch ($f MHz)",
            if (Build.VERSION.SDK_INT >= 30) "Chuẩn" to when (i.wifiStandard) {
                4 -> "Wi-Fi 4 (802.11n)"; 5 -> "Wi-Fi 5 (802.11ac)"; 6 -> "Wi-Fi 6/6E (802.11ax)"; 7 -> "802.11ad"; 8 -> "Wi-Fi 7 (802.11be)"; 1 -> "802.11a/b/g"; else -> "?"
            } else null,
            "Tốc độ liên kết" to if (Build.VERSION.SDK_INT >= 29) "↓ ${i.rxLinkSpeedMbps} · ↑ ${i.txLinkSpeedMbps} Mbps" else "${i.linkSpeed} Mbps",
            if (loc) "BSSID" to (i.bssid ?: "?") else null,
        )
    }

    @SuppressLint("MissingPermission")
    private fun cell(): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        out += "Nhà mạng" to (tm.networkOperatorName.ifBlank { "không có SIM / chưa đăng ký" })
        if (ctx.has(Manifest.permission.READ_PHONE_STATE)) {
            val base = when (tm.dataNetworkType) {
                TelephonyManager.NETWORK_TYPE_NR -> "5G SA"; TelephonyManager.NETWORK_TYPE_LTE -> "4G LTE"
                TelephonyManager.NETWORK_TYPE_HSPAP, TelephonyManager.NETWORK_TYPE_HSPA, TelephonyManager.NETWORK_TYPE_HSDPA,
                TelephonyManager.NETWORK_TYPE_HSUPA, TelephonyManager.NETWORK_TYPE_UMTS -> "3G"
                TelephonyManager.NETWORK_TYPE_EDGE, TelephonyManager.NETWORK_TYPE_GPRS -> "2G"
                TelephonyManager.NETWORK_TYPE_IWLAN -> "Gọi qua Wi-Fi"; TelephonyManager.NETWORK_TYPE_UNKNOWN -> "không có dữ liệu"; else -> "khác"
            }
            // máy 5G NSA báo dataNetworkType = LTE; biểu tượng 5G thật nằm ở override của DisplayInfo
            val shown = when (override5g) {
                TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA -> "5G NSA (neo 4G)"; 5 -> "5G+ (NR Advanced)"
                TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_CA -> "4G+ (gộp sóng)"; TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_ADVANCED_PRO -> "4.5G"
                else -> null
            }
            out += "Loại mạng dữ liệu" to (shown?.let { "$it · lõi $base" } ?: base)
            meta("Mạng di động").badge = shown?.substringBefore(" (") ?: base
        } else out += "Loại mạng dữ liệu" to "cần quyền Trạng thái điện thoại"
        if (Build.VERSION.SDK_INT >= 28) tm.signalStrength?.let {
            out += "Vạch sóng" to "${it.level}/4"
            meta("Mạng di động").bars["Vạch sóng"] = Bar(it.level / 4f, Tone.Level)
        }
        if (!ctx.has(Manifest.permission.ACCESS_FINE_LOCATION)) { out += "Trạm phát" to "cần quyền Vị trí"; return out }
        val cells = runCatching { tm.allCellInfo }.getOrNull().orEmpty().filter { it.isRegistered }
        if (cells.isEmpty()) out += "Trạm phát" to "không đọc được (máy bay / không SIM)"
        cells.forEachIndexed { k, c ->
            val tag = if (cells.size > 1) "Trạm ${k + 1}" else "Trạm"
            when {
                c is CellInfoLte -> {
                    val s = c.cellSignalStrength; val id = c.cellIdentity
                    val bands = if (Build.VERSION.SDK_INT >= 30) id.bands.joinToString("/") { "B$it" } else ""
                    out += "$tag · 4G" to listOfNotNull(s.rsrp.ok()?.let { "RSRP $it dBm" }, s.rsrq.ok()?.let { "RSRQ $it dB" }, s.rssnr.ok()?.let { "SINR $it dB" }).joinToString(" · ")
                    out += "$tag · định danh" to "$bands EARFCN ${id.earfcn.ok() ?: "?"} · PCI ${id.pci.ok() ?: "?"}".trim()
                }
                Build.VERSION.SDK_INT >= 29 && c is CellInfoNr -> {
                    val s = c.cellSignalStrength as CellSignalStrengthNr; val id = c.cellIdentity as CellIdentityNr
                    val bands = if (Build.VERSION.SDK_INT >= 30) id.bands.joinToString("/") { "n$it" } else ""
                    out += "$tag · 5G" to listOfNotNull(s.ssRsrp.ok()?.let { "RSRP $it dBm" }, s.ssRsrq.ok()?.let { "RSRQ $it dB" }, s.ssSinr.ok()?.let { "SINR $it dB" }).joinToString(" · ")
                    out += "$tag · định danh" to "$bands NR-ARFCN ${id.nrarfcn.ok() ?: "?"} · PCI ${id.pci.ok() ?: "?"}".trim()
                }
                c is CellInfoWcdma -> out += "$tag · 3G" to "${c.cellSignalStrength.dbm} dBm"
                c is CellInfoGsm -> out += "$tag · 2G" to "${c.cellSignalStrength.dbm} dBm"
            }
        }
        return out
    }

    private fun gps(): List<Pair<String, String>> {
        if (!ctx.has(Manifest.permission.ACCESS_FINE_LOCATION)) return listOf("GPS" to "cần quyền Vị trí chính xác")
        if (!lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) return listOf("GPS" to "Vị trí đang tắt trong cài đặt máy")
        val out = mutableListOf("Ghi chú" to "GPS chỉ chạy khi mở màn này (tốn pin)")
        val g = gnss
        if (g == null) { out += "Vệ tinh" to "đang dò… (ra chỗ thoáng cho nhanh)"; meta("GPS · vệ tinh").badge = "Đang dò" }
        else {
            val idx = 0 until g.satelliteCount
            val used = idx.filter(g::usedInFix)
            out += "Vệ tinh" to "thấy ${g.satelliteCount} · dùng ${used.size}"
            meta("GPS · vệ tinh").bars["Vệ tinh"] = Bar(used.size / g.satelliteCount.coerceAtLeast(1).toFloat(), Tone.Level)
            out += "Theo hệ" to idx.groupBy { constellations[g.getConstellationType(it)] ?: "khác" }
                .entries.sortedByDescending { it.value.size }.joinToString(" · ") { (n, l) -> "$n ${l.count(g::usedInFix)}/${l.size}" }
            val cn0 = used.map(g::getCn0DbHz).sortedDescending().take(4)
            if (cn0.isNotEmpty()) out += "Độ mạnh (4 vệ tinh tốt nhất)" to "%.0f dB-Hz (≥ 30 là tốt)".format(cn0.average())
            val dual = idx.count { g.hasCarrierFrequencyHz(it) && g.getCarrierFrequencyHz(it) < 1.3e9f }
            out += "Băng kép L5/E5" to if (dual > 0) "Có · $dual vệ tinh" else "Không thấy"
        }
        fix?.let { l ->
            out += "Sai số vị trí" to "± %.1f m".format(l.accuracy)
            meta("GPS · vệ tinh").badge = "± %.0f m".format(l.accuracy)
            out += "Toạ độ" to "%.6f, %.6f".format(l.latitude, l.longitude)
            if (l.hasAltitude()) out += "Độ cao" to "%.0f m".format(l.altitude) + if (Build.VERSION.SDK_INT >= 26 && l.hasVerticalAccuracy()) " ± %.0f".format(l.verticalAccuracyMeters) else ""
            if (l.hasSpeed()) out += "Tốc độ" to "%.1f km/h".format(l.speed * 3.6f)
            out += "Lần chốt gần nhất" to "${(System.currentTimeMillis() - l.time) / 1000}s trước"
        } ?: run { out += "Vị trí" to "chưa chốt được" }
        return out
    }

    private fun sensors(): List<Pair<String, String>> {
        val v = synchronized(vals) { HashMap(vals) }
        val out = mutableListOf("Số cảm biến trong máy" to "${sm.getSensorList(Sensor.TYPE_ALL).size}")
        fun has(t: Int) = sm.getDefaultSensor(t) != null
        fun row(t: Int, name: String, f: (FloatArray) -> String) {
            if (!has(t)) return
            out += name to (v[t]?.let(f) ?: "chờ số…")
        }
        fun mag(a: FloatArray) = sqrt(a[0] * a[0] + a[1] * a[1] + a[2] * a[2])
        row(Sensor.TYPE_LIGHT, "Ánh sáng") { "%.0f lux".format(it[0]) }
        row(Sensor.TYPE_PRESSURE, "Khí áp") { "%.1f hPa · cao ≈ %.0f m".format(it[0], SensorManager.getAltitude(SensorManager.PRESSURE_STANDARD_ATMOSPHERE, it[0])) }
        row(Sensor.TYPE_PROXIMITY, "Tiệm cận") { if (it[0] < (sm.getDefaultSensor(Sensor.TYPE_PROXIMITY)?.maximumRange ?: 5f)) "Có vật che (%.0f cm)".format(it[0]) else "Trống" }
        row(Sensor.TYPE_ACCELEROMETER, "Gia tốc") { "%.2f m/s² (%.2f g)".format(mag(it), mag(it) / SensorManager.GRAVITY_EARTH) }
        row(Sensor.TYPE_GYROSCOPE, "Con quay") { "%.2f rad/s".format(mag(it)) }
        row(Sensor.TYPE_MAGNETIC_FIELD, "Từ trường") { "%.0f µT".format(mag(it)) }
        val a = v[Sensor.TYPE_ACCELEROMETER]; val m = v[Sensor.TYPE_MAGNETIC_FIELD]
        if (a != null && m != null) {
            val r = FloatArray(9)
            if (SensorManager.getRotationMatrix(r, null, a, m)) {
                val o = SensorManager.getOrientation(r, FloatArray(3))
                val deg = (Math.toDegrees(o[0].toDouble()) + 360) % 360
                val dir = listOf("Bắc", "Đông Bắc", "Đông", "Đông Nam", "Nam", "Tây Nam", "Tây", "Tây Bắc")[((deg + 22.5) / 45).toInt() % 8]
                out += "La bàn" to "%.0f° · %s".format(deg, dir)
            }
        }
        row(Sensor.TYPE_AMBIENT_TEMPERATURE, "Nhiệt độ môi trường") { if (it[0] in -50f..100f) "%.1f °C".format(it[0]) else "cảm biến trả số hỏng" }
        row(Sensor.TYPE_RELATIVE_HUMIDITY, "Độ ẩm") { if (it[0] in 0f..100f) "%.0f%%".format(it[0]) else "cảm biến trả số hỏng" }
        if (has(Sensor.TYPE_STEP_COUNTER)) out += "Bước chân (từ khi bật máy)" to
            if (!stepsAllowed()) "cần quyền Hoạt động thể chất" else v[Sensor.TYPE_STEP_COUNTER]?.let { "%.0f bước".format(it[0]) } ?: "chờ bước tiếp theo…"
        return out
    }

    /** /sys của nhân: nhiều máy chặn bằng SELinux, đọc được tới đâu hiện tới đó. */
    private fun thermal(): List<Pair<String, String>> {
        fun read(p: String) = runCatching { File(p).readText().trim() }.getOrNull()
        val out = mutableListOf<Pair<String, String>>()
        (read("/sys/class/kgsl/kgsl-3d0/gpuclk")?.toLongOrNull()?.div(1_000_000) ?: read("/sys/kernel/gpu/gpu_clock")?.toLongOrNull())
            ?.let { out += "Xung GPU" to "$it MHz" }
        (read("/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage") ?: read("/sys/kernel/gpu/gpu_busy"))?.let { out += "Tải GPU" to it.removeSuffix("%").trim() + "%" }
        val zones = File("/sys/class/thermal").listFiles { f -> f.name.startsWith("thermal_zone") }.orEmpty().mapNotNull { z ->
            val t = read("${z.path}/temp")?.toDoubleOrNull() ?: return@mapNotNull null
            val c = if (kotlin.math.abs(t) > 1000) t / 1000 else t
            if (c !in 1.0..150.0) null else (read("${z.path}/type") ?: z.name) to c
        }.distinctBy { it.first }.sortedByDescending { it.second }.take(12)
        zones.forEach { (n, c) -> out += n to "%.1f °C".format(c); meta("GPU · nhiệt linh kiện").bars[n] = Bar((c / 100).toFloat()) }
        zones.firstOrNull()?.let { meta("GPU · nhiệt linh kiện").badge = "Nóng nhất %.0f °C".format(it.second) }
        if (out.isEmpty()) out += "Nhân" to "máy chặn app đọc /sys (chỉ có nhiệt pin + mức nhiệt hệ thống ở trên)"
        return out
    }

    private fun screenAudio(): List<Pair<String, String>> {
        val cr = ctx.contentResolver
        val out = mutableListOf<Pair<String, String>>()
        val auto = runCatching { Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE) == 1 }.getOrDefault(false)
        runCatching { Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS) }.getOrNull()?.let { out += "Độ sáng" to "$it${if (auto) " · tự động" else ""}" }
        runCatching { Settings.System.getInt(cr, Settings.System.SCREEN_OFF_TIMEOUT) }.getOrNull()?.let { out += "Tự tắt màn" to if (it >= Int.MAX_VALUE / 2) "Không bao giờ" else if (it >= 60_000) "${it / 60_000} phút" else "${it / 1000}s" }
        val d = ctx.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        if (d != null) {
            out += "Tần số hỗ trợ" to d.supportedModes.map { Math.round(it.refreshRate) }.distinct().sorted().joinToString(" · ") + " Hz"
            val mode = d.mode
            val dm = ctx.resources.displayMetrics
            val inch = sqrt((mode.physicalWidth / dm.xdpi).let { it * it } + (mode.physicalHeight / dm.ydpi).let { it * it })
            out += "Độ phân giải gốc" to "${mode.physicalWidth}×${mode.physicalHeight} · ≈ %.1f inch".format(inch)
            @Suppress("DEPRECATION")
            val hdr = runCatching { d.hdrCapabilities?.supportedHdrTypes }.getOrNull()?.map { when (it) { 1 -> "Dolby Vision"; 2 -> "HDR10"; 3 -> "HLG"; 4 -> "HDR10+"; else -> "?" } }
            out += "HDR" to (hdr?.takeIf { it.isNotEmpty() }?.joinToString(" · ") ?: "Không")
        }
        val am = ctx.getSystemService(AudioManager::class.java)
        val vol = am.getStreamVolume(AudioManager.STREAM_MUSIC); val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        out += "Âm lượng nhạc" to "$vol/$max${if (am.isMusicActive) " · đang phát" else ""}"
        out += "Chế độ chuông" to when (am.ringerMode) { AudioManager.RINGER_MODE_SILENT -> "Im lặng"; AudioManager.RINGER_MODE_VIBRATE -> "Rung"; else -> "Bình thường" }
        val outs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter {
            it.type in setOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET, 26 /* BLE_HEADSET */)
        }
        out += "Tai nghe / loa ngoài" to (outs.map { it.productName.toString().ifBlank { "tai nghe" } }.distinct().joinToString(", ").ifEmpty { "Không — loa máy" })
        return out
    }

    private var usageAt = 0L
    private var usageCache = emptyList<Pair<String, String>>()

    /** Ghép sự kiện bật/tắt màn và mở/đóng app từ 0h — khớp "Thời gian sử dụng" của máy hơn số cộng dồn sẵn của UsageStats. */
    private fun usage(): List<Pair<String, String>> {
        if (!hasUsageAccess(ctx)) return listOf("Thời gian dùng" to "cần quyền Truy cập dữ liệu sử dụng")
        val now = System.currentTimeMillis()
        if (now - usageAt < 15_000) return usageCache // đọc sự kiện cả ngày khá nặng, 15s một lần là đủ
        val start = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
        val ev = ctx.getSystemService(UsageStatsManager::class.java).queryEvents(start, now)
        val e = UsageEvents.Event()
        var screen = 0L; var onAt: Long? = null; var sawScreen = false; var unlocks = 0
        val open = HashMap<String, Long>(); val fg = HashMap<String, Long>()
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e)
            when (e.eventType) {
                1 -> open["${e.packageName}/${e.className}"] = e.timeStamp // ACTIVITY_RESUMED
                2, 23 -> open.remove("${e.packageName}/${e.className}")?.let { fg.merge(e.packageName, e.timeStamp - it) { a, b -> a + b } } // PAUSED / STOPPED
                15 -> { onAt = e.timeStamp; sawScreen = true } // SCREEN_INTERACTIVE
                16 -> { screen += e.timeStamp - (onAt ?: if (!sawScreen) start else e.timeStamp); onAt = null; sawScreen = true }
                18 -> unlocks++ // KEYGUARD_HIDDEN
            }
        }
        onAt?.let { screen += now - it }
        open.forEach { (k, t) -> fg.merge(k.substringBefore('/'), now - t) { a, b -> a + b } }
        val pm = ctx.packageManager
        fun label(p: String) = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(p, 0)).toString() }.getOrDefault(p)
        val out = mutableListOf<Pair<String, String>>()
        out += "Màn hình sáng" to if (sawScreen) dur(screen) else "máy chưa ghi (Android 9+)"
        out += "Mở khoá" to "$unlocks lần"
        val top = fg.entries.sortedByDescending { it.value }.take(6)
        val most = top.firstOrNull()?.value?.coerceAtLeast(1) ?: 1
        val m = meta("Dùng máy hôm nay").apply { bars.clear(); if (sawScreen) badge = dur(screen) }
        top.forEachIndexed { i, (p, t) -> val k = "${i + 1}. ${label(p)}"; out += k to dur(t); m.bars[k] = Bar(t.toFloat() / most, Tone.Plain) }
        runCatching {
            val ns = ctx.getSystemService(NetworkStatsManager::class.java)
            fun total(type: Int) = ns.querySummaryForDevice(type, null, start, now).let { it.rxBytes + it.txBytes }
            @Suppress("DEPRECATION")
            out += "Dữ liệu hôm nay" to "Wi-Fi ${mb(total(ConnectivityManager.TYPE_WIFI))} · di động ${mb(total(ConnectivityManager.TYPE_MOBILE))}"
        }
        usageAt = now; usageCache = out
        return out
    }
}

private class Perm(val label: String, val why: String, val perms: List<String>)

/** Thẻ quyền: mỗi quyền ghi rõ mở khoá số nào; bấm "Cấp" xin từng nhóm, quyền dữ liệu sử dụng thì mở trang Cài đặt. */
@Composable
internal fun MonitorPermsCard(tick: Int) {
    val ctx = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
    val list = listOfNotNull(
        Perm("Vị trí chính xác", "Tên Wi-Fi, trạm phát 4G/5G (RSRP, băng tần), GPS vệ tinh",
            listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)),
        Perm("Trạng thái điện thoại", "Loại mạng 2G/3G/4G/5G, nhận đúng 5G NSA", listOf(Manifest.permission.READ_PHONE_STATE)),
        if (Build.VERSION.SDK_INT >= 29) Perm("Hoạt động thể chất", "Bộ đếm bước chân", listOf(Manifest.permission.ACTIVITY_RECOGNITION)) else null,
    )
    // đọc lại theo tick (mỗi giây): Compose bỏ qua tham số không dùng khi so để bỏ vẽ, nên tick phải được đọc thật
    val granted = remember(tick) { list.map { p -> p.perms.all { ctx.has(it) } } }
    val usage = remember(tick) { hasUsageAccess(ctx) }
    val missing = list.filterIndexed { i, _ -> !granted[i] }
    if (missing.isEmpty() && usage) return
    val cs = MaterialTheme.colorScheme
    // mặc định thu một dòng để số đo nằm ngay màn đầu
    var open by rememberSaveable { mutableStateOf(false) }
    PaperCard(Modifier.fillMaxWidth()) {
        Column {
            Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Cấp quyền để đo đủ", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = cs.primary)
                Text("còn ${missing.size + if (usage) 0 else 1} mục", fontSize = 12.sp, color = cs.onSurfaceVariant)
                Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, if (open) "Thu gọn" else "Mở rộng", Modifier.padding(start = 4.dp), tint = cs.onSurfaceVariant)
            }
            if (!open) return@Column
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp)) {
            if (missing.size > 1) FilledTonalButton({ launcher.launch(missing.flatMap { it.perms }.toTypedArray()) }, Modifier.fillMaxWidth()) { Text("Cấp tất cả") }
            val rows = list.mapIndexed { i, p -> Triple(p, granted[i]) { launcher.launch(p.perms.toTypedArray()) } } +
                Triple(Perm("Truy cập dữ liệu sử dụng", "Thời gian dùng màn hình, số lần mở khoá, app dùng nhiều, dữ liệu mạng hôm nay", emptyList()), usage) {
                    val i = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:${ctx.packageName}"))
                    runCatching { ctx.startActivity(i) }.onFailure { ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
                }
            rows.forEachIndexed { i, (p, granted, ask) ->
                if (i > 0) HorizontalDivider(color = cs.outlineVariant.copy(alpha = .35f))
                Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(p.label, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Text(p.why, fontSize = 12.sp, color = cs.onSurfaceVariant)
                    }
                    if (granted) StatusPill("Đã cấp", Color(0xFF2E9E6B), Modifier.padding(start = 8.dp))
                    else TextButton({ ask() }) { Text("Cấp") }
                }
            }
            }
        }
    }
}
