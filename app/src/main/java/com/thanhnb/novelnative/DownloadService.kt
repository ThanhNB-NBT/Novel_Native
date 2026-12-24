package com.thanhnb.novelnative

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/** Giữ tiến trình sống khi rời app lúc [Offline] đang tải; Android 16+ hiện tiến độ dạng Live Update trên thanh trạng thái. */
class DownloadService : Service() {
    private var lastId = 0

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        lastId = startId
        live = this
        if (i?.action == "stop") Offline.cancelAll()
        // luôn startForeground trước, kể cả khi đã tải xong mất rồi: startForegroundService mà không gọi là hệ thống giết app
        ServiceCompat.startForeground(this, ID, build(this), if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
        if (Offline.running.isEmpty()) finish()
        return START_NOT_STICKY
    }

    // stopSelfResult: có lệnh start mới đang chờ thì không dừng, onStartCommand kế tiếp lo
    private fun finish() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelfResult(lastId)
    }

    // Android 15+: dataSync tối đa 6 giờ/ngày, hết giờ phải dừng ngay; phần đã tải còn nguyên, bấm lại là tải tiếp
    override fun onTimeout(startId: Int, fgsType: Int) { Offline.cancelAll(); finish() }

    override fun onDestroy() { live = null }

    companion object {
        private const val ID = 72
        private const val CHANNEL = "download"
        @Volatile private var live: DownloadService? = null

        /** Gọi lúc bắt đầu tải (app đang mở nên hệ thống cho phép). */
        fun start(c: Context) { runCatching { ContextCompat.startForegroundService(c, Intent(c, DownloadService::class.java)) } }

        /** Gọi mỗi khi [Offline.running] đổi. */
        fun sync(c: Context) {
            val s = live ?: return
            if (Offline.running.isEmpty()) s.finish() else c.getSystemService(NotificationManager::class.java).notify(ID, build(c))
        }

        /** Tải xong lúc app không hiện trên màn hình → để lại thông báo. Trả false nếu app đang mở (nơi gọi tự báo trong app). */
        fun done(c: Context, novelId: Int, title: String, text: String): Boolean {
            val me = ActivityManager.RunningAppProcessInfo().also(ActivityManager::getMyMemoryState)
            if (me.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) return false
            val open = PendingIntent.getActivity(
                c, novelId, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(Notify.EXTRA_NOVEL, novelId),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            c.getSystemService(NotificationManager::class.java).notify(
                CHANNEL, novelId,
                NotificationCompat.Builder(c, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_download_done).setContentTitle(title)
                    .setContentText(text).setContentIntent(open).setAutoCancel(true).build(),
            )
            return true
        }

        private fun build(c: Context): Notification {
            c.getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel(CHANNEL, "Tải truyện về máy", NotificationManager.IMPORTANCE_LOW))
            val run = Offline.running
            val done = run.values.sumOf { it.first }
            val all = run.values.sumOf { it.second }
            val open = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
            val stop = PendingIntent.getService(c, 0, Intent(c, DownloadService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
            val b = NotificationCompat.Builder(c, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(run.keys.singleOrNull()?.let(Offline::name) ?: "Đang tải ${run.size} truyện")
                .setContentText(if (all == 0) "Đang kiểm tra chương mới…" else "Đã tải $done/$all chương")
                .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .addAction(0, "Dừng tải", stop)
            if (Build.VERSION.SDK_INT >= 36) {
                b.setRequestPromotedOngoing(true).setStyle(
                    NotificationCompat.ProgressStyle().setProgressIndeterminate(all == 0)
                        .addProgressSegment(NotificationCompat.ProgressStyle.Segment(all.coerceAtLeast(1))).setProgress(done),
                )
                if (all > 0) b.setShortCriticalText("${done * 100 / all}%")
            } else b.setProgress(all, done, all == 0)
            return b.build()
        }
    }
}
