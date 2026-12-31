package com.incxy.xiaoji

import android.content.Context
import java.time.LocalDate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Keep suggestions transient. Only rejected version fingerprints survive a process restart. */
internal object PortraitReview {
    private val state=MutableStateFlow<List<PortraitChange>>(emptyList())
    val pending=state.asStateFlow()
    private val submissions=Any()
    private var lastScan:LocalDate?=null
    private fun prefs(context:Context)=context.getSharedPreferences("portrait_review",Context.MODE_PRIVATE)
    private fun kept(context:Context)=prefs(context).getStringSet("kept",emptySet()).orEmpty()

    fun refresh(context:Context, entries:List<Entry>, changed:Boolean=true) {
        val today=LocalDate.now(Recall.zone)
        if (!changed && synchronized(state) { lastScan==today }) return
        val detected=PortraitChanges.scan(entries,today)
        synchronized(state) {
            val ignored=kept(context)
            val enabled=Settings(context).localMemory
            state.value=if (enabled) detected.filterNot { it.token in ignored } else emptyList()
            lastScan=today.takeIf { enabled }
            if (ignored.isNotEmpty()) {
                val remaining=ignored.intersect(detected.map { it.token }.toSet())
                if(remaining.size!=ignored.size) prefs(context).edit().putStringSet("kept",remaining).apply()
            }
        }
    }
    fun reset(context:Context)=synchronized(state) {
        state.value=emptyList()
        lastScan=null
        prefs(context).edit().clear().apply()
    }
    fun keep(context:Context,item:PortraitChange)=synchronized(state) {
        if (item !in state.value) return@synchronized
        prefs(context).edit().putStringSet("kept",kept(context)+item.token).apply()
        state.value=state.value.filterNot { it.token==item.token }
    }

    fun request(item:PortraitChange, value:String, current:List<PortraitChange>, now:Long):VoiceRecord? {
        if (item !in current) return null
        val text=item.content(value) ?: return null
        return VoiceRecord(RecordStore.formatTime(now),now,text,text)
    }
    // Always append a deliberate portrait entry. Neither the source observation nor the
    // prior profile is edited. Retrying this exact record reuses its UUID and timestamp.
    fun confirm(context:Context,item:PortraitChange,value:String,valid:()->Boolean={ true }):String =
        synchronized(submissions) {
            if (!valid() || !Settings(context).localMemory || !LocalMemory.refreshForQuestion(context))
                return@synchronized "未能核对最新记忆，尚未更新。请刷新后重试。"
            val note=request(item,value,state.value,System.currentTimeMillis())
                ?: return@synchronized "资料或依据有变化，请重新核对。没有更新画像。"
            if (!valid() || !Settings(context).localMemory) return@synchronized "已取消，没有更新画像。"
            val client=MemoryClient(context)
            val saved=try {
                try { client.commit(note) } catch (_:java.io.IOException) { client.commit(note) }
            } catch (_:Exception) {
                LocalMemory.refresh(context)
                return@synchronized "未确认提交结果，请先刷新画像核对。"
            }
            val verified=LocalMemory.refreshForQuestion(context) &&
                InsightData(LocalMemory.entries,LocalDate.now(Recall.zone)).facts[item.key]?.let { (text,row) ->
                    row.id==saved.serverId && text==value.trim()
                }==true
            if (!verified) return@synchronized "记忆库已收到，尚未核实当前画像，请刷新查看。"
            "已更新「${item.key}」，原记录已保留。"
        }

    fun asks(text:String) = Recall.clean(text) in setOf("查看记忆冲突","查看画像更新","检查记忆冲突",
        "有什么记忆冲突","有哪些记忆冲突","有什么画像更新","有哪些画像更新","查看待确认记忆","有哪些记忆需要确认","检查画像更新")
    fun accepts(text:String) = text.trim().trimEnd('。','！','!').replace(" ","")=="确认更新画像"
}
