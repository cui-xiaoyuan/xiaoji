package com.incxy.xiaoji

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** 助手当前所处的阶段 */
enum class Phase {
    OFF,        // 服务未运行
    LOADING,    // 模型加载中
    IDLE,       // 待命中，等待唤醒
    LISTENING,  // 已唤醒，正在听
    THINKING,   // 识别/AI 处理中
    SPEAKING,   // 正在播报
    ERROR       // 出错
}

data class AssistantSnapshot(
    val phase: Phase = Phase.OFF,
    val hint: String = "服务未启动",
    val userText: String = "",
    val processedText: String = "",
    val reply: String = "",
    val level: Float = 0f,
    val error: String? = null,
    val wakeAt: Long = 0L,
    val recordId: String? = null,
    val replySeq: Long = 0L,
    val ttsReady: Boolean = false,
    val ttsStatus: String = "语音引擎未初始化",
    /** 本轮各阶段耗时，例如「识别 320ms · 首字 780ms · 出声 1050ms」 */
    val continuing: Boolean = false,
    val source: String = "",
    val echo: String = "尚未启动",
    val timing: String = ""
)

/**
 * 服务和界面之间的状态总线（同进程单例）。
 */
object AssistantBus {
    private val _state = MutableStateFlow(AssistantSnapshot())
    val state: StateFlow<AssistantSnapshot> = _state

    fun update(transform: (AssistantSnapshot) -> AssistantSnapshot) {
        _state.update { old ->
            val next=transform(old)
            when {
                !next.inConversation -> next.copy(userText="",processedText="",reply="",recordId=null,source="")
                next.userText.isEmpty() -> next.copy(processedText="")
                else -> next
            }
        }
    }

    fun reset() {
        _state.value = AssistantSnapshot()
    }
}


val AssistantSnapshot.inConversation: Boolean
    get() = phase == Phase.LISTENING || phase == Phase.THINKING || phase == Phase.SPEAKING
