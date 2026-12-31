package com.thanhnb.novelnative

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.spring
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlin.math.absoluteValue

private fun open(n: Novel, from: String) = openNovel(n, from)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExploreTab() {
    // dải gợi ý theo thể loại hay đọc: chưa đăng nhập, tủ rỗng hay lỗi thì không có gì để hiện
    val uid = Session.user?.id
    val shelf = load("library", uid) { Api.library() }.res?.getOrNull().orEmpty()
    val top = Api.topGenres(shelf, 2).map { it.first }
    val forYou = load("forYou", uid, top) { if (top.isEmpty()) emptyList() else Api.forGenres(top, shelf) }.res?.getOrNull().orEmpty()
    val l = load("home") { coroutineScope { Section.entries.map { async { Api.section(it, 0, 15) } }.awaitAll() } }
    Loaded(l, topInset = true) { lists ->
        val (latest, featured, recommended, completed) = lists
        PullToRefreshBox(false, l.reload) {
            // Mỗi mục một kiểu bày riêng như Flutter: băng chuyền → bìa nhỏ → thẻ dọc → bảng xếp hạng → poster
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = DockSpace)) {
                item("hero") {
                    Box {
                        if (recommended.isNotEmpty()) HeroCarousel(recommended.sortedBy { it.cover.isNullOrEmpty() }.take(6)) else Spacer(Modifier.statusBarsPadding().height(80.dp))
                        Brand()
                    }
                }
                if (latest.isNotEmpty()) item("latest") { Spotlight(Section.Latest, latest.take(8)) }
                if (recommended.size > 1) item("rec") { Rail(Section.Recommended.title, { Nav.push(Screen.More(Section.Recommended)) }, recommended.drop(1)) }
                forYou.forEach { (g, list) -> item("for_$g") { Rail("Vì bạn đọc $g", null, list) } }
                if (featured.isNotEmpty()) item("feat") { Ranking(Section.Featured, featured.take(6)) }
                if (completed.isNotEmpty()) item("done") { PosterRail(Section.Completed, completed) }
            }
        }
    }
}

/** Logo + "— KHÁM PHÁ / Gác truyện" nổi trên băng chuyền. */
@Composable
private fun Brand() {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.statusBarsPadding().padding(start = 16.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Image(painterResource(R.drawable.gt_logo), null, Modifier.height(44.dp), colorFilter = ColorFilter.tint(cs.onSurface))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("Khám phá", style = MaterialTheme.typography.labelMedium, color = cs.onSurface)
            Text("Gác truyện", style = MaterialTheme.typography.headlineMedium.copy(fontFamily = Jakarta, fontWeight = FontWeight.ExtraBold, fontSize = 30.sp, letterSpacing = (-0.8).sp))
        }
        IconButton({ Nav.push(Screen.Search) }) { Icon(Icons.Rounded.Search, "Tìm truyện") }
    }
}

/** Lớp màu nền phủ lên bìa mờ sau tiêu đề: từ .66 trở lên thì chữ chính đạt 4.5:1 trên mọi bìa, mọi nền (ThemeContrastTest). */
internal const val HERO_SCRIM = .7f
private val HeroHeader = 78.dp // chiều cao dành cho Brand(), dưới thanh trạng thái; bìa bắt đầu ngay sau đó

/** Băng chuyền đề cử: nền là chính bìa phóng to + mờ, tan dần vào giấy; bìa nét đứng giữa như poster. */
@Composable
private fun HeroCarousel(items: List<Novel>) {
    val pager = rememberPagerState { items.size }
    val cs = MaterialTheme.colorScheme
    val bg = cs.background
    val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    // cỡ chữ máy phóng to: tiêu đề và cụm chữ dưới bìa cao thêm, không nới theo thì nút "Đọc ngay" bị bẹp
    val big = (LocalDensity.current.fontScale - 1f).coerceAtLeast(0f)
    val header = HeroHeader + 40.dp * big
    val height = 400.dp + 130.dp * big + statusBar
    val headerEnd = (statusBar + header) / height
    Column {
        HorizontalPager(
            pager, Modifier.fillMaxWidth().height(height),
            flingBehavior = PagerDefaults.flingBehavior(pager, snapAnimationSpec = spring(dampingRatio = .8f, stiffness = Spring.StiffnessLow)),
        ) { page ->
            val n = items[page]
            // đọc vị trí pager trong graphicsLayer (pha vẽ) để vuốt không dựng lại trang
            fun delta() = ((pager.currentPage - page) + pager.currentPageOffsetFraction).coerceIn(-1f, 1f)
            val amb by animateColorAsState(rememberAmbient(n.cover).let { it ?: Color.Gray.copy(alpha = 0f) }, tween(500), label = "heroAmb")
            Box(Modifier.fillMaxSize().clipToBounds().bounceClick { open(n, "hero") }) {
                // giảm bão hoà để bìa rực (hồng, cam) không nhuộm cả trang; đáy mờ dần thành trong suốt → luôn liền với nền trang
                Box(
                    Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
                        drawContent()
                        drawRect(Brush.verticalGradient(0f to Color.Black, .62f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
                    },
                ) {
                AsyncImage(
                    Api.thumb(n.cover, 300), null, Modifier.fillMaxSize().graphicsLayer { scaleX = 1.3f; scaleY = 1.3f; translationX = delta() * size.width * .12f }.blur(16.dp), contentScale = ContentScale.Crop,
                    colorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(.4f) }),
                )
                // màu chủ đạo của bìa nhuộm nhẹ lên lớp mờ; nằm trong vùng bị mặt nạ nên cũng tan dần về nền trang
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to amb.copy(amb.alpha * .45f), .7f to amb.copy(amb.alpha * .28f), 1f to amb.copy(amb.alpha * .28f))))
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to bg.copy(.78f), headerEnd to bg.copy(HERO_SCRIM), headerEnd + .14f to bg.copy(.25f), 0.62f to bg.copy(.8f), 1f to bg.copy(.8f))))
                }
                Column(Modifier.fillMaxSize().statusBarsPadding().padding(top = header), horizontalAlignment = Alignment.CenterHorizontally) {
                    Cover(
                        n.cover, 132.dp, 185.dp, label = n.title, flat = true, share = "hero:${n.id}",
                        modifier = Modifier
                            .graphicsLayer { val delta = delta(); translationX = delta * 90.dp.toPx(); val s = 1 - .16f * delta.absoluteValue; scaleX = s; scaleY = s; rotationY = delta * -28f; cameraDistance = 14f * density; alpha = 1f - .4f * delta.absoluteValue }
                            .shadow(24.dp, RoundedCornerShape(10.dp), ambientColor = cs.primary, spotColor = cs.primary),
                    )
                    Spacer(Modifier.weight(1f))
                    Column(
                        Modifier.padding(horizontal = 20.dp).padding(bottom = 10.dp)
                            .graphicsLayer { val delta = delta(); alpha = (1 - delta.absoluteValue * 1.4f).coerceIn(0f, 1f); translationX = delta * 26.dp.toPx() },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(n.title, style = MaterialTheme.typography.titleLarge.copy(lineHeight = 1.15.em), maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(3.dp))
                        Text(
                            listOf(n.author, "${n.chaptersSource} chương", Api.statusLabel(n.status)).filter(String::isNotEmpty).joinToString(" · "),
                            style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(8.dp))
                        Button(
                            { if (Session.user == null) Nav.push(Screen.Login) else Nav.push(Screen.Read(n.id, n.title, 1)) },
                            contentPadding = PaddingValues(horizontal = 26.dp, vertical = 8.dp),
                        ) { Text("Đọc ngay", fontSize = 13.sp) }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        // chấm chạy liên tục theo vị trí vuốt (không nhảy bậc): chấm gần trang hiện tại dãn dài và đổi màu dần;
        // vẽ cả dải trong drawBehind (tổng độ dãn luôn = 1 chấm) để vuốt không dựng lại/đo lại
        if (items.isNotEmpty()) Box(Modifier.align(Alignment.CenterHorizontally).height(6.dp).width((6 * items.size + 16 + 6 * (items.size - 1)).dp).drawBehind {
            val pos = pager.currentPage + pager.currentPageOffsetFraction
            val r = CornerRadius(3.dp.toPx())
            var x = 0f
            repeat(items.size) { i ->
                val near = (1f - (pos - i).absoluteValue).coerceIn(0f, 1f)
                val w = (6 + 16 * near).dp.toPx()
                drawRoundRect(androidx.compose.ui.graphics.lerp(cs.outlineVariant, cs.primary, near), Offset(x, 0f), Size(w, size.height), r)
                x += w + 6.dp.toPx()
            }
        })
    }
}

private val Double.em get() = androidx.compose.ui.unit.TextUnit(this.toFloat(), androidx.compose.ui.unit.TextUnitType.Em)

/** "Mới cập nhật": dải bìa nhỏ phẳng + tên. */
@Composable
private fun Spotlight(s: Section, items: List<Novel>) = Column {
    SectionHeader(s.title) { Nav.push(Screen.More(s)) }
    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(items, key = { it.id }) { n ->
            Column(Modifier.width(92.dp).bounceClick { open(n, "spot${s.title}") }) {
                Cover(n.cover, 92.dp, 128.dp, label = n.title, share = "spot${s.title}:${n.id}")
                Spacer(Modifier.height(7.dp))
                Text(n.title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis, minLines = 2)
                Text("${n.chaptersSource} chương", Modifier.padding(top = 2.dp), style = monoStyle(10, MaterialTheme.colorScheme.onSurfaceVariant))
            }
        }
    }
}

/** "Đề cử": thẻ dọc 132 — số chương ở chân bìa, nguồn ở góc. */
@Composable
private fun Rail(title: String, onMore: (() -> Unit)?, items: List<Novel>) = Column {
    SectionHeader(title, onMore)
    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        items(items, key = { it.id }) { n ->
            Column(Modifier.width(132.dp).bounceClick { open(n, "rail$title") }) {
                Box {
                    Cover(n.cover, 132.dp, 185.dp, label = n.title, share = "rail$title:${n.id}")
                    Row(
                        Modifier.align(Alignment.BottomStart).padding(6.dp).background(Color.Black.copy(.55f), RoundedCornerShape(7.dp)).padding(horizontal = 6.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.MenuBook, null, Modifier.size(12.dp), Color.White)
                        Spacer(Modifier.width(4.dp))
                        Text("${n.chaptersSource}", style = monoStyle(11, Color.White))
                    }
                    if (n.source.isNotEmpty()) SourceBadge(n.source, Modifier.align(Alignment.TopEnd).padding(6.dp))
                }
                Spacer(Modifier.height(8.dp))
                Text(n.title, style = MaterialTheme.typography.titleMedium.copy(fontSize = 14.5.sp, lineHeight = 17.sp), maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** "Nổi bật": bảng xếp hạng số nghiêng, top 3 màu son. */
@Composable
private fun Ranking(s: Section, items: List<Novel>) = Column {
    val cs = MaterialTheme.colorScheme
    SectionHeader(s.title) { Nav.push(Screen.More(s)) }
    PaperCard(Modifier.padding(horizontal = 16.dp).fillMaxWidth()) { Column(Modifier.padding(vertical = 6.dp)) { items.forEachIndexed { i, n ->
        if (i > 0) HorizontalDivider(Modifier.padding(start = 62.dp, end = 16.dp), color = cs.outlineVariant.copy(.5f))
        Row(Modifier.fillMaxWidth().bounceClick { open(n, "rank${s.title}") }.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${i + 1}", Modifier.width(34.dp), style = MaterialTheme.typography.headlineMedium,
                fontStyle = FontStyle.Italic, fontWeight = FontWeight.ExtraBold, color = if (i < 3) cs.primary else cs.onSurfaceVariant.copy(.45f),
            )
            Cover(n.cover, 46.dp, 64.dp, label = n.title, share = "rank${s.title}:${n.id}")
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(n.title, style = MaterialTheme.typography.titleMedium.copy(fontSize = 14.5.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(3.dp))
                Text((listOf(n.source) + n.genres.take(3)).filter(String::isNotEmpty).joinToString(" · "), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text("${n.chaptersSource}", Modifier.padding(start = 8.dp), style = monoStyle(11, cs.onSurfaceVariant))
        }
    } } }
}

/** "Đã hoàn thành": poster lớn, tên đè lên chân bìa. */
@Composable
private fun PosterRail(s: Section, items: List<Novel>) = Column {
    SectionHeader(s.title) { Nav.push(Screen.More(s)) }
    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        items(items, key = { it.id }) { n ->
            Box(Modifier.bounceClick { open(n, "poster${s.title}") }) {
                Cover(n.cover, 130.dp, 182.dp, label = n.title, share = "poster${s.title}:${n.id}")
                Box(Modifier.matchParentSize().clip(RoundedCornerShape(8.dp)).background(Brush.verticalGradient(0.35f to Color.Transparent, 1f to Color.Black.copy(.9f))))
                if (n.source.isNotEmpty()) SourceBadge(n.source, Modifier.align(Alignment.TopStart).padding(8.dp))
                Column(Modifier.align(Alignment.BottomStart).width(130.dp).padding(8.dp)) {
                    Text(n.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp, lineHeight = 15.sp, fontFamily = Jakarta, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("${n.chaptersSource} chương", color = Color.White.copy(.85f), fontSize = 11.sp, fontFamily = Jakarta)
                }
            }
        }
    }
}

/** "Xem tất cả" một mục — cuộn tới cuối thì tải thêm 30. */
@Composable
fun MoreScreen(s: Section) {
    // Danh sách đã tải sống ngoài composition: mở Chi tiết rồi quay lại thì vị trí cuộn (đã lưu) còn đủ hàng để khôi phục
    val memoKey = listOf<Any?>("more", s)
    @Suppress("UNCHECKED_CAST")
    val items = remember { memo.getOrPut(memoKey) { mutableStateListOf<Novel>() } as SnapshotStateList<Novel> }
    // Rời hẳn màn (pop) thì bỏ danh sách — lần mở sau tải mới; còn nằm dưới ngăn xếp thì giữ
    DisposableEffect(Unit) { onDispose { if (Screen.More(s) !in Nav.stack) memo.remove(memoKey) } }
    var done by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<Throwable?>(null) }
    val list = rememberLazyListState()
    val atEnd by remember { derivedStateOf { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 >= items.size - 5 } }
    LaunchedEffect(atEnd, done, err) {
        if (!atEnd || done || err != null) return@LaunchedEffect
        runCatching { Api.section(s, items.size, 30) }
            .onSuccess { items += it.filter { n -> items.none { o -> o.id == n.id } }; if (it.size < 30) done = true }
            .onFailure { err = it }
    }
    Scaffold(topBar = { Bar(s.title) }) { pad ->
        LazyColumn(Modifier.padding(pad), list) {
            items(items, key = { it.id }) { NovelRow(it) }
            item {
                when {
                    err != null -> Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(friendly(err), style = MaterialTheme.typography.bodyMedium)
                        TextButton({ err = null }) { Text("Thử lại") }
                    }
                    !done -> Box(Modifier.fillMaxWidth().padding(16.dp), Alignment.Center) { CircularProgressIndicator(strokeWidth = 3.dp) }
                    items.isEmpty() -> Empty("Chưa có truyện")
                }
            }
        }
    }
}

@Composable
fun SearchScreen() {
    var q by rememberSaveable { mutableStateOf("") }
    var history by remember { mutableStateOf(SearchHistory.load()) }
    var reqQuery by remember { mutableStateOf<String?>(null) }
    var f by rememberSaveable { mutableStateOf(Filter()) }
    // Quay lại lần đầu: bỏ từ khoá + bộ lọc để về lưới thể loại, lần sau mới rời màn
    androidx.activity.compose.BackHandler(q.isNotEmpty() || f != Filter()) { q = ""; f = Filter() }
    val genres = load("genres") { Api.genres() }.res?.getOrNull().orEmpty()
    val sources = load("sources") { Api.sources() }.res?.getOrNull().orEmpty()
    var res by remember { mutableStateOf<Result<List<Novel>>?>(null) }
    var more by remember { mutableStateOf(false) } // còn trang kế
    var moreErr by remember { mutableStateOf<Throwable?>(null) }
    LaunchedEffect(q, f) {
        delay(350) // gõ liền tay thì chỉ hỏi server lần cuối
        res = null
        val r = runCatching { Api.search(f.copy(q = q)) }
        moreErr = null; more = (r.getOrNull()?.size ?: 0) >= Api.SEARCH_PAGE
        res = r
    }
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.padding(start = 4.dp, end = 16.dp, top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(Nav::pop) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Quay lại") }
            TextField(
                q, { q = it }, Modifier.weight(1f),
                placeholder = { Text("Tên truyện, tác giả…") },
                leadingIcon = { Icon(Icons.Rounded.Search, null) },
                trailingIcon = { if (q.isNotEmpty()) IconButton({ q = "" }) { Icon(Icons.Rounded.Clear, "Xoá") } },
                singleLine = true,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { history = SearchHistory.add(q) }),
                shape = RoundedCornerShape(28.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = cs.card, unfocusedContainerColor = cs.card,
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                ),
            )
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pick("Trạng thái", f.status?.let(Api::statusLabel), listOf("ongoing", "completed").map { it to Api.statusLabel(it) }) {
                f = f.copy(status = it)
            }
            Pick("Thể loại", f.genre, genres.map { it to it }) { f = f.copy(genre = it) }
            Pick(
                "Số chương", f.minChapters.takeIf { it > 0 }?.let { "≥ $it" },
                listOf(100, 500, 1000, 2000, 3000, 5000).map { it to "≥ $it chương" },
            ) { f = f.copy(minChapters = it ?: 0) }
            Pick(
                "Nguồn", f.sources.firstOrNull()?.let { id -> sources.firstOrNull { it.first == id }?.second },
                sources,
            ) { f = f.copy(sources = setOfNotNull(it)) }
        }
        val r = res
        reqQuery?.let { RequestSheet(it) { reqQuery = null } }
        when {
            q.isBlank() && f == Filter() -> SearchSuggestions(history, genres, { f = f.copy(genre = it) }, { q = it; history = SearchHistory.add(it) }, { history = SearchHistory.remove(it) }, { history = SearchHistory.clear() })
            r == null -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator(strokeWidth = 3.dp) }
            r.isFailure -> Empty(friendly(r.exceptionOrNull()))
            r.getOrThrow().isEmpty() -> Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Empty(if (q.isBlank()) "Không có truyện phù hợp bộ lọc." else "Không tìm thấy “$q”.")
                if (q.isNotBlank()) OutlinedButton({ if (Session.user == null) Nav.push(Screen.Login) else reqQuery = q.trim() }) { Text("Yêu cầu tìm truyện này") }
            }
            else -> LazyColumn(contentPadding = WindowInsets.navigationBars.asPaddingValues()) {
                items(r.getOrThrow(), key = { it.id }) { n -> NovelRow(n, onClick = { if (q.isNotBlank()) history = SearchHistory.add(q); openNovel(n, "row") }) }
                if (more) item {
                    if (moreErr != null) Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(friendly(moreErr), style = MaterialTheme.typography.bodyMedium)
                        TextButton({ moreErr = null }) { Text("Thử lại") }
                    } else {
                        // ô cuối chỉ được compose khi cuộn tới → đó chính là lúc tải trang kế
                        LaunchedEffect(r) {
                            val old = r.getOrThrow()
                            runCatching { Api.search(f.copy(q = q), old.size) }
                                .onSuccess { new -> more = new.size >= Api.SEARCH_PAGE; res = Result.success(old + new.filter { n -> old.none { it.id == n.id } }) }
                                .onFailure { if (it !is kotlinx.coroutines.CancellationException) moreErr = it } // cuộn ngược lên = huỷ, không phải lỗi
                        }
                        Box(Modifier.fillMaxWidth().padding(16.dp), Alignment.Center) { CircularProgressIndicator(strokeWidth = 3.dp) }
                    }
                }
            }
        }
    }
}

/** Chip lọc dạng viên thuốc, chọn thì nhuộm màu son; mở menu chọn một giá trị, "Tất cả" để bỏ lọc. */
@Composable
private fun <T> Pick(label: String, current: String?, options: List<Pair<T, String>>, onPick: (T?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    Box {
        FilterChip(
            current != null, { open = true }, { Text(current ?: label, fontWeight = FontWeight.SemiBold) },
            shape = CircleShape,
            colors = FilterChipDefaults.filterChipColors(
                containerColor = Color.Transparent, labelColor = cs.onSurface,
                selectedContainerColor = cs.primary.copy(alpha = .14f), selectedLabelColor = cs.primary,
            ),
            border = FilterChipDefaults.filterChipBorder(true, current != null, borderColor = cs.outlineVariant, selectedBorderColor = cs.primary.copy(.4f)),
        )
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem({ Text("Tất cả") }, { onPick(null); open = false })
            options.forEach { (v, text) -> DropdownMenuItem({ Text(text) }, { onPick(v); open = false }) }
        }
    }
}
