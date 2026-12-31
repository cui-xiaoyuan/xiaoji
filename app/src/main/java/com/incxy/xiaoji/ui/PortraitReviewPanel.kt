package com.incxy.xiaoji.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun PortraitReviewPanel(items:List<PortraitChange>,preview:Boolean=false) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var index by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf<PortraitChange?>(null) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val at=index.coerceAtMost(items.lastIndex)
    val item=items.getOrNull(at)
    if (message.isNotBlank()) Text(message,Modifier.fillMaxWidth().glass(18).padding(14.dp),
        fontSize=15.sp,lineHeight=23.sp,color=XiaojiColors.Teal)
    if(item!=null) {
        val tint=if(item.conflict) Color(0xFF944716) else XiaojiColors.Teal
        Column(Modifier.fillMaxWidth().glass(24).padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text("待确认 · ${item.key}",Modifier.weight(1f),fontSize=19.sp,fontWeight=FontWeight.SemiBold)
                Text(if(item.conflict) "可能冲突" else "新变化",
                    Modifier.background(tint.copy(alpha=.09f),RoundedCornerShape(20.dp)).padding(horizontal=10.dp,vertical=5.dp),
                    color=tint,fontSize=13.sp,fontWeight=FontWeight.Medium)
            }
            Text(item.why,color=XiaojiColors.Sub,fontSize=14.sp,lineHeight=21.sp)
            item.old?.let {
                Text("当前画像"+if(it.day.isBlank()) "" else "  ·  ${it.day}",fontSize=13.sp,color=XiaojiColors.Sub)
                Text(it.text,fontSize=16.sp,lineHeight=23.sp)
            }
            Column(Modifier.fillMaxWidth().background(Color(0xFFF0F5FF),RoundedCornerShape(15.dp)).padding(13.dp),
                verticalArrangement=Arrangement.spacedBy(5.dp)) {
                if(!item.manual) {
                    Text("建议更新为",fontSize=13.sp,color=XiaojiColors.Teal)
                    Text(item.value,fontSize=17.sp,lineHeight=25.sp,fontWeight=FontWeight.Medium)
                }
                item.sources.forEach { Text("${it.day}  「${it.text}」",fontSize=14.sp,
                    lineHeight=21.sp,color=XiaojiColors.Sub) }
            }
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.SpaceBetween) {
                TextButton(enabled=!busy,onClick={
                    if(!preview) {
                        PortraitReview.keep(context,item)
                        message="已保留原样。有新依据时会重新核对。"
                    }
                }) { Text(if(item.old==null) "忽略这次" else "保留原样") }
                GlassButton(if(item.manual) "手动核对" else "核对并更新",{ editing=item },primary=true,enabled=!busy)
            }
            if(items.size>1) Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.SpaceBetween) {
                Text("${at+1} / ${items.size} 项待确认",fontSize=14.sp,color=XiaojiColors.Sub)
                TextButton(enabled=!busy,onClick={index=(at+1)%items.size}) {Text(if(at==items.lastIndex) "回到第一项" else "下一项")}
            }
        }
    }
    editing?.let { draft ->
        var value by remember(draft) { mutableStateOf(draft.value) }
        AlertDialog(properties=DialogProperties(securePolicy=SecureFlagPolicy.SecureOn),
            onDismissRequest={if(!busy) editing=null},
            title={Text("更新「${draft.key}」？")},
            text={
                Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    draft.old?.let { Text("当前内容为「${it.text}」。") }
                    if(draft.manual) Text("单次活动不能证明限制已经解除。请亲自填写仍然适用的全部限制。",
                        color=XiaojiColors.Error)
                    OutlinedTextField(value,{ value=it },label={Text("更新后的完整内容")},minLines=2,maxLines=5,
                        enabled=!busy,modifier=Modifier.fillMaxWidth())
                    Text("确认后会在正式记忆库新增一条画像记录，今后按新内容回答。原始记录保留。",color=XiaojiColors.Sub)
                    if(draft !in items && !busy) Text("依据已变化，请返回重新核对。",color=XiaojiColors.Error)
                    else if(draft.content(value)==null) Text("请填写不同于原值的有效内容，最多 120 字。",color=XiaojiColors.Sub)
                }
            },
            dismissButton={ TextButton(enabled=!busy,onClick={editing=null}) {Text("取消")} },
            confirmButton={
                TextButton(enabled=!busy && !preview && draft in items && draft.content(value)!=null,onClick={
                    busy=true
                    val submitted=value
                    scope.launch {
                        message=withContext(Dispatchers.IO) {
                            runCatching { PortraitReview.confirm(context,draft,submitted) }
                                .getOrDefault("未确认结果，请刷新核对。")
                        }
                        busy=false
                        editing=null
                    }
                }) {Text(if (busy) "正在核对…" else "确认更新画像")}
            })
    }
}
