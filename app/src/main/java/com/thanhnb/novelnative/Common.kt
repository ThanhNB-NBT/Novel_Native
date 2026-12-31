package com.thanhnb.novelnative

import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeProgressive
import dev.chrisbanes.haze.glass.GlassStyle
import dev.chrisbanes.haze.glass.OpticalSizeValue
import dev.chrisbanes.haze.glass.hazeGlass
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import kotlin.coroutines.cancellation.CancellationException
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animate
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.TraversableNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.findNearestAncestor
import androidx.compose.ui.unit.Constraints
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.LocalIndication
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.ui.unit.IntOffset
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage

sealed interface Screen {
    data object Tabs : Screen
    data class Detail(val id: Int) : Screen
    data class Glossary(val novelId: Int) : Screen
    data class Read(val novelId: Int, val title: String, val index: Int) : Screen
    data class More(val section: Section) : Screen
    data object Search : Screen
    data object Login : Screen
    data object Offline : Screen
    data object EditProfile : Screen
    data object Queue : Screen
    data object Cultivation : Screen
    data object Guide : Screen
    data object NotesList : Screen
    data object Stats : Screen
    data object Wrapped : Screen
    data object Changelog : Screen
    data object Lunar : Screen
    data class LaSo(val h: HoSoSinh, val mine: Boolean) : Screen
    data object Monitor : Screen
    data object Admin : Screen
    data object AdminLlm : Screen
    data object AdminVps : Screen
    data object AdminErrors : Screen
    data class AdminNovel(val id: Int) : Screen
}

// ponytail: ngăn xếp màn hình bằng state, thêm navigation-compose khi cần deep link
object Nav {
    var stack by mutableStateOf(listOf<Screen>(Screen.Tabs))
    var tab by mutableIntStateOf(0)
    fun push(s: Screen) { stack = stack + s }
    fun pop() { if (stack.size > 1) stack = stack.dropLast(1) }
    fun replace(s: Screen) { stack = stack.dropLast(1) + s }
    fun shelf() { tab = 0; stack = stack.take(1) } // về Tủ truyện
}

class Loader<T>(val res: Result<T>?, val reload: () -> Unit)

/** Kết quả gần nhất theo key, để quay lại màn cũ thấy ngay dữ liệu (rồi mới tải lại nền). */
// LRU: phiên dài lướt hàng trăm truyện (mục lục vài trăm chương mỗi truyện) không phình bộ nhớ mãi
internal val memo = object : LinkedHashMap<List<Any?>, Any?>(64, .75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<List<Any?>, Any?>) = size > 300
}

/**
 * Gọi API theo key: hiện ngay bản đã nhớ (nếu có) rồi tải lại nền — stale-while-revalidate.
 * Lỗi lúc tải lại nền không đè dữ liệu đang hiện.
 */
@Suppress("UNCHECKED_CAST")
@Composable
fun <T> load(vararg keys: Any?, block: suspend () -> T): Loader<T> {
    val key = keys.toList()
    var tick by remember(key) { mutableIntStateOf(0) }
    var res by remember(key) { mutableStateOf(if (key in memo) Result.success(memo[key] as T) else null) }
    LaunchedEffect(key, tick) {
        // Chưa có gì để hiện (lần đầu của tiến trình): lấy bản lưu đĩa của lần mở trước, chỉ nhận khi mọi request của block đều có bản lưu
        if (res == null) {
            val c = CacheOnly()
            runCatching { kotlinx.coroutines.withContext(c) { block() } }.onSuccess { if (!c.miss) res = Result.success(it) }
        }
        // không nuốt CancellationException: rời màn / tải lại dồn dập không được ghi "đã huỷ" thành lỗi hiện ra
        val r = runCatching { block() }.onFailure { if (it is CancellationException) throw it }
        r.onSuccess { memo[key] = it }
        if (r.isSuccess || res?.isSuccess != true) res = r
    }
    return Loader(res) { tick++ }
}

/** Tải trước vào cùng bộ nhớ với [load]: màn nào mở key này sau đó sẽ thấy dữ liệu ngay. Trả về kết quả (null nếu lỗi). */
@Suppress("UNCHECKED_CAST")
suspend fun <T : Any> prefetch(vararg keys: Any?, block: suspend () -> T?): T? {
    val key = keys.toList()
    (memo[key] as T?)?.let { return it }
    val v = runCatching { block() }.onFailure { if (it is CancellationException) throw it }.getOrNull()
    if (v != null) memo[key] = v
    return v
}

/** Mở trang truyện từ một dòng danh sách: nhớ sẵn phần đã biết (tên, bìa, số chương) để trang hiện ngay, phần còn thiếu tải về sau. */
fun openNovel(n: Novel, from: String? = null) {
    memo.getOrPut(listOf("novel", n.id)) { n }
    SharedCover.key = from?.let { "$it:${n.id}" }
    Nav.push(Screen.Detail(n.id))
}

/**
 * Bìa bay từ ô danh sách vào trang Chi tiết (và bay về khi quay lại). Ô bấm vào ghi [key] = "<mục>:<id truyện>";
 * chỉ Cover có share == key mới ghép cặp, nên cùng truyện nằm ở hai mục không bay nhầm ô.
 */
object SharedCover { var key by mutableStateOf<String?>(null) }
val LocalShared = staticCompositionLocalOf<SharedTransitionScope?> { null }
val LocalPage = compositionLocalOf<AnimatedVisibilityScope?> { null }

/** Đọc bộ nhớ của [load]/[prefetch] mà không tải gì. */
@Suppress("UNCHECKED_CAST")
fun <T : Any> peek(vararg keys: Any?): T? = memo[keys.toList()] as T?

/** Xoá khỏi bộ nhớ mọi mục có key thoả [drop]. */
fun evictMemo(drop: (List<Any?>) -> Boolean) { memo.keys.removeAll(drop) }

@Composable
fun <T> Loaded(l: Loader<T>, topInset: Boolean = false, loading: @Composable () -> Unit = { ListSkeleton(topInset) }, content: @Composable (T) -> Unit) {
    val res = l.res
    when {
        res == null -> loading()
        res.isFailure -> Column(
            Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            LaunchedEffect(Unit) { Mascot.react(OrbMood.Sad) } // một lần khi màn lỗi hiện ra, không bắn lại theo mỗi lần dựng
            Text(friendly(res.exceptionOrNull()), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(16.dp))
            Button(l.reload) { Text("Thử lại") }
        }
        else -> content(res.getOrThrow())
    }
}

/** Thanh tiêu đề màn con: nút lùi + chữ đậm, nền giấy, không đổ bóng. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Bar(title: String, actions: @Composable RowScope.() -> Unit = {}) = TopAppBar(
    title = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis, fontFamily = Jakarta, fontWeight = FontWeight.Bold, fontSize = 20.sp, letterSpacing = (-0.4).sp)
            Orb(modifier = Modifier.padding(start = 6.dp).size(32.dp))
        }
    },
    navigationIcon = { IconButton(Nav::pop) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Quay lại") } },
    actions = actions,
)

/**
 * Tiêu đề trang. Tab chính: nhãn phụ nhỏ + tên trang lớn. Trang con (back = true): gọn một dòng,
 * nút lùi + tên 22sp, bỏ nhãn phụ để nhường chỗ cho nội dung. plain = bỏ nền chuyển sắc (màn có nền tranh riêng như Tu Tiên).
 */
@Composable
fun PageHeader(eyebrow: String, title: String, seal: String, back: Boolean = false, plain: Boolean = false, actions: @Composable RowScope.() -> Unit = {}) {
    val cs = MaterialTheme.colorScheme
    val dark = cs.background.luminance() < .5f
    var actionsW by remember { mutableIntStateOf(0) }
    // tab chính: nền chuyển sắc theo màu nhấn + chữ Hán chìm bên phải; trang con giữ gọn một dòng
    Box(
        Modifier.fillMaxWidth().clipToBounds()
            .then(if (back || plain) Modifier else Modifier.background(Brush.linearGradient(listOf(cs.primary.copy(if (dark) .16f else .20f), cs.secondary.copy(if (dark) .03f else .10f), Color.Transparent), start = Offset.Zero, end = Offset(900f, 700f)))),
    ) {
        // tan dần về màu nền ở đáy, không để lại mép cắt
        if (!back && !plain) Box(Modifier.matchParentSize().background(Brush.verticalGradient(0f to Color.Transparent, .45f to Color.Transparent, 1f to cs.background)))
        if (!back && seal.isNotEmpty()) Text(
            seal, Modifier.align(Alignment.BottomEnd).offset(x = 14.dp, y = 10.dp),
            color = if (dark) cs.primary.copy(.07f) else cs.secondary.copy(.14f), fontSize = 104.sp, fontWeight = FontWeight.Bold, lineHeight = 104.sp,
        )
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(start = if (back) 4.dp else 20.dp, top = if (back) 8.dp else 16.dp, end = if (back) 8.dp else 16.dp, bottom = if (back) 4.dp else 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (back) IconButton(Nav::pop) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Quay lại") }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!back && eyebrow.isNotEmpty()) Row(
                    Modifier.clip(CircleShape).background(cs.primary.copy(.12f)).padding(start = 8.dp, end = 11.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(6.dp).background(cs.secondary, CircleShape))
                    Text(eyebrow, Modifier.padding(start = 6.dp), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = cs.primary, maxLines = 1)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        title, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.headlineMedium.copy(
                            fontFamily = Jakarta, fontWeight = if (back) FontWeight.Bold else FontWeight.ExtraBold,
                            fontSize = if (back) 22.sp else 34.sp, letterSpacing = if (back) (-0.4).sp else (-0.9).sp,
                        ),
                    )
                    Orb(modifier = Modifier.padding(start = 6.dp).size(if (back) 34.dp else 46.dp), bubbleReserve = actionsW)
                }
            }
            Row(
                Modifier.onSizeChanged { actionsW = it.width }.then(if (back) Modifier else Modifier.clip(CircleShape).background(cs.surface.copy(.85f))),
                verticalAlignment = Alignment.CenterVertically, content = actions,
            )
        }
    }
}

/** Dấu triện son, hơi lệch như đóng tay. */
@Composable
fun Seal(char: String?, size: Dp = 20.dp) {
    val bg = MaterialTheme.colorScheme.background
    val paper = if (bg.luminance() < .5f) bg else Color.White
    Box(
        Modifier.rotate(-4f).size(size).background(LocalSeal.current, RoundedCornerShape(size * 0.16f)).padding(size * 0.09f)
            .border(size * 0.045f, paper.copy(alpha = .8f), RoundedCornerShape(size * 0.1f)),
        Alignment.Center,
    ) {
        if (char != null) Text(char, color = paper, fontSize = (size.value * 0.54f).sp, fontWeight = FontWeight.Bold, lineHeight = (size.value * 0.6f).sp)
    }
}

/** Cỡ chữ chung cho mọi tiêu đề mục ở màn người đọc. */
@Composable
fun sectionTitle() = MaterialTheme.typography.headlineSmall.copy(fontFamily = Jakarta, fontWeight = FontWeight.Bold, fontSize = 20.sp, letterSpacing = (-0.4).sp)

/** Đầu mục: chữ có chân + "Xem tất cả ›" màu son. */
@Composable
fun SectionHeader(title: String, onMore: (() -> Unit)? = null) =
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, top = 18.dp, end = 12.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = sectionTitle())
        // chỉ một icon mũi tên, không khung, không chữ; vùng chạm 40dp
        if (onMore != null) IconButton(onMore) { Icon(Icons.AutoMirrored.Rounded.ArrowForward, "Xem tất cả", Modifier.size(22.dp), MaterialTheme.colorScheme.primary) }
    }

val Mono = FontFamily(Font(R.font.mono_medium, FontWeight.Medium))

/** Chữ số (số chương, %): font giao diện, chữ số đều bề ngang để thẳng cột. Mã/log cần mono thật thì dùng [Mono]. */
@Composable
fun monoStyle(size: Int = 12, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) =
    TextStyle(fontFamily = MaterialTheme.typography.bodyMedium.fontFamily, fontWeight = FontWeight.Medium, fontSize = size.sp, fontFeatureSettings = "tnum", color = color)

/** Ô nhỏ "tới chương": gõ số rồi bấm Đi trên bàn phím. Dùng ở danh sách chương (trang truyện) và mục lục (màn đọc). */
@Composable
fun JumpField(hint: String, modifier: Modifier = Modifier, onJump: (Int) -> Unit) =
    NumField(hint, modifier, 6, Char::isDigit, null) { it.toIntOrNull()?.let(onJump) }

/** Hai ô "Từ"/"Đến" chương (bàn phím số nhiều máy không có dấu "-"); để trống một ô = một chương, gõ ngược cũng được. */
@Composable
fun RangeField(action: String, modifier: Modifier = Modifier, onRange: (IntRange) -> Unit) {
    var a by remember { mutableStateOf("") }
    var b by remember { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val go = { parseRange("$a-$b")?.let(onRange); a = ""; b = ""; focus.clearFocus() }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        DigitBox(a, { a = it }, "Từ chương", Modifier.weight(1f), 6, Char::isDigit, null, ImeAction.Next) { focus.moveFocus(FocusDirection.Next) }
        Text("–", Modifier.padding(horizontal = 6.dp), style = monoStyle(13))
        DigitBox(b, { b = it }, "Đến chương", Modifier.weight(1f), 6, Char::isDigit, null, ImeAction.Go, go)
        TextButton(go, enabled = a.isNotEmpty() || b.isNotEmpty()) { Text(action) }
    }
}

internal fun parseRange(s: String): IntRange? {
    val p = s.split('-').mapNotNull(String::toIntOrNull)
    return if (p.isEmpty()) null else minOf(p.first(), p.last())..maxOf(p.first(), p.last())
}

@Composable
private fun NumField(hint: String, modifier: Modifier, max: Int, allow: (Char) -> Boolean, action: String?, onGo: (String) -> Unit) {
    var v by remember { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val go = { onGo(v); v = ""; focus.clearFocus() }
    DigitBox(v, { v = it }, hint, modifier, max, allow, action, ImeAction.Go, go)
}

@Composable
private fun DigitBox(v: String, set: (String) -> Unit, hint: String, modifier: Modifier, max: Int, allow: (Char) -> Boolean, action: String?, ime: ImeAction, go: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    BasicTextField(
        v, { set(it.filter(allow).take(max)) }, modifier, singleLine = true,
        textStyle = monoStyle(13, cs.onSurface), cursorBrush = SolidColor(cs.primary),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ime),
        keyboardActions = KeyboardActions(onAny = { go() }),
        decorationBox = { inner ->
            Row(
                Modifier.heightIn(min = 40.dp).border(1.dp, cs.outlineVariant, RoundedCornerShape(12.dp)).padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f).padding(end = 12.dp), contentAlignment = Alignment.CenterStart) {
                    if (v.isEmpty()) Text(hint, style = monoStyle(13), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    inner()
                }
                if (action != null) TextButton(go, enabled = v.isNotEmpty()) { Text(action) }
            }
        },
    )
}

@Composable
fun IconStat(icon: ImageVector, value: String) = Row(verticalAlignment = Alignment.CenterVertically) {
    Icon(icon, null, Modifier.size(14.dp), MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.width(4.dp))
    Text(value, style = monoStyle())
}

/** Bìa: bo 8, viền mảnh + bóng nhẹ; thiếu ảnh thì sinh bìa chữ: màu theo tên truyện + chữ cái đầu trong khung như bìa sách. */
@Composable
fun Cover(url: String?, w: Dp, h: Dp, modifier: Modifier = Modifier, label: String? = null, flat: Boolean = false, share: String? = null) {
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(8.dp)
    val dark = cs.background.luminance() < .5f
    val sts = LocalShared.current
    val page = LocalPage.current
    val shared = if (share != null && share == SharedCover.key && sts != null && page != null)
        with(sts) { Modifier.sharedElement(rememberSharedContentState(share), page) } else Modifier
    Box(
        shared.then(modifier).size(w, h).then(if (flat) Modifier else Modifier.shadow(if (dark) 4.dp else 9.dp, shape, ambientColor = Color.Black.copy(if (dark) .3f else .45f), spotColor = Color.Black.copy(if (dark) .3f else .45f)))
            .clip(shape).border(1.dp, cs.outlineVariant.copy(alpha = .7f), shape),
        Alignment.Center,
    ) {
        val initial = label?.trim()?.firstOrNull()
        val hue = ((label ?: "").hashCode().toLong().let { if (it < 0) -it else it } % 360).toFloat()
        val sat = if (dark) .30f else .26f
        Box(
            Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color.hsv(hue, sat, if (dark) .40f else .90f), Color.hsv((hue + 30f) % 360f, sat + .08f, if (dark) .28f else .78f)))),
            Alignment.Center,
        ) {
            val ink = if (dark) Color.hsv(hue, .18f, .92f) else Color.hsv(hue, .6f, .32f)
            if (w >= 60.dp) Box(Modifier.fillMaxSize().padding(w * 0.07f).border(1.dp, ink.copy(.28f), RoundedCornerShape(4.dp)))
            if (initial == null) Icon(Icons.Rounded.AutoStories, null, Modifier.size(w * 0.32f), ink.copy(alpha = .8f))
            else Text(initial.uppercase(), color = ink, fontFamily = Serif, fontWeight = FontWeight.Bold, fontSize = (w.value * 0.46f).sp)
        }
        if (!url.isNullOrEmpty()) AsyncImage(Api.thumb(url, if (w > 80.dp) 320 else 160), label, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

/** Nhãn nguồn nhỏ nền đen mờ đè lên bìa. */
@Composable
fun SourceBadge(name: String, modifier: Modifier = Modifier) = Text(
    name, modifier.background(Color.Black.copy(alpha = .55f), RoundedCornerShape(7.dp)).padding(horizontal = 7.dp, vertical = 3.dp),
    color = Color.White, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
)

/** Một dòng truyện liền mạch: bìa 76 + tên, tác giả, thể loại, số chương/nguồn ngang chân bìa. */
@Composable
fun NovelRow(n: Novel, sub: String? = null, onClick: () -> Unit = { openNovel(n, "row") }, trailing: @Composable () -> Unit = {}) =
    Row(Modifier.fillMaxWidth().bounceClick(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp)) {
        val t = MaterialTheme.typography
        val cs = MaterialTheme.colorScheme
        Cover(n.cover, 76.dp, 103.dp, label = n.title, share = "row:${n.id}")
        Column(Modifier.weight(1f).heightIn(min = 103.dp).padding(start = 14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(n.title, style = t.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (n.author.isNotEmpty()) Text(n.author, style = t.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (n.genres.isNotEmpty()) Text(n.genres.take(3).joinToString(" · "), style = t.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.weight(1f))
            if (sub != null) Text(sub, style = t.labelMedium, color = cs.primary, fontWeight = FontWeight.SemiBold, maxLines = 1)
            else Row(verticalAlignment = Alignment.CenterVertically) {
                IconStat(Icons.AutoMirrored.Rounded.MenuBook, "${n.chaptersSource}")
                if (n.chaptersTranslated == 0) Text("Chưa dịch", Modifier.padding(start = 10.dp), style = t.labelSmall, color = cs.tertiary)
                if (n.source.isNotEmpty()) Text(n.source, Modifier.padding(start = 10.dp), style = t.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        trailing()
    }

/** Thẻ giấy: nền sáng hơn trang một bậc, viền mảnh, bo 18. */
/**
 * Flexible Feedback (ColorOS 17): chạm thì nhún xuống, nhả ra bật về bằng lò xo hơi nảy.
 * Dùng thay `.clickable` cho dòng/thẻ/ô bấm được.
 */
fun Modifier.bounceClick(enabled: Boolean = true, onClick: () -> Unit): Modifier =
    this then BounceScale then Modifier.clickable(null, BounceIndication, enabled, onClick = onClick)

// Modifier.Node thay composed: lớp scale đứng trước clickable (thu cả ripple như cũ); "indication" của clickable nghe PressInteraction
// (clickable đã tự trễ press trong vùng cuộn) rồi báo lên nút scale gần nhất, ripple thật uỷ quyền cho LocalIndication
private data object BounceScale : ModifierNodeElement<BounceScaleNode>() {
    override fun create() = BounceScaleNode()
    override fun update(node: BounceScaleNode) = Unit
}

private class BounceScaleNode : Modifier.Node(), LayoutModifierNode, TraversableNode {
    override val traverseKey get() = BounceScale
    private val scale = mutableFloatStateOf(1f)
    private var velocity = 0f
    private var job: Job? = null
    private val layer: GraphicsLayerScope.() -> Unit = { scaleX = scale.floatValue; scaleY = scale.floatValue }

    fun press(down: Boolean) {
        job?.cancel()
        job = coroutineScope.launch {
            animate(scale.floatValue, if (down) .965f else 1f, velocity, spring(dampingRatio = .5f, stiffness = 520f)) { v, vel -> scale.floatValue = v; velocity = vel }
            velocity = 0f
        }
    }

    // dòng được LazyColumn tái dùng thì về nguyên cỡ, như remember cũ bị huỷ
    override fun onDetach() { scale.floatValue = 1f; velocity = 0f }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val p = measurable.measure(constraints)
        return layout(p.width, p.height) { p.placeWithLayer(0, 0, layerBlock = layer) }
    }
}

private data object BounceIndication : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = BounceIndicationNode(interactionSource)
}

private class BounceIndicationNode(private val src: InteractionSource) : DelegatingNode(), CompositionLocalConsumerModifierNode {
    private var ripple: DelegatableNode? = null

    override fun onAttach() {
        if (ripple == null) ripple = (currentValueOf(LocalIndication) as? IndicationNodeFactory)?.create(src)?.let { delegate(it) }
        val presses = mutableListOf<PressInteraction.Press>()
        var down = false
        coroutineScope.launch {
            src.interactions.collect { i ->
                when (i) {
                    is PressInteraction.Press -> presses += i
                    is PressInteraction.Release -> presses -= i.press
                    is PressInteraction.Cancel -> presses -= i.press
                }
                if (presses.isNotEmpty() != down) { down = !down; (findNearestAncestor(BounceScale) as? BounceScaleNode)?.press(down) }
            }
        }
    }
}

/**
 * Thẻ "kính": nền sáng không viền cứng, bo 28dp, vệt sáng mềm chạy dọc mép trên (Luminous Effect),
 * bóng rất nhẹ; thẻ bấm được thì nhún khi chạm.
 */
@Composable
fun PaperCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val cs = MaterialTheme.colorScheme
    val dark = cs.background.luminance() < .5f
    val colors = CardDefaults.cardColors(containerColor = cs.card)
    val shape = RoundedCornerShape(28.dp)
    val elev = CardDefaults.cardElevation(defaultElevation = 0.dp)
    val inner: @Composable ColumnScope.() -> Unit = content
    if (onClick != null) {
        val src = remember { MutableInteractionSource() }
        val pressed by src.collectIsPressedAsState()
        val scale by animateFloatAsState(if (pressed) .97f else 1f, spring(dampingRatio = .5f, stiffness = 520f), label = "card")
        Card(onClick, modifier.graphicsLayer { scaleX = scale; scaleY = scale }, shape = shape, colors = colors, elevation = elev, interactionSource = src, content = inner)
    } else Card(modifier, shape = shape, colors = colors, elevation = elev, content = inner)
}

/** Nhãn mục nhỏ in hoa giãn chữ màu son ("GIAO DIỆN", "ỨNG DỤNG"). */
@Composable
fun Eyebrow(text: String, modifier: Modifier = Modifier) =
    Text(text.uppercase(), modifier, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, letterSpacing = 2.sp, fontSize = 13.sp)

@Composable
fun NeedLogin(why: String, icon: ImageVector = Icons.AutoMirrored.Rounded.MenuBook, modifier: Modifier = Modifier.fillMaxSize()) = Column(
    modifier.padding(32.dp),
    verticalArrangement = Arrangement.Center,
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    Icon(icon, null, Modifier.size(56.dp), MaterialTheme.colorScheme.primary.copy(alpha = .55f))
    Spacer(Modifier.height(20.dp))
    Text(why, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(20.dp))
    Button({ Nav.push(Screen.Login) }, contentPadding = PaddingValues(horizontal = 40.dp, vertical = 14.dp)) {
        Text("Đăng nhập", fontSize = 17.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun Empty(text: String, action: String? = null, onAction: () -> Unit = {}) = Column(
    Modifier.fillMaxWidth().padding(32.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally,
) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
    if (action != null) FilledTonalButton(onAction) { Text(action) }
}

/** Vệt sáng chạy ngang cho khung xương lúc tải; tối giản, không thêm thư viện. */
@Composable
fun Modifier.shimmer(radius: Dp = 8.dp): Modifier = shimmer(shimmerX(), MaterialTheme.colorScheme.outlineVariant, radius)

@Composable
private fun shimmerX(): State<Float> = rememberInfiniteTransition(label = "shimmer").animateFloat(
    -1f, 1f, infiniteRepeatable(tween(1300, easing = LinearEasing), RepeatMode.Restart), label = "x",
)

// brush dựng một lần theo cỡ; mỗi khung chỉ dời (hai đầu gradient cùng màu nên kẹp mép vẫn y như gradient dời startX)
private fun Modifier.shimmer(x: State<Float>, line: Color, radius: Dp): Modifier = clip(RoundedCornerShape(radius)).drawWithCache {
    val brush = Brush.horizontalGradient(listOf(line.copy(.5f), line.copy(.14f), line.copy(.5f)), startX = 0f, endX = size.width)
    onDrawBehind { val dx = x.value * size.width; translate(dx) { drawRect(brush, Offset(-dx, 0f), size) } }
}

/** Khung xương danh sách truyện: bìa + 3 dòng chữ, thay vòng quay trống lúc tải lần đầu. */
@Composable
fun ListSkeleton(topInset: Boolean = false) = Column(
    Modifier.fillMaxSize().then(if (topInset) Modifier.statusBarsPadding().padding(top = 64.dp) else Modifier).padding(horizontal = 16.dp, vertical = 6.dp),
) {
    // một transition chung cho cả khung xương thay vì mỗi ô một cái
    val x = shimmerX()
    val line = MaterialTheme.colorScheme.outlineVariant
    repeat(7) {
        Row(Modifier.padding(vertical = 10.dp)) {
            Box(Modifier.size(76.dp, 103.dp).shimmer(x, line, 8.dp))
            Column(Modifier.weight(1f).padding(start = 14.dp, top = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.fillMaxWidth(.8f).height(16.dp).shimmer(x, line, 5.dp))
                Box(Modifier.fillMaxWidth(.45f).height(12.dp).shimmer(x, line, 5.dp))
                Box(Modifier.fillMaxWidth(.6f).height(12.dp).shimmer(x, line, 5.dp))
            }
        }
    }
}

/** Khung xương cho màn toàn chữ (chương, mục lục, thuật ngữ): các dòng dài ngắn xen kẽ như đoạn văn. */
@Composable
fun TextSkeleton() = Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
    val x = shimmerX()
    val line = MaterialTheme.colorScheme.outlineVariant
    listOf(.55f, 1f, 1f, .92f, 1f, .4f, 0f, 1f, .96f, 1f, 1f, .7f).forEach { w ->
        if (w == 0f) Spacer(Modifier.height(10.dp)) else Box(Modifier.fillMaxWidth(w).height(14.dp).shimmer(x, line, 5.dp))
    }
}

/** Vòng quay giữa màn hình, cho màn không có dạng danh sách hay đoạn văn (trang chi tiết). */
@Composable
@OptIn(ExperimentalMaterial3ExpressiveApi::class) // LoadingIndicator (đa giác biến hình, Material 3 Expressive) còn gắn nhãn thử nghiệm ở material3 1.5
fun CenterSpinner() = Box(Modifier.fillMaxSize(), Alignment.Center) { LoadingIndicator() }

/**
 * Trang con kiểu ColorOS: danh sách cuộn luồn dưới tiêu đề, tiêu đề là kính mờ đặc ở đỉnh nhạt dần xuống đáy (không mép cắt).
 * [content] nhận chiều cao tiêu đề để chừa ở đầu danh sách. Máy dưới Android 13 haze tự lùi về kính mờ đều.
 */
@Composable
fun BlurHeaderPage(header: @Composable () -> Unit, content: @Composable (top: Dp) -> Unit) {
    val glass = rememberHazeState()
    val bg = MaterialTheme.colorScheme.background
    val style = remember(bg) {
        GlassStyle {
            shape(RoundedCornerShape(0.dp)); tint(bg.copy(alpha = .3f)); specularIntensity(0f); edgeShadow(Color.Transparent)
            optics { copy(refractionStrength = 0f, blurRadius = OpticalSizeValue.Fixed(24.dp), progressive = HazeProgressive.verticalGradient(startIntensity = 1f, endIntensity = 0f)) }
        }
    }
    var h by remember { mutableIntStateOf(0) }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().hazeSource(glass)) { content(with(LocalDensity.current) { h.toDp() } + 16.dp) } // + 16dp: dòng đầu không nằm dưới dải tan 24dp
        // lớp màu giấy đặc ở đỉnh, tan dần ở đáy: chữ tiêu đề vẫn đọc được cả khi máy không vẽ được kính (máy ảo, GPU yếu)
        // đặc suốt chiều cao tiêu đề, rồi một dải 24dp tan dần ngay dưới: không mép cắt, chữ cuộn lên không chọc qua tên trang
        val veil = remember(bg) { Brush.verticalGradient(0f to bg.copy(.94f), 1f to bg.copy(.86f)) }
        Box(Modifier.fillMaxWidth().onSizeChanged { h = it.height }.hazeGlass(HazeInput.Sources(glass), style).background(veil)) { header() }
        Box(Modifier.offset { IntOffset(0, h) }.fillMaxWidth().height(24.dp).background(Brush.verticalGradient(listOf(bg.copy(.86f), bg.copy(0f)))))
    }
}

/** Khoảng chừa dưới cùng cho dock nổi ở các tab. */
val DockSpace = 110.dp
