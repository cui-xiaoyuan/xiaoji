package com.incxy.xiaoji

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * DeepSeek 网页搜索接口，给「回答类」问题补充实时信息。
 * 文档：https://api-docs.deepseek.com/zh-cn/guides/search/
 *
 * 天气这类高频、变化慢的问题做短缓存，避免每次问都重新联网。
 */
object WebSearchClient {

    data class Result(
        val title: String,
        val url: String,
        val dateText: String,
        val summary: String
    )

    private data class CacheEntry(val at: Long, val results: List<Result>)

    private const val CACHE_LIMIT = 24
    private const val CACHE_TTL_MS = 2 * 60 * 1000L            // 普通搜索结果缓存 2 分钟
    private const val WEATHER_TTL_MS = 30 * 60 * 1000L        // 天气类缓存 30 分钟

    private val weatherRegex = Regex("天气|气温|温度|多少度|几度|冷不冷|热不热|下雨|降雨|台风|空气质量|雾霾|风力|湿度")

    private val cache = object : LinkedHashMap<String, CacheEntry>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CacheEntry>?): Boolean =
            size > CACHE_LIMIT
    }

    fun search(
        apiKey: String,
        baseUrl: String,
        query: String,
        count: Int = 3,
        requests: TurnRequests = TurnRequests(),
        fresh: Boolean = false
    ): List<Result> {
        if (apiKey.isBlank() || query.isBlank()) return emptyList()

        val key = baseUrl + "|" + query.trim()
        val ttl = if (weatherRegex.containsMatchIn(key)) WEATHER_TTL_MS else CACHE_TTL_MS
        synchronized(cache) {
            val hit = cache[key]
            if (!fresh && hit != null && System.currentTimeMillis() - hit.at < ttl) {
                return hit.results
            }
        }

        val results = request(apiKey, baseUrl, query, count, requests)
        if (results.isNotEmpty()) {
            synchronized(cache) { cache[key] = CacheEntry(System.currentTimeMillis(), results) }
        }
        return results
    }

    private fun request(
        apiKey: String,
        baseUrl: String,
        query: String,
        count: Int, requests: TurnRequests
    ): List<Result> {
        val url = URL("$baseUrl/v1/tools/search")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            requestMethod = "POST"
            connectTimeout = 3_000
            readTimeout = 5_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("Accept", "application/json")
        }

        val payload = JSONObject().apply {
            put("query", query.take(128))
            put("ori_question", query.take(128))
            put("count", count.coerceIn(1, 10))
            put("need_content", false)
        }

        requests.attach(conn)
        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload.toString()) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.let {
                BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { r -> r.readText() }
            }.orEmpty()

            if (code !in 200..299) {
                throw AiClient.IOExceptionWithCode(code, "")
            }

            val results = JSONObject(body).getJSONArray("results")
            return buildList {
                for (i in 0 until results.length()) {
                    val item = results.optJSONObject(i) ?: continue
                    val title = item.optString("title").trim()
                    val summary = item.optString("summary").trim().ifBlank { item.optString("snippet").trim() }
                    if (title.isBlank() || summary.isBlank()) continue
                    add(
                        Result(
                            title = title,
                            url = item.optString("url").trim(),
                            dateText = formatDate(item.optString("date")),
                            summary = summary
                        )
                    )
                }
            }
        } finally {
            requests.detach(conn)
            conn.disconnect()
        }
    }

    /** 搜索接口返回 UTC 时间，这里转成本地日期，方便提示词里带日期 */
    private fun formatDate(raw: String): String {
        if (raw.isBlank()) return "日期未知"
        return runCatching {
            val parser = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)
            val date = parser.parse(raw) ?: return@runCatching raw.take(10)
            SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(date)
        }.getOrElse { raw.take(10) }
    }
}
