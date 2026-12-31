package com.incxy.xiaoji

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class IntentRouterTest {
    @Test fun passCannotSwallowQuestions() {
        assertNotEquals(IntentRoute.PASS,IntentRouter.decide("你能做什么","无") { "PASS" })
    }
    @Test fun recoversFromRepeatedPassWithoutInventingWrites() {
        fun route(text:String,previous:String="无")=IntentRouter.decide(text,previous,retry={"PASS"}) { "PASS" }
        assertEquals(IntentRoute.ARCHIVE,route("我是谁"))
        assertEquals(IntentRoute.ARCHIVE,route("我昨天吃了什么"))
        assertEquals(IntentRoute.ARCHIVE,route("那上周呢","档案"))
        assertEquals(IntentRoute.WEB,route("明天天气怎么样"))
        assertEquals(IntentRoute.WEB,route("鸡蛋煮几分钟"))
        assertNotEquals(IntentRoute.WEB,route("不用联网查天气"))
        assertEquals(IntentRoute.CLARIFY,route("蓝色信封在柜子里"))
        assertEquals(IntentRoute.NOTE,IntentRouter.decide("午饭吃了面","无",retry={"NOTE"}) { "PASS" })
        assertEquals(IntentRoute.CHAT,IntentRouter.decide("讲个笑话","无",retry={"CHAT"}) { "PASS" })
        assertEquals(IntentRoute.CLARIFY,IntentRouter.decide("钥匙放哪里了","无") { "NOTE" })
        assertEquals(IntentRoute.PASS,IntentRouter.decide("不要保存","无",retry={error("retry")}) { "PASS" })
    }

    @Test fun greetingSurvivesWakeAndAnswersOffline() {
        val words=WakeDialogue.resolveShort("大肥鱼，你好") { "大肥鱼" }
        assertFalse(WakeDialogue.nameOnly(words))
        assertEquals("我在听，你说。",IntentRouter.localReply(words))
        assertTrue(IntentRouter.localReply("你能做什么？")!!.contains("提醒"))
        assertNull(IntentRouter.localReply("我是谁"))
    }

    @Test fun captionsSurviveFollowUpButClearOnEveryExitAndLateReply() {
        for (end in listOf(Phase.IDLE,Phase.OFF,Phase.ERROR,Phase.LOADING)) {
            AssistantBus.update { AssistantSnapshot(phase=Phase.SPEAKING,userText="原文",processedText="纠正",reply="回复",recordId="demo") }
            AssistantBus.update { it.copy(phase=Phase.LISTENING,continuing=true) }
            assertEquals("回复",AssistantBus.state.value.reply)
            AssistantBus.update { it.copy(phase=end) }
            AssistantBus.update { it.copy(reply="迟到的回答") }
            val state=AssistantBus.state.value
            assertEquals("",state.userText+state.processedText+state.reply)
            assertNull(state.recordId)
        }
        AssistantBus.reset()
    }

    @Test fun sameWordsCanBeRoutedByModelAndUnknownOutputDoesNothing() {
        val text="周末安排"
        for (route in IntentRoute.values()) {
            assertEquals(if(route==IntentRoute.PASS) IntentRoute.CLARIFY else route,IntentRouter.decide(text,"无") { assertTrue(it.contains(text)); route.name })
        }
        for (bad in listOf(null,"","NOTE WEB","NOTE：已保存","DELETE"))
            assertNull(IntentRouter.decide(text,"无") { bad })
    }
    @Test fun noSearchForPrivateQuestionsAndNoSavingQueries() {
        for (text in listOf("我是谁","我把钥匙放哪了","我的工作安排","不用联网查天气","查看个人档案")) {
            assertEquals(text,IntentRoute.CLARIFY,IntentRouter.decide(text,"网页") { "WEB" })
        }
        assertEquals(IntentRoute.PASS,IntentRouter.decide("别记录这句话","无") { "NOTE" })
        assertEquals(IntentRoute.CLARIFY,IntentRouter.decide("我昨天吃了什么","记事") { "NOTE" })
        assertNull(IntentRouter.decide("密码是什么","无") { error("sensitive") })
        assertEquals(IntentRoute.NOTE,IntentRouter.decide("红色信封在第二个抽屉","档案") { "NOTE" })
        assertEquals(IntentRoute.WEB,IntentRouter.decide("鸡蛋要煮几分钟","档案") { "WEB" })
        assertEquals(IntentRoute.ARCHIVE,IntentRouter.decide("上周呢","档案") { "ARCHIVE" })
    }
}
