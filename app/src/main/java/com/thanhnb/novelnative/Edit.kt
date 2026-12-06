package com.thanhnb.novelnative

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Sửa bản dịch: nhấn giữ một từ khi đọc → sheet có đoạn đó, từ dưới ngón tay đã được chọn.
 * Chạm từ khác để nới vùng chọn tới từ đó, giữ một từ để chọn lại; ＋/－ nới/bớt từng từ ở hai đầu.
 * "Thay" đổi MỌI chỗ từ đó đứng riêng trong chương (edit_chapter_vi không kèm đoạn); bật "Áp cả truyện" thì
 * còn lưu cặp sai→đúng vào thuật ngữ + xếp job vá các chương đã dịch. [chapter] = tiêu đề + các đoạn (để đếm trước).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditSheet(novelId: Int, index: Int, para: String, chapter: List<String>, zh: String?, hit: Int = -1, onDone: (String) -> Unit, onReport: (String, String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    var sel by remember { mutableStateOf((if (hit >= 0) WordBounds.selectAt(para, hit) else null) ?: (0 to 0)) }
    var wholePara by remember { mutableStateOf(false) }
    var tf by remember { mutableStateOf(TextFieldValue(para)) }
    var correct by remember { mutableStateOf("") }
    var applyAll by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var ai by remember { mutableStateOf<Suggest?>(null) }
    var aiBusy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    val wrong = para.substring(sel.first, sel.second).trim()
    val fixed = correct.trim()
    val n = remember(wrong) { if (wrong.isEmpty()) 0 else chapter.sumOf { WordBounds.count(it, wrong) } }
    val allOk = wrong.length >= 2 // một ký tự thay cả truyện thì trúng lung tung
    val wordOk = n > 0 && fixed.isNotEmpty() && fixed != wrong
    val span = remember(wrong, zh) { if (zh != null && wrong.isNotEmpty()) HanViet.zhSpanFor(wrong, zh) else null }
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    // gợi ý bản đúng từ thuật ngữ truyện — chỉ khi vùng chọn trông như tên riêng, tránh lôi cả rổ thuật ngữ ra
    val terms by produceState(emptyList<Term>(), novelId) { value = runCatching { Api.terms(novelId) }.getOrDefault(emptyList()) }
    val termHits = remember(wrong, terms) {
        if (wrong.isEmpty() || !looksLikeName(wrong)) emptyList() else {
            val low = wrong.lowercase()
            fun hit(x: String?) = !x.isNullOrBlank() && x.lowercase().let { it.contains(low) || low.contains(it) }
            terms.filter { it.approved && it.correct.isNotBlank() && it.correct != wrong && (hit(it.correct) || hit(it.wrong) || (!it.zh.isNullOrBlank() && wrong.contains(it.zh))) }
                .map { it.correct }.distinct().take(6)
        }
    }

    fun setSel(a: Int, b: Int) { if (a to b != sel) { sel = a to b; correct = ""; ai = null } }
    fun run(job: suspend () -> String) {
        if (Session.user == null) { err = "Đăng nhập để sửa bản dịch"; return }
        busy = true
        err = null
        scope.launch {
            try {
                onDone(job())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                err = "Chưa lưu được: ${friendly(e)}" // giữ nguyên sheet để không mất bản đang gõ
            } finally {
                busy = false
            }
        }
    }

    // cao cố định: dòng Hán-Việt/AI hiện ẩn theo vùng chọn không làm sheet trồi sụt, chữ không chạy khỏi dưới ngón tay
    Column(
        Modifier.fillMaxHeight(0.9f).verticalScroll(rememberScrollState()).imePadding().padding(20.dp, 0.dp, 20.dp, 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (wholePara) "Sửa cả đoạn" else "Sửa từ", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton({ wholePara = !wholePara; err = null }) { Text(if (wholePara) "Sửa từ" else "Sửa cả đoạn") }
        }
        if (wholePara) {
            OutlinedTextField(tf, { tf = it }, Modifier.fillMaxWidth(), minLines = 4, maxLines = 10)
            err?.let { Text(it, color = cs.error, style = MaterialTheme.typography.labelMedium) }
            Button(
                { run { Api.editPara(novelId, index, para, tf.text.trim()); "Đã sửa đoạn" } },
                Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = tf.text != para && tf.text.isNotBlank() && !busy,
            ) { Text("Lưu cả đoạn") }
            return@Column
        }

        // Đoạn văn chạm được: vùng chọn tô màu nhấn
        var lay by remember { mutableStateOf<TextLayoutResult?>(null) }
        Text(
            buildAnnotatedString {
                append(para)
                if (sel.second > sel.first) addStyle(SpanStyle(background = cs.primary.copy(alpha = 0.2f), color = cs.primary, fontWeight = FontWeight.SemiBold), sel.first, sel.second)
            },
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(cs.surfaceContainerHighest.copy(alpha = 0.6f)).padding(14.dp, 12.dp)
                .pointerInput(para) {
                    fun word(o: androidx.compose.ui.geometry.Offset): Pair<Int, Int>? {
                        val off = lay?.getOffsetForPosition(o) ?: return null
                        val a = WordBounds.wordLeft(para, off)
                        val b = WordBounds.wordRight(para, off)
                        return if (b > a) a to b else null
                    }
                    detectTapGestures(
                        onTap = { o ->
                            val (a, b) = word(o) ?: return@detectTapGestures
                            val (s0, e0) = sel
                            when {
                                e0 <= s0 -> WordBounds.nameRun(para, a, b).let { setSel(it.first, it.second) }
                                a >= s0 && b <= e0 -> setSel(a, b) // chạm trong vùng → chỉ giữ từ đó
                                else -> setSel(minOf(a, s0), maxOf(b, e0)) // chạm ngoài → nới tới từ đó
                            }
                        },
                        onLongPress = { o -> word(o)?.let { haptic.performHapticFeedback(HapticFeedbackType.LongPress); setSel(it.first, it.second) } },
                    )
                },
            style = MaterialTheme.typography.bodyLarge.copy(fontSize = 17.sp, lineHeight = 28.sp), onTextLayout = { lay = it },
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Nudge("＋", "Thêm từ bên trái", sel.second > sel.first) { setSel(WordBounds.extendLeft(para, sel.first), sel.second) }
            Nudge("－", "Bớt từ bên trái", sel.second > sel.first) { setSel(WordBounds.shrinkLeft(para, sel.first, sel.second), sel.second) }
            Text(
                if (wrong.isEmpty()) "Chạm một từ để chọn" else "Chạm từ khác để nới · giữ để chọn lại",
                Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 2,
            )
            Nudge("－", "Bớt từ bên phải", sel.second > sel.first) { setSel(sel.first, WordBounds.shrinkRight(para, sel.first, sel.second)) }
            Nudge("＋", "Thêm từ bên phải", sel.second > sel.first) { setSel(sel.first, WordBounds.extendRight(para, sel.second)) }
        }

        if (wrong.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    wrong, Modifier.widthIn(max = 150.dp).clip(RoundedCornerShape(10.dp)).background(cs.error.copy(alpha = 0.08f)).padding(12.dp, 10.dp),
                    color = cs.error, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, Modifier.padding(horizontal = 8.dp).size(18.dp), tint = cs.onSurfaceVariant)
                OutlinedTextField(correct, { correct = it }, Modifier.weight(1.4f), singleLine = true, placeholder = { Text("Bản đúng") }, shape = RoundedCornerShape(10.dp))
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip("Hoa Từng Chữ") { correct = titleCase(correct.ifEmpty { wrong }) }
                Chip("Hoa chữ đầu") { correct = correct.ifEmpty { wrong }.let { it.take(1).uppercase() + it.drop(1).lowercase() } }
                Chip("thường") { correct = correct.ifEmpty { wrong }.lowercase() }
                if (zh != null) Chip("Google Dịch") {
                    val q = java.net.URLEncoder.encode(span ?: zh, "UTF-8") // có chữ Hán gốc của từ bôi thì tra từ đó, không thì cả câu
                    uri.openUri("https://translate.google.com/?sl=zh-CN&tl=vi&op=translate&text=$q")
                }
                if (zh != null) Chip("Gợi ý AI", true) {
                    aiBusy = true
                    ai = null
                    scope.launch {
                        ai = runCatching { Api.suggest(zh, para, wrong) }.getOrElse { Suggest(wrong, false, emptyList()) }
                        aiBusy = false
                    }
                }
            }
            // Chữ Hán gốc của từ đang chọn (nếu là âm Hán-Việt) + các cách đọc để chạm điền nhanh
            if (span != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("$span →", Modifier.align(Alignment.CenterVertically), style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                HanViet.candidates(span).forEach { c -> Chip(c) { correct = c } }
            }
            if (termHits.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Thuật ngữ →", Modifier.align(Alignment.CenterVertically), style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                termHits.forEach { c -> Chip(c) { correct = c } }
            }
            if (aiBusy) Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text("  AI đang đọc câu gốc…", style = MaterialTheme.typography.labelMedium)
            }
            ai?.let { r ->
                Text(
                    when {
                        r.items.isEmpty() && !r.dung -> "AI không đưa ra được cách dịch khác"
                        r.dung -> "AI: “${r.thay}” đã dịch đúng" + if (r.items.isEmpty()) "" else " — cách nói tương đương:"
                        else -> "AI gợi ý thay “${r.thay}”:"
                    },
                    style = MaterialTheme.typography.labelMedium, color = if (r.dung) cs.primary else cs.onSurfaceVariant,
                )
                r.items.forEach { (vi, y) ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { correct = vi }.padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(16.dp), tint = cs.primary)
                        Text(if (y.isBlank()) vi else "$vi · $y", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }

            // Phạm vi áp + xem trước số chỗ sẽ đổi
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).border(1.dp, cs.outlineVariant, RoundedCornerShape(12.dp))
                    .clickable(enabled = allOk) { applyAll = !applyAll }.padding(14.dp, 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Áp cả truyện", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (!allOk) "Từ quá ngắn — chỉ thay trong chương này" else "Lưu vào thuật ngữ, vá các chương đã dịch và dịch đúng ở chương sau",
                        style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant,
                    )
                }
                Switch(applyAll && allOk, { applyAll = it }, enabled = allOk)
            }
            Text(
                when {
                    n == 0 -> "Không tìm thấy “$wrong” đứng riêng trong chương"
                    applyAll && allOk -> "Đổi $n chỗ trong chương này + mọi chương khác có “$wrong”"
                    else -> "Đổi $n chỗ trong chương này"
                },
                style = MaterialTheme.typography.labelMedium, color = if (n == 0) cs.error else cs.onSurfaceVariant,
            )
        }
        err?.let { Text(it, color = cs.error, style = MaterialTheme.typography.labelMedium) }
        Button(
            {
                val w = wrong
                val all = applyAll && allOk
                val cnt = n
                run {
                    Api.editWord(novelId, index, w, fixed, "")
                    if (all) {
                        Api.learnTerm(novelId, w, fixed, span)
                        Api.requestPatch(novelId)
                    }
                    if (all) "Đã thay $cnt chỗ · đang áp cả truyện ở chế độ nền" else "Đã thay $cnt chỗ trong chương"
                }
            },
            Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = wordOk && !busy,
        ) {
            if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = cs.onPrimary)
            else Text(if (n > 0) "Thay $n chỗ" else "Thay")
        }
        TextButton({ onReport(wrong, para) }, Modifier.fillMaxWidth()) { Text("Báo lỗi, không sửa chương") }
    }
}

/** Nút tròn nhỏ ＋/－ để nới/bớt vùng chọn từng từ. */
@Composable
private fun Nudge(label: String, desc: String, enabled: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Box(
        Modifier.size(40.dp).clip(RoundedCornerShape(50)).border(1.dp, cs.outlineVariant, RoundedCornerShape(50))
            .clickable(enabled = enabled, onClickLabel = desc, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = if (enabled) cs.primary else cs.outline, fontSize = 18.sp) }
}

@Composable
private fun Chip(label: String, ai: Boolean = false, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(17.dp)
    Row(
        Modifier.height(34.dp).clip(shape).border(1.dp, if (ai) cs.primary.copy(alpha = 0.6f) else cs.outlineVariant, shape)
            .clickable(onClick = onClick).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (ai) Icon(Icons.Rounded.AutoAwesome, null, Modifier.padding(end = 6.dp).size(15.dp), tint = cs.primary)
        Text(label, style = MaterialTheme.typography.labelMedium, color = if (ai) cs.primary else cs.onSurfaceVariant)
    }
}

private fun titleCase(s: String) = s.split(' ').joinToString(" ") { w -> w.take(1).uppercase() + w.drop(1).lowercase() }

private val Spaces = Regex("\\s+")

/** Mọi từ viết hoa chữ đầu → trông như tên riêng. */
private fun looksLikeName(s: String): Boolean {
    val ws = s.split(Spaces).filter { it.isNotEmpty() }
    return ws.isNotEmpty() && ws.all { it[0].isUpperCase() }
}
