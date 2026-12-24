package com.thanhnb.novelnative

import android.app.Activity
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Login
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.HourglassBottom
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryTab() {
    val uid = Session.user?.id
    var reqOpen by rememberSaveable { mutableStateOf(false) }
    Column {
        if (reqOpen) RequestSheet { reqOpen = false }
        PageHeader("", "Tủ truyện", "") {
            IconButton({ if (uid == null) Nav.push(Screen.Login) else reqOpen = true }) { Icon(Icons.Rounded.TravelExplore, "Yêu cầu truyện mới") }
            IconButton({ Nav.push(Screen.Offline) }) { Icon(Icons.Rounded.DownloadDone, "Bản offline") }
        }
        if (uid == null) return NeedLogin("Đăng nhập để theo dõi truyện và lưu chỗ đang đọc", Icons.AutoMirrored.Rounded.Login)
        val l = load("library", uid) { Api.library() }
        val notif = load("notif", uid) { Api.notifications() }
        // giữ mốc cũ trong phiên để các chương vừa dịch xong vẫn tô nổi; mở Tủ truyện = đã xem
        val seenBefore = remember { Prefs.notifSeenAt }
        LaunchedEffect(Nav.tab) { if (Nav.tab == 0) { delay(2500); Prefs.setSeen(Instant.now().toString()) } }
        val scope = rememberCoroutineScope()
        var confirm by remember { mutableStateOf<Novel?>(null) }
        var grid by rememberSaveable { mutableStateOf(true) }
        Loaded(l) { novels ->
            val hero = novels.firstOrNull { it.curChapter != null }
            val shown = novels.filter { it.id != hero?.id }
            PullToRefreshBox(false, l.reload) {
                if (novels.isEmpty()) LazyColumn(Modifier.fillMaxSize()) { item { Empty("Tủ truyện trống — bấm Theo dõi ở trang truyện, hoặc đọc một chương là truyện tự vào đây.") } }
                // bề rộng ô lưới tính một lần cho cả lưới thay vì BoxWithConstraints trong từng ô
                else BoxWithConstraints(Modifier.fillMaxSize()) {
                val tileW = (maxWidth - 32.dp - 24.dp) / 3
                LazyVerticalGrid(
                    GridCells.Fixed(if (grid) 3 else 1), Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = DockSpace),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(if (grid) 20.dp else 4.dp),
                ) {
                    if (hero != null) item(span = { GridItemSpan(maxLineSpan) }, contentType = "hero") { ContinueCard(hero) }
                    val fresh = notif.res?.getOrNull().orEmpty()
                    if (fresh.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }, contentType = "fresh") {
                        NewChaptersRow(fresh, seenBefore) { fresh.forEach(Api::dismiss); notif.reload() }
                    }
                    item(span = { GridItemSpan(maxLineSpan) }, contentType = "head") {
                        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("${novels.size} truyện", style = sectionTitle(), modifier = Modifier.weight(1f))
                            IconButton({ grid = !grid }, Modifier.size(36.dp)) {
                                Icon(if (grid) Icons.Rounded.ViewList else Icons.Rounded.GridView, if (grid) "Dạng danh sách" else "Dạng lưới", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    items(shown, key = { it.id }, contentType = { "novel" }) { n -> if (grid) ShelfTile(n, tileW) { confirm = n } else ShelfRow(n) { confirm = n } }
                }
                }
            }
        }
        confirm?.let { n ->
            AlertDialog(
                { confirm = null },
                confirmButton = {
                    TextButton({
                        confirm = null
                        scope.launch { runCatching { Api.removeReading(n.id) }.onSuccess { Mascot.react(OrbMood.Sad) }; l.reload() }
                    }) { Text("Xoá") }
                },
                dismissButton = { TextButton({ confirm = null }) { Text("Huỷ") } },
                title = { Text("Xoá khỏi Tủ truyện?") },
                text = { Text("Bỏ theo dõi \"${n.title}\" và xoá tiến độ đọc.") },
            )
        }
    }
}

/** Số truyện có chương mới chưa xem — cho huy hiệu trên tab. */
@Composable
fun unreadCount(): Int {
    val uid = Session.user?.id ?: return 0
    val list = load("notif", uid) { Api.notifications() }.res?.getOrNull().orEmpty()
    return list.count { it.latestAt > Prefs.notifSeenAt }
}

/** Hàng "Mới dịch xong" đầu Tủ truyện: bìa truyện có chương mới trong 7 ngày (gộp từ tab Thông báo cũ). Rỗng thì ẩn. */
@Composable
private fun NewChaptersRow(list: List<Notif>, seenBefore: String, clear: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Mới dịch xong", style = sectionTitle(), modifier = Modifier.weight(1f))
            TextButton(clear, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Đã xem hết", style = MaterialTheme.typography.labelMedium) }
        }
        // chỉ một truyện: thẻ ngang đủ rộng, thay cho một bìa nhỏ lọt thỏm bên trái hàng cuộn
        list.singleOrNull()?.let { n ->
            val fresh = n.latestAt > seenBefore
            PaperCard(Modifier.fillMaxWidth(), onClick = { Nav.push(Screen.Read(n.novelId, n.title, n.chapters.first())) }) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Cover(n.cover, 48.dp, 64.dp, label = n.title)
                    Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                        Text(n.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            if (n.chapters.size == 1) "Chương ${n.chapters[0]}" else "${n.chapters.size} chương mới · ${n.chapters.first()}–${n.chapters.last()}",
                            Modifier.padding(top = 3.dp), style = MaterialTheme.typography.labelMedium, color = if (fresh) cs.primary else cs.onSurfaceVariant,
                        )
                    }
                    Icon(Icons.Rounded.ChevronRight, null, tint = cs.onSurfaceVariant)
                }
            }
        } ?: LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(list, key = { it.novelId }) { n ->
                val fresh = n.latestAt > seenBefore
                Column(Modifier.width(92.dp).bounceClick { Nav.push(Screen.Read(n.novelId, n.title, n.chapters.first())) }) {
                    Box {
                        Cover(n.cover, 92.dp, 124.dp, label = n.title)
                        Text(
                            "+${n.chapters.size}", Modifier.align(Alignment.TopEnd).padding(6.dp)
                                .background(if (fresh) cs.primary else cs.surfaceContainerHighest, RoundedCornerShape(8.dp))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold,
                            color = if (fresh) cs.onPrimary else cs.onSurfaceVariant,
                        )
                    }
                    Text(n.title, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (n.chapters.size == 1) "Ch. ${n.chapters[0]}" else "Ch. ${n.chapters.first()}–${n.chapters.last()}",
                        style = MaterialTheme.typography.labelSmall, color = if (fresh) cs.primary else cs.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
fun AccountTab() {
    val u = Session.user
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        PageHeader("", "Tôi", "我")
        Column(Modifier.padding(horizontal = 16.dp)) {
            if (u == null) {
                Text(
                    "Đăng nhập để lưu truyện đang đọc và tiến độ.", Modifier.fillMaxWidth().padding(top = 24.dp),
                    textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant,
                )
                Button({ Nav.push(Screen.Login) }, Modifier.align(Alignment.CenterHorizontally).padding(top = 20.dp), contentPadding = PaddingValues(horizontal = 40.dp, vertical = 14.dp)) {
                    Text("Đăng nhập", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(24.dp))
            } else {
                val prof = load("profile", u.id) { Api.profile() }.res?.getOrNull()
                val stats = load("stats", u.id) { Api.readStats() }.res?.getOrNull()
                // một thẻ duy nhất: hồ sơ · số liệu · lịch âm
                PaperCard {
                    Row(Modifier.bounceClick { Nav.push(Screen.EditProfile) }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        val nm = prof?.name ?: u.email.substringBefore('@')
                        Avatar(prof?.avatar, nm, 52.dp)
                        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                            Text(nm, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(u.email, Modifier.padding(top = 2.dp), style = monoStyle(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        val wctx = androidx.compose.ui.platform.LocalContext.current
                        IconButton({ Session.signOut(); ContinueWidget.clear(wctx) }) { Icon(Icons.AutoMirrored.Rounded.Logout, "Đăng xuất", tint = cs.onSurfaceVariant) }
                    }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = cs.outlineVariant.copy(.5f))
                    StatsCard(stats?.first ?: 0, stats?.second ?: 0, Api.liveStreak(prof)) { Nav.push(Screen.Stats) }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = cs.outlineVariant.copy(.5f))
                    Box(Modifier.padding(16.dp, 12.dp)) { LunarCard() }
                }
            }

            SectionLabel("Giao diện")
            var colorSheet by rememberSaveable { mutableStateOf(false) }
            if (colorSheet) ColorSheet { colorSheet = false }
            SettingGroup(
                { PrefRow("Chế độ") {
                    Row(Modifier.clip(RoundedCornerShape(12.dp)).background(cs.onSurface.copy(.07f)).padding(3.dp)) {
                        listOf("Tự động", "Sáng", "Tối").forEachIndexed { i, label ->
                            val on = Prefs.themeMode == i
                            Box(Modifier.clip(RoundedCornerShape(9.dp)).background(if (on) cs.primary else Color.Transparent).bounceClick { Prefs.setTheme(i) }.padding(horizontal = 12.dp, vertical = 7.dp)) {
                                Text(label, color = if (on) cs.onPrimary else cs.onSurfaceVariant, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                } },
                {
                    Row(Modifier.fillMaxWidth().clickable { colorSheet = true }.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Bảng màu", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        Box(Modifier.size(18.dp).background(cs.primary, CircleShape))
                        Box(Modifier.padding(start = 6.dp).size(18.dp).background(cs.background, CircleShape).border(1.dp, cs.outline, CircleShape))
                        Text(
                            presets.firstOrNull { it.second == Prefs.accent && it.third == Prefs.paper }?.first ?: "Tuỳ chỉnh",
                            Modifier.padding(start = 10.dp), color = cs.onSurfaceVariant, fontSize = 13.sp,
                        )
                        Icon(Icons.Rounded.ChevronRight, null, tint = cs.onSurfaceVariant)
                    }
                },
                inset = 16.dp,
            )

            if (u != null) {
                SectionLabel("Thư viện")
                SettingGroup(
                    { SettingTile(Icons.Rounded.DownloadDone, "Bản offline", "Truyện đã tải để đọc không cần mạng", { Nav.push(Screen.Offline) }) },
                    { SettingTile(Icons.Rounded.HourglassBottom, "Hàng đợi dịch", "Chương đang chờ và đang dịch", { Nav.push(Screen.Queue) }) },
                )
                SectionLabel("Tài khoản")
                val isAdmin = load("admin", u.id) { Api.isAdmin() }.res?.getOrNull() == true
                SettingGroup(
                    { SettingTile(Icons.Rounded.PersonOutline, "Sửa thông tin", "Tên hiển thị và ảnh đại diện", { Nav.push(Screen.EditProfile) }) },
                    *(if (isAdmin) arrayOf<@Composable () -> Unit>({ SettingTile(Icons.Rounded.AdminPanelSettings, "Quản trị", "Worker, crawl, truyện, báo cáo", { Nav.push(Screen.Admin) }) }) else emptyArray()),
                )
            }

            SectionLabel("Ứng dụng")
            SettingGroup(
                { SettingTile(Icons.Rounded.Bookmarks, "Trích dẫn và ghi chú", "Các đoạn bạn đã lưu khi đọc", { Nav.push(Screen.NotesList) }) },
                { SettingTile(Icons.Rounded.Lightbulb, "Hướng dẫn sử dụng", "Mẹo đọc, lưu và yêu cầu dịch", { Nav.push(Screen.Guide) }) },
                { SettingTile(Icons.Rounded.NewReleases, "Cập nhật", "Đang dùng ${BuildConfig.VERSION_NAME} · tìm bản mới, xem có gì mới", { Nav.push(Screen.Changelog) }) },
                { SettingTile(Icons.Rounded.Speed, "Theo dõi máy", "CPU, RAM, pin, mạng, GPS, cảm biến, thời gian dùng", { Nav.push(Screen.Monitor) }) },
            )
            Text(
                "Gác Truyện native · ${BuildConfig.VERSION_NAME}", Modifier.fillMaxWidth().padding(top = 20.dp, bottom = DockSpace),
                textAlign = TextAlign.Center, style = monoStyle(),
            )
        }
    }
}

@Composable
fun SectionLabel(text: String) =
    Text(text, Modifier.padding(start = 8.dp, top = 26.dp, bottom = 10.dp), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Nhóm dòng cài đặt trong một thẻ, ngăn bằng vạch mảnh thụt vào. */
@Composable
fun SettingGroup(vararg tiles: @Composable () -> Unit, inset: Dp = 66.dp) = PaperCard {
    tiles.forEachIndexed { i, t ->
        if (i > 0) HorizontalDivider(Modifier.padding(start = inset, end = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(.5f))
        t()
    }
}

@Composable
fun SettingTile(icon: ImageVector, label: String, subtitle: String?, onClick: () -> Unit, trailing: (@Composable () -> Unit)? = null) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().bounceClick(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(cs.primary.copy(.12f)), Alignment.Center) {
            Icon(icon, null, Modifier.size(20.dp), cs.primary)
        }
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(label, style = MaterialTheme.typography.titleMedium)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        if (trailing != null) trailing() else Icon(Icons.Rounded.ChevronRight, null, tint = cs.onSurfaceVariant)
    }
}

/** Một dòng cài đặt: nhãn bên trái, bộ chọn bên phải. */
@Composable
private fun PrefRow(label: String, control: @Composable () -> Unit) =
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        control()
    }

/** Bảng màu: khung xem trước ghim trên đầu, dưới là phối sẵn → màu nhấn (lọc theo nhóm) → màu nền → biểu tượng app. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ColorSheet(dismiss: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val dark = cs.background.luminance() < .5f
    ModalBottomSheet(dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = cs.raised) {
        val side = Modifier.padding(horizontal = 20.dp) // lề từng phần: hàng vuốt ngang được chạy tới sát mép sheet
        Column {
            Box(side) { ThemePreview() }
            Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 28.dp)) {
                Box(side) { SheetLabel("Phối sẵn") }
                Row(Modifier.horizontalScroll(rememberScrollState()).then(side), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    presets.forEach { (name, ai, pi) -> PresetCard(name, ai, pi, dark) }
                }
                var group by rememberSaveable(Prefs.accent) { mutableIntStateOf(accentGroups.indexOfFirst { accents.getOrNull(Prefs.accent)?.name in it.second }.coerceAtLeast(0)) }
                Box(side) { SheetLabel("Màu nhấn", accents.getOrNull(Prefs.accent)?.name) }
                Row(Modifier.horizontalScroll(rememberScrollState()).then(side), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    accentGroups.forEachIndexed { i, g -> Opt(g.first, group == i) { group = i } }
                }
                Spacer(Modifier.height(8.dp))
                SwatchGrid(accentGroups[group].second.map { n -> accents.indexOfFirst { it.name == n } }, Prefs.accent, { accents[it].name.substringAfter("OS ").removePrefix("Windows ") }, Prefs::pickAccent) {
                    val c = if (dark) accents[it].dAccent else accents[it].accent
                    Box(Modifier.fillMaxSize().background(c, CircleShape), Alignment.Center) {
                        if (Prefs.accent == it) Icon(Icons.Rounded.Check, null, Modifier.size(20.dp), onColor(c))
                    }
                }
                Box(side) { SheetLabel("Màu nền", papers.getOrNull(Prefs.paper)?.name) }
                SwatchGrid(papers.indices.toList(), Prefs.paper, { papers[it].name }, Prefs::pickPaper) {
                    val p = papers[it]
                    Box(Modifier.fillMaxSize().background(if (dark) p.dBg else p.bg, CircleShape).border(1.dp, if (dark) p.dInk.copy(.3f) else p.ink.copy(.2f), CircleShape), Alignment.Center) {
                        Text("A", color = if (dark) p.dInk else p.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Box(side) { SheetLabel("Biểu tượng app") }
                IconPicker()
            }
        }
    }
}

/** Một góc app thu nhỏ vẽ bằng theme đang dùng: đủ nền, thẻ, chữ, nút, triện và ba màu trạng thái để thấy ngay kết quả khi đổi màu. */
@Composable
private fun ThemePreview() {
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(18.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(cs.background).border(1.dp, cs.outlineVariant, shape).padding(12.dp).clearAndSetSemantics {}) {
        Row(Modifier.fillMaxWidth().background(cs.card, RoundedCornerShape(14.dp)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Seal("閣", 34.dp)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text("Gác Truyện", style = MaterialTheme.typography.titleLarge, maxLines = 1)
                Text("Chương 128 · 64%", style = MaterialTheme.typography.bodySmall, maxLines = 1)
            }
            Text("Đọc tiếp", Modifier.background(cs.primary, CircleShape).padding(horizontal = 14.dp, vertical = 8.dp), color = cs.onPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        Row(Modifier.padding(start = 4.dp, top = 10.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            listOf("Đã dịch" to cs.tertiary, "Đang dịch" to cs.secondary, "Lỗi" to cs.error).forEach { (label, c) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).background(c, CircleShape))
                    Text(label, Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

/** Thẻ phối sẵn: trang sách thu nhỏ dựng bằng [schemeFor] nên đúng màu thật ở cả sáng lẫn tối. */
@Composable
private fun PresetCard(name: String, ai: Int, pi: Int, dark: Boolean) {
    val cs = MaterialTheme.colorScheme
    val on = Prefs.accent == ai && Prefs.paper == pi
    val s = remember(ai, pi, dark) { schemeFor(accents[ai], papers[pi], dark).first }
    val shape = RoundedCornerShape(16.dp)
    Column(Modifier.width(88.dp).semantics { selected = on }.bounceClick { Prefs.pickAccent(ai); Prefs.pickPaper(pi) }, horizontalAlignment = Alignment.CenterHorizontally) {
        Column(
            Modifier.fillMaxWidth().height(72.dp).background(s.background, shape).border(if (on) 2.dp else 1.dp, if (on) cs.primary else cs.outlineVariant, shape).padding(10.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(Modifier.size(44.dp, 5.dp).background(s.onBackground, CircleShape))
            Column(Modifier.fillMaxWidth().background(s.card, RoundedCornerShape(8.dp)).padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(38.dp, 4.dp).background(s.onSurfaceVariant, CircleShape))
                Box(Modifier.size(26.dp, 9.dp).background(s.primary, CircleShape))
            }
        }
        SwatchName(name, on)
    }
}

/** Lưới ô chọn 6 cột có tên; [ids] là chỉ số trong danh sách gốc, [fill] vẽ ruột ô. */
@Composable
private fun SwatchGrid(ids: List<Int>, current: Int, name: (Int) -> String, pick: (Int) -> Unit, fill: @Composable (Int) -> Unit) {
    val cs = MaterialTheme.colorScheme
    ids.chunked(6).forEach { row ->
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            row.forEach { i ->
                val on = current == i
                Column(Modifier.weight(1f).semantics { selected = on }.bounceClick { pick(i) }.padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(46.dp).border(2.dp, if (on) cs.primary else Color.Transparent, CircleShape).padding(4.dp)) { fill(i) }
                    SwatchName(name(i), on)
                }
            }
            if (row.size < 6) Spacer(Modifier.weight(6f - row.size))
        }
    }
}

@Composable
private fun SwatchName(text: String, on: Boolean) {
    val cs = MaterialTheme.colorScheme
    Text(text, Modifier.padding(start = 3.dp, top = 5.dp, end = 3.dp), color = if (on) cs.primary else cs.onSurfaceVariant, fontSize = 11.5.sp, lineHeight = 14.sp,
        fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, textAlign = TextAlign.Center, maxLines = 2)
}

/** Chọn biểu tượng ngoài màn hình chính (AppIcon.kt). */
@Composable
private fun IconPicker() {
    val cs = MaterialTheme.colorScheme
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val px = with(androidx.compose.ui.platform.LocalDensity.current) { 56.dp.roundToPx() }
    val previews = remember { iconStyles.map { AppIcon.preview(ctx, it, px) } }
    var cur by remember { mutableIntStateOf(AppIcon.current(ctx)) }
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        iconStyles.forEachIndexed { i, s ->
            val on = cur == i
            Column(
                Modifier.width(84.dp).clip(RoundedCornerShape(16.dp)).background(if (on) cs.surface else cs.onSurface.copy(.04f))
                    .border(if (on) 2.dp else 1.dp, if (on) cs.primary else cs.outlineVariant, RoundedCornerShape(16.dp))
                    .bounceClick {
                        if (on) return@bounceClick
                        AppIcon.set(ctx, i); cur = i
                        toast(ctx, "Màn hình chính sẽ đổi biểu tượng sau vài giây")
                    }.padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                androidx.compose.foundation.Image(previews[i], s.name, Modifier.size(56.dp))
                Text(s.name, fontSize = 12.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, maxLines = 2, lineHeight = 15.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(horizontal = 4.dp))
            }
        }
    }
}

@Composable
fun LoginScreen() {
    var email by remember { mutableStateOf("") }
    var pw by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    val a = accents.getOrElse(Prefs.accent) { accents[0] }
    // đầu trang luôn đậm → icon thanh trạng thái màu sáng; rời trang thì trả lại theo theme
    val view = LocalView.current
    val appLight = cs.background.luminance() > .5f
    DisposableEffect(appLight) {
        val ctl = WindowCompat.getInsetsController((view.context as Activity).window, view)
        ctl.isAppearanceLightStatusBars = false
        onDispose { ctl.isAppearanceLightStatusBars = appLight }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding()) {
        // đầu trang dải son đậm như bản Flutter
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(bottomStart = 36.dp, bottomEnd = 36.dp))
                .background(Brush.linearGradient(listOf(a.accent, a.deep, Color(0xFF4A1A10))))
                .statusBarsPadding().padding(start = 8.dp, end = 20.dp, bottom = 56.dp),
        ) {
            IconButton(Nav::pop) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Quay lại", tint = Color.White) }
            Column(Modifier.padding(start = 12.dp, top = 12.dp)) {
                Box(Modifier.size(64.dp).background(Color.White.copy(.18f), RoundedCornerShape(18.dp)).border(1.dp, Color.White.copy(.3f), RoundedCornerShape(18.dp)), Alignment.Center) {
                    Icon(Icons.AutoMirrored.Rounded.MenuBook, null, Modifier.size(30.dp), Color.White)
                }
                Spacer(Modifier.height(20.dp))
                Text("TÀNG THƯ CÁC · TRUY CẬP", color = Color.White.copy(.85f), fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp, fontFamily = Jakarta)
                Text("Kho truyện dịch của bạn", style = MaterialTheme.typography.displaySmall, color = Color.White)
            }
        }
        PaperCard(Modifier.padding(horizontal = 20.dp).offset(y = (-32).dp)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Đăng nhập", style = MaterialTheme.typography.headlineSmall)
                Text("Dùng tài khoản được cấp để đọc và yêu cầu dịch.", style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(email, { email = it }, Modifier.fillMaxWidth(), label = { Text("Email") }, singleLine = true,
                    shape = RoundedCornerShape(14.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                OutlinedTextField(pw, { pw = it }, Modifier.fillMaxWidth(), label = { Text("Mật khẩu") }, singleLine = true,
                    shape = RoundedCornerShape(14.dp), visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                err?.let { Text(it, color = cs.error, style = MaterialTheme.typography.labelMedium) }
                Button(
                    {
                        err = when {
                            !email.contains('@') -> "Nhập email hợp lệ"
                            pw.length < 6 -> "Mật khẩu tối thiểu 6 ký tự"
                            else -> null
                        }
                        if (err != null) return@Button
                        busy = true
                        scope.launch {
                            runCatching { Session.signIn(email.trim(), pw) }
                                .onSuccess { Nav.tab = 0; Nav.pop(); Mascot.say("Chào mừng bạn quay lại!", OrbMood.Cheer) }
                                .onFailure { err = friendly(it) }
                            busy = false
                        }
                    },
                    Modifier.fillMaxWidth().padding(top = 4.dp), enabled = !busy, contentPadding = PaddingValues(vertical = 14.dp),
                ) { Text(if (busy) "Đang đăng nhập…" else "Đăng nhập", fontSize = 16.sp, fontWeight = FontWeight.Bold) }
            }
        }
    }
}


private fun pct(n: Novel) = ((n.curChapter ?: 0) * 100 / n.chaptersSource.coerceAtLeast(1)).coerceIn(0, 100)

@Composable
private fun ShelfMenu(show: Boolean, dismiss: () -> Unit, n: Novel, remove: () -> Unit) {
    val cur = n.curChapter
    DropdownMenu(show, dismiss) {
        DropdownMenuItem({ Text(if (cur == null) "Đọc từ chương 1" else "Đọc tiếp chương $cur") }, { dismiss(); Nav.push(Screen.Read(n.id, n.title, cur ?: 1)) })
        DropdownMenuItem({ Text("Thông tin truyện") }, { dismiss(); openNovel(n, "shelf") })
        DropdownMenuItem({ Text("Xoá khỏi tủ") }, { dismiss(); remove() })
    }
}

/** Thẻ lớn "Đọc tiếp" cho truyện vừa đọc dở gần nhất. */
@Composable
private fun ContinueCard(n: Novel) {
    val cs = MaterialTheme.colorScheme
    val cur = n.curChapter ?: 1
    val dark = cs.background.luminance() < .5f
    // khối màu nhấn + chữ trắng ở cả hai chế độ; màn tối pha đen sâu hơn để không chói
    val fg = Color.White
    val sub = Color.White.copy(.82f)
    Row(
        Modifier.fillMaxWidth().padding(bottom = 8.dp).shadow(if (dark) 0.dp else 10.dp, RoundedCornerShape(22.dp), ambientColor = cs.primary.copy(.5f), spotColor = cs.secondary.copy(.55f))
            .clip(RoundedCornerShape(22.dp))
            .background(Brush.linearGradient(listOf(
                androidx.compose.ui.graphics.lerp(cs.primary, Color.Black, if (dark) .55f else 0f),
                androidx.compose.ui.graphics.lerp(cs.primary, Color.Black, if (dark) .8f else .42f),
            )))
            .bounceClick { openNovel(n, "cont") }.padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(n.cover, 84.dp, 118.dp, label = n.title, share = "cont:${n.id}")
        Column(Modifier.weight(1f).padding(start = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("TIẾP TỤC ĐỌC", style = MaterialTheme.typography.labelSmall, color = sub, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.4.sp)
            Text(n.title, style = MaterialTheme.typography.titleMedium, color = fg, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("Chương $cur/${n.chaptersSource}" + if (pct(n) > 0) " · ${pct(n)}%" else "", style = monoStyle(12, sub))
            LinearProgressIndicator(
                { (cur.toFloat() / n.chaptersSource.coerceAtLeast(1)).coerceIn(.03f, 1f) },
                Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                color = fg, trackColor = Color.White.copy(.28f), gapSize = 0.dp, drawStopIndicator = {},
            )
        }
        Box(
            Modifier.padding(start = 8.dp).size(52.dp).clip(CircleShape).background(Color.White)
                .bounceClick { Nav.push(Screen.Read(n.id, n.title, cur)) },
            Alignment.Center,
        ) { Icon(Icons.Rounded.PlayArrow, "Đọc tiếp", Modifier.size(30.dp), cs.primary) }
    }
}

/** Ô bìa trong lưới 3 cột: huy hiệu %, vạch tiến độ đè chân bìa; chạm → trang truyện, giữ → menu. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ShelfTile(n: Novel, w: Dp, remove: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    var menu by remember { mutableStateOf(false) }
    Column(Modifier.combinedClickable(onClick = { openNovel(n, "shelf") }, onLongClick = { menu = true })) {
        Box(Modifier.fillMaxWidth()) {
            Cover(n.cover, w, w * 1.45f, Modifier.fillMaxWidth().aspectRatio(1 / 1.45f), label = n.title, share = "shelf:${n.id}")
            ShelfMenu(menu, { menu = false }, n, remove)
        }
        if (n.curChapter != null) LinearProgressIndicator(
            { (n.curChapter.toFloat() / n.chaptersSource.coerceAtLeast(1)).coerceIn(.03f, 1f) },
            Modifier.padding(top = 8.dp).fillMaxWidth().height(3.dp).clip(CircleShape),
            color = cs.secondary, trackColor = cs.onSurface.copy(.1f), gapSize = 0.dp, drawStopIndicator = {},
        ) else Spacer(Modifier.height(11.dp))
        Text(n.title, Modifier.padding(top = 6.dp), fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, minLines = 2)
        Text(if (n.curChapter != null) "Ch. ${n.curChapter}" + if (pct(n) > 0) " · ${pct(n)}%" else "" else "${n.chaptersSource} chương", Modifier.padding(top = 2.dp), style = monoStyle(11))
    }
}

/** Một dòng trên kệ: chạm → trang truyện; ⋮ → đọc tiếp / thông tin / xoá. */
@Composable
private fun ShelfRow(n: Novel, remove: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val cur = n.curChapter
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().bounceClick { openNovel(n, "shelfrow") }.padding(top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(n.cover, 48.dp, 67.dp, label = n.title, flat = true, share = "shelfrow:${n.id}")
        Column(Modifier.weight(1f).padding(start = 14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(n.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (cur != null) {
                Text("Chương $cur/${n.chaptersSource}", style = monoStyle(12))
                LinearProgressIndicator(
                    { (cur.toFloat() / n.chaptersSource.coerceAtLeast(1)).coerceIn(.03f, 1f) },
                    Modifier.padding(top = 3.dp).fillMaxWidth(.7f).height(3.dp).clip(RoundedCornerShape(2.dp)),
                    color = cs.primary, trackColor = cs.outlineVariant.copy(.6f), gapSize = 0.dp, drawStopIndicator = {},
                )
            } else Text("${n.chaptersSource} chương", style = monoStyle(12))
        }
        Box {
            IconButton({ menu = true }) { Icon(Icons.Rounded.MoreVert, "Tuỳ chọn", tint = cs.onSurfaceVariant) }
            ShelfMenu(menu, { menu = false }, n, remove)
        }
    }
}
