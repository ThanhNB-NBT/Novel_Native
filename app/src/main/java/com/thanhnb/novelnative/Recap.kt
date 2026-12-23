package com.thanhnb.novelnative

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject

private fun JSONArray?.objs() = this?.let { a -> List(a.length()) { a.getJSONObject(it) } }.orEmpty()

class ChapterRecap(val index: Int, val summary: String, val people: List<Pair<String, String>>)
class Arc(val from: Int, val to: Int, val name: String, val summary: String)
class CharProfile(val name: String, val role: String, val intro: String, val now: String)
/** [total] = số chương <= upto đã có tóm tắt; [arcs]/[profiles] rỗng khi bản gộp chưa sinh kịp. */
class RecapResult(val recaps: List<ChapterRecap>, val pending: Boolean, val total: Int, val arcs: List<Arc>, val profiles: List<CharProfile>)

/** Một nhân vật gom từ các tóm tắt: lần đầu thấy, số chương có mặt, việc gần nhất (mới trước). */
class Person(val name: String, val first: Int, val count: Int, val recent: List<Pair<Int, String>>)

/** Gom nhân vật từ tóm tắt các chương (chỉ những chương đã có, đều <= chương đang đọc): nhiều chương có mặt lên trước. */
fun peopleOf(recaps: List<ChapterRecap>): List<Person> =
    recaps.flatMap { r -> r.people.map { (ten, viec) -> Triple(ten.trim(), r.index, viec) } }
        .filter { it.first.isNotEmpty() }
        .groupBy { it.first.lowercase() }
        .map { (_, xs) ->
            val sorted = xs.sortedByDescending { it.second }
            Person(sorted.first().first, xs.minOf { it.second }, xs.map { it.second }.distinct().size, sorted.take(3).map { it.second to it.third })
        }
        .sortedWith(compareByDescending<Person> { it.count }.thenBy { it.first })

/** Một thẻ ở tab Nhân vật: hồ sơ từ bản gộp (nếu có) + dòng thời gian gom từ tóm tắt từng chương. */
class CharCard(val name: String, val profile: CharProfile?, val person: Person?)

/** Hồ sơ theo thứ tự quan trọng của bản gộp trước, rồi tới người chỉ thấy trong tóm tắt chương. */
fun cardsOf(profiles: List<CharProfile>, people: List<Person>): List<CharCard> {
    val byName = people.associateBy { it.name.lowercase() }
    val named = profiles.map { CharCard(it.name, it, byName[it.name.lowercase()]) }
    val taken = named.map { it.name.lowercase() }.toSet()
    return named + people.filter { it.name.lowercase() !in taken }.map { CharCard(it.name, null, it) }
}

/** Edge Function tom-tat: tóm tắt các chương <= [upto] + bản gộp (giai đoạn, hồ sơ nhân vật). */
suspend fun Api.recap(novelId: Int, upto: Int): RecapResult {
    val r = JSONObject(raw("POST", "functions/v1/tom-tat", JSONObject(mapOf("novel_id" to novelId, "upto" to upto))))
    val list = r.optJSONArray("recaps").objs().map { o ->
        ChapterRecap(
            o.optInt("chapter_index"), o.optString("summary"),
            o.optJSONArray("characters").objs().map { it.optString("ten") to it.optString("viec") },
        )
    }
    val d = r.optJSONObject("digest")
    return RecapResult(
        list, r.optBoolean("pending"), r.optInt("tong", list.size),
        d?.optJSONArray("arcs").objs().map { Arc(it.optInt("tu"), it.optInt("den"), it.optString("ten"), it.optString("tom_tat")) },
        d?.optJSONArray("people").objs().map { CharProfile(it.optString("ten"), it.optString("vai"), it.optString("gioi_thieu"), it.optString("hien_tai")) },
    )
}

@Composable
private fun Eyebrow(text: String) = Text(
    text.uppercase(), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelSmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.4.sp,
)

private fun initials(name: String) = name.split(' ').filter { it.isNotBlank() }.let { w ->
    (if (w.size >= 2) "${w[w.size - 2].first()}${w.last().first()}" else w.firstOrNull()?.take(1).orEmpty()).uppercase()
}

/**
 * "Chuyện tới đâu rồi": chỉ từ các chương ĐÃ đọc xong (tới chương [upto]) — server cũng chỉ đọc các chương đó.
 * Diễn biến: vừa xảy ra → tóm lược theo giai đoạn → từng chương (thu gọn). Nhân vật: hồ sơ, chạm để xem dòng thời gian.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecapSheet(novelId: Int, upto: Int, close: () -> Unit) {
    val l = load("recap", novelId, upto) { Api.recap(novelId, upto) }
    var tab by remember { mutableIntStateOf(0) }
    var open by remember { mutableStateOf<String?>(null) }
    var openCh by remember { mutableStateOf<Int?>(null) }
    var allCh by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    val body = MaterialTheme.typography.bodyMedium
    ModalBottomSheet(close, containerColor = cs.raised) {
        Column(Modifier.fillMaxWidth().heightIn(min = 320.dp)) {
            Text("Chuyện tới đâu rồi", Modifier.padding(20.dp, 0.dp, 20.dp, 2.dp), style = MaterialTheme.typography.titleLarge, fontFamily = Jakarta, fontWeight = FontWeight.Bold)
            Text("Tới hết chương $upto · không lộ phần sau", Modifier.padding(horizontal = 20.dp), style = body, color = cs.onSurfaceVariant)
            Loaded(l, loading = { Box(Modifier.fillMaxWidth().height(240.dp), Alignment.Center) { CenterSpinner() } }) { res ->
                if (res.recaps.isEmpty()) return@Loaded Empty(if (res.pending) "Đang bận, thử lại sau ít phút" else "Chưa có chương nào để tóm tắt")
                val cards = remember(res) { cardsOf(res.profiles, peopleOf(res.recaps)) }
                val latest = res.recaps.first()
                val rest = res.recaps.drop(1)
                PrimaryTabRow(tab, containerColor = cs.raised, modifier = Modifier.padding(top = 8.dp)) {
                    Tab(tab == 0, { tab = 0 }, text = { Text("Diễn biến") }, unselectedContentColor = cs.onSurfaceVariant)
                    Tab(tab == 1, { tab = 1 }, text = { Text("Nhân vật") }, unselectedContentColor = cs.onSurfaceVariant)
                }
                LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(20.dp, 14.dp, 20.dp, 32.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (res.total < upto || res.pending) item {
                        Text(
                            if (res.total < upto) "Mới tóm được ${res.total}/$upto chương. Phần còn lại sẽ có dần ở lần mở sau." else "Một phần chưa kịp tóm, mở lại sau để xem đủ.",
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(cs.onSurface.copy(.05f)).padding(12.dp, 8.dp),
                            style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant,
                        )
                    }
                    if (tab == 0) {
                        item {
                            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(cs.primary.copy(.1f)).padding(14.dp, 12.dp)) {
                                Text(if (latest.index == upto) "Vừa xảy ra · chương ${latest.index}" else "Gần nhất có tóm tắt · chương ${latest.index}", style = MaterialTheme.typography.labelMedium, color = cs.primary, fontWeight = FontWeight.Bold)
                                Text(latest.summary, style = body)
                            }
                        }
                        if (res.arcs.isNotEmpty()) {
                            item { Eyebrow("Tóm lược từ đầu") }
                            items(res.arcs, key = { "arc${it.from}" }) { a ->
                                Column {
                                    Text("ch. ${a.from}–${a.to}", style = monoStyle(12, cs.primary))
                                    Text(a.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    Text(a.summary, style = body, color = cs.onSurfaceVariant)
                                }
                            }
                        }
                        if (rest.isNotEmpty()) {
                            item { Eyebrow("Từng chương") }
                            items(if (allCh) rest else rest.take(2), key = { it.index }) { r ->
                                val on = openCh == r.index
                                Column(Modifier.fillMaxWidth().clickable { openCh = if (on) null else r.index }.heightIn(min = 48.dp).padding(vertical = 10.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text("Chương ${r.index}", style = monoStyle(12, cs.primary), modifier = Modifier.width(84.dp))
                                        Text(r.summary, Modifier.weight(1f), style = body, maxLines = if (on) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                HorizontalDivider(color = cs.outlineVariant)
                            }
                            if (rest.size > 2) item {
                                Row(Modifier.fillMaxWidth().clickable { allCh = !allCh }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(if (allCh) "Thu gọn" else "Xem cả ${rest.size} chương", Modifier.weight(1f), style = body, color = cs.primary)
                                    Icon(if (allCh) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, null, tint = cs.primary)
                                }
                            }
                        }
                    } else items(cards, key = { it.name.lowercase() }) { c -> CharacterCard(c, open == c.name) { open = if (open == c.name) null else c.name } }
                }
            }
        }
    }
}

@Composable
private fun CharacterCard(c: CharCard, open: Boolean, toggle: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val p = c.profile
    val main = p?.role?.contains("chính", ignoreCase = true) == true
    val role = listOfNotNull(p?.role?.takeIf { it.isNotBlank() }, c.person?.let { "gặp từ ch.${it.first}" }).joinToString(" · ")
    PaperCard(Modifier.fillMaxWidth(), onClick = toggle) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(if (main) cs.primary.copy(.12f) else cs.onSurface.copy(.06f)), Alignment.Center) {
                    Text(initials(c.name), fontWeight = FontWeight.Bold, color = if (main) cs.primary else cs.onSurfaceVariant)
                }
                Column(Modifier.weight(1f)) {
                    Text(c.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    if (role.isNotEmpty()) Text(role, style = MaterialTheme.typography.labelMedium, color = if (main) cs.primary else cs.onSurfaceVariant, fontWeight = if (main) FontWeight.Bold else null)
                }
                Icon(if (open) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, if (open) "Thu gọn" else "Mở", tint = cs.onSurfaceVariant)
            }
            p?.intro?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            // chưa có hồ sơ (bản gộp chưa sinh): luôn hiện việc gần nhất để thẻ không trống
            if (p == null) c.person?.recent?.firstOrNull()?.let { (i, viec) -> Text("ch.$i · $viec", style = MaterialTheme.typography.bodyMedium) }
            if (open) {
                p?.now?.takeIf { it.isNotBlank() }?.let {
                    Text(buildAnnotatedString { withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("Hiện tại") }; append(" · $it") }, style = MaterialTheme.typography.bodyMedium)
                }
                c.person?.recent?.let { tl ->
                    HorizontalDivider(color = cs.outlineVariant)
                    tl.forEach { (i, viec) ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("ch.$i", style = monoStyle(12))
                            Text(viec, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }
}
