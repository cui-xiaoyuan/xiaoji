package com.incxy.xiaoji

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.net.URL
import javax.net.ssl.HttpsURLConnection

interface VoiceRemote {
    val connected: Boolean
    fun append(record: VoiceRecord)
    fun commit(record:VoiceRecord): VoiceRecord { append(record); return record }
    fun revise(record: VoiceRecord, edit: Edit): VoiceRecord?
    fun list(full: Boolean): List<VoiceRecord>
}

/** 语音读写和只读同步使用独立凭据，密钥不编进安装包，也不随系统备份。 */
class MemoryClient(context: Context) : VoiceRemote {
    private val endpoint = File(context.noBackupFilesDir, "memory-host")
    private val host get() = if (endpoint.isFile) endpoint.readText().trim() else ""
    private val key = File(context.noBackupFilesDir, "memory-device")
    override val connected: Boolean get() = host.isNotBlank() && key.isFile && key.length() == 64L

    private val mirrorKey = File(context.noBackupFilesDir,"memory-mirror")
    internal val paired get() = connected && mirrorKey.length() == 64L

    internal fun syncPage(after: Long, stamp: String) = request(JSONObject()
        .put("action","sync_page").put("after",after).put("stamp",stamp), mirror = true)

    internal fun request(body: JSONObject, mirror: Boolean = false): JSONObject {
        val role = if (mirror) "mirror" else "phone"
        val secret = (if (mirror) mirrorKey else key).readText().trim()
        check(secret.matches(Regex("[0-9a-f]{64}"))) { "设备凭据无效" }
        val server = host
        require(server.matches(Regex("[a-zA-Z0-9.-]+"))) { "请配置记忆服务域名" }
        val conn = URL("https://$server/v1/memory").openConnection() as HttpsURLConnection
        try {
            conn.instanceFollowRedirects = false
            conn.useCaches = false
            conn.connectTimeout = 4500
            conn.readTimeout = 9000
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.setRequestProperty("Authorization", "Bearer $role.$secret")
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            val code=conn.responseCode
            if (code in 400..499) throw JournalRejected(code)
            check(code==200) { "记忆服务暂不可用" }
            val result = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            check(result.getBoolean("ok")) { "记忆服务未确认写入" }
            return result
        } finally {
            conn.disconnect()
        }
    }

    fun ownerName(): String? {
        val response = request(JSONObject().put("action", "owner_name"))
        return if (response.isNull("name")) null else response.getString("name")
    }

    override fun append(record: VoiceRecord) { commit(record) }

    override fun commit(record: VoiceRecord): VoiceRecord {
        val receipt=request(JSONObject().put("action","note_change").put("mode","add")
            .put("request_id",record.id).put("ts",record.timestamp)
            .put("raw",record.raw).put("content",record.content))
        return updated(record,receipt)
    }

    private fun updated(record: VoiceRecord, receipt:JSONObject):VoiceRecord {
        val first=receipt.getJSONArray("changed").getJSONObject(0)
        return record.copy(serverId=first.getString("id"),version=first.getInt("version"),classification=null,
            canUndo=receipt.optBoolean("mobile") && receipt.optString("operation")!="undo",
            type=receipt.optString("category",record.type), content=receipt.optString("summary",record.content))
    }

    override fun revise(record:VoiceRecord, edit:Edit):VoiceRecord? {
        val req=JSONObject().put("action","note_change").put("mode",edit.mode)
            .put("id",record.serverId).put("version",record.version)
            .put("request_id",java.util.UUID.randomUUID().toString())
        if (edit.mode!="undo") req.put("text",edit.text)
        val result=try { request(req) } catch (_:java.io.IOException) { request(req) }
        return if (result.getBoolean("removed")) null else updated(record,result)
    }

    internal fun revisions(record: VoiceRecord):List<Revision> {
        val rows=request(JSONObject().put("action","note_history").put("id",record.serverId)).getJSONArray("rows")
        return List(rows.length()) { i ->
            val r=rows.getJSONObject(i)
            val time=java.time.LocalDateTime.parse(r.getString("at").replace(' ','T')).atZone(java.time.ZoneOffset.UTC)
            Revision(r.getInt("version"),RecordStore.formatTime(time.toInstant().toEpochMilli()),r.getString("content"))
        }
    }

    internal fun saveTags(record: VoiceRecord, note: TaggedNote): TaggedNote {
        val response = request(JSONObject().put("action","classify_note")
            .put("id",record.serverId).put("version",record.version)
            .put("origin",note.source.name).put("revision",record.classification?.revision ?: 0)
            .put("tags",MemoryTags.encode(record.content, note)))
        return requireNotNull(MemoryTags.fromServer(record.content, response))
    }

    override fun list(full: Boolean): List<VoiceRecord> {
        val result = mutableListOf<VoiceRecord>()
        val body = JSONObject().put("action", "voice_page").put("limit", 100)
        var cursor = Long.MAX_VALUE
        do {
            val page = request(body)
            val rows = page.getJSONArray("rows")
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                val ts = row.optLong("ts", 0L)
                result.add(VoiceRecord(RecordStore.formatTime(ts), ts, row.getString("content"),
                    row.optString("raw",""), row.optString("type","记录"), row.getString("id"),
                    row.optString("rid",""),row.optInt("version",0),row.optBoolean("can_undo"),
                    MemoryTags.fromServer(row.getString("content"),row)))
            }
            if (!full || page.isNull("before")) break
            val next = page.getLong("before")
            check(next in 1 until cursor)
            cursor = next
            body.put("before", cursor)
        } while (true)
        return result
    }
}
