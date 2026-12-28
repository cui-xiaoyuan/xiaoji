package com.incxy.xiaoji

import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.CancellationException

/** Each turn owns its connections. A late cancellation cannot disconnect the next turn. */
class TurnRequests {
    private val open = mutableSetOf<HttpURLConnection>()
    @Volatile private var cancelled = false

    @Synchronized fun attach(conn:HttpURLConnection) {
        if (cancelled) throw CancellationException()
        open.add(conn)
    }
    @Synchronized fun detach(conn:HttpURLConnection) { open.remove(conn) }

    fun cancel() {
        val pending = synchronized(this) {
            cancelled = true
            open.toList().also { open.clear() }
        }
        if (pending.isNotEmpty()) Thread {
            pending.forEach { runCatching { it.disconnect() } }
        }.start()
    }
}

internal fun networkFailure(error:Throwable):String = when(error) {
    is SocketTimeoutException -> "连接超时"
    is UnknownHostException -> "无法解析服务地址"
    is AiClient.IOExceptionWithCode -> when(error.code) {
        401,403 -> "密钥或权限有误（${error.code}）"
        402 -> "余额不足（402）"
        400,404,422 -> "请检查接口和模型（${error.code}）"
        429 -> "请求过于频繁（429）"
        else -> "服务返回 ${error.code}"
    }
    is org.json.JSONException -> "服务响应格式异常"
    else -> "连接失败，请检查网络"
}
