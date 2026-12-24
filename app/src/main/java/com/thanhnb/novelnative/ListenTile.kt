package com.thanhnb.novelnative

import android.os.Build
import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat

/** Ô "Nghe tiếp" trong bảng cài đặt nhanh: đang nghe → tạm dừng/tiếp tục, chưa nghe → đọc tiếp truyện gần nhất. */
class ListenTile : TileService() {
    override fun onStartListening() { live = this; render() }
    override fun onStopListening() { live = null }

    override fun onClick() {
        when {
            TtsPlayer.playing -> TtsPlayer.pause()
            TtsPlayer.paused -> TtsPlayer.resume()
            // khởi động service ngay trong lượt chạm: chờ tải chương xong mới gọi thì hệ thống coi là chạy nền và chặn
            else -> runCatching { ContextCompat.startForegroundService(this, Intent(this, TtsService::class.java).setAction("last")) }
        }
        render()
    }

    private fun render() {
        val t = qsTile ?: return
        val last = ContinueWidget.last(this)
        t.state = when {
            TtsPlayer.playing || TtsPlayer.opening -> Tile.STATE_ACTIVE
            TtsPlayer.paused || last != null -> Tile.STATE_INACTIVE
            else -> Tile.STATE_UNAVAILABLE
        }
        if (Build.VERSION.SDK_INT >= 29) t.subtitle = when {
            TtsPlayer.opening -> "Đang mở…"
            TtsPlayer.active -> "Chương ${TtsPlayer.chapter}" + if (TtsPlayer.paused) " · tạm dừng" else ""
            last != null -> "Chương ${last.index} · ${last.title}"
            else -> "Chưa đọc truyện nào"
        }
        t.updateTile()
    }

    companion object {
        private var live: ListenTile? = null
        /** Trạng thái nghe đổi trong lúc bảng cài đặt nhanh đang mở. */
        fun refresh() { live?.render() }
    }
}
