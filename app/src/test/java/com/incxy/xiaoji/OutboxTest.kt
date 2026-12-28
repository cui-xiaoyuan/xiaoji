package com.incxy.xiaoji

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OutboxTest {
    private class Remote : VoiceRemote {
        override var connected = true
        val accepted = linkedMapOf<String, VoiceRecord>()
        val attempts = mutableListOf<String>()
        var loseResponse = false
        var duringRead: () -> Unit = {}
        override fun list(full: Boolean) = accepted.values.toList().also { duringRead() }
        override fun append(record: VoiceRecord) {
            attempts.add(record.id)
            accepted.putIfAbsent(record.id, record)
            if (loseResponse) throw IOException("dropped acknowledgement")
        }
    }

    @Test fun persistsBeforeAckAndRetriesWithOriginalId() {
        val context: Context = RuntimeEnvironment.getApplication()
        val remote = Remote()
        var online = false
        val store = RecordStore(context, remote) { online }
        assertThrows(IllegalArgumentException::class.java) { store.saveNote("   ") }
        assertThrows(IllegalArgumentException::class.java) { store.saveNote("A".repeat(16001)) }
        val first = store.saveNote("蓝色文件夹")
        val second = store.saveNote("蓝色文件夹")
        assertNotEquals(first.id, second.id)
        assertEquals(0, store.flushOutbox())
        assertTrue(remote.attempts.isEmpty())
        val path = context.noBackupFilesDir.resolve("outbox-v2.db")
        fun onDisk() = SQLiteDatabase.openDatabase(path.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("SELECT id FROM pending",null).use { it.count }
        }
        assertEquals(2, onDisk())
        remote.connected = false
        assertFalse(store.refresh(true))
        assertEquals(2, RecordStore.notebook.value.pendingIds.size)
        online = true
        remote.connected = true
        remote.loseResponse = true
        assertEquals(0, store.flushOutbox())
        assertEquals(2, onDisk())
        remote.loseResponse = false
        assertEquals(2, store.flushOutbox())
        assertEquals(listOf(first.id, first.id, second.id), remote.attempts)
        assertEquals(2, remote.accepted.size)
        assertEquals(0, onDisk())
        assertTrue(RecordStore.notebook.value.pendingIds.isEmpty())
        assertEquals(0, store.flushOutbox())

        val original = store.stage("语音草稿", "原话")
        assertEquals(0, store.flushOutbox())
        assertTrue(store.finish(original, "整理后").uploaded)
        assertEquals("整理后", remote.accepted[original.id]?.content)
        remote.duringRead = {
            store.saveNote("刷新过程中新增")
            store.flushOutbox()
        }
        assertTrue(store.refresh(full = true))
        assertEquals(remote.accepted.keys, store.all().map { it.id }.toSet())
        assertEquals(4,store.count())
    }
}
