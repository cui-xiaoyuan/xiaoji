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
class AdviceTest {
    private val today = LocalDate.parse("2026-01-07")
    private fun query(text: String) = PersonalQuery.start(text, Recall.plan(text,null,today),
        PersonalAssistant.intent(text), today)

    @Test fun planningDoesNotMeanLookingOnlyAtTodaysEntries() {
        for (text in listOf("我今天怎么练","我今天的训练怎么安排","今天练什么比较好","帮我安排明天的训练",
            "我在家该如何锻炼","我今天晚饭吃什么好","我今晚怎么才能睡好")) {
            val plan = requireNotNull(query(text)) { text }
            assertEquals(text,Dates(today.minusDays(13),today),plan.dates)
            assertTrue(text,plan.requiresEvidence)
            assertEquals(text,WebRoute.Off,Conversation.route(text,true))
        }
        assertNull(query("我这周锻炼了几天"))
        assertEquals(Dates.parse("上周",today),query("根据我上周的训练记录，今天怎么练")?.dates)
        assertEquals(Dates(today,today),query("我今天吃了什么")?.dates)
    }

    private val range = Dates(today.minusDays(13),today)
    private fun profile(key:String, value:String) = Entry("p-$key","profile","",key,"",value,
        mapOf("项目" to key,"内容" to value),1,false,1)
    private fun note(days:Long, text:String) = Entry("v$days","voice",today.minusDays(days).toString(),
        "测试记录","",text,emptyMap(),2,false,days)
    private fun day(days:Long) = Entry("d$days","daily",today.minusDays(days).toString(),"","","整条内容不应发送",
        mapOf("早餐" to "燕麦","晚餐" to "煎蛋","睡眠时长" to "八小时","训练内容" to "已完成划船三组",
            "备注" to "无关备注","体重（kg）" to "90"),1,false,1)
    private val library = listOf(profile("身体限制","不能完成动作甲"),profile("训练条件","家里有器材甲"),
        profile("目标","提升力量"),profile("姓名","虚构姓名"),profile("兴趣爱好","收集邮票"),
        profile("饮食偏好","不吃辣"),profile("生活习惯","倒班后有午休习惯"),day(2),day(15))

    @Test fun onlyRelatedFieldsLeaveTheLibrary() {
        val training = Advice.Training.context(library,range,today)
        assertEquals(listOf("身体限制","训练条件","目标","训练记录"),training.map { it.title })
        assertEquals("训练内容：已完成划船三组",training.last().body)
        val food = Advice.Food.context(library,range,today)
        assertEquals(listOf("饮食偏好","饮食记录"),food.map { it.title })
        assertEquals("早餐：燕麦\n晚餐：煎蛋",food.last().body)
        val sleep = Advice.Sleep.context(library,range,today)
        assertEquals(listOf("生活习惯","睡眠记录"),sleep.map { it.title })
        assertEquals("睡眠时长：八小时",sleep.last().body)
    }

    @Test fun clearsOverridesAndRejectedRowsDoNotResurrectOldFacts() {
        val rows = library + note(24,"个人画像，身体限制，改用动作乙") +
            note(18,"个人画像，训练条件，清除") + note(0,"个人画像，训练条件，过期器材").copy(reference=true) +
            note(1,"个人画像，训练条件，暂存器材").copy(pending=true) +
            profile("手术史","内容含备用码") + profile("训练设备","冲突一") + profile("训练设备","冲突二") +
            day(-1) + day(3).copy(reference=true) + day(1).copy(pending=true)
        val training = Advice.Training.context(rows,range,today)
        assertEquals(listOf("改用动作乙","提升力量","训练内容：已完成划船三组"),training.map { it.body })
        assertEquals(2,training.first().version)
    }

    @Test fun mixedNotesAreNarrowedToTheirVerifiedQuotes() {
        val row = LibraryRow("test",2,"voice","个人记录","2026-01-05","下班晚，没健身，晚上吃了面",emptyMap(),
            listOf("工作 · 已发生 · 下班晚","训练 · 未发生 · 没健身","饮食 · 已发生 · 晚上吃了面"))
        val result = requireNotNull(Advice.Training.fragment(row))
        assertEquals("没健身",result.body)
        assertEquals(listOf("训练 · 未发生 · 没健身"),result.descriptions)
        assertEquals("没健身",Advice.Training.fragment(row.copy(descriptions=emptyList()))?.body)
        assertNull(Advice.Training.fragment(row.copy(descriptions=listOf("训练 · 已发生 · 无效引用"))))
        assertNull(Advice.Training.fragment(row.copy(descriptions=listOf("生活 · 自述 · 没健身"))))
        assertNull(Advice.Training.fragment(row.copy(body="个人画像，训练条件，旧器材",descriptions=emptyList())))
    }

    private val emptyApi = LibraryApi { req ->
        assertEquals("assistant_find",req.getString("action"))
        assertEquals("answer",req.getString("purpose"))
        assertEquals("voice",req.getString("kind"))
        assertEquals(range.start.toString(),req.getString("start"))
        assertEquals(today.toString(),req.getString("end"))
        JSONObject().put("total",0).put("rows",JSONArray())
    }

    @Test fun personalSuggestionsMustCiteConstraintsAndRecentEvidence() {
        val plan = requireNotNull(query("我今天怎么练"))
        val answer = PersonalAssistant.answer(emptyApi,plan,library,today) { prompt,_ ->
            val data = JSONObject(prompt)
            assertEquals("我今天怎么练",data.getString("question"))
            assertEquals("训练",data.getString("adviceTopic"))
            val evidence = data.getJSONArray("evidence")
            assertEquals(4,evidence.length())
            assertEquals("长期背景",evidence.getJSONObject(0).getString("role"))
            assertEquals("时段记录",evidence.getJSONObject(3).getString("role"))
            for (privateText in listOf("虚构姓名","收集邮票","燕麦","八小时","无关备注","p-身体限制","整条内容"))
                assertFalse(privateText,prompt.contains(privateText))
            """{"answer":"根据现有条件安排","refs":[1,2,4]}"""
        }
        assertEquals(3,answer?.items?.size)
        for (refs in listOf("[1,2]","[4]","[2,4]","[1,2,5]")) {
            val bad = PersonalAssistant.answer(emptyApi,plan,library,today) { _,_ ->
                """{"answer":"引用缺失","refs":$refs}"""
            }
            assertTrue(refs,requireNotNull(bad).answer.contains("无法核实"))
        }
    }

    @Test fun avoidsCrossingTopicsAndUsingPersonalDataForOthers() {
        for (q in listOf("帮我推荐适合同事的训练安排","我朋友今天怎么练","不要参考我的记录，今天怎么练",
            "帮我写一份模型训练计划","我家的孩子晚饭吃什么好")) {
            assertTrue(q,Advice.skipPersonal(q))
            assertNull(q,query(q))
        }
        assertEquals(Advice.Training,query("我昨晚没睡好，今天怎么练")?.advice)
        assertEquals(Advice.Food,query("我今天练完了，晚饭吃什么好")?.advice)
        assertEquals(Advice.Sleep,query("我这周睡得怎么样")?.follow("那我应该怎么调整",today)?.advice)
        assertNull(query("我昨天吃了什么")?.advice)
        assertEquals(PersonalIntent.Save,PersonalAssistant.intent("我今天练了背"))
        assertEquals(PersonalIntent.Clarify,PersonalAssistant.intent("我准备明天训练"))
    }

    @Test fun statisticsCanLeadToAdviceWithoutHijackingAnIndependentQuestion() {
        for ((text,topic) in listOf("我上周训练了几天" to Advice.Training, "我上周平均睡眠几小时" to Advice.Sleep)) {
            val previous = requireNotNull(Recall.plan(text,null,today))
            val follow = requireNotNull(PersonalQuery.afterStats(previous,"那我该怎么调整",today))
            assertEquals(topic,follow.advice)
            assertEquals(previous.dates,follow.dates)
            for (q in listOf("那上个月呢","那体重呢","为什么天空是蓝色","我昨天没健身","撤销刚才那条"))
                assertNull(q,PersonalQuery.afterStats(previous,q,today))
        }
        assertNull(PersonalQuery.afterStats(Lookup("weight"),"有什么建议",today))
    }

    @Test fun unavailableSnapshotUsesOnlyRelevantCurrentObservations() {
        val plan = requireNotNull(query("今天练什么比较好"))
        val api = LibraryApi {
            val daily = JSONObject().put("kind","daily").put("id","daily-id").put("version",3)
                .put("title","每日记录").put("day","2026-01-06")
                .put("body","日期：2026-01-06\n早餐：面包\n训练内容：划船三组\n备注：不相关的信息")
            val old = JSONObject(daily.toString()).put("id","old").put("kind","profile").put("body","旧画像")
            JSONObject().put("total",2).put("rows",JSONArray().put(old).put(daily))
        }
        val answer = PersonalAssistant.answer(api,plan,null,today) { prompt,_ ->
            assertTrue(prompt.contains("划船三组"))
            assertFalse(prompt.contains("面包") || prompt.contains("不相关的信息") || prompt.contains("旧画像"))
            """{"answer":"参考训练情况","refs":[1]}"""
        }
        assertTrue(requireNotNull(answer).answer.contains("未核对长期画像"))
    }

    @Test fun optOutIsNotASaveVetoOrPersonalAdvice() {
        for(text in listOf("不要用我的记录，今天怎么练","不用记忆库，我今天怎么练","只讲通用训练建议")) {
            assertFalse(PersonalAssistant.vetoed(text))
            assertTrue(Advice.skipPersonal(text))
            assertNull(query(text))
        }
        assertTrue(PersonalAssistant.vetoed("别记我刚才说的"))
        assertEquals(PersonalIntent.Save,PersonalAssistant.intent("我今天做了练习"))
    }
}
