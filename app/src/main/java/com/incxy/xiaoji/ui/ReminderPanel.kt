package com.incxy.xiaoji.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.incxy.xiaoji.*
import kotlinx.coroutines.*

@Composable
internal fun ReminderShortcut(state: ReminderState, open: () -> Unit) {
    val items = state.book.items
    val pending = items.count { it.due != null }
    Row(Modifier.fillMaxWidth().glass(24).clickable(onClick=open).padding(horizontal=20.dp,vertical=14.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
        Text("提醒与待办",fontSize=18.sp,fontWeight=FontWeight.SemiBold)
        Text(when {
            state.error.isNotEmpty() -> "需检查"
            pending > 0 -> "$pending 项待查看"
            items.isEmpty() -> "设置提醒"
            else -> "共 ${items.size} 项"
        },Modifier.weight(1f),fontSize=14.sp,color=if (pending>0) XiaojiColors.Teal else XiaojiColors.Sub)
        Symbol(Glyph.Arrow,XiaojiColors.Teal,16)
    }
}

@Composable
internal fun ReminderPanel(state: ReminderState, home: () -> Unit, allowNotifications: () -> Unit) {
    val context = LocalContext.current
    val settings = remember(context) { Settings(context) }
    var voice by remember { mutableStateOf(settings.reminderVoice) }
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    val activity = context as? Activity
    DisposableEffect(activity) {
        val secure = WindowManager.LayoutParams.FLAG_SECURE
        val window = activity?.window
        val protected = window?.attributes?.flags?.and(secure) == secure
        window?.addFlags(secure)
        if (Build.VERSION.SDK_INT >= 27) activity?.setShowWhenLocked(false)
        onDispose {
            if (!protected) window?.clearFlags(secure)
            if (Build.VERSION.SDK_INT >= 27 && activity is MainActivity) activity.setShowWhenLocked(true)
        }
    }
    var draft by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<Reminder?>(null) }
    var removing by remember { mutableStateOf<Reminder?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    fun reset() { editing=null; draft="" }
    fun submit(cmd: ReminderCommand) {
        if (busy) return
        busy = true
        focus.clearFocus()
        scope.launch {
            val reply = withContext(Dispatchers.IO) { Reminders.run(context,cmd) }
            message = reply.message
            if (reply.changed && cmd !is ReminderCommand.Change) reset()
            busy = false
            list.scrollToItem(0)
        }
    }
    val rows = state.book.ordered
    Page("提醒与待办",home) {
        LazyColumn(Modifier.fillMaxSize().imePadding(),state=list,verticalArrangement=Arrangement.spacedBy(12.dp),
            contentPadding=PaddingValues(bottom=32.dp)) {
            item {
                Column(Modifier.fillMaxWidth().glass(26).padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                    val target = editing
                    Text(if (target == null) "想提醒自己什么？" else "修改「${target.title}」",
                        fontWeight=FontWeight.SemiBold,fontSize=19.sp)
                    TextField(draft,{draft=it},Modifier.fillMaxWidth(),readOnly=busy,
                        placeholder={Text("明天下午三点取快递")},maxLines=3,colors=fieldColors())
                    Text("也可以写「十分钟后喝水」「每周五九点开会」",color=XiaojiColors.Sub,fontSize=14.sp)
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        val ready = draft.isNotBlank() && !busy
                        GlassButton(if (target == null) "设提醒" else "重新排程",{
                            val input = ReminderParser.parse(draft,typed=true)
                            if (input is ReminderCommand.Add && !input.item.todo) {
                                submit(if (target == null) input else ReminderCommand.Replace(target,input.item))
                            } else message = "请写出时间和内容，例如明天 15:00 取快递。"
                        },primary=true,enabled=ready,modifier=Modifier.weight(1f))
                        GlassButton("仅待办",{
                            val item = Reminder(draft.trim())
                            submit(if (target == null) ReminderCommand.Add(item) else ReminderCommand.Replace(target,item))
                        },enabled=ready,modifier=Modifier.weight(1f))
                    }
                    if (target != null) TextButton(onClick={reset()},enabled=!busy) { Text("放弃修改") }
                    if (message.isNotBlank()) Text(message,color=XiaojiColors.Teal)
                }
            }
            if (state.error.isNotEmpty()) item { Text(state.error,color=XiaojiColors.Error) }
            if (!state.exact && Build.VERSION.SDK_INT >= 31) item {
                TextButton(onClick={
                    runCatching {
                        context.startActivity(Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                            Uri.parse("package:${context.packageName}")))
                    }.onFailure { message = "请在系统设置中允许小记使用闹钟和提醒。" }
                }) { Text("提醒可能延迟 · 允许精确闹钟") }
            }
            if (!state.notifications) item {
                TextButton(onClick=allowNotifications) { Text("目前仅在应用内显示 · 打开通知设置") }
            }
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal=4.dp),verticalAlignment=Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end=8.dp)) {
                        Text("白天语音提示",fontSize=17.sp,fontWeight=FontWeight.Medium)
                        Text("联网待命时提示到点，不念内容",fontSize=13.sp,color=XiaojiColors.Sub)
                    }
                    Switch(checked=voice,onCheckedChange={settings.reminderVoice=it; voice=it})
                }
            }
            item {
                val count = rows.count { it.due != null }
                Text(if (count > 0) "$count 项待查看  ·  共 ${rows.size} 项" else "未完成  ·  ${rows.size} 项",
                    fontSize=19.sp,fontWeight=FontWeight.SemiBold)
            }
            items(rows,key={it.id}) { row ->
                Column(Modifier.fillMaxWidth().glass(24).padding(horizontal=18.dp,vertical=12.dp),
                    verticalArrangement=Arrangement.spacedBy(5.dp)) {
                    Text(when {
                        row.due != null -> "待查看  ·  ${row.label(row.due)}"
                        row.todo -> "待办  ·  不定时"
                        else -> "${row.frequency.label}  ·  ${row.label(row.next!!)}"
                    },color=XiaojiColors.Teal,fontSize=14.sp)
                    Text(row.title,fontSize=20.sp,lineHeight=26.sp,fontWeight=FontWeight.Medium)
                    if (row.due != null && row.next != null)
                        Text("${row.frequency.label}  ·  下次 ${row.label(row.next)}",fontSize=14.sp,color=XiaojiColors.Sub)
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        val ready = !busy && editing == null
                        if (row.canFinish) TextButton(onClick={submit(ReminderCommand.Change(true,row.title,row))},
                            enabled=ready) { Text(if (row.repeating) "完成本次" else "完成") }
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick={
                            editing=row
                            draft=row.title
                            message="请在内容前填写新时间，或选择仅待办。"
                            scope.launch { list.scrollToItem(0) }
                        },enabled=ready && draft.isBlank()) { Text("修改") }
                        TextButton(onClick={removing=row},enabled=ready) { Text("取消",color=XiaojiColors.Error) }
                    }
                }
            }
            item {
                Text("仅保存在本机。白天发静默通知，安静时段仅在这里显示。完成后从列表移除。",color=XiaojiColors.Sub,
                    fontSize=14.sp,lineHeight=21.sp)
            }
        }
    }
    removing?.let { row ->
        AlertDialog(onDismissRequest={removing=null},title={Text(if (row.repeating) "停止全部重复提醒？" else "取消这项？")},
            text={Text(row.title)},dismissButton={TextButton(onClick={removing=null}) { Text("保留") }},
            confirmButton={TextButton(onClick={
                removing=null
                submit(ReminderCommand.Change(false,row.title,row))
            }) { Text("确认取消") }})
    }
}
