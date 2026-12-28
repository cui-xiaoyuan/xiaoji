package com.incxy.xiaoji

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class EventRecallTest {
    private val today = LocalDate.parse("2026-01-04")

    @Test fun asksWhenAfterRecording() {
        for (action in listOf("浇花", "抽烟", "洗车")) {
            val note = Entry("v","voice",today.toString(),"","","我在$action",emptyMap(),1,false,1)
            val question = "我什么时候${action}的"
            val plan = requireNotNull(Recall.plan(question,null,today)) { question }
            val result = Recall.answer(plan,listOf(note))
            assertTrue(result.answer, result.answer.contains(action) && result.items.size == 1)
        }
    }

    private val stamp=today.atTime(9,12,31).atZone(Recall.zone).toInstant().toEpochMilli()
    private fun note(text:String,ts:Long=stamp,id:String="first") =
        VoiceRecord("",ts,text,text,id=id)
    private fun lookup(q:String,last:Lookup?=null)=requireNotNull(Recall.plan(q,last,today)){ q }
    private fun pending(vararg notes:VoiceRecord)=EventRecall.merge(emptyList(),
        Notebook(notes.toList(),notes.map { it.id }.toSet()),emptySet(),emptySet())

    @Test fun pendingBeforeNetworkThenLatestByTimeNotSyncOrder() {
        val rows=pending(note("记一下，我现在在浇花。"),
            note("我昨天浇花了",stamp-86400000,"old"),note("准备浇花",stamp+5100,"plan"),
            note("我没浇花",stamp+5200,"no"),note("我在散步",stamp+5700,"other"))
        val first=lookup("我什么时候浇花的？")
        val answer=Recall.answer(first,rows)
        assertTrue(answer.answer,answer.answer.contains("09:12:31") && "待同步" in answer.answer)
        assertEquals(answer,Recall.answer(lookup("几点？",first),rows))
        assertTrue("2026-01-03" in Recall.answer(lookup("那昨天呢",first),rows).answer)
        assertTrue("2026-01-03" in Recall.answer(lookup("那上一次呢",first),rows).answer)
        assertEquals(1,Recall.answer(lookup("我今天几点浇的花"),rows).items.size)
        assertTrue(Recall.answer(lookup("我什么时候洗车的"),rows).items.isEmpty())
    }

    @Test fun paraphrasesLastTurnAndFollowUps() {
        val row=pending(note("帮我记一下，刚刚喝了水"))
        for(q in listOf("我上次喝水是什么时候","我几点喝的水","我刚刚有没有喝水","刚才我说了什么",
            "我刚才在干嘛","还记得我刚才让你记了什么吗","我刚才说我在做什么","刚刚记录的是什么")) {
            val result=EventRecall.answer(lookup(q),row,stamp+200)
            assertTrue(q+" "+result.answer,"喝了水" in result.answer)
        }
        assertTrue(EventRecall.answer(lookup("刚才记了什么"),row,stamp+300001).items.isEmpty())
        assertFalse(EventRecall.explicit("我刚才让你帮我记一下什么"))
        assertTrue(EventRecall.explicit("帮我记录我在看书"))
        assertNull(Recall.plan("我明天应该几点出门"))
        assertEquals("weight",lookup("我昨天体重多少").topic)
    }

    @Test fun previousSpeechWithoutSavingARecord() {
        val chat=RecentDialogue()
        chat.answered(1,"我喜欢看海","海边适合散步",null)
        assertTrue("没有存成笔记" in chat.mention(6000,lookup("我什么时候说过看海"))!!.answer)
        assertTrue("看海" in chat.quote(6000,"我刚刚说了什么")!!.answer)
        assertTrue("散步" in chat.quote(6000,"你刚刚说了什么")!!.answer)
        assertNull(chat.quote(310000,"我刚刚说了什么"))
        chat.note(400000,"first")
        val q=lookup("那是什么时候",chat.previous(422000,"那是什么时候"))
        assertEquals("first",q.focus)
        chat.clear()
        assertNull(chat.previous(423000,"几点"))
    }

    @Test fun oneVersionOnlyEvenWhileMirrorLags() {
        val mirror=pending(note("洗车")).single().copy(version=1,pending=false,id="server")
        val edit=note("在看书").copy(raw="洗车",version=2,serverId="server")
        val merged=EventRecall.merge(listOf(mirror),Notebook(listOf(edit)),setOf("first"),emptySet())
        assertEquals(2,merged.single().version)
        assertTrue(Recall.answer(lookup("我什么时候洗车的"),merged).items.isEmpty())
        assertTrue(EventRecall.merge(merged,Notebook(),emptySet(),setOf("first")).isEmpty())
        assertEquals(1,EventRecall.merge(listOf(mirror),Notebook(listOf(edit.copy(version=0)),setOf("first")),emptySet(),emptySet()).size)
    }
}
