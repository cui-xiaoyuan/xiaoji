package com.incxy.xiaoji.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.incxy.xiaoji.*
import kotlinx.coroutines.*

@Composable
internal fun TaskShortcut(task: TaskSession?, open: () -> Unit) {
    Row(Modifier.fillMaxWidth().glass(24).clickable(onClick=open).padding(horizontal=20.dp,vertical=15.dp),
        verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(9.dp).background(if (task == null) XiaojiColors.Teal else Color(0xff159b78),CircleShape))
        Text(task?.kind?.title ?: "连续任务",fontSize=18.sp,fontWeight=FontWeight.SemiBold)
        Text(if (task == null) "训练 · 购物 · 日记" else "查看进度",Modifier.weight(1f),
            fontSize=14.sp,color=XiaojiColors.Sub)
        Symbol(Glyph.Arrow,XiaojiColors.Teal,16)
    }
}

@Composable
internal fun TaskPanel(store: RecordStore, task: TaskSession?, home: () -> Unit) {
    val scope = rememberCoroutineScope()
    val settings = Settings(LocalContext.current)
    val focus = LocalFocusManager.current
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var draft by remember(task?.id) { mutableStateOf("") }
    var confirm by remember(task?.id,task?.version) { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val window = (LocalContext.current as? android.app.Activity)?.window
    DisposableEffect(window) {
        val secure = android.view.WindowManager.LayoutParams.FLAG_SECURE
        val protected = window?.attributes?.flags?.and(secure) == secure
        window?.addFlags(secure)
        onDispose { if (!protected) window?.clearFlags(secure) }
    }
    LaunchedEffect(task) {
        do {
            now = System.currentTimeMillis()
            delay(15_000)
        } while (task != null && !task.stopped(now))
    }
    fun send(text: String, typed: Boolean = false) {
        if (busy) return
        if (typed && task?.kind == TaskKind.Workout && !Workout.matches(text)) {
            status = "请填写训练动作或组数，例如坐姿推胸十二次。"
            return
        }
        busy = true
        focus.clearFocus()
        scope.launch {
            val reply = withContext(Dispatchers.IO) { store.taskInput(text, task, fromScreen=true) }
            val feedback=reply?.queued?.let { withContext(Dispatchers.Default) { Insights.feedback(it,settings) } }.orEmpty()
            status = reply?.message?.plus(feedback) ?: "没听懂这一步，请按示例输入。"
            if (typed && reply?.changed == true) draft = ""
            busy = false
            if (reply?.queued != null) withContext(Dispatchers.IO) { runCatching { store.flushOutbox() } }
        }
    }
    Page(task?.kind?.title ?: "连续任务", home) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(bottom=28.dp),
            verticalArrangement=Arrangement.spacedBy(14.dp)) {
            if (task == null) {
                if (status.isNotBlank()) Text(status,color=XiaojiColors.Teal)
                Text("选择任务，或直接对大肥鱼说出开始口令。",color=XiaojiColors.Sub)
                for (kind in TaskKind.entries) {
                    Column(Modifier.fillMaxWidth().glass().clickable(enabled=!busy) { send(kind.start) }.padding(20.dp)) {
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Text(kind.start, Modifier.weight(1f),fontSize=21.sp,fontWeight=FontWeight.SemiBold)
                            Symbol(Glyph.Arrow,XiaojiColors.Teal,18)
                        }
                        Text("「${kind.example}」",Modifier.padding(top=10.dp),color=XiaojiColors.Sub)
                    }
                }
                Text("进行中的内容保存在本机。结束后，汇总会加入同步队列。",color=XiaojiColors.Sub,fontSize=14.sp)
            } else {
                val kind = task.kind
                val stopped = task.stopped(now)
                val ready = !busy && !stopped
                Column(Modifier.fillMaxWidth().glass(30,primary=true).padding(22.dp),
                    verticalArrangement=Arrangement.spacedBy(9.dp)) {
                    Text((if (stopped) "已暂停" else "进行中") + "   ·   " + RecordStore.formatTime(task.started),
                        color=Color.White,fontSize=14.sp)
                    Text(when (kind) {
                        TaskKind.Workout -> task.exercise.ifBlank { "先练什么？" }
                        TaskKind.Diary -> "今天的片段"
                        TaskKind.Shopping -> "还要买 ${task.lines.count { !it.checked }} 项"
                    },color=Color.White,fontSize=29.sp,lineHeight=36.sp,fontWeight=FontWeight.Bold)
                    Text(when (kind) {
                        TaskKind.Workout -> "当前动作 ${task.sets.size} 组    ·    本次共 ${task.lines.size} 组"
                        TaskKind.Shopping -> "已买 ${task.lines.count { it.checked }} 项    ·    清单共 ${task.lines.size} 项"
                        TaskKind.Diary -> task.summary()
                    },color=Color.White,fontSize=16.sp)
                }
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    GlassButton(if (stopped) "继续" else "暂停", { send(if (stopped) "继续任务" else "暂停任务") },
                        enabled=!busy && !task.expired(now),modifier=Modifier.weight(1f))
                    GlassButton("结束任务", { confirm=true },enabled=!busy && draft.isBlank(),modifier=Modifier.weight(1f))
                }
                if (task.expired(now)) Text("已跨天。请先结束上次训练，再开始今天的训练。",color=XiaojiColors.Sub)
                if (kind == TaskKind.Workout && task.lines.lastOrNull()?.name == task.exercise) {
                    val last = task.sets.last()
                    GlassButton("再记一组  ·  ${last.amount()}", { send("下一组一样") },
                        primary=true,enabled=ready,modifier=Modifier.fillMaxWidth())
                }
                if (status.isNotBlank()) Text(status,color=XiaojiColors.Teal)
                TextField(draft,{ draft=it },Modifier.fillMaxWidth().glass(20),readOnly=busy,
                    placeholder={ Text(when (kind) {
                        TaskKind.Workout -> "推胸 30 公斤 12 次"
                        TaskKind.Shopping -> "牛奶、面包"
                        TaskKind.Diary -> "写下这一段…"
                    }) },colors=fieldColors(),maxLines=5)
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    TextButton(onClick={ send("撤销上一步") },enabled=!busy && task.previous!=null) { Text("撤销上一步") }
                    Spacer(Modifier.weight(1f))
                    GlassButton("添加", {
                        send(when (kind) {
                            TaskKind.Workout -> draft.trim()
                            TaskKind.Shopping -> "加上"+draft.trim()
                            TaskKind.Diary -> "日记，"+draft.trim()
                        },typed=true)
                    },primary=true,enabled=ready && draft.isNotBlank())
                }
                Text(when (kind) {
                    TaskKind.Workout -> "可以说「第二组一样」「刚才这组是十次」或「下一项高位下拉」。"
                    TaskKind.Shopping -> "可以说「加上牛奶」「买到了牛奶」或「还要买什么」。"
                    TaskKind.Diary -> "语音每段以「日记写下」开头，打字直接写内容。"
                },fontSize=14.sp,color=XiaojiColors.Sub)
                if (task.lines.isNotEmpty()) Column(Modifier.fillMaxWidth().glass().padding(18.dp)) {
                    val rows = task.lines
                    val counts = rows.groupingBy { it.name }.eachCount().toMutableMap()
                    for ((index,line) in rows.asReversed().withIndex()) {
                        if (index != 0) HorizontalDivider(color=Color(0x2034645A))
                        when (kind) {
                            TaskKind.Workout -> {
                                val n = counts.getValue(line.name)
                                counts[line.name] = n-1
                                Row(Modifier.fillMaxWidth().padding(vertical=13.dp),verticalAlignment=Alignment.CenterVertically) {
                                    Text("${line.name} · 第${n}组",Modifier.weight(1f),fontSize=16.sp)
                                    Text(line.amount(),color=XiaojiColors.Teal,fontWeight=FontWeight.SemiBold)
                                }
                            }
                            TaskKind.Shopping -> Row(verticalAlignment=Alignment.CenterVertically) {
                                Checkbox(line.checked, { send((if (it) "买到了" else "取消勾选")+line.name) },enabled=ready)
                                Text(line.name,Modifier.weight(1f),textDecoration=if(line.checked) TextDecoration.LineThrough else null)
                                TextButton(onClick={ send("移除"+line.name) },enabled=ready) { Text("移除") }
                            }
                            TaskKind.Diary -> Text(line.name,Modifier.padding(vertical=12.dp),lineHeight=26.sp)
                        }
                    }
                }
            }
        }
    }
    if (confirm && task != null) AlertDialog(onDismissRequest={ confirm=false },
        title={ Text("结束${task.kind.title}？") },
        text={ Text(if (task.lines.isEmpty()) "目前没有内容，不会生成记录。" else "汇总将保存到本机，联网后自动同步。") },
        confirmButton={ TextButton(onClick={ confirm=false; send("结束任务") }) { Text("确认结束") } },
        dismissButton={ TextButton(onClick={ confirm=false }) { Text("继续记录") } })
}
