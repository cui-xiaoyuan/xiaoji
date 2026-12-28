package com.incxy.xiaoji

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

internal data class TaskReply(val message: String, val queued: VoiceRecord? = null, val changed: Boolean = false)

internal class TaskStorage(private val cipher: DeviceCipher = DeviceCipher("xiaoji.task.v1")) {
    private val state = MutableStateFlow<TaskSession?>(null)
    val active = state.asStateFlow()
    private var loaded = false

    fun read(db: SQLiteDatabase): TaskSession? {
        if (loaded) return state.value
        db.execSQL("CREATE TABLE IF NOT EXISTS task_v1(slot INTEGER PRIMARY KEY CHECK(slot=1), sealed BLOB NOT NULL)")
        state.value = db.rawQuery("SELECT sealed FROM task_v1 WHERE slot=1",null).use { cursor ->
            if (cursor.moveToFirst()) decode(cipher.open(cursor.getBlob(0))) else null
        }
        loaded = true
        return state.value
    }

    fun commit(db: SQLiteDatabase, step: TaskStep): VoiceRecord? {
        if (step.next == state.value) return null
        val note = step.completed?.let { session ->
            val text = session.note()
            VoiceRecord(RecordStore.formatTime(session.started),session.started,text,text,id=session.id)
        }
        val bytes = step.next?.let { cipher.seal(encode(it)) }
        db.beginTransaction()
        try {
            if (bytes == null) db.delete("task_v1",null,null)
            else db.execSQL("INSERT OR REPLACE INTO task_v1(slot,sealed) VALUES(1,?)",arrayOf(bytes))
            if (note != null) db.insertOrThrow("pending",null,ContentValues().apply {
                put("id",note.id)
                put("ts",note.timestamp)
                put("body",note.content)
                put("raw",note.raw)
            })
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        state.value = step.next
        return note
    }

    private fun encode(task: TaskSession): ByteArray {
        fun body(b: TaskBody) = JSONObject().put("exercise",b.exercise).put("lines",JSONArray().apply {
            b.lines.forEach { line -> put(JSONArray(listOf(line.name,line.detail,line.load,line.checked,line.id))) }
        })
        return JSONObject().put("kind", task.kind.name).put("id",task.id).put("version",task.version)
            .put("started",task.started).put("touched",task.touched).put("paused",task.paused)
            .put("body",body(task.body)).put("undo",task.previous?.let(::body)).toString().toByteArray()
    }

    private fun decode(bytes: ByteArray): TaskSession {
        fun body(b: JSONObject): TaskBody {
            val lines = b.getJSONArray("lines")
            return TaskBody(b.getString("exercise"), List(lines.length()) { index ->
                val a = lines.getJSONArray(index)
                TaskLine(a.getString(0),a.getString(1),a.getString(2),a.getBoolean(3),a.getString(4))
            })
        }
        val o = JSONObject(String(bytes,Charsets.UTF_8))
        return TaskSession(TaskKind.valueOf(o.getString("kind")),o.getLong("started"),o.getLong("touched"),
            o.getBoolean("paused"),body(o.getJSONObject("body")),o.optJSONObject("undo")?.let(::body),
            o.getString("id"),o.getInt("version"))
    }
}
