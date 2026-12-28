package com.incxy.xiaoji

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class RecallTest {
    private val now=LocalDate.parse("2026-01-04")
    private fun plan(q:String,p:Lookup?=null) = requireNotNull(Recall.plan(q,p,now)) { q }
    private fun row(day:String,text:String,kind:String="daily",ref:Boolean=false) =
        Entry(day,kind,day,"","",text,mapOf("训练内容" to text,"体重（kg）" to text),1,ref,1)
    @Test fun datesAndFollowUp() {
        val first=plan("我上周锻炼了几天")
        assertEquals("2025-12-22 至 2025-12-28",first.dates.toString())
        val second=plan("那上个月呢？",first)
        assertEquals("2025-12-01 至 2025-12-31",second.dates.toString())
        assertEquals("training",second.topic)
        val change=plan("那我的体重有什么变化",second)
        assertEquals(second.dates,change.dates)
        assertEquals("weight",change.topic)
        assertEquals("2025-10-05 至 2026-01-04",plan("最近三个月我的腰围变了多少").dates.toString())
        assertEquals("2026-01-03",plan("我昨天记了什么").dates.toString())
    }
    @Test fun daysNotPlans() {
        val days=listOf(row("2025-12-01","推胸三组"),row("2025-12-01","跑步20分钟"),
            row("2025-12-04","计划做三组"),row("2025-12-06","休息"),
            row("2025-12-09","完成了训练"),row("2026-01-01","完成了训练"),
            row("2025-12-05","已完成跑步",ref=true))
        val answer=Recall.answer(plan("上个月锻炼了多少天"),days)
        assertTrue(answer.answer.contains("共 2 天"))
        assertEquals(2,answer.items.size)
        assertTrue(answer.explain().contains("2025-12-09"))
    }
    @Test fun decimalAndMissing() {
        val days=listOf(row("2025-12-01","61.1kg"),row("2025-12-02","未称"),row("2025-12-31","60.8"))
        val r=Recall.answer(plan("上个月我的体重有何变化"),days)
        assertTrue(r.answer.contains("减少 0.3 公斤"))
        assertEquals(2,r.items.size)
        assertTrue(Recall.answer(plan("我上周腰围多少"),days).items.isEmpty())
    }
    @Test fun routing() {
        assertTrue(Recall.source("你怎么知道的？"))
        assertTrue(Recall.stop("好了。"))
        assertEquals("备用钥匙",plan("我的备用钥匙放在哪儿了？").keyword)
        assertEquals("profile",plan("你对我了解多少？").topic)
        assertEquals("职业",plan("我是做什么工作的").keyword)
        assertEquals("project",plan("我最近做了哪些项目").topic)
        assertEquals("voice",plan("我今天记了什么").topic)
        assertNull(Recall.plan("明天天气怎么样"))
        assertNull(Recall.plan("今天体重六十公斤"))
    }
    @Test fun privateSearchWithoutQuestionMark() {
        assertEquals("备用钥匙",plan("查记忆，备用钥匙").keyword)
        assertEquals("profile",plan("我多高").topic)
        assertEquals("clarify",plan("2月31号我体重多少").topic)
        assertEquals("weight",plan("我的体重怎么样").topic)
        assertEquals("all",plan("查记忆，推胸计划").topic)
        assertNull(Recall.plan("帮我记一下，我把眼镜放进抽屉"))
    }
    @Test fun resultCountIndependentOfPage() {
        val entries=List(12){row("2025-12-11","虚构记录","voice")}
        val result=Recall.answer(plan("上个月我记了多少条语音记录"),entries)
        assertEquals(5,result.items.size)
        assertTrue(result.answer.contains("12 条"))
    }
}
