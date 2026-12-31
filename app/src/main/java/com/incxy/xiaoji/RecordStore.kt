package com.incxy.xiaoji

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.database.sqlite.SQLiteDatabase
import android.content.ContentValues
import java.util.UUID
import java.util.TimeZone
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class VoiceRecord(
    val timeText: String,
    val timestamp: Long,
    val content: String,
    val raw: String,
    val type: String = "记录",
    val id: String = UUID.randomUUID().toString(),
    val serverId: String = "",
    val version: Int = 0,
    val canUndo: Boolean = false,
    val classification: TaggedNote? = null
)

data class Notebook(
    val entries: List<VoiceRecord> = emptyList(),
    val pendingIds: Set<String> = emptySet()
) {
    fun filter(query: String, onlyPending: Boolean): List<VoiceRecord> {
        val term = query.trim()
        return entries.asReversed().filter {
            (!onlyPending || it.id in pendingIds) &&
                (term.isEmpty() || it.content.contains(term, true) || it.raw.contains(term, true) ||
                    it.timeText.contains(term))
        }
    }
}

data class AppendResult(val record: VoiceRecord, val uploaded: Boolean, val notConfigured: Boolean = false)

/** 确认上报后才删除待处理项。历史正文只在内存中保留。 */
class RecordStore(
    context: Context,
    private val client: VoiceRemote = MemoryClient(context),
    private val online: () -> Boolean = networkCheck(context.applicationContext)
) {
    private val app = context.applicationContext
    val configured get() = client.connected

    companion object {
        private val state = MutableStateFlow(Notebook())
        val notebook: StateFlow<Notebook> = state
        private val guard = Any()
        private val tasks = TaskStorage()
        internal val activeTask get() = tasks.active
        private val uploading = Any()
        // A successful incremental pull acknowledges only writes that preceded that pull.
        private val changes = mutableMapOf<String,Int>()
        internal fun unsyncedChanges() = synchronized(guard) { changes.toMap() }
        internal fun synced(before:Map<String,Int>) = synchronized(guard) {
            before.forEach { (id,v) -> if (changes[id]==v) changes.remove(id) }
        }
        private var database: SQLiteDatabase? = null
        private val refreshing = Any()
        private var lastId:String? = null
        private var lastAt=0L
        private fun touch(id:String?) {
            lastId=id
            lastAt=android.os.SystemClock.elapsedRealtime()
        }
        fun keyOf(record: VoiceRecord): Long =
            UUID.nameUUIDFromBytes(record.id.toByteArray()).let { it.mostSignificantBits xor it.leastSignificantBits }
        fun formatTime(ts: Long): String = if (ts <= 0) "时间未知" else
            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).apply {
                timeZone = TimeZone.getTimeZone("Asia/Shanghai")
            }.format(Date(ts))
    }

    private fun db(): SQLiteDatabase = synchronized(guard) {
        database ?: SQLiteDatabase.openOrCreateDatabase(File(app.noBackupFilesDir, "outbox-v2.db"), null)
            .apply {
                rawQuery("PRAGMA secure_delete=ON",null).use { it.moveToFirst() }
                execSQL("CREATE TABLE IF NOT EXISTS pending(id TEXT PRIMARY KEY, ts INTEGER NOT NULL, body TEXT NOT NULL, raw TEXT NOT NULL)")
                val columns=rawQuery("PRAGMA table_info(pending)",null).use { c ->
                    buildSet { while (c.moveToNext()) add(c.getString(1)) }
                }
                // Existing rows may already have reached the server. Never rewrite them.
                if ("draft" !in columns) execSQL("ALTER TABLE pending ADD COLUMN draft INTEGER NOT NULL DEFAULT 0")
                if ("prepared" !in columns) execSQL("ALTER TABLE pending ADD COLUMN prepared TEXT")
                database = this
            }
    }

    private fun pending(): List<VoiceRecord> = db().rawQuery(
        "SELECT id,ts,body,raw FROM pending ORDER BY rowid", null
    ).use { c ->
        buildList {
            while (c.moveToNext()) {
                val ts = c.getLong(1)
                add(VoiceRecord(formatTime(ts),ts,c.getString(2),c.getString(3),id=c.getString(0)))
            }
        }
    }

    fun all() = state.value.entries
    fun count() = all().size

    private fun publish(items: List<VoiceRecord>, pendingIds: Set<String> = state.value.pendingIds) {
        state.value = Notebook(items.distinctBy { it.id }.sortedBy { it.timestamp }, pendingIds)
    }

    internal fun restoreTask() = synchronized(guard) { tasks.read(db()) }

    // Use the same lock and database as the outbox. No HTTP while holding guard.
    internal fun taskInput(text: String, expected: TaskSession? = null, fromScreen: Boolean = false,
                           valid: () -> Boolean = { true }): TaskReply? = synchronized(guard) {
        try {
            val database = db()
            val current = try {
                tasks.read(database)
            } catch (e: Exception) {
                if (!fromScreen && !Tasks.mayBeTask(text)) return null
                throw e
            }
            if (!valid()) return null
            if (fromScreen && current != expected) return TaskReply("任务已变化，请核对后再试。")
            val step = Tasks.apply(current,text,System.currentTimeMillis()) ?: return null
            val record = tasks.commit(database,step)
            if (record != null) {
                touch(record.id)
                publish(listOf(record)+all(),state.value.pendingIds+record.id)
            } else if (step.next != current) {
                // Never let a generic correction hit an older, unrelated journal entry.
                touch(null)
            }
            TaskReply(step.reply + if (record != null) "已存到手机。" else "",
                record, step.next != current)
        } catch (_: Exception) {
            TaskReply("无法读写本机任务，请检查手机存储后重试。")
        }
    }

    fun restorePending() = synchronized(guard) {
        val local = pending()
        publish(local + all(), local.mapTo(mutableSetOf()) { it.id })
    }

    // Serialize page reads, never hold the local write lock while waiting for the server.
    fun refresh(full: Boolean = false): Boolean = synchronized(refreshing) {
        restorePending()
        if (!configured) return false
        val before = state.value
        val remote = client.list(full)
        synchronized(guard) {
            val known = before.entries.mapTo(mutableSetOf()) { it.id }
            val duringRead = all().filter { it.id !in known || it.id in before.pendingIds }
            val older = if (full || remote.size < 100) emptyList() else all()
            publish(duringRead + remote + older)
        }
        true
    }

    fun saveNote(text: String): VoiceRecord {
        require(text.isNotBlank() && text.length <= 16000)
        return stage(text, text)
    }

    internal fun enqueue(text:String):VoiceRecord {
        require(text.isNotBlank() && text.length<=16000)
        return stage(text,text,true)
    }

    fun stage(text: String, raw: String, draft:Boolean=false): VoiceRecord = synchronized(guard) {
        val now = System.currentTimeMillis()
        val record = VoiceRecord(formatTime(now),now,text.trim(),raw.trim())
        db().insertOrThrow("pending",null,ContentValues().apply {
            put("id",record.id); put("ts",now); put("body",record.content); put("raw",record.raw); put("draft",if(draft) 1 else 0)
        })
        touch(record.id)
        publish(listOf(record) + all(), state.value.pendingIds + record.id)
        record
    }

    fun finish(record: VoiceRecord): AppendResult {
        val sent = runCatching { configured && online() && deliver(record) }.getOrDefault(false)
        return AppendResult(all().find { it.id == record.id } ?: record, sent, !configured)
    }

    internal var prepareDraft:(String)->SmartNote.Prepared = { text ->
        val settings=Settings(app)
        val note=SmartNote.prepare(text,settings.aiCategories) { body ->
            AiClient.noteCompletion(settings.apiKey,settings.baseUrl,settings.model,body,SmartNote.prompt,1400)
        }
        if (note.organized && !settings.aiCategories) SmartNote.prepare(text,false) { null } else note
    }
    internal var onOrganized: ((VoiceRecord,SmartNote.Prepared)->Unit)? = null

    // Multiple screens and the service may flush the same snapshot. Read the authoritative
    // body under the upload lock. AI and HTTP never hold the lock needed to enqueue a note.
    private fun deliver(queued: VoiceRecord): Boolean = synchronized(uploading) {
        val id=queued.id
        val (record,draft,metadata)=db().rawQuery("SELECT body,raw,draft,prepared FROM pending WHERE id=?",arrayOf(id)).use { c ->
            if (!c.moveToFirst()) return@synchronized true
            Triple(queued.copy(content=c.getString(0),raw=c.getString(1)),c.getInt(2)==1,c.getString(3))
        }
        val prepared=if (draft) prepareDraft(record.content) else metadata?.let {
            runCatching {
                val json=org.json.JSONObject(it)
                SmartNote.Prepared(record.content,MemoryTags.fromServer(record.content,json) ?: MemoryTags.local(record.content),
                    json.optBoolean("organized"),json.optString("unclear"))
            }.getOrNull()
        }
        val ready=if (prepared==null) record else record.copy(content=prepared.body,raw=prepared.body)
        // Freeze both fields atomically BEFORE the first network write, including on a lost ACK.
        if (draft) synchronized(guard) {
            check(db().update("pending",ContentValues().apply {
                put("body",ready.content); put("raw",ready.raw); put("draft",0)
                val note=requireNotNull(prepared)
                put("prepared",org.json.JSONObject().put("tags",MemoryTags.encode(ready.content,note.tags))
                    .put("origin",note.tags.source.name).put("revision",0)
                    .put("organized",note.organized).put("unclear",note.unclear).toString())
            },"id=? AND draft=1",arrayOf(id))==1)
            publish(all().map { if(it.id==id) ready else it })
        }
        val confirmed=client.commit(ready)
        synchronized(guard) {
            changes[id]=confirmed.version
            db().delete("pending","id=?",arrayOf(id))
            publish(all().map { if (it.id==id) confirmed else it },state.value.pendingIds-id)
        }
        if (client is MemoryClient) LocalMemory.refresh(app)
        if (prepared!=null && confirmed.version==1) {
            runCatching { onOrganized?.invoke(confirmed,prepared) }
            if (client is MemoryClient) runCatching {
                saveTags(confirmed,if (Settings(app).aiCategories) prepared.tags else MemoryTags.local(confirmed.content))
            }
        }
        true
    }

    internal fun recentTarget(): VoiceRecord? = synchronized(guard) {
        if (android.os.SystemClock.elapsedRealtime()-lastAt !in 0..300_000L) null
        else all().singleOrNull { it.id==lastId }
    }

    internal fun revisions(record:VoiceRecord) = (client as MemoryClient).revisions(record)

    private fun applyRevision(record: VoiceRecord, updated: VoiceRecord?) {
        synchronized(guard) {
            publish(all().mapNotNull { if (it.id == record.id) updated else it })
            changes[record.id] = updated?.version ?: -1
            touch(updated?.id)
        }
        if (client is MemoryClient) LocalMemory.refresh(app)
    }

    internal fun saveTags(record: VoiceRecord, note: TaggedNote): Boolean = synchronized(refreshing) {
        if (record.version <= 0 || record.serverId.isBlank() || note.tags.isEmpty() ||
            all().none { it == record }) return@synchronized false
        val saved = try { (client as MemoryClient).saveTags(record,note) }
            catch (_: Exception) { return@synchronized false }
        synchronized(guard) {
            publish(all().map { if (it == record) it.copy(classification = saved) else it })
        }
        true
    }

    internal fun classifySaved(record: VoiceRecord, settings: Settings, auto: Boolean = false): Boolean {
        if (record.version <= 0 || record.classification?.source == TagSource.User) return false
        val ai = if (settings.aiCategories && MemoryTags.canSend(record.content)) {
            AiClient.classify(settings, record.content)?.let { MemoryTags.verified(record.content, it.items) }
        } else null
        val note = ai?.takeIf { settings.aiCategories } ?: if (auto) MemoryTags.local(record.content) else return false
        return saveTags(record, note)
    }

    internal fun revise(record:VoiceRecord,edit:Edit):EditResult = synchronized(refreshing) {
        if (record.version<1 || record.serverId.isBlank() || record.id in state.value.pendingIds)
            return@synchronized EditResult("这条记录还没同步，稍后再改。",false)
        if (!online()) return@synchronized EditResult("当前离线，没有提交修改。",false)
        try {
            val updated=client.revise(record,edit)
            applyRevision(record, updated)
            val status=when {
                updated==null -> "已撤销这条新增记录"
                edit.mode=="undo" -> "已恢复到修改前"
                edit.mode=="supplement" -> "补充好了"
                else -> "已经更正"
            }
            EditResult(status,true,updated==null)
        } catch (e:JournalRejected) {
            if (e.status==409) {
                runCatching { refresh(full=true) }
                if (client is MemoryClient) LocalMemory.refresh(app)
            }
            val status=when(e.status) {
                409 -> "记录已被修改，请核对最新版本后再试。"
                400 -> "这项修改无法应用，请检查内容或历史版本。"
                else -> "设备授权异常，未修改。"
            }
            EditResult(status,false)
        } catch (_: Exception) {
            EditResult("未能确认结果，请刷新全部记录后核对。",false)
        }
    }

    fun flushOutbox(): Int = synchronized(uploading) {
        if (!configured || !online()) return 0
        val ready = synchronized(guard) { pending() }
        var sent = 0
        for (record in ready) {
            if (!runCatching { deliver(record) }.getOrDefault(false)) break
            sent++
        }
        return sent
    }

}

private fun networkCheck(app: Context): () -> Boolean = {
    val cm = app.getSystemService(ConnectivityManager::class.java)
    val caps = cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) }
    caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
}
