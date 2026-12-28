package com.incxy.xiaoji

import android.content.Context
import android.os.Bundle
import android.util.Log

/**
 * 主进程通过 ContentProvider 调用独立进程算向量。
 * 检索时用 nonBlocking：模型还没加载好就立刻返回，避免一次问话白等 5 秒。
 */
object EmbedClient {

    private const val TAG = "EmbedClient"

    fun embed(
        context: Context,
        text: String,
        isQuery: Boolean,
        nonBlocking: Boolean = false
    ): FloatArray? {
        return runCatching {
            val extras = Bundle().apply {
                putString(EmbedProvider.KEY_TEXT, text)
                putBoolean(EmbedProvider.KEY_QUERY, isQuery)
                putBoolean(EmbedProvider.KEY_NONBLOCK, nonBlocking)
            }
            context.contentResolver
                .call(EmbedProvider.uri(context), EmbedProvider.METHOD_EMBED, null, extras)
                ?.getFloatArray(EmbedProvider.KEY_VEC)
        }.onFailure {
            Log.w(TAG, "向量调用失败：${it.message}")
        }.getOrNull()
    }

    fun warmUp(context: Context) {
        Thread {
            runCatching {
                context.contentResolver.call(
                    EmbedProvider.uri(context), EmbedProvider.METHOD_PING, null, Bundle()
                )
            }
        }.start()
    }
}
