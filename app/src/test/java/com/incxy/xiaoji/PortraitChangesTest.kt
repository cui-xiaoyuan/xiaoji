package com.incxy.xiaoji

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class PortraitChangesTest {
    private val now=LocalDate.parse("2026-01-12")
    private fun note(text:String,ago:Int=0,seq:Long=100L-ago) =
        Entry("n$seq","voice",now.minusDays(ago.toLong()).toString(),"记录","",text,emptyMap(),1,false,seq)
    private fun profile(key:String,value:String) =
        Entry("p$key","profile","",key,"",value,mapOf("项目" to key,"内容" to value),1,false,1)
    private fun suggestions(vararg entries:Entry)=PortraitChanges.scan(entries.toList(),now)
    @Test fun polarityAndGoalsAreComparedToCurrentFacts() {
        val old=profile("偏好","喜欢吃辣；喜欢喝茶")
        val item=suggestions(old,note("我现在不喜欢吃辣了。")).single()
        assertTrue(item.conflict)
        assertEquals("喜欢喝茶；不喜欢吃辣",item.value)
        assertEquals("我现在不喜欢吃辣了",item.sources.single().text)
        assertEquals("个人画像，偏好，喜欢喝茶；不喜欢吃辣",item.content(item.value))
        assertTrue(suggestions(old,note("我现在喜欢吃辣")).isEmpty())
        val goal=suggestions(profile("目标","保持体重"),note("我的目标改成提升力量")).single()
        assertTrue(goal.conflict)
        assertEquals("提升力量",goal.value)
        assertTrue(suggestions(profile("目标","保持体重"),note("我现在的目标是保持体重")).isEmpty())
    }
    @Test fun differentDaysNotRepeatedSyncsOrSameDayEntries() {
        val a=note("我喜欢看科幻书")
        assertTrue(suggestions(a,a.copy(id="b",seq=101)).isEmpty())
        assertEquals(2,suggestions(a,note(a.body,6)).single().sources.size)
        val routine=note("今天晚饭后散步了三十分钟")
        assertTrue(suggestions(routine,note(routine.body,3)).isEmpty())
        val item=suggestions(routine,note(routine.body,3),note(routine.body,12)).single()
        assertEquals("晚饭后散步",item.value)
        assertEquals(3,item.sources.size)
        assertEquals("生活习惯",item.key)
    }
    @Test fun changesCanBeSingleExplicitStatements() {
        for ((text,key) in listOf("我现在改上夜班了" to "生活习惯","我买了一对哑铃" to "训练条件",
            "我现在每天晚饭后散步" to "生活习惯","我的目标改成提升力量" to "目标")) {
            assertEquals(text,PersonalIntent.Save,PersonalAssistant.intent(text))
            assertEquals(text,key,suggestions(note(text)).single().key)
        }
        assertTrue(suggestions(profile("训练条件","有哑铃"),note("我把哑铃卖掉了")).single().conflict)
        assertTrue(suggestions(profile("生活习惯","上白班"),note("我现在改上夜班了")).single().conflict)
    }
    @Test fun neverAssumeARestrictionHasEnded() {
        val old=profile("身体限制","不能引体向上")
        val c=suggestions(old,note("我现在可以引体向上了")).single()
        assertTrue(c.conflict && c.manual)
        assertEquals(old.body,c.value)
        assertNull(c.content(c.value))
        assertNull(c.content("清除"))
        assertTrue(suggestions(old,note("我今天做了引体向上")).isEmpty())
    }
    @Test fun ignoresSpeculationOtherPeopleAndStaleRows() {
        val old=profile("偏好","喜欢吃辣")
        for(q in listOf("我现在不喜欢吃辣了吗","我以后可能不喜欢吃辣","同事说，我现在不喜欢吃辣了",
            "我以前不喜欢吃辣","不确定我现在喜不喜欢吃辣","我现在不喜欢吃辣，别记","不要记我不喜欢吃辣",
            "我现在不喜欢吃辣，密码是示例","我准备买哑铃","如果我不喜欢吃辣","我现在不喜欢吃辣？"))
            assertTrue(q,suggestions(old,note(q)).isEmpty())
        val n=note("我现在不喜欢吃辣")
        for (r in listOf(n.copy(pending=true),n.copy(reference=true),n.copy(version=0),
            note(n.body,-1),note(n.body,91))) assertTrue(suggestions(old,r).isEmpty())
    }
    @Test fun newerPortraitResolvesPriorEvidenceEvenAfterClear() {
        val old=profile("偏好","喜欢吃辣")
        val n=note("我现在不喜欢吃辣",2)
        val item=suggestions(old,n).single()
        assertTrue(suggestions(old,n,note(requireNotNull(item.content(item.value)))).isEmpty())
        assertTrue(suggestions(old,n,note("个人画像，偏好，清除")).isEmpty())
        assertNotEquals(item.token,suggestions(old,n.copy(version=2)).single().token)
        assertNotEquals(item.token,suggestions(old.copy(version=2),n).single().token)
    }
    @Test fun opposingStatementsAreComparedEvenBeforeAnyPortraitExists() {
        val item=suggestions(note("我喜欢喝咖啡",6),note("我不喜欢喝咖啡")).single()
        assertNull(item.old)
        assertTrue(item.conflict)
        assertEquals(listOf("我不喜欢喝咖啡","我喜欢喝咖啡"),item.sources.map { it.text })
        val update=suggestions(profile("偏好","喜欢喝咖啡"),note("我以前喜欢喝咖啡，现在不喜欢了")).single()
        assertTrue(update.conflict)
        assertEquals("不喜欢喝咖啡",update.value)
        assertEquals("锻炼耐力",suggestions(note("我现在的目标是锻炼耐力")).single().value)
    }
    @Test fun authoritativeDailyFieldWinsOverItsSpokenCopy() {
        fun daily(ago:Int,meal:String)=note("",ago).copy(id="daily$ago",kind="daily",fields=mapOf("早餐" to meal))
        val a=daily(0,"燕麦")
        val b=daily(1,"燕麦")
        assertTrue(suggestions(a,b,note("早餐吃了燕麦")).isEmpty())
        val change=suggestions(a,b,daily(2,"燕麦")).single()
        assertEquals("早餐吃燕麦",change.value)
        assertTrue(suggestions(a,b,daily(2,"牛奶"),note("早餐吃了燕麦",2)).isEmpty())
    }
    @Test fun approvalIsTiedToExactlyWhatWasReviewed() {
        val old=profile("目标","跑步")
        val news=note("我的目标改成游泳")
        val item=suggestions(old,news).single()
        val nowMs=now.atTime(12,30).atZone(Recall.zone).toInstant().toEpochMilli()
        assertNull(PortraitReview.request(item,item.value,suggestions(old,news.copy(version=2)),nowMs))
        assertNull(PortraitReview.request(item,item.value,suggestions(old.copy(version=2),news),nowMs))
        assertNull(PortraitReview.request(item,item.value,emptyList(),nowMs))
        assertNull(PortraitReview.request(item,"清除",listOf(item),nowMs))
        assertNull(PortraitReview.request(item,"密码示例",listOf(item),nowMs))
        val approved=requireNotNull(PortraitReview.request(item,"每周游泳",listOf(item),nowMs))
        assertEquals(approved.content,approved.raw)
        val accepted=note(approved.content,0,101)
        val result=InsightData(listOf(old,news,accepted),now)
        assertEquals("每周游泳",result.facts["目标"]?.first)
        assertTrue(suggestions(old,news,accepted).isEmpty())
        assertEquals("portrait",Recall.plan("我现在的目标是什么",null,now)?.topic)
    }
    @Test fun onlyTheExactVoiceConfirmationCanApplyAChange() {
        assertTrue(PortraitReview.asks("有哪些记忆需要确认？"))
        assertTrue(PortraitReview.accepts("确认更新画像。"))
        for(text in listOf("确认","好的","确认更新画像吗","确认更新画像？","不要确认更新画像","确认修改"))
            assertFalse(text,PortraitReview.accepts(text))
    }
    @Test fun relatedStatementsKeepOtherPartsAndCannotApproveObsoletePlans() {
        val before=profile("偏好","喜欢吃辣，喜欢喝茶")
        val updated=suggestions(before,note("我从今天开始不吃辣了")).single()
        assertEquals("喜欢喝茶；不吃辣",updated.value)
        assertTrue(updated.conflict)
        assertTrue(suggestions(before,before.copy(id="second"),note("我不喜欢吃辣")).isEmpty())
        for (q in listOf("他买了哑铃","我没有买哑铃","我想买哑铃","我今天没买哑铃","我只想试试夜班"))
            assertTrue(q,suggestions(note(q)).isEmpty())
    }
    @Test fun acceptedChangeIsUsedByPersonalAdvice() {
        val before=profile("偏好","喜欢喝咖啡")
        val statement=note("我现在不喜欢喝咖啡了",1)
        val item=suggestions(before,statement).single()
        val accepted=note(requireNotNull(item.content(item.value)),0,102)
        val context=Advice.Food.context(listOf(before,statement,accepted),Dates(now.minusDays(5),now),now)
        assertEquals("不喜欢喝咖啡",context.single().body)
        assertEquals(accepted.id,context.single().id)
    }
}
