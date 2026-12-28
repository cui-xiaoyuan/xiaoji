package com.incxy.xiaoji.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.incxy.xiaoji.*

@Composable
internal fun AssistantScreen(
    snapshot: AssistantSnapshot, book: Notebook, hasMic: Boolean,
    onMic: () -> Unit, onWrite: () -> Unit, onSettings: () -> Unit, onHistory: () -> Unit,
    quiet: Boolean = false, onRecall: () -> Unit = {},
    task: TaskSession? = null, onTask: () -> Unit = {},
    reminders: ReminderState = ReminderState(), onReminders: () -> Unit = {}, onWakeHistory: () -> Unit = {},
    onInsights: () -> Unit = {}
) {
    val phase = snapshot.phase
    val idle = phase == Phase.IDLE
    val answering = phase == Phase.SPEAKING || phase == Phase.THINKING
    val scroll = rememberScrollState()
    LaunchedEffect(snapshot.wakeAt) { if (snapshot.wakeAt != 0L) scroll.scrollTo(0) }
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Water(Modifier.fillMaxSize())
        val spacious = maxHeight >= 770.dp
        Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing).widthIn(max = 520.dp)
            .fillMaxWidth().verticalScroll(scroll).padding(horizontal = 21.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("小记", fontWeight = FontWeight.Bold, fontSize = 26.sp, letterSpacing = 1.sp)
                Spacer(Modifier.width(12.dp))
                val status = when (phase) {
                    Phase.OFF -> "已暂停"
                    Phase.LOADING -> "启动中"
                    Phase.IDLE -> "待命中"
                    Phase.LISTENING -> "聆听中"
                    Phase.THINKING -> "处理中"
                    Phase.SPEAKING -> "回应中"
                    Phase.ERROR -> "需检查"
                }
                Box(Modifier.size(7.dp).background(when (phase) {
                    Phase.OFF -> XiaojiColors.Sub
                    Phase.ERROR -> XiaojiColors.Error
                    else -> Color(0xFF159B78)
                }, CircleShape))
                Text(if (quiet) "$status · 安静中" else status, Modifier.padding(start = 6.dp), color = XiaojiColors.Sub, fontSize = 13.sp)
                Spacer(Modifier.weight(1f))
                RoundButton(Glyph.Search, "查记忆", action = onRecall)
                Spacer(Modifier.width(8.dp))
                RoundButton(Glyph.Settings, "设置", action = onSettings)
            }
            val result = snapshot.reply.isNotBlank() || snapshot.userText.isNotBlank() || phase == Phase.ERROR
            Spacer(Modifier.height(if (spacious && !result) 39.dp else 14.dp))
            val title = when {
                !hasMic -> "打开麦克风"
                phase == Phase.OFF -> "语音已暂停"
                phase == Phase.LOADING -> "正在准备"
                phase == Phase.ERROR -> "语音启动失败"
                snapshot.continuing -> "可以直接追问"
                phase == Phase.LISTENING -> "我在听"
                snapshot.recordId != null -> if (snapshot.recordId in book.pendingIds) "已暂存到手机" else "已记好"
                phase == Phase.THINKING -> snapshot.hint.trimEnd('…')
                phase == Phase.SPEAKING -> if (snapshot.hint == "没听清") "没听清" else "正在回答"
                snapshot.reply.isNotBlank() -> "刚才的回复"
                else -> "叫我「大肥鱼」"
            }
            Text(title, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                fontSize = 32.sp, lineHeight = 42.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            Spacer(Modifier.height(7.dp))
            val detail = when {
                !hasMic -> "授权后就能说话，也可以先打字记录"
                phase == Phase.ERROR -> snapshot.error.orEmpty()
                phase == Phase.OFF -> "随时可以打字记一笔"
                phase == Phase.LOADING -> "正在加载本地语音模型"
                snapshot.userText.isNotBlank() -> snapshot.userText
                phase == Phase.LISTENING -> "直接说吧，说完停顿一下"
                snapshot.reply.isNotBlank() -> "说「大肥鱼」继续"
                quiet -> "只显示文字，仍可正常记录"
                else -> "停一下等我回应，或直接说下去"
            }
            Text(detail, color = XiaojiColors.Sub, fontSize = if (result) 18.sp else 16.sp,
                lineHeight = 26.sp, textAlign = TextAlign.Center)
            if (snapshot.reply.isNotBlank() && snapshot.reply != snapshot.userText) {
                Spacer(Modifier.height(16.dp))
                Text(snapshot.reply, Modifier.fillMaxWidth().glass().padding(20.dp),
                    fontSize = 21.sp, lineHeight = 32.sp, maxLines=if (answering) 4 else Int.MAX_VALUE, overflow=TextOverflow.Ellipsis)
                if (!answering && snapshot.source.isNotBlank()) Text("来源 · "+snapshot.source,
                    Modifier.padding(top=10.dp),fontSize=13.sp,color=XiaojiColors.Teal)
            }
            BlueWhale(phase, snapshot.level, Modifier.padding(top = if (spacious) 14.dp else 4.dp)
                .width(if (result) 158.dp else if (spacious) 288.dp else 230.dp))
            Spacer(Modifier.height(if (spacious) 23.dp else 12.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp)) {
                val action = when {
                    !hasMic -> "去授权"
                    phase == Phase.OFF -> "启动语音"
                    phase == Phase.ERROR -> "检查设置"
                    answering -> "停止回答"
                    idle -> "点击说话"
                    else -> "请稍候"
                }
                if (phase == Phase.LISTENING && hasMic) ListeningMeter(snapshot.level)
                else GlassButton(action, if (phase == Phase.ERROR) onSettings else onMic, primary = true,
                    enabled = answering || idle || !hasMic || phase == Phase.OFF || phase == Phase.ERROR,
                    icon = Glyph.Voice, large = true)
                RoundButton(Glyph.Write,"打字记录",62,onWrite)
            }
            Spacer(Modifier.height(if (spacious) 40.dp else 23.dp))
            ReminderShortcut(reminders, onReminders)
            Spacer(Modifier.height(10.dp))
            TaskShortcut(task, onTask)
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth().glass(24).clickable(onClick=onInsights).padding(horizontal=20.dp,vertical=14.dp),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                Text("分析与画像",fontSize=18.sp,fontWeight=FontWeight.SemiBold)
                Text("日报 · 周报 · 月报",Modifier.weight(1f),fontSize=14.sp,color=XiaojiColors.Sub)
                Symbol(Glyph.Arrow,XiaojiColors.Teal,16)
            }
            Spacer(Modifier.height(12.dp))
            Recent(book, onHistory, onWrite, onWakeHistory)
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun Recent(book: Notebook, onHistory: () -> Unit, onWrite: () -> Unit, onWakeHistory: () -> Unit) {
    var selected by remember { mutableStateOf<String?>(null) }
    val today = remember(book.entries) { RecordStore.formatTime(System.currentTimeMillis()).take(10) }
    selected?.let { id ->
        book.entries.find { it.id == id }?.let { item ->
            AlertDialog(onDismissRequest = { selected = null },
                title = { Text(item.timeText, fontSize = 18.sp) },
                text = {
                    SelectionContainer {
                        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (id in book.pendingIds) PendingLabel()
                            Text(item.content,fontSize = 19.sp,lineHeight = 29.sp,color = XiaojiColors.Text)
                            if (item.raw.isNotBlank() && item.raw != item.content) Text("原文  ${item.raw}")
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { selected = null }) { Text("关闭") } }
            )
        }
    }
    Column(Modifier.fillMaxWidth().glass(30).padding(horizontal = 20.dp, vertical = 10.dp)) {
        Row(Modifier.fillMaxWidth().clickable(onClick = onHistory).heightIn(min = 52.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("最近记录", fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            TextButton(onClick=onWakeHistory) { Text("唤醒历史",color=XiaojiColors.Teal) }
            Text("全部", fontSize = 14.sp, color = XiaojiColors.Teal)
            Symbol(Glyph.Arrow, XiaojiColors.Teal, 16)
        }
        if (book.entries.isEmpty()) {
            Column(Modifier.fillMaxWidth().clickable(onClick = onWrite).padding(vertical = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text("还没有可显示的记录", color = XiaojiColors.Sub)
                Text("写下第一条", Modifier.padding(top = 10.dp), color = XiaojiColors.Teal)
            }
        }
        for (record in book.entries.takeLast(3).asReversed()) {
            HorizontalDivider(color = Color(0x1434645A))
            Row(Modifier.fillMaxWidth().clickable { selected = record.id }.heightIn(min = 57.dp)
                .padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                val time = when {
                    record.timestamp <= 0 -> "未知"
                    record.timeText.startsWith(today) -> record.timeText.takeLast(5)
                    else -> record.timeText.substring(5,10).replace('-', '/')
                }
                Text(time, Modifier.width(56.dp), color = XiaojiColors.Sub, fontSize = 14.sp)
                Text(record.content, Modifier.weight(1f), fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (record.id in book.pendingIds) PendingLabel()
            }
        }
    }
}

@Composable
internal fun PendingLabel() {
    Text("待同步", Modifier.padding(start = 6.dp).background(Color(0xFFFFEBD2), CircleShape)
        .padding(horizontal = 9.dp, vertical = 4.dp), fontSize = 12.sp, color = Color(0xFF87410C))
}

@Composable
private fun ListeningMeter(level: Float) {
    val amplitude by animateFloatAsState(level.coerceIn(0f,1f), label = "收音强度")
    Row(Modifier.width(163.dp).height(62.dp).glass(40, primary = true)
        .semantics { contentDescription = "正在收音" },
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically) {
        for (weight in listOf(4,9,15,7,21,13,28,16,8,22,14,8,4)) {
            Box(Modifier.width(4.dp).height((4 + weight * (.24f + amplitude)).dp)
                .background(Color.White, CircleShape))
        }
    }
}
