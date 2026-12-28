package com.incxy.xiaoji

import org.junit.Assert.*
import org.junit.Test

class ConversationTest {
    @Test fun searchIsDeliberateAndNotesStayPrivate() {
        for (text in listOf("联网看看最近有什么更新","上网帮我看看发布了什么","联网查一下软件更新记录","明天出门要带伞吗"))
            assertEquals(text, WebRoute.Search, Conversation.route(text,true))
        for (text in listOf("帮我记一下今天天气很好","查一下我的记录","我上次健身是什么时候","不要联网查一下新闻"))
            assertEquals(text, WebRoute.Off, Conversation.route(text,true))
        assertEquals(WebRoute.Off, Conversation.route("上网查新闻",false))
        assertEquals(WebRoute.Decide, Conversation.route("这部电影还在上映吗",true))
    }

    @Test fun mixedEnglishUsesContextWithoutOverwritingOrdinarySpeech() {
        assertEquals("帮我查一下DeepSeek最近有什么更新", Terms.correct("帮我查一下deep six最近有什么更新"))
        assertEquals("DeepSeek是什么？",Terms.correct("deep sick是什么？"))
        assertEquals("海洋里的deep sea生物",Terms.correct("海洋里的deep sea生物"))
        assertEquals("DC电源",Terms.correct("DC电源"))
        assertEquals("打开GitHub",Terms.correct("打开get HUB"))
        assertFalse(Terms.review("帮我记一下deep sick是什么",true))
        assertFalse(Terms.review("deep sick是什么",false))
        assertTrue(Terms.review("帮我查一下DC最近有什么更新",true))
    }

    @Test fun onlyTheNameCanChangeAndPreWakeAudioIsExcluded() {
        assertTrue(Terms.compatible("查一下deepc的官网","查一下DeepSeek的官网"))
        assertFalse(Terms.compatible("查一下DC的官网","记录DeepSeek价格"))
        assertFalse(Terms.compatible("查一下DC的官网","查一下DeepSeek2的官网"))
        val packet = CloudSpeech.wav(floatArrayOf(1f,-1f,0f,.5f),2)
        assertEquals("RIFF",packet.decodeToString(0,4))
        assertEquals(48,packet.size)
        assertEquals(4,packet[40].toInt())
        assertEquals(0,packet[44].toInt())
        assertEquals(0,packet[45].toInt())
    }
    @Test fun stopPauseAndNewQuestionsIgnorePlayback() {
        val reply = "今天下午有雨，出门记得带伞。"
        assertEquals(Interrupt.Stop, Interrupt.detect("停。",reply))
        assertEquals(Interrupt.Listen, Interrupt.detect("等一下！",reply))
        assertEquals(Interrupt.Question, Interrupt.detect("那明天呢？",reply))
        assertEquals(Interrupt.Question, Interrupt.detect("我问的是价格",reply))
        assertNull(Interrupt.detect("出门记得带伞",reply))
        assertNull(Interrupt.detect("停止", "要结束的话可以说停止"))
        assertNull(Interrupt.detect("今天下五有雨",reply))
        assertNull(Interrupt.detect("啊",reply))
    }

    @Test fun doNotSendLocalLookupsOrEditNotesWhenChangingSearchCity() {
        for (text in listOf("查一下记忆里GitHub的备用码在哪里","帮我查一下AirPods放哪了","帮我查一下备用钥匙放哪了")) {
            assertEquals(WebRoute.Off,Conversation.route(text,true))
            assertFalse(Terms.review(text,true))
            assertNotNull(Conversation.lookup(text,null))
        }
        assertFalse(Conversation.allowActions(true,"改成杭州"))
        assertFalse(Conversation.allowActions(true,"撤销"))
        assertTrue(Conversation.allowActions(false,"改成杭州"))
        assertEquals("查一下DeepSeek。追问，我只想知道API有没有降价",
            Conversation.query("查一下DeepSeek","我只想知道API有没有降价", true))
        assertEquals(Interrupt.Stop, Interrupt.detect("停","停车需要两元"))
    }
}
