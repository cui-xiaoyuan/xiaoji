package com.incxy.xiaoji

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class InsightsTest {
    private val now=LocalDate.parse("2026-12-18")
    private fun daily(ago:Long,weight:String="",waist:String="",training:String="") =
        Entry("d$ago","daily",now.minusDays(ago).toString(),"","","",mapOf(
            Metric.Weight.field to weight,Metric.Waist.field to waist,"训练内容" to training),1,false,1)
    private fun voice(ago:Long,text:String)=Entry("v$ago","voice",now.minusDays(ago).toString(),"","",text,emptyMap(),1,false,2)
    private fun plan(s:String)=requireNotNull(Recall.plan(s,null,now)){s}
    private fun note(s:String)=requireNotNull(InsightParser.note(s,now)){s}
    private val rows=listOf(daily(5,"70","86","已完成坐姿推胸2组（每组30公斤10次）"),
        daily(0,"69.8","85","已完成坐姿推胸2组（30公斤12次、30公斤11次）；划船3组"),
        voice(1,"今天抽了六支烟"),voice(0,"今天没抽烟"),voice(0,"昨晚十一点睡的，今天七点起床"))
    private fun answer(q:String,source:List<Entry> = rows)=Insights.answer(plan(q),source,now)
    @Test fun conversationsRouteLocally() {
        for(q in listOf("总结一下我这周的情况","看一下今天的日报","本月月报","我最近一个月瘦了多少",
            "我的腰围和体重下降速度一致吗","我上一次坐姿推胸用的多少公斤","最近一个月哪个训练动作进步最大",
            "我这个月和上个月相比训练次数有什么变化","我最近是不是又开始经常熬夜了",
            "我最近一个星期抽烟的数量有没有减少","我从开始健身到现在一共发生了哪些变化"))
            assertEquals(q,"insight",plan(q).topic)
        assertEquals("portrait",plan("我的个人画像").topic)
        assertEquals("event",plan("我上次喝水是什么时候").topic)
        assertEquals("event",plan("我什么时候抽烟的").topic)
        assertNull(Recall.plan("昨天晚上两点睡的今天八点起床",null,now))
        assertNull(Recall.plan("今天抽了三支烟",null,now))
        assertNull(Recall.plan("今天体重七十公斤",null,now))
        assertNull(Recall.plan("个人画像，偏好，详细反馈",null,now))
    }
    @Test fun sleepAcrossMidnightAndHalfHours() {
        assertEquals("6",note("昨天晚上两点睡的，今天八点起床").values.getValue(Metric.Sleep).fmt())
        assertEquals("7.5",note("昨晚十一点半睡的，今天七点起床").values.getValue(Metric.Sleep).fmt())
        assertEquals("7.5",note("昨晚睡了七个小时半").values.getValue(Metric.Sleep).fmt())
        assertEquals("7.5",note("昨晚睡了七个半小时").values.getValue(Metric.Sleep).fmt())
        assertEquals("6.5",note("昨晚睡了6小时30分钟").values.getValue(Metric.Sleep).fmt())
        assertEquals("7.5",note("昨晚23:30睡，今天07:00起床").values.getValue(Metric.Sleep).fmt())
        assertNull(InsightParser.note("昨晚25:63睡，今天07:00起床",now))
        assertTrue(answer("我最近是不是经常熬夜").answer.contains("23:00"))
    }
    @Test fun unitsDatesAndZero() {
        assertEquals("70.5",note("记一下，昨天早上体重一百四十一斤").values.getValue(Metric.Weight).fmt())
        assertEquals(now.minusDays(1),note("昨天腰围八十厘米").day)
        assertEquals("1500",note("今天喝了一点五升水").values.getValue(Metric.Water).fmt())
        assertEquals("2000",note("今天饮水两千毫升").values.getValue(Metric.Water).fmt())
        assertEquals("0",note("今天没抽烟").values.getValue(Metric.Smoke).fmt())
        for(q in listOf("今天体重七十","明天喝水2000毫升","想要抽烟3支","一杯水","昨晚睡了几小时","今天抽烟了吗","今天睡了26小时","今天腰围60公斤"))
            assertNull(q,InsightParser.note(q,now))
    }
    @Test fun noGuessingFromDuplicateReferenceOrPending() {
        val bad=listOf(daily(0,"99").copy(reference=true),daily(1,"82").copy(pending=true),
            daily(2,"78"),daily(2,"77"),daily(3,"75").copy(fields=mapOf("体重（kg）" to "75","备注" to "睡前称")),
            voice(1,"体重五十五公斤"),voice(0,"喝水100毫升"),voice(0,"喝水300毫升"))
        val data=InsightData(bad,now)
        for(m in listOf(Metric.Weight,Metric.Water)) assertTrue(data.points(m,data.weekly(now)).isEmpty())
        assertTrue(answer("本周总结",emptyList()).answer.contains("没有"))
    }
    @Test fun comparisonUsesSameDatesAndQuantities() {
        assertTrue(answer("我的体重和腰围变化一致吗").answer.contains("方向一致"))
        assertTrue(answer("我最近一个月瘦了多少").answer.contains("减少 0.2 公斤"))
        val q=answer("最近一个月哪个训练动作进步最大")
        assertTrue(q.answer,q.answer.contains("坐姿推胸") && q.answer.contains("3 次"))
        assertEquals(2,q.items.size)
        assertTrue(answer("我上一次坐姿推胸用的多少公斤").answer.contains("30公斤"))
        val different=rows+daily(10,training="已完成坐姿推胸2组（每组25公斤8次）")
        assertTrue(answer("最近一个月哪个训练动作进步最大",different).answer.contains("没有找到"))
    }
    @Test fun incompleteMonthShowsActualWindows() {
        val r=answer("我这个月和上个月相比训练次数有什么变化",rows+daily(20,training="计划练三组"))
        assertTrue(r.answer,r.answer.contains("2026-12-01 至 2026-12-18 有 2 个训练日"))
        assertTrue(r.answer.contains("2026-11-01 至 2026-11-30 有 0 个训练日"))
        val report=answer("我从开始健身到现在一共发生了哪些变化")
        assertTrue(report.answer.contains("2026-12-13"))
        assertTrue(report.answer.contains("7 组"))
    }
    @Test fun modesRespectBackfillAndWeekCoverage() {
        val data=InsightData((1L..14L).map { daily(it,if(it>=7) "71" else "70") },now)
        val input=note("今天体重六十九点八公斤")
        assertEquals("",Insights.feedback(input,data,FeedbackMode.Brief))
        assertTrue(Insights.feedback(input,data,FeedbackMode.Smart).contains("减少 0.2 公斤"))
        assertTrue(Insights.feedback(input,data,FeedbackMode.Detailed).contains("前7天"))
        assertTrue(Insights.feedback(note("昨天体重70公斤"),data,FeedbackMode.Smart).contains("减少 0.86 公斤"))
        val stable=InsightData((1L..14L).map { daily(it,"70") },now)
        assertEquals("",Insights.feedback(note("昨天体重70公斤"),stable,FeedbackMode.Smart))
        val train=note("训练内容：已完成坐姿推胸2组（每组30公斤12次）")
        val feedback=Insights.feedback(train,InsightData(rows.drop(2)+rows.first(),now),FeedbackMode.Smart)
        assertTrue(feedback,feedback.contains("增加 4 次"))
    }
    @Test fun longHistoryAndUnpunctuatedDictation() {
        val source=rows+daily(70,"74","89","已完成划船三组")+voice(6,"个人画像偏好喜欢安静")
        val result=answer("个人画像",source)
        assertTrue(result.answer,result.answer.contains("长期变化") && "体重减少 4.2 公斤" in result.answer)
        assertTrue(result.answer.contains("偏好 · 喜欢安静"))
        assertTrue(result.answer.contains("3 个训练日"))
        assertNull(InsightParser.note("个人画像偏好是什么",now))
    }
    @Test fun sourceBoundPortraitAndChanges() {
        val notes=rows+voice(4,"个人画像，关注重点，饮水")+voice(2,"个人画像，关注重点，睡眠")+
            voice(1,"个人画像，身体限制，不能完成某项动作")+voice(0,"个人画像，偏好，短回答").copy(reference=true)
        val result=answer("查看个人画像",notes)
        assertTrue(result.answer,result.answer.contains("睡眠") && "短回答" !in result.answer && "身体限制" in result.answer)
        assertTrue(result.items.any { it.ref.startsWith("v2") })
        assertTrue(answer("本周总结",notes).answer.contains("入睡和起床时间"))
        assertFalse(answer("查看个人画像",notes+voice(0,"个人画像，身体限制，清除")).answer.contains("身体限制"))
        val corrected=voice(0,"今天抽了两支烟").copy(raw="今天抽了十支烟",version=2)
        assertTrue(answer("我本周抽烟多少",listOf(corrected)).answer.contains("2 支"))
    }
    @Test fun automaticReportExcludesPlansAndCountsDays() {
        val data=rows+daily(2,training="明天计划做4组")+daily(3,"69","86","没有训练")+
            daily(4).copy(fields=mapOf("早餐" to "鸡蛋"))+voice(0,"项目测试").copy(kind="project")
        val r=answer("本周总结",data)
        assertTrue(r.answer,r.answer.contains("训练 1 天") && r.answer.contains("5 组"))
        assertTrue(r.answer.contains("饮食有 1 天") && r.answer.contains("项目测试"))
        assertTrue(r.answer.contains("吸烟有 2 天记录，均值 3 支"))
        assertTrue(r.answer.contains("饮水"))
        assertTrue(r.items.isNotEmpty())
    }
}
