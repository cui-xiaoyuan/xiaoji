package com.incxy.xiaoji

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import org.junit.Assert.*
import org.junit.Test
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OutboxTest {
    // Robolectric replaces the app directory between tests but may reuse Kotlin statics.
    @After fun closeDatabase() {
        val field = RecordStore::class.java.getDeclaredField("database").apply { isAccessible = true }
        (field.get(null) as? SQLiteDatabase)?.close()
        field.set(null, null)
    }

    @Before fun isolatedNotebook() {
        closeDatabase()
        RecordStore.synced(RecordStore.unsyncedChanges())
        RecordStore(RuntimeEnvironment.getApplication(), Remote()) { true }.refresh(full = true)
    }

    private class Remote : VoiceRemote {
        override var connected = true
        val accepted = linkedMapOf<String, VoiceRecord>()
        val attempts = mutableListOf<String>()
        var loseResponse = false
        var loseEditResponse = false
        var revisions = 0
        override fun commit(record: VoiceRecord): VoiceRecord {
            append(record.copy(version = 1, serverId = "remote-" + record.id, canUndo = true))
            return accepted.getValue(record.id)
        }
        override fun revise(record: VoiceRecord, edit: Edit): VoiceRecord {
            revisions++
            val current = accepted.getValue(record.id)
            if (record.version != current.version || record.serverId != current.serverId) throw JournalRejected(409)
            require(edit.mode == "replace")
            val updated = record.copy(content = edit.text, version = record.version + 1)
            accepted[record.id] = updated
            if (loseEditResponse) throw IOException("dropped revision acknowledgement")
            return updated
        }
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
        assertEquals(1, store.flushOutbox())
        assertTrue(store.finish(original).uploaded)
        assertEquals("语音草稿", remote.accepted[original.id]?.content)
        assertEquals(1, remote.attempts.count { it == original.id })
        remote.duringRead = {
            store.saveNote("刷新过程中新增")
            store.flushOutbox()
        }
        assertTrue(store.refresh(full = true))
        assertEquals(remote.accepted.keys, store.all().map { it.id }.toSet())
        assertEquals(4,store.count())
    }

    private val raw = "帮我记一下，蓝色文件夹放在第3层"
    private val neat = "蓝色文件夹放在第3层。"

    @Test fun originalRemainsUnmodifiedAndLatestNoteIsTheTarget() {
        val remote = Remote()
        val store = RecordStore(RuntimeEnvironment.getApplication(), remote) { true }
        val first = store.finish(store.stage(raw,raw))
        val second = store.finish(store.saveNote("第二条"))
        assertEquals(raw, remote.accepted.getValue(first.record.id).content)
        assertEquals(0,remote.revisions)
        assertEquals(second.record, store.recentTarget())
        assertEquals(0,store.flushOutbox())
    }

    @Test fun lostAckRetriesOnlyImmutableOriginal() {
        val remote = Remote().apply { loseResponse = true }
        val store = RecordStore(RuntimeEnvironment.getApplication(), remote) { true }
        val original = store.stage(raw, raw)
        val result = store.finish(original)
        assertFalse(result.uploaded)
        assertTrue(original.id in RecordStore.notebook.value.pendingIds)
        remote.loseResponse = false
        closeDatabase()
        val restored = RecordStore(RuntimeEnvironment.getApplication(), remote) { true }
        restored.restorePending()
        assertEquals(1, restored.flushOutbox())
        assertEquals(listOf(original.id, original.id), remote.attempts)
        assertEquals(raw, remote.accepted.values.single().content)
        assertEquals(0, remote.revisions)
    }

    @Test fun staleEditCannotReplaceNewerVersion() {
        val remote = Remote()
        val store = RecordStore(RuntimeEnvironment.getApplication(), remote) { true }
        val first = store.finish(store.stage(raw,raw))
        val newer = remote.revise(first.record, Edit("replace","第二层"))
        assertFalse(store.revise(first.record, Edit("replace","第三层")).saved)
        assertEquals(newer,store.recentTarget())
    }

    @Test fun unknownStatementsAndMeasurementsPersistEvenWhenAiCannotOrganize() {
        val remote=Remote()
        val store=RecordStore(RuntimeEnvironment.getApplication(),remote) { true }
        val facts=listOf("今天我体重是72.35公斤","今天我体重是72.35","上午七点进场，登记时长是十二分钟","灰线过桥，编号乙，二组换位")
        for (fact in facts) {
            val spoken=WakeDialogue.strip("大肥鱼，"+fact)
            val plan=Conversation.lookup(spoken,null)
            assertTrue(fact,SmartNote.shouldSave(spoken,false,false,plan,false))
            assertNull(ReminderParser.parse(spoken))
            assertNull(Journal.command(spoken))
            val note=SmartNote.prepare(spoken,true) { """{"text":"没明白，请确认"}""" }
            val saved=store.finish(store.stage(note.body,note.body))
            assertTrue(saved.uploaded)
            assertEquals(fact,saved.record.content)
        }
        assertEquals(facts,remote.accepted.values.map { it.content })
        assertEquals(facts.size,remote.attempts.size)
    }

    @Test fun draftIsFrozenBeforeUploadAndSurvivesLostReceiptAndRestart() {
        val app:Context=RuntimeEnvironment.getApplication()
        val remote=Remote()
        val store=RecordStore(app,remote) { true }
        var calls=0
        store.prepareDraft={ calls++; SmartNote.Prepared(it+"。",MemoryTags.local(it),true) }
        val first=store.enqueue("明天买青菜")
        assertEquals(0,calls)
        remote.loseResponse=true
        assertEquals(0,store.flushOutbox())
        assertEquals(1,calls)
        assertEquals("明天买青菜。",remote.accepted[first.id]?.raw)
        closeDatabase()
        val resumed=RecordStore(app,remote) { true }
        resumed.prepareDraft={ error("must not reorganize") }
        var classified=false
        resumed.onOrganized={ _,note -> classified=note.organized }
        resumed.restorePending()
        assertEquals("明天买青菜。",resumed.all().first { it.id==first.id }.content)
        remote.loseResponse=false
        assertEquals(1,resumed.flushOutbox())
        assertTrue(classified)
        assertEquals(listOf(first.id,first.id),remote.attempts)
    }

    @Test fun secondNoteCanQueueWhileFirstIsBeingOrganized() {
        val app:Context=RuntimeEnvironment.getApplication()
        val remote=Remote()
        val store=RecordStore(app,remote) { true }
        val started=java.util.concurrent.CountDownLatch(1)
        val unblock=java.util.concurrent.CountDownLatch(1)
        val pool=java.util.concurrent.Executors.newFixedThreadPool(2)
        val seconds=java.util.concurrent.TimeUnit.SECONDS
        try {
            store.prepareDraft={
                started.countDown()
                check(unblock.await(5,seconds))
                SmartNote.prepare(it,false) { null }
            }
            val first=store.enqueue("买了一支笔")
            val upload=pool.submit<Int> { store.flushOutbox() }
            assertTrue(started.await(3,seconds))
            val second=pool.submit<VoiceRecord> { store.enqueue("又买了一本书") }.get(2,seconds)
            assertTrue(remote.attempts.isEmpty())
            assertTrue(RecordStore.notebook.value.pendingIds.containsAll(listOf(first.id,second.id)))
            unblock.countDown()
            upload.get(4,seconds)
            store.flushOutbox()
            assertEquals(listOf(first.id,second.id),remote.attempts)
        } finally { unblock.countDown(); pool.shutdownNow() }
    }

    @Test fun upgradeLeavesPreviouslySentPayloadsAlone() {
        val app:Context=RuntimeEnvironment.getApplication()
        closeDatabase()
        SQLiteDatabase.openOrCreateDatabase(app.noBackupFilesDir.resolve("outbox-v2.db"),null).use { db ->
            db.execSQL("DROP TABLE IF EXISTS pending")
            db.execSQL("CREATE TABLE pending(id TEXT PRIMARY KEY,ts INTEGER NOT NULL,body TEXT NOT NULL,raw TEXT NOT NULL)")
            db.execSQL("INSERT INTO pending VALUES('legacy',123,'原正文','原话')")
        }
        val remote=Remote()
        val store=RecordStore(app,remote) { true }
        store.prepareDraft={ error("legacy payload is immutable") }
        store.restorePending()
        assertEquals(1,store.flushOutbox())
        assertEquals("原正文",remote.accepted["legacy"]?.content)
        assertEquals("原话",remote.accepted["legacy"]?.raw)
    }
}
