package com.incxy.xiaoji

import java.time.LocalDate
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class NoteMeaningTest {
    private val now=LocalDate.of(2026,1,10)
    private val body="今天9点发车的，发车时间是16分钟"
    private val saved=VoiceRecord("",1L,body,body,serverId="test",version=1)
    private fun profile(key:String,value:String)=Entry(key,"profile","",key,"测试","",
        mapOf("项目" to key,"内容" to value),1,false,1L)
    private val facts=listOf(profile("姓名","虚构姓名"),profile("职业","客运调度员"),
        profile("偏好","喜欢豆浆"),profile("身体限制","训练时注意膝盖"),profile("目标","发车流程训练"),
        profile("生活习惯","早睡").copy(reference=true))
    @Test fun independentEventsDoNotInviteAnAiQuestion() {
        for ((text,fragment) in listOf("今天买了包茶叶" to "茶叶","我买了包纸巾" to "包纸巾",
            "今天我体重是71.2" to "71.2","今天转场，回填完成" to "转场",
            "9点跑步，跑了16分钟" to "","今天吃了个苹果" to "苹果")) {
            assertNull(NoteMeaning.candidate(text,fragment))
        }
        assertNull(NoteMeaning.candidate(body,"根本没有这句话")?.takeIf { it=="根本没有这句话" })
        assertTrue(SmartNote.shouldSave("记录一下我今天买包茶叶",false,false,null,false))
    }
    @Test fun askOnlyAfterSuccessfulWriteAndProfileReview() {
        val value=requireNotNull(NoteMeaning.candidate(body,""))
        assertEquals("16分钟",value)
        val result=NoteMeaning.check(saved,value,facts,now) { json ->
            val data=JSONObject(json)
            val info=data.getJSONArray("background").toString()
            assertTrue(info.contains("发车流程训练"))
            for (s in listOf("虚构姓名","喜欢豆浆","训练时注意膝盖","早睡")) assertFalse(info.contains(s))
            """{"ask":true,"reason":"时间用途"}"""
        }
        val question=requireNotNull(result)
        assertEquals("“16分钟”指什么？",question.ask)
        assertTrue(question.matches(saved))
        assertFalse(question.matches(saved.copy(version=2)))
        assertFalse(question.matches(saved.copy(id="other")))
        assertEquals("“16分钟”指检票时间",question.explanation("是指检票时间。"))
        for (msg in listOf("不用管","算了","不用记录","我买了个杯子","查一下天气","删除上一条",
            "帮我记一下买牛奶","我说的是什么","今天跑步十分钟","确认删除","确认修改","对"))
            assertNull(msg,question.explanation(msg))
    }
    @Test fun resolvedOrUnavailableNeverAsksAndOldExplanationsAreReusable() {
        val old=Entry("demo","voice","2026-01-02","记录","",body+"；“16分钟”指检票时间",emptyMap(),2,false,1L)
        val profile=NoteMeaning.context(body,facts+old,now)
        assertTrue(profile.any { "检票时间" in it })
        for (response in listOf(null,"错误","""{"ask":false}""","""{"ask":true,"reason":"新事件"}""")) {
            assertNull(NoteMeaning.check(saved,"16分钟",facts,now) { response })
        }
        var called=false
        for (note in listOf(saved.copy(version=0),saved.copy(type="早餐"),saved.copy(serverId="")))
            assertNull(NoteMeaning.check(note,"16分钟",facts,now) {called=true; null})
        assertFalse(called)
    }
}
