package com.incxy.xiaoji

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

internal data class WakeLog(
    val id:String, val group:String, val at:Long, val kind:String,
    val raw:String="", val input:String="", val reply:String="", val steps:List<String> = emptyList(),
    val lookup:Lookup?=null
) {
    fun encode() = JSONObject().put("id",id).put("group",group).put("at",at).put("kind",kind)
        .put("lookup",lookup?.let { q ->
            JSONObject().put("topic",q.topic).put("keyword",q.keyword).put("count",q.count)
                .put("start",q.dates?.start?.toString()).put("end",q.dates?.end?.toString())
                .put("focus",q.focus).put("recent",q.recent).put("offset",q.offset)
        })
        .put("raw",raw).put("input",input).put("reply",reply).put("steps",JSONArray(steps))
        .toString().toByteArray()
    companion object {
        fun decode(bytes:ByteArray):WakeLog {
            val r=JSONObject(String(bytes,Charsets.UTF_8))
            val steps=r.getJSONArray("steps")
            val lookup=r.optJSONObject("lookup")?.let { q ->
                val dates=if(q.has("start")) Dates(java.time.LocalDate.parse(q.getString("start")),
                    java.time.LocalDate.parse(q.getString("end"))) else null
                Lookup(q.getString("topic"),dates,q.getString("keyword"),q.getBoolean("count"),
                    q.getString("focus"),q.getBoolean("recent"),q.getInt("offset"))
            }
            return WakeLog(r.getString("id"),r.getString("group"),r.getLong("at"),r.getString("kind"),
                r.getString("raw"),r.getString("input"),r.getString("reply"),List(steps.length()){steps.getString(it)},lookup)
        }
    }
}

internal class WakeArchive(file:File, private val cipher:DeviceCipher) : AutoCloseable {
    private val db=SQLiteDatabase.openOrCreateDatabase(file,null).apply {
        execSQL("CREATE TABLE IF NOT EXISTS turns(id TEXT PRIMARY KEY, data BLOB NOT NULL)")
    }
    fun save(log:WakeLog, first:Boolean) {
        val bytes=cipher.seal(log.encode())
        if(first) db.execSQL("INSERT INTO turns(id,data) VALUES(?,?)",arrayOf(log.id,bytes))
        // Never resurrect a deleted turn when a network response arrives late.
        else db.execSQL("UPDATE turns SET data=? WHERE id=?",arrayOf(bytes,log.id))
    }
    fun page(limit:Int):List<WakeLog> = db.rawQuery("SELECT id,data FROM turns ORDER BY rowid DESC LIMIT ?",
        arrayOf(limit.toString())).use { c ->
        buildList {
            while(c.moveToNext()) {
                val id=c.getString(0)
                add(runCatching { WakeLog.decode(cipher.open(c.getBlob(1))).also { check(it.id==id) } }
                    .getOrElse { WakeLog(id,id,0,"此条无法解密") })
            }
        }
    }
    fun remove(id:String?) {
        if (id==null) db.delete("turns",null,null) else db.delete("turns","id=?",arrayOf(id))
    }
    override fun close()=db.close()
}

/** No audio or network. Serialize updates off the capture thread. Only opaque ids are unsealed. */
internal object WakeHistory {
    private val worker=Executors.newSingleThreadExecutor()
    private val dispatcher=worker.asCoroutineDispatcher()
    val revision=MutableStateFlow(0L)
    val failed=MutableStateFlow(false)
    private var opened:WakeArchive?=null
    private fun archive(app:Context)=opened ?: WakeArchive(File(app.noBackupFilesDir,"wake-history.db"),
        DeviceCipher("xiaoji.wake.history.v1")).also { opened=it }

    fun write(app:Context,log:WakeLog,first:Boolean) {
        worker.execute {
            runCatching { archive(app).save(log,first) }.onFailure { failed.value=true }
            revision.value++
        }
    }
    suspend fun page(app:Context,limit:Int)=withContext(dispatcher) { archive(app).page(limit) }
    suspend fun delete(app:Context,id:String?)=withContext(dispatcher) {
        archive(app).remove(id)
        revision.value++
    }
}

internal class WakeTrace(kind:String, parent:String?=null,
                         private val write:(WakeLog,Boolean)->Unit) {
    private val id=UUID.randomUUID().toString()
    val group=parent ?: id
    private val start=android.os.SystemClock.elapsedRealtime()
    private var log=WakeLog(id,group,System.currentTimeMillis(),kind)
    init { write(log,true) }
    @Synchronized fun step(message:String, raw:String?=null, input:String?=null, reply:String?=null,lookup:Lookup?=null) {
        val delay=android.os.SystemClock.elapsedRealtime()-start
        log=log.copy(lookup=lookup ?: log.lookup,raw=raw ?: log.raw,input=input ?: log.input,reply=reply ?: log.reply,
            steps=log.steps+"+${delay}ms  $message")
        write(log,false)
    }
}
