package com.incxy.xiaoji

import android.database.sqlite.SQLiteDatabase
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TaskStorageTest {
    @Test fun encryptedResumeAndAtomicOutbox() {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        fun storage() = TaskStorage(DeviceCipher("test") { key })
        SQLiteDatabase.create(null).use { db ->
            val a = storage()
            assertNull(a.read(db))
            val start = Tasks.apply(null,"开始训练，推胸十二次",1000)!!
            a.commit(db,start)
            val step = Tasks.apply(start.next,"第二组一样",2000)!!
            a.commit(db,step)
            db.rawQuery("SELECT sealed FROM task_v1",null).use {
                assertTrue(it.moveToFirst())
                assertFalse(String(it.getBlob(0)).contains("推胸"))
            }
            val b = storage()
            assertEquals(step.next,b.read(db))
            val end = Tasks.apply(b.active.value,"结束训练",3000)!!
            assertThrows(android.database.SQLException::class.java) { b.commit(db,end) }
            assertEquals(step.next,storage().read(db))
            assertEquals(step.next,b.active.value)
            db.execSQL("CREATE TABLE pending(id TEXT PRIMARY KEY, ts INTEGER, body TEXT, raw TEXT)")
            val record = b.commit(db,end)!!
            assertEquals(step.next!!.id,record.id)
            assertNull(storage().read(db))
            assertNull(b.commit(db,end))
            db.rawQuery("SELECT id,ts,body FROM pending",null).use {
                assertEquals(1,it.count)
                it.moveToFirst()
                assertEquals(record.id,it.getString(0))
                assertEquals(1000L,it.getLong(1))
                assertEquals("训练内容：已完成推胸2组（每组12次）",it.getString(2))
            }
        }
    }
}
