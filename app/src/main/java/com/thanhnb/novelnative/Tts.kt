package com.thanhnb.novelnative

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import java.util.Locale

/**
 * Nghe truyện (như tts.dart): TTS hệ thống đọc tuần tự từng đoạn, hết chương tự sang chương sau (nếu đã dịch).
 * Singleton sống NGOÀI màn đọc; [TtsService] giữ tiến trình để tắt màn hình vẫn đọc tiếp.
 * Tạm dừng = dừng utterance + nhớ đoạn đang đọc (Android không pause được giữa câu) → tiếp đọc lại đoạn đó.
 */
object TtsPlayer {
    class VoiceInfo(val name: String, val quality: Int, val network: Boolean) {
        val label get() = when {
            quality >= 500 -> "Rất cao"; quality >= 400 -> "Cao"; quality >= 300 -> "Tiêu chuẩn"; else -> "Cơ bản"
        } + if (network) " · cần mạng" else " · offline"
    }

    var novelId by mutableStateOf<Int?>(null); private set
    var chapter by mutableIntStateOf(0); private set
    var playing by mutableStateOf(false); private set
    var paused by mutableStateOf(false); private set
    /** Đoạn NỘI DUNG đang đọc (khớp chỉ số đoạn màn đọc; -1 = đang đọc tiêu đề / chưa đọc). */
    var paraAt by mutableIntStateOf(-1); private set
    val active get() = novelId != null
    /** Đang tải chương cho [startLast], chưa phát. */
    var opening = false; private set
    var rate by mutableFloatStateOf(1f) // 1 = tốc độ chuẩn của máy
        private set
    var voice by mutableStateOf<String?>(null); private set
    /** Giọng riêng cho thoại nam / nữ (người đọc CÙNG gói offline với [voice]); null = đọc như lời dẫn. Thoại không rõ ai nói → nam, rồi nữ. */
    var maleVoice by mutableStateOf<String?>(null); private set
    var femaleVoice by mutableStateOf<String?>(null); private set
    fun pickDialog(female: Boolean, id: String?) {
        if (female) femaleVoice = id else maleVoice = id
        Prefs.sp.edit().putString(if (female) "tts_voice_f" else "tts_voice_m", id).apply()
    }
    /** Hẹn giờ tắt: 0 = tắt · -1 = hết chương này · n = n phút. [sleepLeft] = số ms còn lại (chỉ khi hẹn theo phút). */
    var sleepSel by mutableIntStateOf(0); private set
    var sleepLeft by mutableLongStateOf(0L); private set
    private var sleepJob: Job? = null

    private var ctx: Context? = null
    private var tts: TextToSpeech? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private var paras = emptyList<String>() // gồm tiêu đề ở đầu (nếu có) rồi các đoạn nội dung
    private var lead = 0 // 1 nếu paras[0] là tiêu đề
    private var at = 0 // đoạn đang/sắp đọc (chỉ số trong paras)
    private var waiting: CompletableDeferred<Boolean>? = null
    private var curId = ""
    private var seq = 0
    private val main = Handler(Looper.getMainLooper())
    private var session: MediaSession? = null
    // Phím tai nghe được giao cho app vừa phát tiếng, mà tiếng đọc lại phát từ tiến trình của máy đọc hệ thống → app tự phát một đoạn im lặng lặp để được nhận phím
    private var hush: AudioTrack? = null
    private fun hush() {
        if (hush != null) return
        hush = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(8000).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(8000).build()
                .apply { write(ByteArray(8000), 0, 8000); setLoopPoints(0, 4000, -1); play() }
        }.getOrNull()
    }
    val token: MediaSession.Token? get() = session?.sessionToken
    private var lostTransient = false // mất focus tạm (cuộc gọi, thông báo thoại) → được trả lại thì tự đọc tiếp

    private val focusReq by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setOnAudioFocusChangeListener({ f ->
                when (f) {
                    AudioManager.AUDIOFOCUS_GAIN -> if (lostTransient) { lostTransient = false; resume() }
                    AudioManager.AUDIOFOCUS_LOSS -> pause()
                    else -> if (playing) { pause(); lostTransient = true } // ducking cũng tạm dừng: giọng đọc bị nhỏ đi là không nghe được
                }
            }, main).build()
    }
    private fun focus() { ctx?.getSystemService(AudioManager::class.java)?.requestAudioFocus(focusReq); hush() }

    // Rút tai nghe / ngắt Bluetooth → tránh phát lộ ra loa ngoài
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) { pause() }
    }

    fun changeRate(r: Float) {
        rate = r
        Prefs.sp.edit().putFloat("tts_rate", r).apply()
    }

    fun sleep(sel: Int) {
        sleepJob?.cancel()
        sleepSel = sel
        sleepLeft = 0
        if (sel <= 0) return
        val until = System.currentTimeMillis() + sel * 60_000L
        sleepJob = scope.launch {
            while (true) {
                sleepLeft = until - System.currentTimeMillis()
                if (sleepLeft <= 0) { stop(); return@launch }
                delay(5_000)
            }
        }
    }

    /** Giọng tiếng Việt của máy, tốt nhất lên đầu. Rỗng nếu máy chưa có/chưa khởi tạo xong. */
    fun voices(): List<VoiceInfo> = tts?.voices.orEmpty().filter { it.locale.language == "vi" }
        .sortedWith(compareByDescending<android.speech.tts.Voice> { it.quality }.thenBy { it.isNetworkConnectionRequired }.thenBy { it.name })
        .map { VoiceInfo(it.name, it.quality, it.isNetworkConnectionRequired) }

    fun pick(name: String) {
        if (!OfflineVoice.isOffline(name)) tts?.voices?.firstOrNull { it.name == name }?.let { tts?.voice = it }
        voice = name
        Prefs.sp.edit().putString("tts_voice", name).apply()
    }

    /** Nghe thử một giọng (đang đọc truyện thì tạm dừng trước). */
    fun preview(name: String) {
        if (playing) pause()
        pick(name)
        if (OfflineVoice.isOffline(name)) {
            val c = ctx ?: return
            job?.cancel()
            job = scope.launch { OfflineVoice.say(c, name, PREVIEW, rate) }
            return
        }
        tts?.setSpeechRate(rate)
        tts?.speak(PREVIEW, TextToSpeech.QUEUE_FLUSH, null, "preview")
    }

    /** Khởi tạo engine (lần đầu). Trả cảnh báo nếu máy thiếu giọng Việt — vẫn đọc bằng giọng mặc định. */
    private suspend fun ensure(c: Context): String? {
        ctx = c.applicationContext
        rate = Prefs.sp.getFloat("tts_rate", 1f)
        maleVoice = Prefs.sp.getString("tts_voice_m", null)
        femaleVoice = Prefs.sp.getString("tts_voice_f", null)
        OfflineVoice.check(c)
        val saved = Prefs.sp.getString("tts_voice", null)
        if (OfflineVoice.ready(saved)) { voice = saved; return null }
        if (tts == null) {
            val ok = CompletableDeferred<Boolean>()
            val t = TextToSpeech(ctx) { ok.complete(it == TextToSpeech.SUCCESS) }
            if (!ok.await()) {
                t.shutdown()
                OfflineVoice.firstReady()?.let { voice = it; return null }
                return "Máy không có công cụ đọc văn bản — hãy tải Giọng Gác Truyện (offline) ở nút Giọng đọc"
            }
            t.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) { if (id == curId) waiting?.complete(true) }
                override fun onStop(id: String?, interrupted: Boolean) { if (id == curId) waiting?.complete(true) }
                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) { if (id == curId) waiting?.complete(false) }
            })
            tts = t
        }
        val t = tts!!
        // voices/setLanguage là Binder đồng bộ, lần đầu hàng trăm ms → khỏi chặn Main lúc bấm nghe; false = máy thiếu giọng Việt
        val (name, ok) = withContext(Dispatchers.IO) {
            val v = t.voices?.firstOrNull { it.name == saved && it.locale.language == "vi" }
            when {
                v != null -> { t.voice = v; v.name to true }
                t.setLanguage(Locale("vi", "VN")) < TextToSpeech.LANG_AVAILABLE -> null to false
                else -> t.voice?.name to true
            }
        }
        if (!ok) {
            OfflineVoice.firstReady()?.let { voice = it; return null }
            return "Máy chưa có giọng tiếng Việt — hãy tải Giọng Gác Truyện (offline) ở nút Giọng đọc"
        }
        voice = name
        return null
    }

    /** Bắt đầu đọc từ đoạn nội dung [from]; [seed]/[title] là đoạn màn đọc đang hiện để highlight khớp tuyệt đối. */
    suspend fun start(c: Context, novelId: Int, chapter: Int, from: Int, seed: List<String>, title: String?): String? {
        val warn = ensure(c)
        if (active) stop() // chưa nghe thì đừng stop(): nó tắt luôn service mà ô "Nghe tiếp" vừa dựng
        this.novelId = novelId
        this.chapter = chapter
        playing = true; Mascot.listening = true
        session = MediaSession(c.applicationContext, "tts").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { resume() }
                override fun onPause() { pause() }
                override fun onStop() { stop() }
                override fun onSkipToNext() { skip(1) }
                override fun onSkipToPrevious() { skip(-1) }
            }, main)
            isActive = true
        }
        ContextCompat.registerReceiver(c.applicationContext, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
        focus()
        launchLoop(novelId, chapter, from, seed, title, null)
        sync()
        return warn
    }

    /** Ô "Nghe tiếp": đọc truyện gần nhất từ chỗ dừng. Gọi khi TtsService đã ở foreground. */
    fun startLast(c: Context) {
        if (active || opening) return
        Notify.boot(c)
        opening = true
        scope.launch {
            val msg = try {
                val s = ContinueWidget.last(c)
                val ch = s?.let { Api.chapter(it.novelId, it.index) }
                when {
                    s == null -> "Chưa có truyện nào để nghe tiếp"
                    ch?.status != "done" -> "Chương ${s.index} chưa dịch xong"
                    else -> start(c, s.novelId, s.index, (Prefs.percent(s.novelId, s.index) * ch.paragraphs.size).toInt(), ch.paragraphs, ch.title)
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { friendly(e) }
            opening = false
            if (!active) c.stopService(Intent(c, TtsService::class.java))
            ListenTile.refresh()
            msg?.let { android.widget.Toast.makeText(c, it, android.widget.Toast.LENGTH_LONG).show() }
        }
    }

    // nhớ đoạn đang nghe như màn đọc nhớ chỗ cuộn, để lần sau (cả từ ô "Nghe tiếp") vào đúng chỗ
    private fun keepPlace() {
        val n = novelId ?: return
        if (paraAt > 0 && !isDemo(n)) Prefs.setPercent(n, chapter, paraAt.toFloat() / (paras.size - lead))
    }

    fun pause() {
        if (!active) return
        keepPlace()
        lostTransient = false
        job?.cancel()
        tts?.stop()
        playing = false; Mascot.listening = false
        paused = true
        sync()
    }

    fun resume() {
        val n = novelId ?: return
        if (!paused) return
        paused = false
        playing = true; Mascot.listening = true
        focus()
        launchLoop(n, chapter, 0, null, null, at)
        sync()
    }

    /** Nhảy [d] chương (±1) từ nút thông báo / màn khoá / tai nghe; chương đích chưa dịch thì loop() tự dừng như khi hết chương. */
    fun skip(d: Int) {
        val n = novelId ?: return
        if (chapter + d < 1) return
        paused = false; lostTransient = false
        playing = true; Mascot.listening = true
        tts?.stop()
        focus()
        launchLoop(n, chapter + d, 0, null, null, null)
        sync()
    }

    fun stop() {
        keepPlace()
        sleep(0)
        job?.cancel()
        tts?.stop()
        novelId = null
        playing = false; Mascot.listening = false
        paused = false
        paraAt = -1
        lostTransient = false
        runCatching { ctx?.unregisterReceiver(noisy) } // chưa đăng ký (stop() đầu start) → bỏ qua
        ctx?.getSystemService(AudioManager::class.java)?.abandonAudioFocusRequest(focusReq)
        session?.run { isActive = false; release() }
        hush?.run { runCatching { stop() }; release() }; hush = null
        session = null
        ctx?.let { it.stopService(Intent(it, TtsService::class.java)) }
        ListenTile.refresh()
    }

    private fun launchLoop(nid: Int, ch: Int, from: Int, seed: List<String>?, title: String?, resumeAt: Int?) {
        job?.cancel()
        job = scope.launch { loop(nid, ch, from, seed, title, resumeAt) }
    }

    private suspend fun loop(nid: Int, ch: Int, from: Int, seed0: List<String>?, title0: String?, resumeAt: Int?) {
        var index = ch
        var contentFrom = from
        var seed = seed0
        var seedTitle = title0
        var startAt = resumeAt
        while (true) {
            if (startAt == null) {
                val content: List<String>
                val title: String?
                if (seed != null) {
                    content = seed; title = seedTitle; seed = null; seedTitle = null
                } else {
                    val c = runCatching { Api.chapter(nid, index) }.getOrNull()
                    if (c == null || c.status != "done") { stop(); return } // chương kế chưa dịch → dừng gọn
                    content = c.paragraphs; title = c.title
                }
                lead = if (!title.isNullOrBlank()) 1 else 0
                paras = (if (lead == 1) listOf(title!!) else emptyList()) + content
                startAt = contentFrom.coerceIn(0, content.size) + lead
                contentFrom = 0 // chỉ chương đầu tôn trọng vị trí bắt đầu
            }
            if (chapter != index) reached(nid, index)
            chapter = index
            sync()
            for (i in startAt until paras.size) {
                at = i
                paraAt = i - lead
                val v = voice
                val offline = OfflineVoice.isOffline(v)
                val max = if (offline) 300 else 3000 // offline sinh xong cả khối mới phát → khối ngắn cho đỡ chờ
                // lời thoại đổi người đọc: chỉ khi cùng gói offline (khác gói = nạp thêm một engine, chậm + tốn RAM)
                val male = maleVoice?.takeIf { offline && OfflineVoice.samePack(it, v) }
                val female = femaleVoice?.takeIf { offline && OfflineVoice.samePack(it, v) }
                fun segs(j: Int) = (if (male != null || female != null) dialogParts(paras[j], paras.getOrNull(j - 1)) else listOf(paras[j] to 'N'))
                    .flatMap { (t, who) ->
                        val id = when (who) { 'N' -> v; 'M' -> male ?: v; 'F' -> female ?: v; else -> male ?: female }
                        chunks(t, max).map { it to id }
                    }
                val cs = segs(i)
                for ((k, seg) in cs.withIndex()) {
                    if (offline) (cs.getOrNull(k + 1) ?: (i + 1).takeIf { it < paras.size }?.let { segs(it).firstOrNull() })
                        ?.let { (t, id) -> OfflineVoice.prefetch(ctx!!, id!!, t, rate) }
                    if (!say(seg.first, seg.second)) { stop(); return } // engine lỗi → tắt gọn thay vì kẹt im
                }
            }
            paraAt = -1
            if (sleepSel == -1) { stop(); return } // hẹn giờ "hết chương"
            startAt = null
            index++ // hết chương → đọc tiếp chương sau
        }
    }

    /** Máy đọc tự sang chương: lưu tiến độ ở đây vì màn đọc có thể đã đóng. */
    private fun reached(nid: Int, index: Int) {
        val c = ctx ?: return
        if (Session.user == null || isDemo(nid)) return
        ContinueWidget.last(c)?.takeIf { it.novelId == nid }?.let { ContinueWidget.update(c, nid, it.title, index, 0, null) }
        scope.launch { runCatching { Api.saveProgress(nid, index) } } // gửi hụt đã có dấu dirty_, lần sau đẩy bù
    }

    private suspend fun say(text: String, id: String? = voice): Boolean {
        id?.takeIf(OfflineVoice::isOffline)?.let { return OfflineVoice.say(ctx ?: return false, it, text, rate) }
        val t = tts ?: return false
        t.setSpeechRate(rate)
        val d = CompletableDeferred<Boolean>()
        waiting = d
        curId = "u${++seq}"
        if (t.speak(text, TextToSpeech.QUEUE_FLUSH, null, curId) != TextToSpeech.SUCCESS) return false
        return try { d.await() } catch (e: CancellationException) { t.stop(); throw e }
    }

    /** Engine từ chối chuỗi quá dài (~4000 ký tự) → cắt ở dấu câu. */
    private fun chunks(s: String, max: Int = 3000): List<String> {
        if (s.length <= max) return listOf(s)
        val out = mutableListOf<String>()
        var rest = s
        while (rest.length > max) {
            val cut = rest.take(max).lastIndexOfAny(charArrayOf('.', '!', '?', '…', '”', ';')).let { if (it < max / 2) max - 1 else it }
            out += rest.take(cut + 1)
            rest = rest.drop(cut + 1)
        }
        return out + rest
    }

    /** Xoá gói giọng; đang đọc bằng gói đó thì dừng, bỏ chọn giọng (lần đọc sau tự chọn lại). */
    suspend fun dropPack(c: Context, p: OfflineVoice.Pack) {
        if (voice?.let { it == "offline:${p.id}" || it.startsWith("offline:${p.id}:") } == true) {
            stop()
            voice = null
            Prefs.sp.edit().remove("tts_voice").apply()
        }
        OfflineVoice.delete(c, p)
    }

    private const val PREVIEW = "Bạn đang nghe thử giọng đọc tiếng Việt của Gác Truyện."

    private fun sync() {
        val c = ctx ?: return
        session?.run {
            val acts = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP or
                PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS
            setPlaybackState(PlaybackState.Builder().setActions(acts)
                .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, PlaybackState.PLAYBACK_POSITION_UNKNOWN, if (playing) rate else 0f).build())
            setMetadata(MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, if (lead == 1) paras[0] else "Chương $chapter")
                .putString(MediaMetadata.METADATA_KEY_ALBUM, "Gác Truyện · chương $chapter").build())
        }
        runCatching { c.startForegroundService(Intent(c, TtsService::class.java)) } // gọi lại = cập nhật thông báo
        ListenTile.refresh()
    }
}

/** Foreground service: giữ tiến trình sống khi tắt màn hình / rời app, có thông báo Tạm dừng · Dừng. */
class TtsService : Service() {
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        when (i?.action) {
            "pause" -> TtsPlayer.pause()
            "resume" -> TtsPlayer.resume()
            "prev" -> TtsPlayer.skip(-1)
            "next" -> TtsPlayer.skip(1)
            "stop" -> { TtsPlayer.stop(); stopSelf(); return START_NOT_STICKY }
            "last" -> TtsPlayer.startLast(applicationContext)
        }
        if (!TtsPlayer.active && !TtsPlayer.opening) { stopSelf(); return START_NOT_STICKY }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("tts", "Nghe truyện", NotificationManager.IMPORTANCE_LOW))
        fun act(a: String, icon: Int, label: String) = Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(this, icon), label,
            PendingIntent.getService(this, a.hashCode(), Intent(this, TtsService::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
        ).build()
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val n: Notification = Notification.Builder(this, "tts")
            .setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
            .setContentTitle("Gác Truyện · đang nghe truyện")
            .setContentText(if (TtsPlayer.opening) "Đang mở chương…" else "Chương ${TtsPlayer.chapter}" + if (TtsPlayer.paused) " · tạm dừng" else "")
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(act("prev", android.R.drawable.ic_media_previous, "Chương trước"))
            .addAction(if (TtsPlayer.paused) act("resume", android.R.drawable.ic_media_play, "Tiếp tục") else act("pause", android.R.drawable.ic_media_pause, "Tạm dừng"))
            .addAction(act("next", android.R.drawable.ic_media_next, "Chương sau"))
            .addAction(act("stop", android.R.drawable.ic_menu_close_clear_cancel, "Dừng"))
            .setStyle(Notification.MediaStyle().setShowActionsInCompactView(0, 1, 2).also { st -> TtsPlayer.token?.let { st.setMediaSession(it) } })
            .build()
        ServiceCompat.startForeground(this, 71, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        return START_NOT_STICKY
    }
}

/** Thanh điều khiển đáy màn đọc — chỉ dựng khi máy đọc đang chạy cho truyện này. */
@Composable
fun TtsBar(fg: Color, bg: Color, openSheet: () -> Unit) {
    val dim = fg.copy(alpha = READER_DIM_TEXT)
    Row(Modifier.fillMaxWidth().background(bg).navigationBarsPadding().padding(horizontal = 8.dp).height(52.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton({ if (TtsPlayer.playing) TtsPlayer.pause() else TtsPlayer.resume() }) {
            Icon(if (TtsPlayer.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (TtsPlayer.playing) "Tạm dừng" else "Tiếp tục", tint = fg)
        }
        Text(
            when {
                TtsPlayer.sleepSel == -1 -> "Chương ${TtsPlayer.chapter} · tắt hết chương"
                TtsPlayer.sleepSel > 0 -> "Chương ${TtsPlayer.chapter} · tắt sau ${(TtsPlayer.sleepLeft + 59_999) / 60_000}′"
                else -> (if (TtsPlayer.playing) "Đang đọc" else "Tạm dừng") + " · chương ${TtsPlayer.chapter}"
            },
            Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = dim, maxLines = 1,
        )
        Text("%.1f×".format(TtsPlayer.rate), Modifier.clickable(onClick = openSheet).padding(8.dp), style = monoStyle(13, dim))
        IconButton(openSheet) { Icon(Icons.Rounded.Tune, "Giọng đọc và tốc độ", tint = dim) }
        IconButton(TtsPlayer::stop) { Icon(Icons.Rounded.Stop, "Dừng nghe", tint = dim) }
    }
}

/** Chọn giọng + tốc độ. Giọng chỉ hiện khi máy đã có (tải thêm ở cài đặt TTS của máy). */
@Composable
fun TtsSheet() {
    val cs = MaterialTheme.colorScheme
    val voices by produceState<List<TtsPlayer.VoiceInfo>?>(null) { value = withContext(Dispatchers.IO) { TtsPlayer.voices() } } // Binder đồng bộ, khỏi chặn Main
    val ctx = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(Unit) { OfflineVoice.check(ctx) }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp, 0.dp, 20.dp, 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Giọng đọc", style = MaterialTheme.typography.titleMedium)
        SliderRow("Tốc độ", "%.1f×".format(TtsPlayer.rate), TtsPlayer.rate, 0.5f..2f) { TtsPlayer.changeRate((it * 10).toInt() / 10f) }
        Text("Hẹn giờ tắt", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelMedium)
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0 to "Không", 15 to "15 phút", 30 to "30 phút", 45 to "45 phút", 60 to "60 phút", -1 to "Hết chương").forEach { (v, l) ->
                Opt(l, TtsPlayer.sleepSel == v) { TtsPlayer.sleep(v) }
            }
        }
        OfflineVoice.packs.forEach { p -> OfflinePack(p) }
        OfflineVoice.error?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = cs.error) }
        val vs = voices
        if (vs?.isEmpty() == true) Text(
            "Máy chưa có giọng tiếng Việt riêng — dùng Giọng Gác Truyện ở trên.",
            style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant,
        ) else vs?.forEach { v ->
            Row(Modifier.fillMaxWidth().clickable { TtsPlayer.pick(v.name) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(TtsPlayer.voice == v.name, { TtsPlayer.pick(v.name) })
                Column(Modifier.weight(1f)) {
                    Text(v.name, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    Text(v.label, style = MaterialTheme.typography.labelMedium)
                }
                IconButton({ TtsPlayer.preview(v.name) }) { Icon(Icons.Rounded.PlayCircleOutline, "Nghe thử", tint = cs.primary) }
            }
        }
    }
}

/** Một gói giọng offline: đầu mục có nút tải / xoá; tải xong liệt kê từng người đọc để chọn + nghe thử. */
@Composable
private fun OfflinePack(p: OfflineVoice.Pack) {
    val cs = MaterialTheme.colorScheme
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val has = p.id in OfflineVoice.installed
    var confirm by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(p.title, style = MaterialTheme.typography.titleMedium)
            Text(
                when {
                    OfflineVoice.downloading == p.id -> "Đang tải… ${(OfflineVoice.progress * 100).toInt()}%"
                    has -> "Offline · ~${p.sizeMb} MB trên máy"
                    else -> "Tải một lần ~${p.sizeMb} MB, sau đó không cần mạng"
                },
                style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant,
            )
        }
        when {
            OfflineVoice.downloading == p.id -> CircularProgressIndicator({ OfflineVoice.progress }, Modifier.size(24.dp))
            has -> IconButton({ confirm = true }) { Icon(Icons.Rounded.DeleteOutline, "Xoá ${p.title}", tint = cs.onSurfaceVariant) }
            else -> IconButton({ OfflineVoice.download(ctx, p) { TtsPlayer.pick(OfflineVoice.idOf(p, 0)) } }, enabled = OfflineVoice.downloading == null) {
                Icon(Icons.Rounded.Download, "Tải ${p.title}", tint = cs.primary)
            }
        }
    }
    if (has) p.voices.forEach { (sid, name) ->
        val id = OfflineVoice.idOf(p, sid)
        Row(Modifier.fillMaxWidth().clickable { TtsPlayer.pick(id) }.padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(TtsPlayer.voice == id, { TtsPlayer.pick(id) })
            Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            IconButton({ TtsPlayer.preview(id) }) { Icon(Icons.Rounded.PlayCircleOutline, "Nghe thử $name", tint = cs.primary) }
        }
    }
    // gói nhiều người đọc + đang dùng gói này: chọn người đọc riêng cho thoại nam / nữ (đoán theo đại từ quanh ngoặc kép)
    val cur = TtsPlayer.voice
    if (has && p.voices.size > 1 && cur != null && OfflineVoice.samePack(cur, OfflineVoice.idOf(p, 0))) {
        listOf(false to TtsPlayer.maleVoice, true to TtsPlayer.femaleVoice).forEach { (female, sel) ->
            Text(if (female) "Thoại nữ" else "Thoại nam · cả câu không rõ ai nói", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelMedium)
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val dv = sel?.takeIf { OfflineVoice.samePack(it, cur) }
                Opt("Như lời dẫn", dv == null) { TtsPlayer.pickDialog(female, null) }
                p.voices.forEach { (sid, name) ->
                    val id = OfflineVoice.idOf(p, sid)
                    Opt(name, dv == id) { TtsPlayer.pickDialog(female, id) }
                }
            }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Xoá ${p.title}?") },
        text = { Text("Giải phóng ~${p.sizeMb} MB. Cần nghe lại thì tải lại.") },
        confirmButton = { TextButton({ confirm = false; scope.launch { TtsPlayer.dropPack(ctx, p) } }) { Text("Xoá") } },
        dismissButton = { TextButton({ confirm = false }) { Text("Huỷ") } },
    )
}

/**
 * Tách một đoạn thành các khúc (chữ, là lời thoại?): thoại nằm trong “…”, "…" hoặc 「…」, giữ nguyên dấu ngoặc.
 * Ngoặc mở không có ngoặc đóng → phần còn lại tính là lời dẫn; mỗi đoạn tách lại từ đầu nên bản dịch lệch ngoặc không lan sang đoạn sau.
 */
internal fun dialogSplit(s: String): List<Pair<String, Boolean>> {
    val out = mutableListOf<Pair<String, Boolean>>()
    var last = 0
    for (m in Regex("“[^”]*”|\"[^\"]*\"|「[^」]*」").findAll(s)) {
        if (m.range.first > last) out += s.substring(last, m.range.first) to false
        out += m.value to true
        last = m.range.last + 1
    }
    if (last < s.length) out += s.substring(last) to false
    return out.filter { (t, _) -> t.any(Char::isLetterOrDigit) } // khúc chỉ có dấu câu/khoảng trắng: bỏ, đọc lên chỉ là khoảng lặng
}

// Từ chỉ người có giới rõ trong bản dịch cổ phong; nữ đứng trước để "lão bà"/"bà lão" thắng "lão" nam
private const val FEMALE = "nàng|cô ta|cô ấy|cô nàng|cô gái|cô nương|ả|bà ta|bà ấy|bà lão|lão bà|lão phụ|nữ tử|nữ nhân|thiếu nữ|mỹ nhân|tiểu thư|phu nhân|sư tỷ|sư muội|tỷ tỷ|muội muội|mẫu thân|thánh nữ"
private const val MALE = "hắn|gã|lão|anh ta|anh ấy|ông ta|ông ấy|ông lão|chàng|cậu ta|cậu ấy|thằng|nam tử|nam nhân|thiếu niên|thanh niên|hán tử|đại hán|lão giả|công tử|thiếu gia|sư huynh|sư đệ|ca ca|đại ca|phụ thân"
private val GENDER = Regex("(?iu)(?<!\\p{L})(?:($FEMALE)|($MALE))(?!\\p{L})")
private val CLAUSE = Regex("[.!?…,;]")
private val SENTENCE = Regex("[.!?…]")

/**
 * Giới người nói một câu thoại, đoán theo từ chỉ người ĐẦU TIÊN (thường là chủ ngữ) trong lời dẫn sát bên:
 * 'M' nam, 'F' nữ, null = không rõ. Lời dẫn trước kết thúc bằng ":" ("Nàng cười nói:") ưu tiên hơn lời dẫn sau ("…” hắn nói.").
 */
internal fun genderOf(before: String, after: String): Char? {
    fun first(s: String) = GENDER.find(s)?.let { if (it.groups[1] != null) 'F' else 'M' }
    val b = before.trimEnd().trimEnd(':', ',')
    fun fromBefore() = first(b.split(CLAUSE).last()) ?: first(b.split(SENTENCE).last())
    fun fromAfter() = first(after.split(CLAUSE).first()) ?: first(after.split(SENTENCE).first())
    return if (before.trimEnd().endsWith(':')) fromBefore() ?: fromAfter() else fromAfter() ?: fromBefore()
}

/** Đoạn → các khúc kèm vai: 'N' lời dẫn, 'M'/'F' thoại nam/nữ, '?' thoại không rõ. [prev] = đoạn trước (đoạn chỉ có thoại, đoạn trước "…nói:"). */
internal fun dialogParts(p: String, prev: String?): List<Pair<String, Char>> {
    val s = dialogSplit(p)
    fun narr(k: Int) = s.getOrNull(k)?.takeIf { !it.second }?.first
    return s.mapIndexed { k, (t, talk) ->
        if (!talk) return@mapIndexed t to 'N'
        val before = narr(k - 1) ?: if (k == 0) prev?.takeIf { it.trimEnd().endsWith(':') }.orEmpty() else ""
        t to (genderOf(before, narr(k + 1).orEmpty()) ?: '?')
    }
}
