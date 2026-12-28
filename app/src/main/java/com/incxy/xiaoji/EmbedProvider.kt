package com.incxy.xiaoji

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.Log

/**
 * 向量计算放在独立进程（:embed）里跑。
 * sn 原因：sherpa 自带的 onnxruntime 和官方 onnxruntime 同名但版本标签不同，
 * 同一进程里无法共存，分开进程最省心。
 */
class EmbedProvider : ContentProvider() {

    companion object {
        private const val TAG = "EmbedProvider"
        const val METHOD_EMBED = "embed"
        const val METHOD_PING = "ping"
        const val KEY_TEXT = "text"
        const val KEY_QUERY = "query"
        const val KEY_VEC = "vec"
        const val KEY_READY = "ready"
        const val KEY_NONBLOCK = "nonblock"

        fun uri(context: Context): Uri =
            Uri.parse("content://${context.packageName}.embed")
    }

    private lateinit var embedder: TextEmbedder

    override fun onCreate(): Boolean {
        val ctx = context ?: return false
        embedder = TextEmbedder(ctx)
        Thread {
            runCatching { embedder.load() }
        }.start()
        Log.i(TAG, "向量进程启动")
        return true
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        when (method) {
            METHOD_PING -> return Bundle().apply { putBoolean(KEY_READY, waitReady(5000)) }
            METHOD_EMBED -> {
                val text = extras?.getString(KEY_TEXT) ?: return null
                val isQuery = extras?.getBoolean(KEY_QUERY, false) ?: false
                val nonBlocking = extras?.getBoolean(KEY_NONBLOCK, false) ?: false
                if (nonBlocking) {
                    // 检索路径：模型没就绪就直接放弃，交给关键词检索兜底
                    if (!embedder.ready) return null
                } else if (!waitReady(5000)) {
                    return null
                }
                val vec = embedder.embed(text, isQuery) ?: return null
                return Bundle().apply { putFloatArray(KEY_VEC, vec) }
            }
        }
        return null
    }

    private fun waitReady(timeoutMs: Long): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (!embedder.ready && SystemClock.elapsedRealtime() < deadline) {
            Thread.sleep(20)
        }
        return embedder.ready
    }

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?
    ): Int = 0
}
