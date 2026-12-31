package com.incxy.xiaoji

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/** User-initiated diagnostic. Only fixed public examples, no conversation or saved notes. */
internal object ConnectionCheck {
    fun run(context:Context, settings:Settings, requests:TurnRequests = TurnRequests()):List<String> {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val validated = cm?.getNetworkCapabilities(cm.activeNetwork)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)==true
        val key = settings.apiKey
        val host = settings.baseUrl
        val model = settings.model
        fun probe(block:()->String):String = runCatching(block).getOrElse(::networkFailure)
        return buildList {
            add("手机网络 · "+if (validated) "系统已验证" else "系统尚未验证")
            add("记忆库 · "+if (MemoryClient(context).connected) "已绑定" else "未绑定")
            add("语音复核 · "+if (settings.hybrid) "已开启，未上传音频" else "本地识别")
            if (key.isBlank()) {
                add("AI · 请先配置密钥")
                return@buildList
            }
            add("模型 · $model · "+probe {
                val route=IntentRouter.decide("明天天气怎么样","无") {
                    AiClient.noteCompletion(key,host,model,it,IntentRouter.prompt,16,requests)
                }
                if (route==IntentRoute.WEB) "意图识别正常" else "未能确认查询意图"
            })
            add("网页搜索 · "+if (!settings.webSearch) "已关闭" else probe {
                val results = WebSearchClient.search(key,host,"DeepSeek API 官方文档",1,requests,true)
                if (results.isEmpty()) "已连接，无结果" else "已获得结果"
            })
        }
    }
}
