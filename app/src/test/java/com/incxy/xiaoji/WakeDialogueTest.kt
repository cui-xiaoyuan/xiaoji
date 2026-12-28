package com.incxy.xiaoji

import org.junit.Assert.*
import org.junit.Test

class WakeDialogueTest {
    @Test fun greetingOnlyAfterConfirmedSilentPause() {
        fun cue(manual:Boolean = false,confirmed:Boolean = true,said:Boolean = false,
                speech:Boolean = false,ms:Long = 600) =
            WakeDialogue.shouldAcknowledge(manual,confirmed,said,speech,ms)
        assertTrue(cue())
        assertFalse(cue(ms=350))
        assertTrue("confirmed quiet wake should respond by 400 ms", cue(ms=400))
        assertFalse(cue(confirmed=false))
        assertFalse(cue(manual=true))
        assertFalse(cue(said=true))
        assertFalse(cue(speech=true))
    }

    @Test fun homophonesAndPunctuation() {
        assertTrue(WakeDialogue.verified("大肥与我是。"))
        assertEquals("记一下", WakeDialogue.strip("大肥与，记一下"))
        assertFalse(WakeDialogue.verified("肥与瘦"))
        assertEquals("肥与瘦", WakeDialogue.strip("肥与瘦"))
        for (input in listOf("大肥鱼","大飞鱼","达肥余","大肥雨","大，肥，鱼")) {
            assertTrue(WakeDialogue.verified(input))
            assertTrue(WakeDialogue.nameOnly(input))
        }
        assertFalse(WakeDialogue.verified("大飞机"))
        assertFalse(WakeDialogue.verified("大肥猫"))
        assertFalse(WakeDialogue.nameOnly("我是谁"))
    }

    @Test fun longerDecodeOnlyResolvesConfirmedShortIntents() {
        assertEquals("", WakeDialogue.resolveShort("梅鱼。") { "大肥鱼。" })
        assertEquals("我是谁？", WakeDialogue.resolveShort("鱼我是谁？") { "大肥鱼，我是谁？" })
        assertEquals("我是谁", WakeDialogue.resolveShort("我是谁") { error("unnecessary retry") })
        assertEquals("买面包", WakeDialogue.resolveShort("买面包") { "旁边的人说了别的内容" })
        assertEquals("买面包", WakeDialogue.resolveShort("买面包") { "大肥鱼，买苹果" })
    }

    @Test fun directQuestionsDoNotBecomeRecords() {
        for (q in listOf("我是谁？","大肥鱼，我是谁？","你知道我叫什么名字吗","肥鱼，我叫啥","我的名字是什么","大，肥，鱼，我是谁")) {
            assertTrue(q,WakeDialogue.asksOwner(WakeDialogue.strip(q)))
        }
        assertFalse(WakeDialogue.asksOwner("帮我记一下我是谁这本书"))
        assertFalse(WakeDialogue.asksOwner("你是谁"))
        assertEquals("你是测试甲。",WakeDialogue.identityAnswer { "测试甲" })
        assertTrue(WakeDialogue.identityAnswer { error("offline") }.contains("连不上"))
        assertTrue(WakeDialogue.identityAnswer { null }.contains("没有明确"))
    }
}
