package com.incxy.xiaoji

import org.junit.Assert.*
import org.junit.Test

class FollowUpTest {
    private fun next(previous: String, input: String) = Conversation.query(previous, input, true)

    @Test fun successiveWeatherQuestionsRetainLatestCityAndDay() {
        val initial = "帮我查一下杭州今天天气怎么样？"
        val shanghai = next(initial, "改成上海。")
        assertEquals("上海今天天气", shanghai)
        val tomorrow = next(shanghai, "那明天呢？")
        assertEquals("上海明天天气", tomorrow)
        assertEquals("上海明天要带伞吗", next(tomorrow, "要带伞吗？"))
        assertEquals("宁波明天天气", next(tomorrow, "那宁波呢"))
        assertEquals("上海后天天气", next(tomorrow, "换成后天"))
        assertEquals("杭州后天天气", next("今天上海天气", "不对，是杭州").let { next(it, "后天呢") })
    }

    @Test fun timeAndWeatherChangeInOneSentence() {
        val nextAfternoon = next("帮我查一下今天杭州的天气", "那明天下午会下雨吗？")
        assertEquals("杭州明天下午会下雨吗", nextAfternoon)
        assertEquals("杭州明天晚上会下雨", next(nextAfternoon, "晚上呢"))
        assertEquals("杭州明天下午多少度", next(nextAfternoon, "多少度？"))
        assertEquals("宁波明天下午会下雨", next(nextAfternoon, "换成宁波"))
        assertEquals("明天北京会下雨吗", next(nextAfternoon, "明天北京会下雨吗"))
    }

    @Test fun contextChangesDoNotEditAJournal() {
        for (input in listOf("改成上海", "改为上海", "不对，是上海")) {
            assertFalse(Conversation.allowActions(false, input, true))
            assertTrue(Conversation.allowActions(false, input, false))
        }
        assertTrue(Conversation.allowActions(false, "刚才那条记录改成蓝色", true))
        assertEquals(Interrupt.Question, Interrupt.detect("换成上海", "杭州今天有小雨"))
        assertEquals(Interrupt.Question, Interrupt.detect("再说一遍", "杭州今天有小雨"))
        assertNull(Interrupt.detect("再说一遍", "需要我再说一遍吗"))
    }

    @Test fun noCarryAcrossNewTopicsOrPrivateLookups() {
        val initial = "杭州今天天气"
        for (q in listOf("明天上海天气怎么样", "那今天的新闻呢", "查一下我的记录", "那我的体重呢",
            "帮我记一下今天买了一把伞", "那我上次健身呢", "不要联网，那明天呢", "来源呢", "再说一遍"))
            assertEquals(q, q, next(initial, q))
        assertEquals("那价格呢", next("我的备用码", "那价格呢"))
        assertEquals("那明天呢", Conversation.query(initial, "那明天呢", false))
    }

    @Test fun refinementsKeepSubjectAndLastConstraintWithinSearchLimit() {
        val first = next("查一下DeepSeek", "我只想知道API有没有降价")
        val second = next(first, "那什么时候生效呢")
        assertTrue(second.contains("DeepSeek") && second.contains("API") && second.endsWith("什么时候生效呢"))
        val third = next(second, "那" + "最新版本".repeat(30) + "呢")
        assertTrue(third.length <= 128)
        assertTrue(third.contains("DeepSeek") && third.contains("什么时候生效"))
        assertFalse(third.contains("API"))
    }

    @Test fun sourceAndReplayAreExactLocalRequests() {
        val sites = "www.example.org · 第一条 · 昨天\nexample.org · 第二条 · 今天\nexample.net · 第三条 · 今天"
        val info = WebContext("示例", sites).sources()
        assertEquals(sites, info.source)
        assertEquals("上次搜索返回的网页来自example.org、example.net。", info.answer)
        assertTrue(WebContext("提问中").sources().answer.contains("还没有"))
        for (q in listOf("再念一遍", "请再说一遍。", "重复一下", "刚才没听清")) assertTrue(Conversation.repeatAnswer(q))
        assertFalse(Conversation.repeatAnswer("记一下，再说一遍"))
        assertTrue(Conversation.asksSource("来源呢？"))
        assertTrue(Conversation.asksSource("你是怎么知道的"))
        assertFalse(Conversation.asksSource("帮我记一下来源呢"))
    }
}
