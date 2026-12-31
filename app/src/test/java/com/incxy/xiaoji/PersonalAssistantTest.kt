package com.incxy.xiaoji

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PersonalAssistantTest {
    @Test fun distinguishesStatementsQuestionsAndUncertainInput() {
        for (text in listOf("今天下班晚，没健身，晚上吃了一碗面，最近睡眠质量不太好。",
            "我把钥匙放在书房","我喜欢看科幻书","我昨天没健身","今天体重七十公斤","早餐吃了面包")) {
            assertEquals(text,PersonalIntent.Save, PersonalAssistant.intent(text))
            assertNull(text, Conversation.lookup(text,null))
        }
        for (text in listOf("我昨天吃了什么","今天体重七十公斤正常吗","我最近为什么没健身",
            "我把钥匙放在哪了","帮我查一下我最近吃了什么","我最近睡得好不好","我今天练了多久",
            "我喜欢什么","你觉得我怎么安排训练","记一下这个好吗"))
            assertEquals(text,PersonalIntent.Ask,PersonalAssistant.intent(text))
        for (text in listOf("我好像吃了药","我明天打算健身","我可能买了两本书","体重","我一会要去健身"))
            assertEquals(text,PersonalIntent.Clarify,PersonalAssistant.intent(text))
        for (text in listOf("不要记我刚才吃了什么","朋友买了书","你好","谢谢","取消"))
            assertEquals(text,PersonalIntent.Other,PersonalAssistant.intent(text))
        assertEquals(WebRoute.Off,Conversation.route("帮我查一下我最近吃了什么",true))
    }

    @Test fun labelsRemainBoundToExactOriginalText() {
        val body = "记一下，今天下班晚，没健身，晚上吃了一碗面，最近睡眠质量不太好。"
        val local = MemoryTags.local(body)
        assertEquals(listOf("工作","训练","饮食","睡眠"),local.tags.map { it.category.label })
        val items = local.tags.map { ProposedTag(it.quote(body),it.category,MemoryState.Happened) }
        val note = requireNotNull(MemoryTags.verified(body,items))
        assertEquals(listOf("已发生","未发生","已发生","自述"),note.tags.map { it.state.label })
        assertFalse(note.matches(MemoryCategory.Exercise,MemoryState.Happened))
        assertTrue(note.matches(MemoryCategory.Food,MemoryState.Happened))
        assertNull(MemoryTags.verified(body,items.dropLast(1)))
        assertNull(MemoryTags.verified(body,items.map { it.copy(quote=it.quote.replace("没健身","健身")) }))
        assertNull(MemoryTags.verified(body,items.reversed()))
        assertNull(MemoryTags.verified(body,items.map { it.copy(quote=it.quote.replace("面","饭")) }))
        assertFalse(MemoryTags.canSend("记一下我的备用码"))
        val saved = JSONObject().put("origin","Model").put("tags",MemoryTags.encode(body,note)).put("revision",1)
        assertEquals(note.copy(revision=1),MemoryTags.fromServer(body,saved))
        assertNull(MemoryTags.fromServer("更正后的正文",saved))
    }

    @Test fun confirmationBindsToModeAndCannotBeAQuestion() {
        assertEquals(ChangeIntent("蓝色盒子"), ChangeIntent.parse("帮我删除蓝色盒子的记录"))
        assertEquals(ChangeIntent("刚才那条","放在桌上"), ChangeIntent.parse("把刚才那条改成放在桌上"))
        assertNull(ChangeIntent.parse("删除这条记录吗"))
        assertTrue(ChangeIntent.accepted("replace","确认修改。"))
        assertTrue(ChangeIntent.accepted("delete","确认删除"))
        for (no in listOf("确定","确认修改","确认删除吗","确认删除？","确认","不要确认删除"))
            assertFalse(ChangeIntent.accepted("delete",no))
    }

    private val row=LibraryRow("internal-id",3,"voice","个人记录","2026-09-02","测试卡片在蓝色盒子里",emptyMap(),emptyList())
    @Test fun groundedAnswersRequireExistingEvidence() {
        val rows=listOf(row)
        assertFalse(PersonalAssistant.prompt("卡片在哪里",rows).contains(row.id))
        for (bad in listOf("[]","[0]","[2]"))
            assertNull(PersonalAssistant.grounded("""{"answer":"蓝色盒子","refs":$bad}""",rows))
        val result=requireNotNull(PersonalAssistant.grounded("""{"answer":"蓝色盒子","refs":[1,1]}""",rows))
        assertEquals(1,result.items.size)
        assertEquals(row.body,result.items.first().text)
    }
    @Test fun retryIsOneVersionedOperation() {
        val attempts=mutableListOf<String>()
        val api=LibraryApi { payload ->
            attempts.add(payload.toString())
            if (attempts.size==1) throw java.io.IOException()
            JSONObject("""{"ok":true,"changed":[{"version":4}]}""")
        }
        api.commit(LibraryChange("delete",row))
        assertEquals(2,attempts.size)
        assertEquals(attempts.first(),attempts.last())
        val request=JSONObject(attempts.first())
        assertEquals(3,request.getInt("version"))
        assertEquals(row.id,request.getString("id"))
        assertTrue(request.getBoolean("confirmed"))
        assertFalse(request.has("text"))
    }

    @Test fun questionsWithoutPunctuationNeverBecomeFacts() {
        for (q in listOf("我昨天吃了几顿饭", "我昨晚睡了几个小时", "我上次花了几块钱",
            "我昨天吃了啥来着", "我昨天吃了面对不对", "我昨天吃了面有没有影响", "我昨天吃了面有必要运动么",
            "我昨天做了训练有用不", "我吃了药没", "我睡了多长时间", "今天下班要带伞不")) {
            assertEquals(q, PersonalIntent.Ask, PersonalAssistant.intent(q))
        }
        for (q in listOf("我今天吃了几颗草莓", "我刚才买了几本书"))
            assertNotEquals(q, PersonalIntent.Save, PersonalAssistant.intent(q))
        assertEquals(PersonalIntent.Save, PersonalAssistant.intent("我昨晚睡了七个小时"))
    }

    @Test fun modelReferencesMustBeActualIntegers() {
        for (refs in listOf("[1.9]", """["1"]""", "[1,false]", "[1,null]"))
            assertNull(refs, PersonalAssistant.grounded("""{"answer":"测试","refs":$refs}""",listOf(row)))
    }

}
