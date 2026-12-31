package com.incxy.xiaoji.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings as AndroidSettings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.incxy.xiaoji.*
import kotlinx.coroutines.*

@Composable
internal fun Page(title: String, onClose: () -> Unit, actions: @Composable RowScope.() -> Unit = {},
                 content: @Composable ColumnScope.() -> Unit) {
    BackHandler { onClose() }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Water(Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Color(0x80F3F8F4)))
        Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing).widthIn(max = 620.dp)
            .fillMaxSize().padding(horizontal = 18.dp)) {
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                RoundButton(Glyph.Back,"返回",action = onClose)
                Text(title, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, fontSize = 23.sp)
                actions()
            }
            content()
        }
    }
}

@Composable
internal fun fieldColors() = TextFieldDefaults.colors(
    focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent
)

@Composable
internal fun HistoryPanel(store: RecordStore, book: Notebook, preview: Map<String, TaggedNote>? = null,
                          onClose: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var onlyPending by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    LaunchedEffect(attempt) {
        if (preview != null) { loading = false; return@LaunchedEffect }
        loading = true
        status = withContext(Dispatchers.IO) {
            runCatching {
                store.flushOutbox()
                if (store.refresh(full = true)) "" else "尚未绑定，仅显示本机记录"
            }.getOrDefault("刷新失败，当前只显示已加载的记录")
        }
        loading = false
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<VoiceRecord?>(null) }
    editing?.let { target ->
        EditPanel(store,target) { editing=null }
        return
    }
    var category by remember { mutableStateOf<MemoryCategory?>(null) }
    var state by remember { mutableStateOf<MemoryState?>(null) }
    var tags by remember(book, preview) { mutableStateOf(preview.orEmpty()) }
    LaunchedEffect(book) {
        if (preview == null) tags = withContext(Dispatchers.Default) {
            book.entries.associate { it.id to (it.classification ?: MemoryTags.local(it.content)) }
        }
    }
    val records = remember(book, query, onlyPending, category, state, tags) {
        book.filter(query, onlyPending).filter {
            category == null && state == null || tags[it.id]?.matches(category, state) == true
        }
    }
    var export by remember { mutableStateOf<List<VoiceRecord>>(emptyList()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
        val selected = export
        export = emptyList()
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    require(selected.isNotEmpty())
                    checkNotNull(context.contentResolver.openOutputStream(uri)).bufferedWriter().use { writer ->
                        selected.forEach { writer.write("## ${it.timeText}\n${it.content}\n\n") }
                    }
                }.isSuccess
            }
            Toast.makeText(context, if (ok) "已导出 ${selected.size} 条" else "导出失败", Toast.LENGTH_SHORT).show()
        }
    }
    Page("全部记录", onClose, actions = {
        RoundButton(Glyph.Refresh,"刷新并重试同步") { if (!loading) attempt++ }
        if (records.isNotEmpty() && !loading) RoundButton(Glyph.Share,"导出筛选结果") {
            export = records
            launcher.launch("小记-${records.size}条.md")
        }
    }) {
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                TextField(query, { query = it }, Modifier.fillMaxWidth().glass(),
                    singleLine = true, placeholder = { Text("搜索正文、原文或日期") },
                    leadingIcon = { Symbol(Glyph.Search) }, trailingIcon = {
                        if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Symbol(Glyph.Close) }
                    }, colors = fieldColors())
                Spacer(Modifier.height(12.dp))
                Segmented(listOf(false to "全部 ${book.entries.size}",true to "待同步 ${book.pendingIds.size}"),
                    onlyPending) { onlyPending = it }
                CategoryFilters(category, state, records.size, { category = it }, { state = it })
                if (loading || status.isNotEmpty() || query.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Hint(listOfNotNull(if (loading) "正在同步…" else status.ifBlank { null },
                        if (query.isNotBlank()) "找到 ${records.size} 条" else null).joinToString(" · "))
                }
            }
            if (records.isEmpty() && !loading) item {
                Text(when {
                    query.isNotBlank() || category != null || state != null -> "没有匹配的记录"
                    onlyPending -> "没有待同步的记录"
                    else -> "还没有可显示的记录"
                },Modifier.padding(18.dp))
            }
            items(records, key = { it.id }) { record ->
                Column(Modifier.fillMaxWidth().glass(23).padding(18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Hint(record.timeText)
                        if (record.id in book.pendingIds) PendingLabel()
                        else if (record.version>0) {
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick={ editing=record }) { Text("编辑 · v"+record.version) }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    SelectionContainer { Text(record.content, fontSize = 17.sp, lineHeight = 27.sp) }
                    if (record.raw.isNotBlank() && record.raw != record.content) {
                        Spacer(Modifier.height(8.dp))
                        SelectionContainer { Hint("原文  ${record.raw}") }
                    }
                    tags[record.id]?.let { TagDetails(record, it, store, preview != null || category != null || state != null) }
                }
            }
        }
    }
}

@Composable
internal fun NotePreferences(settings: Settings) {
    Section("个人记忆助手") {
        ToggleRow("结合记忆库回答", "个人问题只查正式档案。关闭后不会改查网页或手机副本。",
            settings.personalAnswers) { settings.personalAnswers = it }
        ToggleRow("AI 整理与分类", "先暂存，再后台整理上传。关闭后只在本机整理，不影响 AI 判断意图。",
            settings.aiCategories) { settings.aiCategories = it }
        Hint("语音和打字都会交给 AI 判断。值得保留的陈述会自动记下。说“别记”可跳过，修改和删除需要确认。")
        Hint("使用配置的 AI 服务可能计费。可在全部记录中查看和校正分类。")
    }
}

@Composable
internal fun SettingsPanel(
    settings: Settings, snapshot: AssistantSnapshot, hasMic: Boolean, hasNotify: Boolean, hasOverlay: Boolean,
    onClose: () -> Unit, onRestartService: () -> Unit, onStopService: () -> Unit,
    onStartService: () -> Unit, onTestSpeak: () -> Unit, onRequestNotify: () -> Unit, onRequestOverlay: () -> Unit,
    tools: Map<String, () -> Unit> = emptyMap()
) {
    val context = LocalContext.current
    val running = snapshot.phase != Phase.OFF
    val quiet = quietStatus(settings)
    fun open(action: String) {
        runCatching { context.startActivity(Intent(action,Uri.parse("package:${context.packageName}"))) }
            .onFailure { Toast.makeText(context,"请在系统设置中打开小记的应用详情",Toast.LENGTH_SHORT).show() }
    }
    Page("设置",onClose) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Section("语音助手") {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (running) {
                        GlassButton("重启",onRestartService,primary = true)
                        GlassButton("停止",onStopService)
                    } else GlassButton(if (hasMic) "启动" else "授权麦克风",onStartService,primary = true)
                }
                Hint(snapshot.error ?: snapshot.hint)
                if (snapshot.timing.isNotBlank()) Hint(snapshot.timing)
            }
            if (snapshot.reply.isNotBlank()) Section("最近回复") {
                SelectionContainer { Text(snapshot.reply) }
            }
            if (tools.isNotEmpty()) Section("记录与管理") {
                tools.entries.chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { (name, openPage) ->
                            GlassButton(name, openPage, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
            StandbyPreferences()
            VoicePreferences(settings,snapshot)
            Section("安静时段") {
                var hours by remember { mutableStateOf(settings.quietHours) }
                Text(when {
                    hours.start == hours.end -> "全天安静 · 仅文字反馈"
                    quiet -> "安静中 · 仅文字反馈"
                    else -> "每天 ${QuietHours.label(hours.start)} 至 " +
                        (if (hours.end < hours.start) "次日 " else "") + QuietHours.label(hours.end)
                }, color = XiaojiColors.Teal, fontWeight = FontWeight.Medium)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (start in listOf(true,false)) {
                        val time = if (start) hours.start else hours.end
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Hint(if (start) "开始" else "结束")
                            GlassButton(QuietHours.label(time), onClick = {
                                android.app.TimePickerDialog(context, { _, hour, minute ->
                                    val next = hour * 60 + minute
                                    hours = if (start) hours.copy(start = next) else hours.copy(end = next)
                                    settings.quietHours = hours
                                }, time / 60, time % 60, true).show()
                            }, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
                Hint("跟随手机时间，修改立即生效。起止相同表示全天安静。")
                Hint("照常唤醒和记录。说「请朗读」再提问，只念这一次回答。白天也能说「先别念」再提问。")
            }
            Section("个人记忆库") {
                Hint(if (remember { MemoryClient(context).connected }) "已配置个人记忆库，打开全部记录可刷新。"
                    else "尚未绑定。新记录会留在这部手机上，绑定后可同步。")
            }
            Section("本地记忆") {
                val status by LocalMemory.status.collectAsState()
                var confirmation by remember { mutableStateOf(false) }
                var enabled by remember { mutableStateOf(settings.localMemory) }
                Hint(syncDescription(status))
                Hint("加密副本供浏览和分析使用，对话不搜索副本。能唤醒小记的人也可能查到个人信息。")
                if (enabled) {
                    GlassButton("立即同步",{ LocalMemory.refresh(context) }, enabled=!status.busy,icon=Glyph.Refresh)
                    TextButton(onClick={ confirmation=true }) { Text("关闭同步并清除副本",color=XiaojiColors.Error) }
                } else GlassButton("开启本地同步",{
                    enabled=true
                    settings.localMemory=true
                    LocalMemory.refresh(context)
                })
                if (confirmation) AlertDialog(onDismissRequest={ confirmation=false },
                    title={ Text("清除本地记忆副本？") },
                    text={ Text("服务器原件、语音记录和待上传内容都会保留。") },
                    confirmButton={ TextButton(onClick={
                        confirmation=false
                        enabled=false
                        LocalMemory.disable(context)
                    }) { Text("清除副本") } },
                    dismissButton={ TextButton(onClick={ confirmation=false }) { Text("取消") } })
            }
            Section("唤醒词 · 大肥鱼") {
                ToggleRow("连续对话","回答后再听约 8 秒，说「好了」可结束",settings.followUp) { settings.followUp=it }
                var threshold by remember { mutableFloatStateOf(settings.wakeThreshold) }
                Segmented(listOf(.10f to "极灵敏",.15f to "灵敏",.25f to "标准",.35f to "严格"),threshold) {
                    threshold = it
                    settings.wakeThreshold = it
                }
                Hint("误唤醒多就调严格，改动灵敏度后请重启语音助手。")
                ToggleRow("唤醒复核","再次确认是否说了唤醒词", settings.wakeVerify) { settings.wakeVerify = it }
            }
            NotePreferences(settings)
            Section("记录后反馈") { FeedbackSelector(settings) }
            Section("语音播报") {
                ToggleRow("念出记录内容","默认只说记好了。开启后会读出整理后的笔记。",settings.speakContent) { settings.speakContent = it }
                var rate by remember { mutableFloatStateOf(settings.ttsRate) }
                Segmented(listOf(.9f to "慢",1f to "正常",1.15f to "快"),rate) {
                    rate = it
                    settings.ttsRate = it
                }
                Hint("重启后应用新语速。当前引擎 · ${snapshot.ttsStatus}")
                GlassButton(if (quiet) "安静时段暂停测试" else "测试播报",onTestSpeak,
                    enabled = !quiet && snapshot.phase == Phase.IDLE && snapshot.ttsReady)
            }
            Section("DeepSeek") {
                var key by remember { mutableStateOf(settings.apiKey) }
                var model by remember { mutableStateOf(settings.model) }
                var revealed by remember { mutableStateOf(false) }
                OutlinedTextField(key, { key = it; settings.apiKey = it }, Modifier.fillMaxWidth(),
                    singleLine = true, label = { Text("API Key") }, shape = RoundedCornerShape(16.dp),
                    visualTransformation = if (revealed) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = { TextButton(onClick = { revealed = !revealed }) { Text(if (revealed) "隐藏" else "显示") } })
                OutlinedTextField(model,{ model = it; settings.model = it },Modifier.fillMaxWidth(),
                    singleLine = true,label = { Text("模型") }, shape = RoundedCornerShape(16.dp))
                Hint("没有密钥时，明确记事可按原话保存。启用 AI 后，相关记录可能作为问答上下文发送给模型。")
                ToggleRow("允许联网搜索","公共问题只依据网页回答。关闭后仍可查个人档案和记事。",settings.webSearch) {
                    settings.webSearch = it
                }
            }
            Section("系统权限") {
                if (!hasNotify) Link("允许常驻通知", onRequestNotify)
                Link(if (hasOverlay) "蓝鲸浮层已允许" else "允许显示蓝鲸浮层", onRequestOverlay)
                Link("电池优化") { open(AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS) }
                Link("应用权限与自启动") { open(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS) }
            }
            Section("本机模型文件") {
                val files = remember {
                    listOf("唤醒" to AppPaths.missingKwsFiles(context), "语音识别" to AppPaths.missingAsrFiles(context),
                        "端点检测" to AppPaths.missingVadFiles(context), "语义检索" to AppPaths.missingEmbeddingFiles(context))
                }
                files.forEach { (name, missing) ->
                    Row {
                        Text(name,Modifier.weight(1f))
                        Text(if (missing.isEmpty()) "齐全" else "缺失",color = if (missing.isEmpty()) XiaojiColors.Teal else XiaojiColors.Error)
                    }
                }
                Hint(AppPaths.modelsDir(context).absolutePath)
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun Link(label: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Symbol(Glyph.Arrow, side = 17)
    }
}

@Composable
internal fun StandbyPreferences() {
    val context = LocalContext.current
    val options = remember(context) { StandbyOptions(context) }
    var authorized by remember { mutableStateOf(options.authorized) }
    var seconds by remember { mutableStateOf(options.seconds) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        authorized = options.authorized
    }
    LaunchedEffect(authorized) {
        while (true) {
            delay(1500)
            authorized = options.authorized
        }
    }
    Section("智能待机") {
        ToggleRow("语音唤醒自动亮屏","确认唤醒词后点亮屏幕",options.wake) { options.set("wake_screen",it) }
        ToggleRow("唤醒后自动返回首页","关闭后仅在小记已在前台时保持当前页面",options.home) { options.set("home",it) }
        ToggleRow("对话期间保持亮屏","包括思考、播报和等待追问",options.keep) { options.set("keep",it) }
        ToggleRow("对话结束后自动熄屏","只在首页生效，操作手机或离开会取消",options.sleep) { options.set("sleep",it) }
        Text("熄屏等待时间",fontSize=16.sp)
        StandbyOptions.delays.zip(listOf("10 秒","20 秒","30 秒","1 分钟","2 分钟","永不")).chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                row.forEach { (value,label) ->
                    GlassButton(label,{ options.seconds=value; seconds=value },primary=seconds==value,modifier=Modifier.weight(1f))
                }
            }
        }
        Hint(if (authorized) "设备管理权限已开启，仅用于熄屏。设置了密码时会锁定手机。"
             else "自动熄屏需要设备管理权限。未授权时沿用系统休眠时间。")
        GlassButton(if (authorized) "撤销熄屏权限" else "授权自动熄屏",{
            runCatching {
                if (authorized) options.revoke() else request.launch(options.request())
            }.onFailure { Toast.makeText(context,"请在系统的设备管理应用中设置小记",Toast.LENGTH_LONG).show() }
        })
        Hint("锁屏密码开启时不会自动进入受保护的桌面。若无法弹出首页，请检查后台弹出界面、锁屏显示和悬浮窗权限。")
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.padding(vertical = 7.dp).fillMaxWidth().glass(26).padding(19.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        content()
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, color = XiaojiColors.Sub, fontSize = 14.sp, lineHeight = 21.sp)
}

@Composable
private fun ToggleRow(title: String, desc: String, value: Boolean, save: (Boolean) -> Unit) {
    var checked by remember { mutableStateOf(value) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontSize = 16.sp)
            Hint(desc)
        }
        Switch(checked,{ checked = it; save(it) })
    }
}

@Composable
internal fun <T> Segmented(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().background(Color(0x1A005249), RoundedCornerShape(30.dp))
        .padding(4.dp)) {
        val width = maxWidth / options.size
        val x by animateDpAsState(width * options.indexOfFirst { it.first == selected }.coerceAtLeast(0),
            spring(.66f, 460f), label = "选中项")
        Box(Modifier.matchParentSize()) {
            Box(Modifier.offset(x = x).width(width).fillMaxHeight().glass(26))
        }
        Row {
            options.forEach { (value,label) ->
                val active = value == selected
                Box(Modifier.weight(1f).selectable(active, role = Role.Tab) { onSelect(value) }
                    .heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                    Text(label, fontSize = 14.sp, color = if (active) XiaojiColors.Teal else XiaojiColors.Sub,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }
    }
}

@Composable
internal fun quietStatus(settings: Settings): Boolean {
    val context = LocalContext.current
    var quiet by remember(settings) { mutableStateOf(settings.quietNow()) }
    DisposableEffect(context, settings) {
        val monitor = QuietMonitor(context, settings) { quiet = it }
        monitor.start()
        onDispose { monitor.close() }
    }
    return quiet
}

internal fun syncDescription(status: SyncStatus): String = when {
    status.busy -> "正在核对记忆库…"
    status.message.isNotEmpty() -> status.message
    status.checked > 0 -> "本机共 "+status.count+" 条 · "+RecordStore.formatTime(status.checked)+" 同步"
    else -> "还没有本地副本"
}

@Composable
internal fun EditPanel(store:RecordStore, record:VoiceRecord, preview:List<Revision>?=null, onClose:()->Unit) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val numeric=record.type in setOf("体重（kg）","腰围（cm）")
    val initial=if (record.type=="记录") record.content else ""
    var draft by remember { mutableStateOf(initial) }
    var mode by remember { mutableStateOf("replace") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf<Edit?>(null) }
    var revisions by remember { mutableStateOf(preview.orEmpty()) }
    var historyError by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    val close = {
        if (!busy) {
            if (draft.isNotBlank() && (mode!="replace" || draft!=initial)) leaving=true
            else onClose()
        }
    }
    LaunchedEffect(record.serverId) {
        if (preview==null) {
            val fetched=withContext(Dispatchers.IO) { runCatching { store.revisions(record) }.getOrNull() }
            historyError=fetched==null
            revisions=fetched.orEmpty()
        }
    }
    Page("编辑记录",close) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()),
            verticalArrangement=Arrangement.spacedBy(14.dp)) {
            Column(Modifier.fillMaxWidth().glass(26,true).padding(20.dp),verticalArrangement=Arrangement.spacedBy(9.dp)) {
                Text(record.type+"  ·  "+record.timeText+"  ·  v"+record.version,
                    color=Color.White.copy(alpha=.85f),fontSize=13.sp)
                Text(record.content,color=Color.White,fontSize=19.sp,lineHeight=29.sp)
            }
            if (!numeric) Segmented(listOf("replace" to "更正","supplement" to "补充"),mode) {
                if (!busy && mode!=it) {
                    mode=it
                    draft=if (mode=="replace") initial else ""
                }
            }
            TextField(draft,{ draft=it.take(16000) },Modifier.fillMaxWidth().glass(22),
                minLines=2,maxLines=6,readOnly=busy,colors=fieldColors(),
                placeholder={Text(when {
                    numeric -> "输入更正后的数值"
                    mode=="supplement" -> "保留已有内容，在末尾补充…"
                    else -> "输入更正后的内容"
                })})
            Hint(when {
                numeric -> "请按上方单位填写。保存后同步更正每日记录，其他测量保留。"
                record.type=="记录" -> "原话和旧版本会保留。"
                else -> "只填写这条记录的内容，无需重复分类。关联条目会一起更新。"
            })
            if (message.isNotEmpty()) Text(message,color=XiaojiColors.Error)
            GlassButton(if (busy) "提交中" else if(mode=="replace") "保存更正" else "保存补充",
                onClick={ confirm=Edit(mode,draft.trim()) },primary=true,
                enabled=!busy && draft.isNotBlank() && (mode!="replace" || draft.trim()!=initial),
                modifier=Modifier.fillMaxWidth())
            if (record.canUndo) TextButton(onClick={confirm=Edit("undo")},enabled=!busy) {
                Text(if(record.version==1) "撤销这条新增记录" else "撤销上次修改",color=XiaojiColors.Error)
            }
            Text("历史版本",fontSize=19.sp,fontWeight=FontWeight.SemiBold)
            if (historyError) Hint("暂时无法读取历史，请检查网络。")
            revisions.forEach { version ->
                Column(Modifier.fillMaxWidth().glass(20).padding(16.dp),verticalArrangement=Arrangement.spacedBy(7.dp)) {
                    Text("v"+version.version+"  ·  "+version.at+if (version.version==record.version) "  ·  当前" else "",
                        color=XiaojiColors.Teal,fontSize=14.sp)
                    SelectionContainer { Text(version.body,lineHeight=25.sp,fontSize=16.sp) }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    if(leaving) AlertDialog(onDismissRequest={leaving=false},title={Text("放弃未保存的内容？")},
        confirmButton={TextButton(onClick=onClose){Text("放弃")}},
        dismissButton={TextButton(onClick={leaving=false}){Text("继续编辑")}})
    confirm?.let { edit ->
        AlertDialog(onDismissRequest={confirm=null},title={Text(when(edit.mode) {
            "undo" -> if (record.version==1) "撤销这条新增记录？" else "恢复到修改前？"
            "replace" -> "确认更正？"
            else -> "确认补充？"
        })},text={ Text(if(edit.mode=="undo") "本次操作关联的记录将一起撤销，服务器保留历史版本。" else edit.text.take(320)) },
            confirmButton={ TextButton(onClick={
                confirm=null
                busy=true
                scope.launch {
                    val result=withContext(Dispatchers.IO){store.revise(record,edit)}
                    busy=false
                    if (result.saved) {
                        Toast.makeText(context,result.message,Toast.LENGTH_SHORT).show()
                        onClose()
                    } else message=result.message
                }
            }) {Text("确认")} },
            dismissButton={TextButton(onClick={confirm=null}){Text("取消")}})
    }
}


@Composable
internal fun VoicePreferences(settings:Settings,snapshot:AssistantSnapshot) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf(emptyList<String>()) }
    var termsOpen by remember { mutableStateOf(false) }
    Section("对话与识别") {
        ToggleRow("直接插话","播报时说「停」结束，或直接追问。无需开启连续对话。",settings.bargeIn) {
            settings.bargeIn=it
        }
        Hint(snapshot.echo)
        ToggleRow("智能语音复核","将疑似含英文名的部分问句音频发给 DeepSeek，可能计费。关闭后只在本机转写。",settings.hybrid) {
            settings.hybrid=it
        }
        Link("个人词库") { termsOpen=!termsOpen }
        if (termsOpen) TermEditor(settings)
    }
    Section("连接检测") {
        Hint("用示例问题检测 AI 和网页搜索，可能计费。不会上传录音或笔记。")
        GlassButton(if (checking) "正在检测…" else "检测连接",{
            checking=true
            result=emptyList()
            scope.launch {
                try {
                    result=withContext(Dispatchers.IO) { ConnectionCheck.run(context,settings) }
                } finally { checking=false }
            }
        },enabled=!checking)
        result.forEach { Hint(it) }
    }
}

@Composable
private fun TermEditor(settings:Settings) {
    val scope=rememberCoroutineScope()
    var from by remember { mutableStateOf("") }
    var to by remember { mutableStateOf("") }
    var words by remember { mutableStateOf(emptyMap<String,String>()) }
    var busy by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        words=withContext(Dispatchers.IO) { settings.terms() }
        busy=false
    }
    fun save(updated: Map<String,String>) {
        busy=true
        scope.launch {
            if (withContext(Dispatchers.IO) { settings.saveTerms(updated) }) {
                words=updated
                from=""
                to=""
                message="已保存到本机"
            } else message="保存失败，最多支持 100 条。"
            busy=false
        }
    }
    Hint("例如把「迪普西克」纠正为 DeepSeek。仅在本机加密保存。")
    OutlinedTextField(from,{ from=it.take(24) }, Modifier.fillMaxWidth(),singleLine=true,label={ Text("听到的词") })
    OutlinedTextField(to,{ to=it.take(32) }, Modifier.fillMaxWidth(),singleLine=true,label={ Text("正确的英文名") })
    GlassButton("保存读法",{ save(words+(from.trim() to to.trim())) },
        enabled=!busy && Terms.rule(from.trim(),to.trim()))
    if (message.isNotEmpty()) Hint(message)
    words.forEach { (heard,correct) ->
        Row(verticalAlignment=Alignment.CenterVertically) {
            Text("$heard → $correct",Modifier.weight(1f))
            TextButton(onClick={ save(words-heard) }, enabled=!busy) { Text("移除") }
        }
    }
}
