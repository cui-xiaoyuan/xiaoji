package com.incxy.xiaoji

import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PersonalQueryTest {
    private val now = LocalDate.parse("2026-01-07")
    private fun start(text: String) = PersonalQuery.start(text, Recall.plan(text,null,now),
        PersonalAssistant.intent(text), now)
    private fun sleep() = requireNotNull(start("我这周睡得怎么样"))
    private fun row(date: String, text: String, kind: String = "voice") = JSONObject()
        .put("id","internal-$date").put("version",2).put("kind",kind).put("title","测试记录")
        .put("day",date).put("body",text)
    private fun page(vararg rows: JSONObject) = JSONObject().put("rows",JSONArray(rows.toList())).put("total",rows.size)

    @Test fun changingDatesDoesNotAccumulateOldConditions() {
        val first = sleep()
        assertEquals("2026-01-05 至 2026-01-07", first.dates.toString())
        val second = requireNotNull(first.follow("那上周呢？",now))
        assertEquals("2025-12-29 至 2026-01-04",second.dates.toString())
        assertEquals("我睡得怎么样",second.search)
        val third = requireNotNull(second.follow("改成昨天",now))
        assertEquals("2026-01-06",third.dates.toString())
        val detail = requireNotNull(third.follow("那怎么改善呢",now))
        assertEquals(third.dates,detail.dates)
        assertEquals("那怎么改善呢",detail.detail)
        val api = LibraryApi { request ->
            assertEquals("assistant_find",request.getString("action"))
            assertEquals("我睡得怎么样",request.getString("query"))
            assertEquals("2026-01-06",request.getString("start"))
            assertEquals("2026-01-06",request.getString("end"))
            page(row("2026-01-06","睡得还可以"))
        }
        val answer = PersonalAssistant.answer(api,detail) { prompt,_ ->
            val json = JSONObject(prompt)
            assertEquals("那怎么改善呢",json.getString("followUp"))
            assertEquals("2026-01-06",json.getString("period"))
            assertFalse(prompt.contains("internal-") || prompt.contains("这周") || prompt.contains("上周"))
            """{"answer":"有一条反馈","refs":[1]}"""
        }
        // No synchronised snapshot was supplied for this advice follow-up.
        assertEquals("这次只参考了查到的近期记录，未核对长期画像。有一条反馈",answer?.answer)
    }

    @Test fun independentTopicsStatementsAndCommandsDoNotReuseOldEvidence() {
        for (q in listOf("那我昨天吃了什么","那明天天气呢","那我的体重呢","为什么天空是蓝色的",
            "怎么做蛋糕","删除昨天的记录","改成昨天我没吃晚饭","我昨天吃了晚饭","不要记","2月31号呢"))
            assertNull(q,sleep().follow(q,now))
        for (q in listOf("我上周锻炼了几天","我的体重怎么样","我的职业是什么","我上周平均睡眠几小时"))
            assertNull(q,start(q))
        assertTrue(requireNotNull(start("我昨天吃了什么")).requiresEvidence)
    }

    @Test fun twoPeriodsUseFreshRecordsAndRequireBothSources() {
        val query = requireNotNull(sleep().follow("跟上周比呢",now))
        val ranges = mutableListOf<String>()
        val api = LibraryApi { req ->
            ranges += req.getString("start")
            if (req.getString("start") == "2026-01-05")
                page(row("2026-01-06","昨晚睡得好"),row("","旧的习惯","profile"),row("2024-01-01","更早的记录"))
            else page(row("2026-01-01","昨晚睡得差"))
        }
        val result = PersonalAssistant.answer(api,query) { prompt,_ ->
            val json = JSONObject(prompt)
            assertEquals(2,json.getJSONArray("evidence").length())
            assertEquals("2025-12-29 至 2026-01-04",json.getString("compareWith"))
            assertFalse(prompt.contains("旧的习惯") || prompt.contains("更早的记录"))
            """{"answer":"两次感受不同","refs":[1,2]}"""
        }
        assertEquals(listOf("2026-01-05","2025-12-29"),ranges)
        assertEquals(2,result?.items?.size)
        val rejected = PersonalAssistant.answer(api,query) { _,_ -> """{"answer":"无依据的结论","refs":[2]}""" }
        assertTrue(requireNotNull(rejected).answer.contains("无法核实"))
    }

    @Test fun noComparisonWithMissingOrSensitiveData() {
        val query = requireNotNull(sleep().follow("和上周相比怎么样",now))
        val api = LibraryApi { req ->
            if (req.getString("start") == "2026-01-05") page(row("2026-01-06","睡得还不错"))
            else page(row("","睡眠偏好","profile"),row("2025-12-30","备用码示例"))
        }
        val result = PersonalAssistant.answer(api,query) { _,_ -> error("missing period") }
        assertTrue(requireNotNull(result).answer.contains("2025-12-29 至 2026-01-04"))
        assertNull(PersonalAssistant.answer(LibraryApi { page() }, sleep()) { _,_ -> error("no evidence") })
    }

    @Test fun categoryTotalsAreExactAcrossPagesAndNeverSentToTheModel() {
        val first = requireNotNull(start("我这周有几条饮食分类笔记"))
        val query = requireNotNull(first.follow("那跟上周比呢",now))
        val api = LibraryApi { req ->
            assertEquals("category",req.getString("purpose"))
            assertEquals("饮食",req.getString("category"))
            page().put("total",if (req.getString("start")=="2026-01-05") 31 else 0)
        }
        val result = requireNotNull(PersonalAssistant.answer(api,query) { _,_ -> error("no AI for counts") })
        assertTrue(result.answer,result.answer.contains("31 条") && result.answer.contains("0 条"))
    }

    @Test fun naturalMealQuestionsCanFindOlderUntaggedDailyEntries() {
        val query = requireNotNull(start("我昨天吃了什么"))
        val purposes = mutableListOf<String>()
        val api = LibraryApi { req ->
            purposes += req.getString("purpose")
            assertEquals("2026-01-06",req.getString("start"))
            if (purposes.last()=="category") page() else page(row("2026-01-06","早餐吃了米粥","daily"))
        }
        val result = PersonalAssistant.answer(api,query) { _,_ -> """{"answer":"早餐是米粥","refs":[1]}""" }
        assertEquals(listOf("category","answer"),purposes)
        assertEquals("早餐是米粥",result?.answer)
    }

    @Test fun lookupForChangeRequiresExactlyOneMatchInTheWholeLibrary() {
        val item = LibraryRow.read(row("2026-01-06","早餐吃了米粥"))
        assertNull(LibraryPage(2,listOf(item)).uniqueRow())
        assertEquals(item,LibraryPage(1,listOf(item)).uniqueRow())
    }

    @Test fun ambiguousDatesAreClarifiedBeforeEditingOrCallingTheModel() {
        assertNotNull(sleep().invalidPeriod("改成2月31号",now))
        assertNotNull(sleep().invalidPeriod("和这周比呢",now))
        assertNotNull(sleep().copy(filter=Lookup("personal")).invalidPeriod("和上周比呢",now))
        assertNull(sleep().invalidPeriod("那上个月呢",now))
        assertNotNull(start("我上周睡眠怎么样"))
        assertEquals("我的近况",start("我最近怎么样")?.search)
    }

    @Test fun datedFactAfterAQuestionDoesNotBecomeAnotherSearch() {
        val previous = requireNotNull(start("我昨天吃了什么")).filter
        for (text in listOf("我今天吃了一碗面", "今天晚上吃了馄饨", "我昨天练了背")) {
            assertEquals(PersonalIntent.Save, PersonalAssistant.intent(text,true))
            assertNull(text, Conversation.lookup(text,previous))
        }
        assertEquals("category",Conversation.lookup("那前天呢",previous)?.topic)
    }

    @Test fun backgroundIsNotAnObservationAndCountsDoNotReplaceQualitativeQuestions() {
        val api = LibraryApi { page(row("","通常早睡","profile")) }
        val result = PersonalAssistant.answer(api,sleep()) { _,_ -> error("profile only") }
        assertTrue(requireNotNull(result).answer.contains("背景资料"))
        val first = requireNotNull(start("我这周有几条饮食分类笔记"))
        assertFalse(requireNotNull(first.follow("具体说说",now)).counting)
    }

    @Test fun latestEvidenceMustMatchTheQueuedIdOnServer() {
        val api=LibraryApi { req ->
            assertEquals("voice_page",req.getString("action"))
            assertEquals(1,req.getInt("limit"))
            page(JSONObject().put("id","target").put("ts",System.currentTimeMillis()).put("content","钥匙在蓝盒子里"))
        }
        fun latest(id:String)=api.exact(PersonalQuery("刚才记了什么",Lookup("event",focus=id))) { true }!!
        assertTrue(latest("target").answer.contains("蓝盒子"))
        assertFalse(latest("other").answer.contains("蓝盒子"))
    }

    @Test fun countingTrainingReadsAllPagesForTheRequestedPeriod() {
        val offsets=mutableListOf<Int>()
        val api=LibraryApi { req ->
            assertEquals("daily",req.getString("kind"))
            assertEquals("2026-01-05",req.getString("start"))
            val i=req.getInt("offset")
            offsets.add(i)
            page(row("2026-01-0"+(5+i),"训练","daily").put("fields",JSONObject().put("训练内容","跑步20分钟")))
                .put("total",2)
        }
        val query=PersonalQuery("这周训练几天",Lookup("training",Dates(now.minusDays(2),now)))
        assertTrue(api.exact(query) { true }!!.answer.contains("2 天"))
        assertEquals(listOf(0,1),offsets)
    }
}
