package com.incxy.xiaoji.ui

import android.widget.Toast
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.compose.ui.window.DialogProperties
import com.incxy.xiaoji.*
import kotlinx.coroutines.*

@Composable
private fun <T> Selector(value: T, options: List<T>, label: (T) -> String, modifier: Modifier, select: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(Modifier.fillMaxWidth().background(Color(0xBFFFFFFF), RoundedCornerShape(15.dp))
            .clickable { expanded = true }.heightIn(min = 46.dp).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(label(value), Modifier.weight(1f), color = XiaojiColors.Teal, fontSize = 15.sp)
            Text("▾", color = XiaojiColors.Sub)
        }
        DropdownMenu(expanded, { expanded = false }, modifier = Modifier.heightIn(max = 330.dp)) {
            options.forEach { item ->
                DropdownMenuItem({ Text(label(item), color = if (item == value) XiaojiColors.Teal else XiaojiColors.Text) },
                    { select(item); expanded = false })
            }
        }
    }
}

@Composable
internal fun CategoryFilters(category: MemoryCategory?, state: MemoryState?, count: Int,
                             onCategory: (MemoryCategory?) -> Unit, onState: (MemoryState?) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Selector(category, listOf(null) + MemoryCategory.entries, { it?.label ?: "全部主题" }, Modifier.weight(1f), onCategory)
        Selector(state, listOf(null) + MemoryState.entries, { it?.label ?: "全部状态" }, Modifier.weight(1f), onState)
        Text("${count}条", fontSize = 13.sp, color = XiaojiColors.Sub)
    }
}

@Composable
internal fun TagDetails(record: VoiceRecord, note: TaggedNote, store: RecordStore, open: Boolean = false) {
    if (note.tags.isEmpty()) return
    val context = LocalContext.current
    val settings = remember { Settings(context) }
    val scope = rememberCoroutineScope()
    var expanded by remember(record.id) { mutableStateOf(open) }
    var edit by remember(record, note) { mutableStateOf<Int?>(null) }
    var confirm by remember(record) { mutableStateOf(false) }
    var busy by remember(record) { mutableStateOf(false) }
    fun inform(message: String) = Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    Row(Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(note.labels, Modifier.weight(1f), fontWeight = FontWeight.Medium, fontSize = 14.sp, color = XiaojiColors.Teal)
        Text(if (expanded) "收起 ▴" else "${note.tags.size} 段 ▾", color = XiaojiColors.Sub, fontSize = 13.sp)
    }
    if (!expanded) return
    val editable = store.configured && record.version > 0
    Column(Modifier.padding(top = 8.dp).fillMaxWidth().background(Color(0x80FFFFFF), RoundedCornerShape(16.dp))
        .padding(12.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Text(note.source.label + if (editable) " · 点原话可校正" else " · 仅本机", color = XiaojiColors.Sub, fontSize = 13.sp)
        note.tags.forEachIndexed { index, tag ->
            if (index > 0) HorizontalDivider(color = Color(0x1834645A))
            Column(Modifier.fillMaxWidth().clickable(enabled = editable && !busy) { edit = index }) {
                Text(tag.category.label + "  ·  " + tag.state.label, fontSize = 14.sp,
                    fontWeight = FontWeight.Medium, color = when (tag.state) {
                        MemoryState.Plan, MemoryState.Unclear -> Color(0xFF89522A)
                        else -> XiaojiColors.Teal
                    })
                Text(tag.quote(record.content), fontSize = 16.sp, lineHeight = 23.sp)
            }
        }
        if (editable && note.source == TagSource.Local && settings.aiCategories && MemoryTags.canSend(record.content)) {
            TextButton(onClick = { confirm = true }, enabled = !busy) {
                Text(if (busy) "正在分类…" else "用 AI 分析这一条")
            }
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("分析这条笔记？") },
        text = { Text("将当前正文发送给设置中的 AI 服务，可能计费。只更新记忆库中的分类，不更改原文。") },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } },
        confirmButton = { TextButton(onClick = {
            confirm = false
            if (settings.apiKey.isBlank()) inform("请先在设置中配置 AI 密钥")
            else {
                busy = true
                scope.launch {
                    val ok = withContext(Dispatchers.IO) { runCatching { store.classifySaved(record, settings) }.getOrDefault(false) }
                    busy = false
                    inform(if (ok) "分类已更新" else "未采用 AI 结果，保留本机分类")
                }
            }
        }) { Text("确认分析") } })
    edit?.let { index ->
        val tag = note.tags[index]
        var category by remember { mutableStateOf(tag.category) }
        var state by remember { mutableStateOf(tag.state) }
        AlertDialog(onDismissRequest = { edit = null }, title = { Text("校正分类") },
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(tag.quote(record.content).take(280))
                    Selector(category, MemoryCategory.entries, { it.label }, Modifier.fillMaxWidth()) { category = it }
                    Selector(state, MemoryState.entries, { it.label }, Modifier.fillMaxWidth()) { state = it }
                    Text("只校正这段的主题和状态。编辑正文后会重新分类。", color = XiaojiColors.Sub)
                }
            },
            dismissButton = { TextButton(onClick = { edit = null }) { Text("取消") } },
            confirmButton = { TextButton(onClick = {
                val tags = note.tags.toMutableList()
                tags[index] = tag.copy(category = category, state = state)
                edit = null
                busy = true
                scope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        runCatching { store.saveTags(record, TaggedNote(tags, TagSource.User)) }.getOrDefault(false)
                    }
                    busy = false
                    inform(if (ok) "已校正" else "未保存，请核对最新版本和记忆库连接")
                }
            }) { Text("保存校正") } })
    }
}
