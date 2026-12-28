package com.incxy.xiaoji.ui

import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.incxy.xiaoji.*
import kotlinx.coroutines.launch

@Composable
internal fun WakeHistoryPanel(onClose:()->Unit) {
    val context=LocalContext.current
    val window=(context as? ComponentActivity)?.window
    DisposableEffect(window) {
        val flag=WindowManager.LayoutParams.FLAG_SECURE
        val had=window?.attributes?.flags?.and(flag)==flag
        if (android.os.Build.VERSION.SDK_INT>=27) (context as? ComponentActivity)?.setShowWhenLocked(false)
        else window?.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        window?.addFlags(flag)
        onDispose {
            if(!had) window?.clearFlags(flag)
            if (android.os.Build.VERSION.SDK_INT>=27) (context as? ComponentActivity)?.setShowWhenLocked(true)
            else window?.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        }
    }
    val version by WakeHistory.revision.collectAsState()
    val failed by WakeHistory.failed.collectAsState()
    var limit by remember { mutableIntStateOf(40) }
    var data by remember { mutableStateOf<List<WakeLog>?>(null) }
    var error by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf<String?>(null) }
    val scope=rememberCoroutineScope()
    LaunchedEffect(version,limit) {
        runCatching { WakeHistory.page(context,limit+1) }
            .onSuccess { data=it; error="" }
            .onFailure { error="无法读取本机历史，请检查手机存储。" }
    }
    Page("唤醒历史",onClose,actions={
        TextButton(onClick={ confirm="" },enabled=!data.isNullOrEmpty()) { Text("清空") }
    }) {
        Text("只存文字，不录音。历史在本机加密保存，直到你删除。删除历史不影响笔记。",
            fontSize=14.sp,lineHeight=21.sp,color=XiaojiColors.Sub)
        if(failed || error.isNotEmpty()) Text(error.ifEmpty { "部分历史未能保存，请检查手机存储。" },color=XiaojiColors.Error)
        val rows=data
        if(rows==null || rows.isEmpty()) Text(if(rows==null) "正在读取…" else "还没有唤醒历史。下次唤醒后可以在这里查看。",
            Modifier.padding(top=30.dp),color=XiaojiColors.Sub)
        else LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(vertical=14.dp),
            verticalArrangement=Arrangement.spacedBy(12.dp)) {
            items(rows.take(limit),key={it.id}) { row -> WakeCard(row) { confirm=row.id } }
            if(rows.size>limit) item { GlassButton("加载更早的记录",{ limit+=40 }) }
        }
    }
    confirm?.let { id ->
        AlertDialog(onDismissRequest={confirm=null},title={ Text(if(id=="") "清空所有唤醒历史？" else "删除这条唤醒历史？") },
            text={ Text("删除后无法恢复。正式笔记和提醒会保留。") },
            confirmButton={ TextButton(onClick={
                confirm=null
                scope.launch { runCatching { WakeHistory.delete(context,id.ifEmpty { null }) }
                    .onFailure { error="删除失败，请重试。" } }
            }) { Text("删除",color=XiaojiColors.Error) } },
            dismissButton={ TextButton(onClick={confirm=null}) { Text("取消") } })
    }
}

@Composable
internal fun WakeCard(row:WakeLog, initiallyOpen:Boolean=false, remove:()->Unit) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var replay by remember(row.id) { mutableStateOf("") }
    var open by remember(row.id) { mutableStateOf(initiallyOpen) }
    val title=row.input.ifBlank { row.raw }.ifBlank { row.steps.lastOrNull()?.substringAfter("  ") ?: "等待识别" }
    Column(Modifier.fillMaxWidth().glass(24).padding(17.dp),verticalArrangement=Arrangement.spacedBy(7.dp)) {
        Column(Modifier.fillMaxWidth().clickable { open=!open },verticalArrangement=Arrangement.spacedBy(6.dp)) {
            Text(listOf(if(row.at>0) EventRecall.time(row.at) else "",row.kind).joinToString("  ·  "),
                fontSize=14.sp,color=XiaojiColors.Teal)
            Text(title,fontSize=18.sp,fontWeight=FontWeight.SemiBold,maxLines=if(open) Int.MAX_VALUE else 2,
                overflow=TextOverflow.Ellipsis,lineHeight=25.sp)
            if(!open && row.reply.isNotBlank()) Text(row.reply,maxLines=2,overflow=TextOverflow.Ellipsis,color=XiaojiColors.Sub)
            Text((if(open) "收起详情" else "查看过程")+"   ·   对话 "+row.group.take(6),fontSize=13.sp,color=XiaojiColors.Teal)
        }
        if(open) {
            HorizontalDivider()
            SelectionContainer {
                Column(verticalArrangement=Arrangement.spacedBy(5.dp)) {
                    for((name,value) in listOf("识别原文" to row.raw,"实际处理" to row.input,"助手回复" to row.reply,
                        "处理过程" to row.steps.joinToString("\n"))) {
                        Text(name,fontSize=13.sp,color=XiaojiColors.Teal)
                        Text(value.ifBlank { "无" },fontSize=16.sp,lineHeight=23.sp)
                    }
                }
            }
            row.lookup?.let { lookup ->
                GlassButton("用当前笔记复查",{
                    scope.launch {
                        replay=if(!Settings(context).localMemory) "本地记忆已关闭。"
                        else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                            RecordStore.recall(lookup,row.at).answer
                        }
                    }
                })
                if(replay.isNotBlank()) Text("沿用当时的查询条件，当前结果为「$replay」",fontSize=15.sp,lineHeight=22.sp)
            }
            TextButton(onClick=remove,modifier=Modifier.align(Alignment.End)) { Text("删除这条",color=XiaojiColors.Error) }
        }
    }
}
