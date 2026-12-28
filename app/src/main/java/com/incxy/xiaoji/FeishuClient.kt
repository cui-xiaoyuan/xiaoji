package com.incxy.xiaoji

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class FeishuException(val code: Int, message: String) : Exception("飞书接口 $code：$message")

/**
 * 飞书多维表格客户端。用自建应用的 tenant_access_token 直连 OpenAPI，
 * 不依赖任何本地缓存；记录读写都走这张表。
 */
object FeishuClient {

    private const val TAG = "FeishuClient"
    private const val OPEN_API = "https://open.feishu.cn/open-apis"

    // 需要重新换 token 的错误码
    private val TOKEN_INVALID = setOf(99991661, 99991663, 99991665, 99991668)

    private val lock = Any()
    private var token: String? = null
    private var tokenAppId: String? = null
    private var tokenExpireAt = 0L

    private val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)

    /** 测试连接：能读到表就算成功，返回当前记录数 */
    fun check(settings: Settings): Int {
        val root = request(
            settings, "GET",
            "/bitable/v1/apps/${settings.feishuBaseToken}/tables/${settings.feishuTableId}/records?page_size=1",
            null
        )
        return root.optJSONObject("data")?.optInt("total", 0) ?: 0
    }

    /** 拉取表里全部记录（自动翻页） */
    fun listRecords(settings: Settings): List<VoiceRecord> {
        val out = ArrayList<VoiceRecord>()
        var pageToken = ""
        var guard = 0
        do {
            val path = buildString {
                append("/bitable/v1/apps/").append(settings.feishuBaseToken)
                append("/tables/").append(settings.feishuTableId)
                append("/records?page_size=500")
                if (pageToken.isNotBlank()) {
                    append("&page_token=").append(URLEncoder.encode(pageToken, "UTF-8"))
                }
            }
            val root = request(settings, "GET", path, null)
            val data = root.optJSONObject("data") ?: break
            val items = data.optJSONArray("items") ?: JSONArray()
            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: continue
                val fields = item.optJSONObject("fields") ?: continue
                val content = textOf(fields.opt("内容"))
                if (content.isBlank()) continue
                val raw = textOf(fields.opt("原文"))
                val type = textOf(fields.opt("类型"))
                val created = item.optLong("created_time", 0L)
                var ts = numberOf(fields.opt("时间")) ?: created
                if (ts <= 0L) ts = created
                if (ts <= 0L) ts = System.currentTimeMillis()
                out.add(
                    VoiceRecord(
                        timeText = timeFormat.format(Date(ts)),
                        timestamp = ts,
                        content = content,
                        raw = raw,
                        type = type
                    )
                )
            }
            pageToken = data.optString("page_token", "")
            val hasMore = data.optBoolean("has_more", false)
            guard++
        } while (hasMore && pageToken.isNotBlank() && guard < 50)

        return out.sortedBy { it.timestamp }
    }

    /** 新增一条记录，返回 record_id */
    fun createRecord(
        settings: Settings,
        timestamp: Long,
        content: String,
        raw: String,
        type: String
    ): String {
        val fields = JSONObject().apply {
            put("内容", content)
            put("时间", timestamp)
            put("原文", raw)
            put("类型", type)
        }
        val payload = JSONObject().put("fields", fields)
        val root = request(
            settings, "POST",
            "/bitable/v1/apps/${settings.feishuBaseToken}/tables/${settings.feishuTableId}/records",
            payload
        )
        return root.optJSONObject("data")
            ?.optJSONObject("record")
            ?.optString("record_id")
            .orEmpty()
    }

    private fun tenantToken(settings: Settings): String {
        synchronized(lock) {
            val now = System.currentTimeMillis()
            if (token != null && tokenAppId == settings.feishuAppId && now < tokenExpireAt) {
                return token!!
            }
            val payload = JSONObject().apply {
                put("app_id", settings.feishuAppId)
                put("app_secret", settings.feishuAppSecret)
            }
            val root = execute(
                "POST",
                "$OPEN_API/auth/v3/tenant_access_token/internal",
                payload,
                null
            )
            val code = root.optInt("code", -1)
            if (code != 0) throw FeishuException(code, root.optString("msg", "获取 token 失败"))
            val value = root.optString("tenant_access_token")
            if (value.isBlank()) throw FeishuException(-1, "没有拿到 tenant_access_token")
            token = value
            tokenAppId = settings.feishuAppId
            val expire = root.optInt("expire", 7200).coerceAtLeast(120)
            tokenExpireAt = now + (expire - 60) * 1000L
            Log.i(TAG, "tenant_access_token 已获取，有效期 ${expire}s")
            return value
        }
    }

    private fun invalidateToken() {
        synchronized(lock) {
            token = null
            tokenAppId = null
            tokenExpireAt = 0L
        }
    }

    private fun request(
        settings: Settings,
        method: String,
        path: String,
        body: JSONObject?
    ): JSONObject {
        val url = if (path.startsWith("http")) path else OPEN_API + path
        var current = tenantToken(settings)
        var root = try {
            execute(method, url, body, current)
        } catch (e: FeishuException) {
            if (e.code in TOKEN_INVALID) {
                invalidateToken()
                current = tenantToken(settings)
                execute(method, url, body, current)
            } else {
                throw e
            }
        }

        var code = root.optInt("code", -1)
        if (code in TOKEN_INVALID) {
            invalidateToken()
            current = tenantToken(settings)
            root = execute(method, url, body, current)
            code = root.optInt("code", -1)
        }
        if (code != 0) {
            throw FeishuException(code, root.optString("msg", "请求失败"))
        }
        return root
    }

    private fun execute(
        method: String,
        url: String,
        body: JSONObject?,
        token: String?
    ): JSONObject {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 8_000
            readTimeout = 20_000
            doOutput = body != null
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            if (token != null) setRequestProperty("Authorization", "Bearer $token")
        }
        try {
            if (body != null) {
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body.toString()) }
            }
            val httpCode = conn.responseCode
            val stream = if (httpCode in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.let {
                BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { r -> r.readText() }
            }.orEmpty()

            val json = runCatching { JSONObject(text) }.getOrNull()
            if (httpCode !in 200..299) {
                throw FeishuException(
                    json?.optInt("code", httpCode) ?: httpCode,
                    json?.optString("msg") ?: text.take(200)
                )
            }
            return json ?: throw FeishuException(-1, "飞书返回空响应")
        } finally {
            conn.disconnect()
        }
    }

    private fun textOf(value: Any?): String = when (value) {
        null -> ""
        is String -> value
        is JSONArray -> buildString {
            for (i in 0 until value.length()) {
                when (val item = value.opt(i)) {
                    is String -> append(item)
                    is JSONObject -> append(item.optString("text"))
                    else -> if (item != null) append(item.toString())
                }
            }
        }
        is JSONObject -> value.optString("text")
        else -> value.toString()
    }.trim()

    private fun numberOf(value: Any?): Long? = when (value) {
        is Number -> value.toLong()
        is String -> value.toLongOrNull()
            ?: runCatching {
                java.time.OffsetDateTime.parse(value).toInstant().toEpochMilli()
            }.getOrNull()
            ?: runCatching {
                java.time.LocalDateTime.parse(value.replace(' ', 'T'))
                    .atZone(java.time.ZoneId.systemDefault())
                    .toInstant()
                    .toEpochMilli()
            }.getOrNull()
        is JSONArray -> if (value.length() > 0) numberOf(value.opt(0)) else null
        else -> null
    }
}
