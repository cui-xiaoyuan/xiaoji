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
    val canUndo: Boolean = false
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
        internal fun recall(plan:Lookup,now:Long=System.currentTimeMillis()):Finding {
            val (rows, book, writes) = synchronized(guard) {
                Triple(LocalMemory.entries, state.value, changes.toMap())
            }
            val merged=EventRecall.merge(rows,book,writes.keys,writes.filterValues { it<0 }.keys)
            val result=if(plan.topic=="event") EventRecall.answer(plan,merged,now) else Recall.answer(plan,merged)
            return if (LocalMemory.available || result.items.isNotEmpty()) result else
                Finding("本地副本还没准备好，暂时查不到。","")
        }
        private var database: SQLiteDatabase? = null
        private val preparing = mutableSetOf<String>()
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
        return insert(text, text, needsFinish = false)
    }

    fun stage(text: String, raw: String) = insert(text, raw, needsFinish = true)

    private fun insert(text: String, raw: String, needsFinish: Boolean): VoiceRecord = synchronized(guard) {
        val now = System.currentTimeMillis()
        val record = VoiceRecord(formatTime(now),now,text.trim(),raw.trim())
        db().insertOrThrow("pending",null,ContentValues().apply {
            put("id",record.id); put("ts",now); put("body",record.content); put("raw",record.raw)
        })
        if (needsFinish) preparing.add(record.id)
        touch(record.id)
        publish(listOf(record) + all(), state.value.pendingIds + record.id)
        record
    }

    fun finish(original: VoiceRecord, polished: String? = null): AppendResult {
        val record = synchronized(guard) {
            try {
                if (polished.isNullOrBlank()) original else {
                    val updated=original.copy(content=polished.trim())
                    check(db().update("pending",ContentValues().apply { put("body",updated.content) },
                        "id=?",arrayOf(original.id))==1)
                    publish(listOf(updated)+all())
                    updated
                }
            } finally {
                preparing.remove(original.id)
            }
        }
        val sent = configured && online() && runCatching { deliver(record) }.getOrDefault(false)
        return AppendResult(all().find { it.id==record.id } ?: record,sent,!configured)
    }

    private fun deliver(record: VoiceRecord): Boolean = synchronized(uploading) {
        if (android.database.DatabaseUtils.queryNumEntries(db(),"pending","id=?",arrayOf(record.id))==0L)
            return@synchronized true
        val confirmed=client.commit(record)
        synchronized(guard) {
            changes[record.id]=confirmed.version
            db().delete("pending","id=?",arrayOf(record.id))
            publish(all().map { if (it.id==record.id) confirmed else it },state.value.pendingIds-record.id)
        }
        if (client is MemoryClient) LocalMemory.refresh(app)
        true
    }

    internal fun recentTarget(): VoiceRecord? = synchronized(guard) {
        if (android.os.SystemClock.elapsedRealtime()-lastAt !in 0..300_000L) null
        else all().singleOrNull { it.id==lastId }
    }

    internal fun revisions(record:VoiceRecord) = (client as MemoryClient).revisions(record)

    internal fun revise(record:VoiceRecord,edit:Edit):EditResult = synchronized(refreshing) {
        if (record.version<1 || record.serverId.isBlank() || record.id in state.value.pendingIds)
            return@synchronized EditResult("这条记录还没同步，稍后再改。",false)
        if (!online()) return@synchronized EditResult("当前离线，没有提交修改。",false)
        try {
            val updated=(client as MemoryClient).revise(record,edit)
            synchronized(guard) {
                publish(all().mapNotNull { if (it.id==record.id) updated else it })
                changes[record.id]=updated?.version ?: -1
                touch(updated?.id)
            }
            LocalMemory.refresh(app)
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
                LocalMemory.refresh(app)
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

    fun flushOutbox(): Int {
        if (!configured || !online()) return 0
        val ready = synchronized(guard) { pending().filterNot { it.id in preparing } }
        var sent = 0
        for (record in ready) {
            if (!runCatching { deliver(record) }.getOrDefault(false)) break
            sent++
        }
        return sent
    }

    /** 中文检索：把查询和记录都拆成相邻两字组合，按重合度打分 */
    fun search(query: String, limit: Int = 6): List<VoiceRecord> {
        val q = normalize(query)
        if (q.length < 2) return emptyList()
        val grams = bigrams(q)
        if (grams.isEmpty()) return emptyList()

        val scored = all().mapNotNull { record ->
            val text = normalize(record.content + record.raw)
            val rg = bigrams(text)
            val hit = grams.count { it in rg }
            val score = hit.toFloat() / grams.size
            if (score >= 0.18f) record to score else null
        }
        return scored.sortedWith(
            compareByDescending<Pair<VoiceRecord, Float>> { it.second }
                .thenByDescending { it.first.timestamp }
        )
            .take(limit)
            .map { it.first }
    }

    private fun normalize(text: String): String =
        text.lowercase().filter { it.isLetterOrDigit() }

    private fun bigrams(s: String): Set<String> {
        if (s.length < 2) return if (s.isEmpty()) emptySet() else setOf(s)
        val out = HashSet<String>()
        for (i in 0 until s.length - 1) {
            out.add(s.substring(i, i + 2))
        }
        return out
    }

}

private fun networkCheck(app: Context): () -> Boolean = {
    val cm = app.getSystemService(ConnectivityManager::class.java)
    val caps = cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) }
    caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
}
