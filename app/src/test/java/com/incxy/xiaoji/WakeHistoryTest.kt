package com.incxy.xiaoji

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import javax.crypto.KeyGenerator
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class WakeHistoryTest {
    @Test fun encryptedGroupedTimelineSurvivesRestartAndDelete() {
        val key=KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val file=File(RuntimeEnvironment.getApplication().noBackupFilesDir,"example.db")
        fun open()=WakeArchive(file,DeviceCipher("test") { key })
        open().use { store ->
            val first=WakeTrace("语音唤醒",write=store::save)
            first.step("复核通过",raw="大肥鱼记一下我在浇花",input="记一下我在浇花")
            val second=WakeTrace("追问",first.group,store::save)
            val lookup=Lookup("event",Dates.parse("昨天",java.time.LocalDate.now()),"浇花",offset=1)
            second.step("查记忆",input="我在干什么",reply="浇花",lookup=lookup)
            first.step("已经同步")
            val rows=store.page(2)
            assertEquals(rows.first().group,rows.last().id)
            assertEquals("浇花",rows.first().reply)
            assertEquals(lookup,rows.first().lookup)
            assertEquals("记一下我在浇花",rows.last().input)
            assertEquals(2,rows.last().steps.size)
            assertFalse(String(file.readBytes()).contains("浇花"))
        }
        open().use { store ->
            val rows=store.page(3)
            assertEquals(2,rows.size)
            assertEquals("大肥鱼记一下我在浇花",rows.last().raw)
            store.remove(rows.last().id)
            store.save(rows.last(),false)
            assertEquals(1,store.page(5).size)
            store.remove(null)
            assertTrue(store.page(5).isEmpty())
        }
    }
}
