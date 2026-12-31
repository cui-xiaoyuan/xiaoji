package com.incxy.xiaoji.ui

import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.incxy.xiaoji.*
import kotlinx.coroutines.*

@Composable
internal fun LibraryPanel(close: () -> Unit, preview: LibraryPage? = null) {
    val context = LocalContext.current
    val api = remember { LibraryApi(MemoryClient(context)) }
    val scope = rememberCoroutineScope()
    val activity = context as? ComponentActivity
    DisposableEffect(activity) {
        val window = activity?.window
        val secure = WindowManager.LayoutParams.FLAG_SECURE
        val existing = window?.attributes?.flags?.and(secure) == secure
        window?.addFlags(secure)
        if (android.os.Build.VERSION.SDK_INT >= 27) activity?.setShowWhenLocked(false)
        else window?.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        onDispose {
            if (!existing) window?.clearFlags(secure)
            if (activity is MainActivity && android.os.Build.VERSION.SDK_INT >= 27) activity.setShowWhenLocked(true)
            else if (activity is MainActivity) window?.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        }
    }
    var query by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf("") }
    var revision by remember { mutableIntStateOf(0) }
    var offset by remember { mutableIntStateOf(0) }
    var page by remember { mutableStateOf(preview) }
    var error by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<LibraryChange?>(null) }
    var pending by remember { mutableStateOf<LibraryChange?>(null) }
    var busy by remember { mutableStateOf(false) }
    val kinds = listOf("" to "全部","voice" to "个人记录","profile" to "档案","daily" to "每日",
        "work" to "工作","project" to "项目","notes" to "随记","fitness" to "训练资料")
    LaunchedEffect(search,kind,offset,revision) {
        if (preview != null) return@LaunchedEffect
        page = null
        error = ""
        val result = withContext(Dispatchers.IO) { runCatching { api.find(search,kind=kind,offset=offset) } }
        page = result.getOrNull()
        if (page == null) error = "无法读取正式记忆库，请检查连接和设备绑定。"
    }
    Page("个人记忆库",close,actions = {
        TextButton(onClick = { editing = LibraryChange("add") }) { Text("新增") }
        RoundButton(Glyph.Refresh,"刷新记忆库") { revision++ }
    }) {
        Column(Modifier.fillMaxWidth(),verticalArrangement = Arrangement.spacedBy(10.dp)) {
            TextField(query, { query=it.take(128) }, Modifier.fillMaxWidth().glass(), singleLine=true,
                placeholder = { Text("查找档案、经历和项目") },colors=fieldColors(),
                trailingIcon = { TextButton(onClick = { offset=0; search=query.trim(); revision++ }) { Text("查找") } })
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                kinds.forEach { (key,label) ->
                    FilterChip(kind==key,{ kind=key; offset=0 }, label={ Text(label) })
                }
            }
            Text(error.ifBlank { page?.let { "正式记忆库 · 共 ${it.total} 条" } ?: "正在查询…" },
                color=if (error.isBlank()) XiaojiColors.Sub else XiaojiColors.Error,fontSize=14.sp)
            LazyColumn(Modifier.fillMaxWidth().weight(1f),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                items(page?.rows.orEmpty(),key={it.id}) { row ->
                    Column(Modifier.fillMaxWidth().glass(22).padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        Text(row.heading+"  ·  v"+row.version,color=XiaojiColors.Teal,fontSize=14.sp,fontWeight=FontWeight.Medium)
                        Text(row.body,fontSize=16.sp,lineHeight=25.sp)
                        row.descriptions.take(8).forEach { Text(it,color=XiaojiColors.Sub,fontSize=14.sp) }
                        Row {
                            if (row.kind!="metric") TextButton(onClick={
                                val field = row.fields.keys.firstOrNull { it !in setOf("日期","项目") }.orEmpty()
                                editing=LibraryChange("replace",row,field,row.fields[field] ?: row.body)
                            }) { Text("更正") }
                            TextButton(onClick={pending=LibraryChange("delete",row)}) {
                                Text("删除",color=XiaojiColors.Error)
                            }
                        }
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                        if (offset>0) TextButton(onClick={offset=0}) { Text("回到首页") }
                        val shown=page?.rows?.size ?: 0
                        if (shown>0 && offset+shown<(page?.total ?: 0))
                            TextButton(onClick={offset+=shown}) { Text("下一页") }
                    }
                }
            }
        }
    }
    editing?.let { draft ->
        val row = draft.row
        AlertDialog(onDismissRequest={editing=null},title={Text(if(row==null) "新增记录" else "更正记录")},
            properties=DialogProperties(securePolicy=SecureFlagPolicy.SecureOn),
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                    if (row==null) Segmented(listOf("work" to "工作","project" to "项目","notes" to "随记"),draft.kind) {
                        editing=draft.copy(kind=it)
                    } else {
                        Text(row.heading, color=XiaojiColors.Sub)
                        if (row.fields.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState())) {
                            row.fields.filterKeys { it !in setOf("日期","项目") }.forEach { (name,value) ->
                                FilterChip(draft.field==name,{editing=draft.copy(field=name,text=value)},label={Text(name)})
                            }
                        }
                    }
                    OutlinedTextField(draft.text,{editing=draft.copy(text=it.take(16000))},minLines=3,maxLines=7,
                        label={Text(draft.field.ifBlank {"正文"})})
                    if (draft.field.isNotBlank()) TextButton(onClick={
                        pending=draft.copy(mode="delete",text="")
                        editing=null
                    }) { Text("清空此字段",color=XiaojiColors.Error) }
                }
            },
            dismissButton={TextButton(onClick={editing=null}){Text("取消")}},
            confirmButton={TextButton(enabled=draft.text.isNotBlank(),onClick={pending=draft; editing=null}) {Text("下一步")}})
    }
    pending?.let { change ->
        val deleting=change.mode=="delete"
        val verb=when { !deleting -> if(change.mode=="add") "新增" else "修改"
            change.field.isNotBlank() -> "清空字段"
            else -> "删除整条记录" }
        AlertDialog(onDismissRequest={if(!busy) pending=null},title={Text("确认$verb？")},
            properties=DialogProperties(securePolicy=SecureFlagPolicy.SecureOn),
            text={
                Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                    change.row?.let { row ->
                        Text(row.heading+" "+change.field)
                        Text(row.fields[change.field] ?: row.body)
                        if (row.kind=="voice") Text("有关联的每日或档案字段时，相关内容也会一起更改。")
                    }
                    if (!deleting) Text("将保存「${change.text}」")
                    Text("提交到正式记忆库，保留历史版本。",color=XiaojiColors.Sub)
                }
            },dismissButton={TextButton(enabled=!busy,onClick={pending=null}){Text("取消")}},
            confirmButton={TextButton(enabled=!busy,onClick={
                busy=true
                scope.launch {
                    val result=withContext(Dispatchers.IO) {
                        runCatching { api.commit(change) }.onSuccess {
                            LocalMemory.refresh(context)
                            runCatching { RecordStore(context).refresh(full=true) }
                        }
                    }
                    pending=null
                    busy=false
                    if (result.isSuccess) { revision++; offset=0 }
                    else error=when ((result.exceptionOrNull() as? JournalRejected)?.status) {
                        409 -> "版本已变化，请刷新后重新确认。"
                        400 -> "该操作不适用，请核对字段或关联记录。"
                        else -> "提交结果未确认，请刷新核对。"
                    }
                }
            }) {Text(if(busy) "提交中…" else "确认$verb",color=if(deleting) XiaojiColors.Error else XiaojiColors.Teal)}})
    }
}
