package com.thanhnb.novelnative

import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import android.os.Bundle
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.rememberTransition
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.IntOffset
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.glass.GlassStyle
import dev.chrisbanes.haze.glass.OpticalSizeValue
import dev.chrisbanes.haze.glass.hazeGlass
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.rememberHazeState
import androidx.activity.ComponentActivity
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bookmarks
import androidx.compose.material.icons.rounded.SelfImprovement
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class MainActivity : ComponentActivity() {
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); openFromNotification(intent) }

    // chạm thông báo "chương dịch xong" → mở thẳng truyện đó; mở lại từ Gần đây (intent cũ) thì không
    private fun openFromNotification(i: Intent?) {
        if (i?.action == Intent.ACTION_SEND && i.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) {
            NovelRequests.shared = sharedTitle(i.getStringExtra(Intent.EXTRA_SUBJECT), i.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString())
            if (Session.user == null) Nav.push(Screen.Login) // đăng nhập xong sheet mới hiện
            return
        }
        val id = i?.getIntExtra(Notify.EXTRA_NOVEL, 0) ?: 0
        if ((id > 0 || isDemo(id)) && i!!.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0)
            // widget "Đọc tiếp" gửi kèm chỉ số chương → vào thẳng màn đọc
            Nav.push(if (i.hasExtra(ContinueWidget.EXTRA_INDEX)) Screen.Read(id, i.getStringExtra(ContinueWidget.EXTRA_TITLE).orEmpty(), i.getIntExtra(ContinueWidget.EXTRA_INDEX, 0)) else Screen.Detail(id))
    }

    // lắc máy (> ~2,7 g, tối đa 3 giây một lần) → linh vật chóng mặt; chỉ nghe cảm biến khi app đang hiện, máy không có thì bỏ qua
    private fun watchShake() {
        val sm = getSystemService(SensorManager::class.java) ?: return
        val acc = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        var last = 0L
        val l = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                val g = Math.sqrt((e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]).toDouble()) / SensorManager.GRAVITY_EARTH
                val now = SystemClock.elapsedRealtime()
                if (g > 2.7 && now - last > 3000) { last = now; Mascot.react(OrbMood.Dizzy) }
            }
            override fun onAccuracyChanged(s: Sensor?, a: Int) {}
        }
        lifecycle.addObserver(LifecycleEventObserver { _, ev ->
            if (ev == Lifecycle.Event.ON_START) sm.registerListener(l, acc, SensorManager.SENSOR_DELAY_UI)
            else if (ev == Lifecycle.Event.ON_STOP) sm.unregisterListener(l)
        })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // bản debug: ghi log mọi lần đọc/ghi đĩa trên main thread (logcat thẻ StrictMode) để soát ANR
        if (BuildConfig.DEBUG) android.os.StrictMode.setThreadPolicy(android.os.StrictMode.ThreadPolicy.Builder().detectDiskReads().detectDiskWrites().penaltyLog().build())
        Prefs.init(this)
        Mascot.tier = Prefs.sp.getInt("mascot_tier", 0) // giữ bậc tiến hoá qua các lần mở app
        watchShake()
        Endpoint.start(kotlinx.coroutines.MainScope())
        AppErrorLog.install()
        Offline.init(this)
        Notify.init(this)
        Notify.schedule(this)
        Thread { HanViet.load(applicationContext) }.start()
        Notes.preload(this)
        Session.load()
        if (Session.user != null) {
            Notify.askPermission(this)
            val app = applicationContext
            CoroutineScope(Dispatchers.IO).launch { Notify.checkMissed(app) }
        }
        Nav.tab = if (Session.user != null) 0 else 1 // chưa đăng nhập → mở Khám phá
        if (savedInstanceState == null) openFromNotification(intent) // xoay màn/khôi phục: Nav còn nguyên, đừng đẩy lần nữa
        enableEdgeToEdge()
        setContent {
            AppTheme {
                LaunchedEffect(Unit) { snapshotFlow { Mascot.tier }.collect { Prefs.sp.edit().putInt("mascot_tier", it).apply() } }
                LaunchedEffect(Unit) { greetOnce() }
                // Giữ trạng thái cuộn (rememberSaveable) của từng màn trong ngăn xếp khi màn trên đè lên
                val holder = rememberSaveableStateHolder()
                // Khoá theo cả vị trí lẫn màn: đổi chương (replace) phải ra state mới, không mang vị trí cuộn chương cũ
                val stack = Nav.stack
                val key = "${stack.lastIndex}:${stack.last()}"
                val nav = remember { SeekableTransitionState(stack) }
                val scope = rememberCoroutineScope()
                var peeking by remember { mutableStateOf(false) } // ngón tay đang vuốt Back: trang đi đều theo tay, không theo lò xo
                var settle by remember { mutableStateOf<Job?>(null) }
                LaunchedEffect(stack) { nav.animateTo(stack); peeking = false }
                PredictiveBackHandler(stack.size > 1) { events ->
                    settle?.cancel()
                    try {
                        events.collect { if (it.progress > 0f) { peeking = true; nav.seekTo(it.progress, stack.dropLast(1)) } }
                        holder.removeState(key); Nav.pop()
                    } catch (e: CancellationException) { // thả tay giữa chừng = không lùi: trượt trang về chỗ cũ
                        settle = scope.launch {
                            val from = nav.fraction
                            val t0 = withFrameMillis { it }
                            while (true) {
                                val f = from * (1f - (withFrameMillis { it } - t0) / 160f)
                                if (f <= 0f) break
                                nav.seekTo(f)
                            }
                            nav.snapTo(stack); peeking = false
                        }
                        throw e
                    }
                }
                AutoUpdatePrompt()
                NovelRequests.shared?.let { t -> if (Session.user != null) key(t) { RequestSheet(t) { NovelRequests.shared = null } } }
                Box(Modifier.fillMaxSize().mascotGaze()) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { SharedTransitionLayout { CompositionLocalProvider(LocalShared provides this) {
                        // Đẩy màn mới vào từ phải (màn cũ lùi nhẹ + mờ), lùi lại thì ngược chiều; đổi chương (cùng độ sâu) không hiệu ứng
                        rememberTransition(nav, "page").AnimatedContent(
                            transitionSpec = {
                                val push = targetState.size - initialState.size
                                val ease = spring<IntOffset>(dampingRatio = .86f, stiffness = 380f)
                                val even = tween<IntOffset>(300, easing = LinearEasing)
                                when {
                                    push < 0 && peeking -> slideInHorizontally(even) { -it / 4 } togetherWith slideOutHorizontally(even) { it }
                                    push > 0 -> (slideInHorizontally(ease) { it } + fadeIn(tween(220))) togetherWith
                                        (slideOutHorizontally(ease) { -it / 4 } + fadeOut(tween(220, delayMillis = 60)))
                                    push < 0 -> (slideInHorizontally(ease) { -it / 4 } + fadeIn(tween(220))) togetherWith
                                        (slideOutHorizontally(ease) { it } + fadeOut(tween(200)))
                                    else -> EnterTransition.None togetherWith ExitTransition.None
                                }.apply { targetContentZIndex = if (push >= 0) 1f else 0f }
                            },
                        ) { st ->
                            val k = "${st.lastIndex}:${st.last()}"
                            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                                holder.SaveableStateProvider(k) { CompositionLocalProvider(LocalPage provides this@AnimatedContent) {
                                    when (val s = st.last()) {
                                        Screen.Tabs -> Tabs()
                                        is Screen.Detail -> DetailScreen(s.id)
                                        is Screen.Read -> ReaderScreen(s)
                                        is Screen.Glossary -> GlossaryScreen(s.novelId)
                                        is Screen.More -> MoreScreen(s.section)
                                        Screen.Search -> SearchScreen()
                                        Screen.Login -> LoginScreen()
                                        Screen.Offline -> OfflineScreen()
                                        Screen.EditProfile -> EditProfileScreen()
                                        Screen.Queue -> QueueScreen()
                                        Screen.Cultivation -> CultivationScreen()
                                        Screen.Guide -> GuideScreen()
                                        Screen.NotesList -> NotesScreen()
                                        Screen.Stats -> StatsScreen()
                                        Screen.Wrapped -> WrappedScreen()
                                        Screen.Changelog -> ChangelogScreen()
                                        Screen.Lunar -> LunarScreen()
                                        is Screen.LaSo -> LaSoScreen(s.h, s.mine)
                                        Screen.Monitor -> MonitorScreen()
                                        Screen.Admin -> AdminScreen()
                                        Screen.AdminLlm -> LlmScreen()
                                        Screen.AdminVps -> VpsScreen()
                                        Screen.AdminErrors -> ErrorsScreen()
                                        is Screen.AdminNovel -> AdminNovelScreen(s.id)
                                    }
                                } }
                            }
                        }
                    } } }
                    SplashOverlay() // phủ trên cùng, chỉ lần mở app đầu tiên của tiến trình
                }
            }
        }
    }

    // Phím âm lượng lật trang khi màn đọc bật tuỳ chọn này
    override fun dispatchKeyEvent(event: android.view.KeyEvent) =
        ReaderKeys.handler?.invoke(event) == true || super.dispatchKeyEvent(event)
}

private var greeted = false // cả tiến trình: xoay màn dựng lại Activity cũng không chào lần nữa

/** Lời chào theo giờ, kèm chuỗi ngày đọc (dùng chung bộ nhớ với tab Tôi nên thường không tốn thêm request); lỗi mạng thì chào không chuỗi. */
private suspend fun greetOnce() {
    if (greeted) return
    greeted = true
    kotlinx.coroutines.delay(2500) // chờ màn chào đóng
    val p = if (Session.user != null) runCatching { prefetch("profile", Session.user?.id) { Api.profile() } }.getOrNull() else null
    val streak = Api.liveStreak(p)
    Mascot.evolve(streak = streak)
    Mascot.fedChanged(silent = true)
    val hello = when (java.time.LocalTime.now().hour) {
        in 5..10 -> "Chào buổi sáng!"
        in 11..13 -> "Buổi trưa vui nhé!"
        in 14..17 -> "Chào buổi chiều!"
        in 18..22 -> "Chào buổi tối!"
        else -> "Khuya rồi nhé!"
    }
    val last = p?.lastRead?.let { runCatching { java.time.LocalDate.parse(it.take(10)) }.getOrNull() }
    val atRisk = streak > 0 && last != null && java.time.temporal.ChronoUnit.DAYS.between(last, java.time.LocalDate.now()) == 1L
    when {
        atRisk -> Mascot.say("Đọc chút để giữ chuỗi $streak ngày nhé!", OrbMood.Wink)
        java.time.LocalTime.now().hour >= 18 && ReadLog.today() == 0 -> Mascot.say("Hôm nay chưa đọc chương nào, đói quá!", OrbMood.Sad)
        streak >= 2 -> Mascot.say("$hello Chuỗi $streak ngày rồi đó!", OrbMood.Happy)
        else -> Mascot.say(hello, OrbMood.Happy)
    }
}

private class TabItem(val label: String, val on: ImageVector, val off: ImageVector, val orb: Boolean = false)

private val tabs = listOf(
    TabItem("Tủ truyện", Icons.Rounded.Bookmarks, Icons.Outlined.Bookmarks),
    TabItem("Khám phá", Icons.Rounded.Explore, Icons.Outlined.Explore),
    TabItem("Tu Tiên", Icons.Rounded.SelfImprovement, Icons.Rounded.SelfImprovement, orb = true), // người ngồi thiền; vẽ thành viên nổi giữa dock
    TabItem("Lịch âm", Icons.Rounded.CalendarMonth, Icons.Outlined.CalendarMonth),
    TabItem("Tôi", Icons.Rounded.Person, Icons.Outlined.Person),
)

@Composable
private fun Tabs() {
    val holder = rememberSaveableStateHolder()
    val unread = unreadCount()
    val glass = rememberHazeState()
    Box(Modifier.fillMaxSize()) {
        // Nội dung tràn xuống dưới dock; mỗi tab tự chừa DockSpace ở cuối danh sách. hazeSource = nguồn để dock kính làm mờ.
        // Vuốt ngang đổi tab theo ngón tay; chạm dock thì lò xo trượt tới tab đó. Nav.tab là nguồn chung của dock.
        val pager = rememberPagerState(Nav.tab) { tabs.size }
        LaunchedEffect(Nav.tab) { if (pager.targetPage != Nav.tab) pager.animateScrollToPage(Nav.tab, animationSpec = spring(dampingRatio = .9f, stiffness = 300f)) }
        LaunchedEffect(pager) { snapshotFlow { pager.targetPage }.collect { Nav.tab = it } }
        HorizontalPager(
            pager, Modifier.fillMaxSize().hazeSource(glass), key = { it },
            flingBehavior = PagerDefaults.flingBehavior(pager, snapAnimationSpec = spring(dampingRatio = .85f, stiffness = 320f)),
        ) { tab ->
            Box(Modifier.fillMaxSize().graphicsLayer {
                // trang đang rời đi mờ + co nhẹ: cảm giác chiều sâu thay vì hai tấm phẳng trượt qua nhau
                val d = ((pager.currentPage - tab) + pager.currentPageOffsetFraction).coerceIn(-1f, 1f).let { kotlin.math.abs(it) }
                alpha = 1f - .35f * d; val s = 1f - .04f * d; scaleX = s; scaleY = s
            }) { holder.SaveableStateProvider("tab$tab") {
                when (tab) {
                    0 -> LibraryTab()
                    1 -> ExploreTab()
                    2 -> CultivationScreen(tab = true)
                    3 -> LunarScreen(tab = true)
                    else -> AccountTab()
                }
            } }
        }
        val bg = MaterialTheme.colorScheme.background
        // mờ dần nội dung ở đầu: chữ không chồng lên đồng hồ
        Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 10.dp)
            .background(Brush.verticalGradient(0f to bg, .6f to bg.copy(.88f), 1f to Color.Transparent)))
        // mờ dần ở đáy: chữ không lộ lẫn quanh và dưới dock
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + DockH + 34.dp)
            .background(Brush.verticalGradient(0f to Color.Transparent, .55f to bg.copy(.8f), 1f to bg)))
        Dock(unread, glass, { pager.currentPage + pager.currentPageOffsetFraction }, Modifier.align(Alignment.BottomCenter))
    }
}

private val DockH = 64.dp
private val OrbSize = 46.dp // + vầng linh khí và lúc nở khi chọn vẫn nằm gọn trong dock
private const val Mid = 2 // vị trí tab Tu Tiên

/**
 * Dock kính lỏng (haze-glass: khúc xạ + làm nhoè nội dung phía sau; máy dưới Android 13 tự lùi về kính mờ).
 * Thấu kính bám THEO VỊ TRÍ LIÊN TỤC của pager ([pos] = trang hiện tại + phần lẻ khi đang vuốt): ngón tay kéo tới đâu nó trượt tới đó,
 * giãn ra giữa hai tab như giọt nước rồi co lại; tới ô giữa thì tan đi, nhường cho viên Tu Tiên sáng lên.
 */
@Composable
private fun Dock(unread: Int, glass: HazeState, pos: () -> Float, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val dark = cs.background.luminance() < .5f
    val shape = RoundedCornerShape(DockH / 2)
    // Kính mờ kiểu ColorOS 17 (đối chiếu ảnh Ảnh + App Store, sáng/tối 15/12): xám TRUNG TÍNH (không ngả kem/nâu theo nền app),
    // nhoè mạnh để phía sau chỉ còn loang màu, viền sáng mảnh, bóng mềm. Dùng haze-blur: hazeGlass không vẽ gì trên máy thật.
    // phủ vừa đủ để chữ trên dock đọc được, còn lại để màu phía sau (đã nhoè) loang lên như ColorOS
    val tint = if (dark) Color(0xFF1E1E21).copy(alpha = .66f) else Color(0xFFF7F7F8).copy(alpha = .7f)
    val style = remember(dark) {
        HazeBlurStyle {
            blurRadius(40.dp); noiseFactor(0f); backgroundColor(if (dark) Color(0xFF101012) else Color.White)
            colorEffects(listOf(HazeColorEffect.tint(tint)))
            fallbackColorEffect(HazeColorEffect.tint(tint.copy(alpha = .94f))) // máy không nhoè được: gần đục hẳn
        }
    }
    val lens = if (dark) Color.White.copy(alpha = .1f) else Color.Black.copy(alpha = .06f)
    // viền kính: sáng ở mép trên, nhạt dần xuống
    val rim = remember(dark) { Brush.verticalGradient(listOf(Color.White.copy(if (dark) .22f else .95f), Color.White.copy(if (dark) .06f else .45f))) }
    // Dock KHÔNG đọc pos() lúc dựng: vuốt tab chỉ chạy lại pha vẽ (thấu kính, viên Tu Tiên), không dựng lại cả hàng mỗi khung hình.
    Row(
        modifier.navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 10.dp).fillMaxWidth().height(DockH)
            .shadow(20.dp, shape, ambientColor = Color.Black.copy(if (dark) .5f else .14f), spotColor = Color.Black.copy(if (dark) .6f else .2f))
            .clip(shape)
            .hazeBlur(HazeInput.Sources(glass), style)
            .border(1.dp, rim, shape)
            .padding(6.dp)
            .drawBehind { // đọc pos() ở pha vẽ: vuốt chỉ vẽ lại thấu kính
                val x = pos(); val f = x - kotlin.math.floor(x)
                val w = size.width / tabs.size
                val lw = w * (1f + 1.2f * f * (1f - f)) // rộng nhất khi ở giữa hai tab
                val a = kotlin.math.abs(x - Mid).coerceAtMost(1f)
                val o = Offset((x + .5f) * w - lw / 2, 0f); val sz = Size(lw, size.height); val r = CornerRadius(size.height / 2)
                drawRoundRect(lens, o, sz, r, alpha = a)
                drawRoundRect(rim, o, sz, r, alpha = a, style = Stroke(1.dp.toPx()))
            },
    ) {
        tabs.forEachIndexed { i, t ->
            if (t.orb) Box(Modifier.weight(1f).fillMaxHeight(), Alignment.Center) { CultivationOrb({ (1f - kotlin.math.abs(pos() - i)).coerceIn(0f, 1f) }) { Nav.tab = i } }
            else DockItem(t, i, pos, if (i == 0) unread else 0) { Nav.tab = i }
        }
    }
}

@Composable
private fun RowScope.DockItem(t: TabItem, i: Int, pos: () -> Float, badge: Int, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    // chỉ dựng lại khi pager đi qua nửa đường tới/khỏi tab này; phần chuyển động liên tục đã có thấu kính lo
    val on by remember(i, pos) { derivedStateOf { kotlin.math.abs(pos() - i) < .5f } }
    val color by animateColorAsState(if (on) cs.primary else cs.onSurfaceVariant, tween(160), label = "màu tab")
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) .9f else 1f, spring(.55f, 520f), label = "s")
    Column(
        Modifier.weight(1f).fillMaxHeight().graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(26.dp)).selectable(on, src, null, role = Role.Tab, onClick = onClick),
        Arrangement.Center, Alignment.CenterHorizontally,
    ) {
        BadgedBox({ if (badge > 0 && !on) Badge { Text("$badge") } }) { Icon(if (on) t.on else t.off, null, Modifier.size(24.dp), color) }
        Text(
            // ô tab rộng cố định: chữ chỉ phóng tới 1.15 lần, hơn nữa là "Khám phá" bị cắt hai đầu
            t.label, color = color, fontSize = with(LocalDensity.current) { (10.5f * fontScale.coerceAtMost(1.15f)).dp.toSp() }, lineHeight = 14.sp, fontFamily = Jakarta,
            fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, maxLines = 1, softWrap = false,
        )
    }
}

/**
 * Nút Tu Tiên: viên ngọc nạm giữa dock, không nhãn. [sel] chạy theo pager: càng tới gần tab Tu Tiên viên càng nở,
 * quầng sáng càng đậm và vầng linh khí (hai vệt sáng đuổi nhau quanh vành) hiện dần.
 * Màu lấy thẳng từ bảng màu nhấn (accent/deep/dAccent) chứ không qua colorScheme: primary ở giao diện tối bị đẩy sáng cho đủ tương phản
 * với nền, tô lên viên sẽ thành nhạt; ba tông gốc thì đậm như nhau ở cả sáng lẫn tối, đổi màu nhấn là viên đổi theo.
 */
@Composable
private fun CultivationOrb(sel: () -> Float, onClick: () -> Unit) {
    val a = accents.getOrElse(Prefs.accent) { accents[0] }
    val light = if (MaterialTheme.colorScheme.background.luminance() < .5f) a.dAccent else a.accent // tông nổi trên nền hiện tại
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val press by animateFloatAsState(if (pressed) .9f else 1f, spring(.5f, 500f), label = "orb")
    // vầng linh khí chỉ quay khi đang ở (hoặc đang vuốt tới) tab Tu Tiên: ở tab khác không tốn khung hình nào
    val active by remember(sel) { derivedStateOf { sel() > 0f } }
    val spin = if (active) rememberInfiniteTransition(label = "khí").animateFloat(0f, 360f, infiniteRepeatable(tween(8000, easing = LinearEasing)), label = "quay") else null
    val aura = remember(light) { Brush.sweepGradient(0f to Color.Transparent, .22f to light, .25f to Color.Transparent, .5f to Color.Transparent, .72f to light, .75f to Color.Transparent) }
    Box(
        Modifier.size(OrbSize).graphicsLayer { val s = press * (1f + .08f * sel()); scaleX = s; scaleY = s }
            .drawBehind {
                val r = size.minDimension / 2
                drawCircle(Brush.radialGradient(listOf(light.copy(alpha = .26f + .26f * sel()), Color.Transparent), radius = r * 1.45f), r * 1.45f)
                if (spin != null) rotate(spin.value) { drawCircle(aura, r + 3.5.dp.toPx(), alpha = sel(), style = Stroke(2.dp.toPx())) }
            }
            .shadow(8.dp, CircleShape, ambientColor = a.deep, spotColor = a.deep)
            .clip(CircleShape)
            .drawWithCache {
                val w = size.width; val bw = 2.5.dp.toPx()
                // khối cầu: sáng ở góc trên trái, sẫm dần về mép dưới phải
                val body = Brush.radialGradient(listOf(lerp(a.accent, Color.White, .45f), a.accent, a.deep), Offset(w * .36f, w * .3f), w * .8f)
                val gloss = Brush.verticalGradient(listOf(Color.White.copy(.5f), Color.Transparent), endY = w * .46f)
                val bezel = Brush.verticalGradient(listOf(lerp(a.dAccent, Color.White, .55f), a.deep)) // vành nạm: sáng trên, sẫm dưới
                onDrawBehind {
                    drawCircle(body)
                    drawOval(gloss, Offset(w * .2f, bw + w * .03f), Size(w * .6f, w * .4f))
                    drawCircle(bezel, w / 2 - bw / 2, style = Stroke(bw))
                }
            }
            .clickable(src, null, onClick = onClick),
        Alignment.Center,
    ) { Icon(Icons.Rounded.SelfImprovement, "Tu Tiên", Modifier.size(27.dp), Color(0xFFFFF4E6)) }
}
