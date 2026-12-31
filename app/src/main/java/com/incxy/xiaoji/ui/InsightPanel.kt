package com.incxy.xiaoji.ui

import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.incxy.xiaoji.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

@Composable
internal fun FeedbackDialog(message:String,close:()->Unit) {
    AlertDialog(onDismissRequest=close,properties=DialogProperties(securePolicy=SecureFlagPolicy.SecureOn),
        title={Text("已存到手机")},text={Text(message,fontSize=18.sp,lineHeight=28.sp)},
        confirmButton={TextButton(onClick=close) {Text("知道了")}})
}

@Composable
internal fun FeedbackSelector(settings:Settings) {
    var mode by remember { mutableStateOf(settings.feedbackMode) }
    Segmented(FeedbackMode.entries.map { it to it.label },mode) { mode=it; settings.feedbackMode=it }
    Text(when(mode) {
        FeedbackMode.Brief -> "只确认保存。"
        FeedbackMode.Smart -> "有可比较的变化或新训练汇总时，给出简短反馈。"
        FeedbackMode.Detailed -> "显示近期均值、可比较的训练表现和记录建议。"
    },fontSize=14.sp,color=XiaojiColors.Sub,lineHeight=21.sp)
}

@Composable
internal fun InsightPanel(settings:Settings,home:()->Unit,preview:Finding?=null,initial:String="周报",
                          previewChanges:List<PortraitChange> = emptyList()) {
    val context=LocalContext.current
    val activity=context as? ComponentActivity
    DisposableEffect(activity) {
        val window=activity?.window
        val secure=WindowManager.LayoutParams.FLAG_SECURE
        val protected=window?.attributes?.flags?.and(secure)==secure
        if(android.os.Build.VERSION.SDK_INT>=27) activity?.setShowWhenLocked(false)
        else window?.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        window?.addFlags(secure)
        onDispose {
            if(!protected) window?.clearFlags(secure)
            if(android.os.Build.VERSION.SDK_INT>=27 && activity is MainActivity) activity.setShowWhenLocked(true)
            else if(activity is MainActivity) window?.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        }
    }
    val status by LocalMemory.status.collectAsState()
    val changes by PortraitReview.pending.collectAsState()
    val reviews=if (preview!=null) previewChanges else changes
    var tab by remember { mutableStateOf(initial) }
    var offset by remember(tab) { mutableIntStateOf(0) }
    val today=LocalDate.now(Recall.zone)
    val portrait=tab=="画像"
    val range=when(tab) {
        "日报" -> today.minusDays(offset.toLong()).let { Dates(it,it) }
        "周报" -> today.minusDays(today.dayOfWeek.value-1L).minusWeeks(offset.toLong()).let { Dates(it,minOf(today,it.plusDays(6))) }
        else -> today.withDayOfMonth(1).minusMonths(offset.toLong()).let { Dates(it,minOf(today,it.plusMonths(1).minusDays(1))) }
    }
    val classifications by RecordStore.notebook.collectAsState()
    var finding by remember(tab,offset,status.checked) { mutableStateOf(preview) }
    var expanded by remember(tab,offset) { mutableStateOf(false) }
    LaunchedEffect(tab,range,status,preview,classifications) {
        if(preview!=null) return@LaunchedEffect
        finding=when {
            !settings.localMemory -> Finding("请先在设置里开启本地记忆。","")
            !LocalMemory.available -> Finding("本地副本尚未就绪，请稍后刷新。","")
            else -> withContext(Dispatchers.Default) {
                val data=InsightData(LocalMemory.entries,today)
                if(portrait) Insights.portrait(data) else Insights.report(data,range)
            }
        }
    }
    Page("分析与画像",home,actions={RoundButton(Glyph.Refresh,"刷新记忆",action={LocalMemory.refresh(context)})}) {
        val scroll=rememberScrollState()
        LaunchedEffect(tab,offset) { scroll.scrollTo(0) }
        Column(Modifier.fillMaxWidth().verticalScroll(scroll).padding(bottom=34.dp),
            verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Segmented(listOf("日报","周报","月报","画像").map { it to it },tab) { tab=it }
            if (!portrait && reviews.isNotEmpty())
                GlassButton("查看待确认的画像变化 · ${reviews.size} 项",{tab="画像"},modifier=Modifier.fillMaxWidth())
            if(!portrait) Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.SpaceBetween) {
                TextButton(onClick={offset++}) { Text("上一期") }
                Text(if(range.start==range.end) range.start.toString() else "${range.start} 至 ${range.end}",
                    Modifier.weight(1f),fontSize=14.sp,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
                TextButton(onClick={offset--},enabled=offset>0) { Text("下一期") }
            }
            val value=finding
            val lines=value?.answer?.lines().orEmpty().ifEmpty { listOf("正在核对本机记录…") }
            if(portrait) {
                PortraitReviewPanel(reviews,preview!=null)
                val observed=lines.filter { it.startsWith("近30天观察，") }
                val history=lines.filter { it.startsWith("长期变化，") }
                if(observed.isNotEmpty()) Highlight("近 30 天观察",observed.first().substringAfter("，"))
                if(history.isNotEmpty()) Text(history.first(),Modifier.fillMaxWidth().glass(22).padding(16.dp),
                    fontSize=16.sp,lineHeight=25.sp)
                Column(Modifier.fillMaxWidth().glass().padding(18.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                    Text("明确记录的资料",fontWeight=FontWeight.SemiBold,fontSize=19.sp)
                    lines.filterNot { it in observed || it in history }.forEach { Text(it,fontSize=16.sp,lineHeight=25.sp) }
                    Text("最近 90 天的记录会自动核对。新发现的变化需要你确认，原始记录会保留。",
                        color=XiaojiColors.Sub,fontSize=14.sp,lineHeight=21.sp)
                }
            } else {
                Highlight(if(offset==0) "本期$tab" else tab,lines.first())
                for(line in lines.drop(1)) {
                    val tip=line.startsWith("建议")
                    val gap=line.startsWith("缺少")
                    if(gap) Text(line,color=XiaojiColors.Sub,fontSize=14.sp,lineHeight=21.sp)
                    else Text(line,Modifier.fillMaxWidth().glass(22).padding(16.dp),fontSize=17.sp,lineHeight=26.sp,
                        color=if(tip) XiaojiColors.Teal else XiaojiColors.Text)
                }
            }
            Text(if(preview!=null) "本机计算 · 示例记录" else syncDescription(status),color=XiaojiColors.Sub,fontSize=13.sp)
            if(!value?.items.isNullOrEmpty()) {
                GlassButton(if(expanded) "收起依据" else "查看依据 · ${value!!.items.size} 条样本",
                    {expanded=!expanded},modifier=Modifier.fillMaxWidth())
                if(expanded) value!!.items.forEach {
                    Column(Modifier.fillMaxWidth().glass().padding(16.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                        Text(it.label,fontSize=14.sp,color=XiaojiColors.Teal)
                        Text(it.text,lineHeight=24.sp)
                        Text(it.ref,fontSize=12.sp,color=XiaojiColors.Sub)
                    }
                }
            }
            Column(Modifier.fillMaxWidth().glass().padding(18.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                Text("记录后反馈",fontSize=18.sp,fontWeight=FontWeight.SemiBold)
                FeedbackSelector(settings)
            }
        }
    }
}

@Composable
private fun Highlight(title:String,text:String) {
    Column(Modifier.fillMaxWidth().glass(28,true).padding(21.dp),verticalArrangement=Arrangement.spacedBy(9.dp)) {
        Text(title,color=Color.White.copy(alpha=.88f),fontSize=14.sp)
        Text(text,color=Color.White,fontSize=21.sp,fontWeight=FontWeight.Medium,lineHeight=31.sp)
    }
}
