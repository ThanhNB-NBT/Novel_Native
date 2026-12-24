package com.thanhnb.novelnative

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray

/** Lịch sử tìm kiếm (tối đa 10, mới nhất trước), lưu trong SharedPreferences như app Flutter. */
object SearchHistory {
    private const val KEY = "search_history_list"
    private const val MAX = 10

    fun load(): List<String> = runCatching {
        JSONArray(Prefs.sp.getString(KEY, "[]")).let { a -> List(a.length()) { a.getString(it) } }
    }.getOrDefault(emptyList())

    private fun save(l: List<String>): List<String> {
        Prefs.sp.edit().putString(KEY, JSONArray(l).toString()).apply()
        return l
    }

    fun add(term: String): List<String> {
        val t = term.trim()
        if (t.isEmpty()) return load()
        return save((listOf(t) + load().filter { it != t }).take(MAX))
    }

    fun remove(term: String) = save(load() - term)
    fun clear() = save(emptyList())
}

/** Thể loại hay tìm + chữ Hán chìm trên ô (cùng kiểu chữ chìm của đầu trang). */
private val HOT = listOf(
    "Tiên hiệp" to "仙", "Huyền huyễn" to "玄", "Đô thị" to "都", "Kiếm hiệp" to "剑",
    "Xuyên không" to "穿", "Hệ thống" to "系", "Trọng sinh" to "生", "Khoa huyễn" to "科",
)

/** Khi chưa gõ gì: "Tìm kiếm gần đây" (chạm để tìm lại, × để bỏ), lưới thể loại hay tìm, rồi các thể loại còn lại. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchSuggestions(history: List<String>, genres: List<String>, pickGenre: (String) -> Unit, pick: (String) -> Unit, remove: (String) -> Unit, clear: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (history.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.History, null, Modifier.size(18.dp), tint = cs.primary)
                Text("Tìm kiếm gần đây", Modifier.weight(1f).padding(start = 6.dp), style = sectionTitle())
                TextButton(clear) { Text("Xoá tất cả") }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                history.forEach { h ->
                    val shape = RoundedCornerShape(50)
                    Row(
                        Modifier.clip(shape).background(cs.card).clickable { pick(h) }.padding(start = 14.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(h, style = MaterialTheme.typography.labelLarge)
                        IconButton({ remove(h) }, Modifier.size(30.dp)) { Icon(Icons.Rounded.Close, "Bỏ", Modifier.size(14.dp), tint = cs.onSurfaceVariant) }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
        Text("Thể loại hay tìm", style = sectionTitle())
        HOT.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                pair.forEach { (name, han) ->
                    // có trong danh mục thì lọc đúng thể loại; không thì tìm theo chữ như trước
                    val genre = genres.firstOrNull { it.equals(name, ignoreCase = true) }
                    Box(
                        Modifier.weight(1f).height(64.dp).clip(RoundedCornerShape(16.dp)).background(cs.card)
                            .clickable { if (genre != null) pickGenre(genre) else pick(name) },
                    ) {
                        Text(han, Modifier.align(Alignment.CenterEnd).offset(x = 6.dp, y = 6.dp).clearAndSetSemantics {}, color = cs.primary.copy(.16f), fontSize = 58.sp, lineHeight = 58.sp, fontWeight = FontWeight.Bold)
                        Text(name, Modifier.align(Alignment.CenterStart).padding(horizontal = 16.dp), style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
        val rest = genres.filter { g -> HOT.none { it.first.equals(g, ignoreCase = true) } }
        if (rest.isNotEmpty()) {
            Text("Thể loại khác", Modifier.padding(top = 10.dp), style = sectionTitle())
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                rest.forEach { g -> AssistChip({ pickGenre(g) }, { Text(g) }, shape = RoundedCornerShape(50)) }
            }
        }
        Spacer(Modifier.navigationBarsPadding())
    }
}
