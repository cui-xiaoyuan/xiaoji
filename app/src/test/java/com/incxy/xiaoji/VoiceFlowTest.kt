package com.incxy.xiaoji

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class VoiceFlowTest {
    private fun saves(text:String,follow:Boolean=false,interrupted:Boolean=false) =
        SmartNote.shouldSave(text,false,follow,Conversation.lookup(text,null),interrupted)

    @Test fun commandsAreRemovedBeforeOrganizationAndNeverNeedConfirmation() {
        for (lead in listOf("大肥鱼，帮我记一下","帮我记录一下，","请帮我记住","给我记一笔，","记下来：","帮我记个事，","帮我记","替我记下")) {
            val input=lead+"明天打算去超市"
            assertEquals(lead,"明天打算去超市",SmartNote.command(input))
            assertTrue(input,saves(input))
        }
        assertEquals("早餐吃了面包",SmartNote.command("记一下，早餐吃了面包，可以吗？"))
        assertEquals("要买什么礼物",SmartNote.command("帮我记一下，要买什么礼物"))
        assertEquals("",SmartNote.command("帮我记一下。"))
        assertFalse(saves("帮我记一下。"))
        assertNull(SmartNote.command("我刚才让你帮我记一下什么"))
    }

    @Test fun statementsAreSavedAndControlsAndQuestionsStayOut() {
        for (text in listOf("红色文件在第二个抽屉","我打算周六去公园","好像忘了关灯","明天想吃面条",
            "朋友周三来家里","天气不错，出去走了走","九点半开会","今天有点累","晚上买面包","我早餐吃了鸡蛋"))
            assertTrue(text,saves(text))
        for (text in listOf("我刚才说了什么","你帮我记了什么","记录里有哪些","昨天吃了几顿饭","我今天练了多久",
            "查询我的记录","我现在的目标是什么","帮我查昨天的天气","你觉得我适合什么","明天天气","钥匙放在哪",
            "给我看看最近的记录","改成昨天","删除刚才那条","更正一下","把刚才那条改成八点",
            "撤销","确认删除","取消","查一下","不用记录","别记我刚才的话","谢谢","可以了","来源呢","展开讲","大肥鱼，帮我记一下什么"))
            assertFalse(text,saves(text))
        assertTrue(saves("明天准备出门",true))
        assertFalse(saves("那明天呢",true))
        assertFalse(saves("出门记得带伞",true,true))
        assertTrue(saves("记一下，明天出门",true,true))
    }

    private fun prepare(text:String,result:String)=SmartNote.prepare(text,true) {
        JSONObject().put("text",result).toString()
    }
    @Test fun aiFormatsAndLabelsInOnePass() {
        val q="大肥鱼，帮我记一下，嗯，明天打算看书，然后呢今天没跑步"
        val msg=SmartNote.prepare(requireNotNull(SmartNote.command(q)),true) {
            assertEquals("明天打算看书，然后呢今天没跑步",it)
            """{"text":"明天打算看书。今天没跑步。","items":[{"quote":"明天打算看书","category":"生活","state":"已发生"},{"quote":"今天没跑步","category":"训练","state":"已发生"}]}"""
        }
        assertTrue(msg.organized)
        assertEquals("明天打算看书。今天没跑步。",msg.body)
        assertEquals(TagSource.Model,msg.tags.source)
        assertEquals(listOf(MemoryState.Plan,MemoryState.Skipped),msg.tags.tags.map { it.state })
    }
    @Test fun changedFactsCannotBeStoredAndSensitiveNotesNeverLeaveForAi() {
        val text="今天没跑步，明天打算买2.5公斤苹果"
        for (bad in listOf(text.replace("没",""),text.replace("明天","昨天"),text.replace("打算",""),
            text.replace("2.5","25"),text.replace("苹果","草莓"),text+"。建议早睡。","今天没跑步。","")) {
            assertEquals(text,prepare(text,bad).body)
        }
        for (s in listOf("备用码不能丢","密码放抽屉","别上传这条笔记")) {
            var sent=false
            assertEquals(s,SmartNote.prepare(s,true) { sent=true;null }.body)
            assertFalse(sent)
        }
        assertEquals("下午开会",SmartNote.prepare("呃，下午开会，下午开会",true){error("offline")}.body)
    }

    @Test fun shortWordsAndQuestionsBreakThroughMixedPlayback() {
        val playing="今天下午有雨，出门记得带伞。晚上会降温。"
        for (input in listOf("出门停。","停一下吧","门停一下","别读了","听一下","出门别说了","有雨停出门"))
            assertEquals(input,Interrupt.Stop,Interrupt.detect(input,playing))
        for (input in listOf("等一等","出门等一下","听我说","先听我说"))
            assertEquals(input,Interrupt.Listen,Interrupt.detect(input,playing))
        for (input in listOf("那明天呢","等一下，我问的是下周","说重点","出门帮我记一下买牛奶","讲重点","大肥鱼，几点了"))
            assertEquals(input,Interrupt.Question,Interrupt.detect(input,playing))
        assertEquals("我问的是下周",Interrupt.strip(Interrupt.separate("出门等一下，我问的是下周",playing)))
        for (input in listOf("出门记得带伞","今天下五有雨","呃","有雨出门记得","你可以说停一下","那明天呢"))
            assertNull(input,Interrupt.detect(input,playing+"你可以说停一下。那明天呢？"))
    }

    @Test fun shortSpeechTriggersDecodeEvenWhenVadMissesAndBusyEndIsRetried() {
        val gate=PlaybackWindow()
        val voiced=FloatArray(320){.035f}
        val silence=FloatArray(320)
        for (t in 0L..100L step 20) assertNull(gate.next(t,voiced,false,false,false))
        for (t in 120L..220L step 20) assertNull(gate.next(t,silence,false,false,true))
        assertNotNull(gate.next(240,silence,false,false,false))
        for (t in 260L..700L step 20) assertNull(gate.next(t,silence,false,false,false))
        assertNull(gate.next(720,silence,true,false,true))
        assertNull(gate.next(740,silence,false,true,true))
        assertNotNull(gate.next(760,silence,false,false,false))
        assertNull(gate.next(780,silence,false,false,false))
    }
    @Test fun answersSayOnlyWhatWasAskedAndKeepQualifications() {
        val answer="共找到3条记录。最近一条是昨天。"
        assertEquals("共找到3条记录。",AnswerStyle.spoken("有几条记录",answer))
        assertEquals(answer,AnswerStyle.spoken("有几条记录，具体说说",answer))
        val cautious="有两条记录。但有一条无法确认。"
        assertEquals(cautious,AnswerStyle.spoken("有几条记录",cautious))
        val label="2026-06-04 09:15:02"
        val event=Finding("$label 记下的是「测试事项」。","",listOf(Evidence(label,"测试事项","")))
        assertEquals("9点15分。",AnswerStyle.spoken("我几点记的",event.answer,event,Lookup("event")))
        assertEquals(event.answer,AnswerStyle.spoken("请朗读我刚才的记录",event.answer,event,Lookup("event")))
        assertEquals("28度。",AnswerStyle.spoken("现在气温多少","28度。如果你需要，我还能帮你查询。"))
    }

    @Test fun cookingQuestionsSkipPrivateMemoryAndTakeShortFollowUps() {
        val q="我想蒸玉米要多久"
        for (text in listOf(q,"土豆蒸几分钟","我今天晚饭煮面要多长时间","水开后要煮多久")) {
            assertTrue(text,AnswerStyle.everyday(text))
            assertFalse(text,saves(text))
            assertNull(PersonalQuery.start(text,Conversation.lookup(text,null),PersonalIntent.Ask))
        }
        val chat=listOf(q to "示例时长")
        assertTrue(AnswerStyle.followUp("那冷冻的呢",chat))
        assertTrue(AnswerStyle.followUp("换成高压锅呢",chat))
        assertFalse(AnswerStyle.followUp("昨天我吃了一个苹果",chat))
        assertFalse(AnswerStyle.followUp("那冷冻的呢",chat+("明天天气" to "晴")))
        assertFalse(AnswerStyle.everyday("我上次煮玉米花了多久"))
        assertEquals("水开后约十分钟。",AnswerStyle.spoken(q,"水开后约十分钟。还可以加点调料。"))
        val condition="水开后约十分钟。如果是冷冻的，时间会更长。"
        assertEquals(condition,AnswerStyle.spoken(q,condition))
        assertTrue(AnswerStyle.instruction(q).contains("时长"))
    }
    @Test fun recognizesSyntheticPlaybackFragmentsWithoutReactingToTheAnswer() {
        val reply="今天下午有雨，出门记得带伞，晚上气温会逐渐下降。"
        for (noise in listOf("天下无有雨出门。","下午有雨，出门记得。","门记的带。","外3外。","带伞晚上气温。"))
            assertNull(noise,Interrupt.detect(noise,reply))
        for (stop in listOf("下午有雨，出门停。","出门停。","有雨出门别说了。"))
            assertEquals(stop,Interrupt.Stop,Interrupt.detect(stop,reply))
        for (ask in listOf("有雨出门那明天。","出门我问的是。","出门帮我记一下。","只说重。","换成上。"))
            assertEquals(ask,Interrupt.Question,Interrupt.detect(ask,reply))
    }
    @Test fun helpWithRetrievalIsNotCapturedAsANote() {
        assertNull(SmartNote.command("帮我记录了几条"))
        assertNull(SmartNote.command("帮我记得上次说的话吗"))
        assertTrue(prepare("我今天去了公园","今天我去了公园。").organized)
    }

    @Test fun ordinaryQuestionsAndChangesOfSubjectAreNotPersonalSearches() {
        for (s in listOf("我想知道一英里等于多少米","我换滤芯要多久","这条毛巾怎么洗","这个按钮有什么用")) {
            assertTrue(s,AnswerStyle.everyday(s))
            assertFalse(s,saves(s))
            assertNull(PersonalQuery.start(s,Conversation.lookup(s,null),PersonalIntent.Ask))
        }
        assertTrue(AnswerStyle.followUp("那换成五公里呢",listOf("一英里等于多少米" to "测试结果")))
        assertFalse(AnswerStyle.followUp("改成昨天",emptyList()))
        assertFalse(AnswerStyle.everyday("我上周训练了几分钟"))
        assertTrue(saves("我还没想好要买什么"))
        assertFalse(saves("不要帮我记这件事"))
        assertTrue(saves("那张票在抽屉里"))
    }
}
