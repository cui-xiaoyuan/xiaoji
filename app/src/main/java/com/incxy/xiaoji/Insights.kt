package com.incxy.xiaoji

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.math.BigDecimal
import java.math.RoundingMode

internal enum class FeedbackMode(val label:String) { Brief("简洁"), Smart("智能"), Detailed("详细") }

internal object Insights {
    private val periodReport=Regex("日报|周报|月报|总结|小结|回顾|汇总|报告|复盘")
    private val subjects=Regex("睡眠|熬夜|作息|睡了|吸烟|抽烟|抽了|饮水|喝水|喝了多少水")
    private val pair=Regex("体重.*腰围|腰围.*体重")
    private val inquiry=Regex("趋势|减少|下降|变多|变少|增加|对比|相比|比较|进步|平均|多重|公斤数|了没|一致|瘦了|胖了|记录得|最近是不是")
    fun plan(q:String,date:Dates?,previous:Lookup?,now:LocalDate,typed:Boolean):Lookup? {
        if(q.startsWith("记一下") || Regex("明天|下周|下个?月|天气|新闻|怎么写|帮我写|写一份|工作周报|工作日报|项目周报").containsMatchIn(q)) return null
        if(Regex("什么时候|几点|哪天|有没有喝|有没有抽|上次.*时间|刚才.*说|怎么改善|应该|建议").containsMatchIn(q)) return null
        val ask=typed || Recall.asks(q) || q.endsWith("呢") || inquiry.containsMatchIn(q)
        if(q in setOf("个人画像","我的个人画像","查看个人画像","我的长期画像","你对我的了解","你了解我的哪些习惯") ||
            ask && Regex("我(?:现在|目前|当前)?的(?:身体限制|身体情况|训练条件|生活习惯|偏好|关注重点|目标)").containsMatchIn(q))
            return Lookup("portrait",keyword=listOf("身体限制","身体情况","训练条件","生活习惯","偏好","关注重点","目标").firstOrNull { it in q }.orEmpty())
        val report=periodReport.containsMatchIn(q) && (date!=null || Regex("日报|周报|月报|最近|近况|从.*开始").containsMatchIn(q)) &&
            !Regex("项目|工作|新闻|计划|随记|文章|灵感|日记|怎么做").containsMatchIn(q)
        val all="开始健身" in q || "开始训练" in q
        val compare=Regex("上个?月.*(这个月|本月)|(这个月|本月).*上个?月|上周.*(本周|这周)|(本周|这周).*上周").containsMatchIn(q)
        val exercise=Workout.names.sortedByDescending { it.length }.firstOrNull { it in q }
        val type=when {
            all && ask -> "since"
            report -> "report"
            !ask && !compare -> return null
            exercise!=null && Regex("上次|上一次|最近|重量|多重|几组|几次|公斤|进步").containsMatchIn(q) -> "lift"
            "动作" in q && "进步" in q -> "best"
            pair.containsMatchIn(q) -> "pair"
            ("训练" in q || "锻炼" in q || "练了" in q) && (compare || inquiry.containsMatchIn(q)) -> "train"
            Regex("瘦了|胖了").containsMatchIn(q) || ("体重" in q && (compare || "平均" in q || "趋势" in q)) -> "Weight"
            "腰围" in q && (compare || "平均" in q || "趋势" in q) -> "Waist"
            subjects.containsMatchIn(q) && ("我" in q || date!=null || typed || q.startsWith("那")) ->
                when {
                    "熬夜" in q || "作息" in q -> "Bed"
                    "烟" in q || "抽了" in q -> "Smoke"
                    "水" in q -> "Water"
                    else -> "Sleep"
                }
            else -> return null
        }
        if(date==null && Dates.specified(q)) return Lookup("clarify")
        val range=when {
            compare -> Dates.parse(if("月" in q) "本月" else "本周",now)
            date!=null -> date
            type=="lift" || type=="since" -> null
            "日报" in q -> Dates(now,now)
            "月报" in q -> Dates.parse("本月",now)
            "周报" in q -> Dates.parse("本周",now)
            q.startsWith("那") && previous?.dates!=null -> previous.dates
            else -> Dates(now.minusDays(29),now)
        }
        return Lookup("insight",range,keyword=type,focus=if(type=="lift") exercise.orEmpty() else if(compare) (if("月" in q) "month" else "week") else "",
            count=compare || Regex("减少|增加|是不是|对比|相比|比较").containsMatchIn(q))
    }

    fun answer(plan:Lookup,rows:List<Entry>,today:LocalDate=LocalDate.now(Recall.zone)):Finding {
        val data=InsightData(rows,today)
        if(plan.topic=="portrait") return portrait(data,plan.keyword)
        val first=data.trained.firstOrNull()?.first
        if(plan.keyword=="since" && first==null) return Finding("没有找到明确的训练起始记录。","每日记录")
        val range=plan.dates ?: Dates(if(plan.keyword=="since") first!! else LocalDate.of(1900,1,1),today)
        val source=if(plan.dates==null) "本地记录 · 全部日期" else "本地记录 · $range"
        val prior=when(plan.focus) {
            "month" -> Dates(range.start.minusMonths(1),range.start.minusDays(1))
            "week" -> Dates(range.start.minusDays(7),range.start.minusDays(1))
            else -> previousRange(range,today)
        }
        val proofs=mutableListOf<Evidence>()
        fun result(s:String)=Finding(s,source,proofs.distinct().take(10))
        when(plan.keyword) {
            "report","since" -> return report(data,range,plan.keyword=="since")
            "lift","best" -> {
                val lifts=data.lifts.filter { it.day in range.start..range.end }
                if(plan.keyword=="lift") {
                    val matches=lifts.filter { it.name==plan.focus }.ifEmpty {
                        lifts.filter { it.name.endsWith(plan.focus) }.takeIf { list -> list.map { it.name }.distinct().size==1 }.orEmpty()
                    }
                    val last=matches.lastOrNull() ?: return result("没有找到明确的${plan.focus}组数记录。")
                    proofs.add(last.source.proof("训练",last.summary))
                    val old=matches.lastOrNull { it.day<last.day }
                    val change=old?.let { last.compare(it) }
                    if(old!=null && change!=null) proofs.add(old.source.proof("训练",old.summary))
                    return result("${last.day}，${last.summary}。"+when {
                        change!=null -> "同重量同组数，总次数比上次"+delta(change.toBigDecimal(),"次")+"。"
                        last.detail.isEmpty() -> "没有记录具体重量或次数。"
                        else -> ""
                    })
                }
                val best=lifts.groupBy { it.name }.values.mapNotNull { group ->
                    val a=group.first()
                    val b=group.last()
                    val n=b.compare(a) ?: return@mapNotNull null
                    if(n>0) Triple(a,b,n) else null
                }.maxByOrNull { it.third } ?: return result("没有找到首尾重量、组数相同且总次数增加的动作。")
                for(lift in listOf(best.first,best.second)) proofs.add(lift.source.proof("训练",lift.summary))
                return result("按同重量、同组数比较首尾记录，${best.first.name}总次数增加最多，多了 ${best.third} 次。")
            }
            "train" -> {
                val a=data.training(range)
                val b=data.training(prior)
                (a+b).take(6).forEach { proofs.add(it.second.proof("训练",it.second.fields["训练内容"].orEmpty())) }
                return result("$range 有 ${a.size} 个训练日，$prior 有 ${b.size} 个训练日。只统计有明确记录的日期。")
            }
            "pair" -> {
                val w=data.points(Metric.Weight,range).associateBy { it.day }
                val u=data.points(Metric.Waist,range).associateBy { it.day }
                val days=w.keys.intersect(u.keys).sorted()
                if(days.size<2) return result("需要至少两天同时记录体重和腰围，才能比较方向。")
                fun diff(group:Map<LocalDate,Point>):BigDecimal {
                    val a=group.getValue(days.first())
                    val b=group.getValue(days.last())
                    proofs.addAll(listOf(a.proof(),b.proof()))
                    return b.value-a.value
                }
                val x=diff(w); val y=diff(u)
                return result("从 ${days.first()} 到 ${days.last()}，体重${delta(x,"公斤")}，腰围${delta(y,"厘米")}。"+
                    (if(x.signum()==y.signum()) "变化方向一致。" else "变化方向不同。")+"单位不同，不直接比较速度。")
            }
            else -> {
                val m=Metric.entries.find { it.name==plan.keyword } ?: return result("请再说一次要查的指标。")
                val points=data.points(m,range)
                if(points.isEmpty()) return result("这段时间没有明确的${m.label}数据。")
                proofs.addAll(listOf(points.first().proof(),points.last().proof()))
                val summary=metricSummary(m,points)
                if(m==Metric.Bed && plan.count && data.points(m,prior).size<2)
                    return result(summary+"上一期记录不足，无法判断作息是否改变。")
                if(!plan.count) return result(summary)
                val past=data.points(m,prior)
                if(past.isEmpty()) return result(summary+"$prior 没有可比较的数据。")
                proofs.addAll(listOf(past.first().proof(),past.last().proof()))
                val diff=points.map { it.value }.mean()-past.map { it.value }.mean()
                val comparison=when {
                    m!=Metric.Bed -> "平均值"+delta(diff,m.unit)
                    diff.toInt()==0 -> "平均入睡时间基本不变"
                    diff.signum()>0 -> "平均晚睡 ${diff.abs().fmt()} 分钟"
                    else -> "平均早睡 ${diff.abs().fmt()} 分钟"
                }
                return result(summary+"与 $prior 的 ${past.size} 天记录相比，$comparison。")
            }
        }
    }

    private fun previousRange(r:Dates,today:LocalDate):Dates {
        val end=r.start.minusDays(1)
        if(r.start.dayOfMonth==1 && (r.end==r.start.plusMonths(1).minusDays(1) ||
                r.end==today && r.start==today.withDayOfMonth(1) && r.start.dayOfWeek.value!=1))
            return Dates(end.withDayOfMonth(1),end)
        if(r.start.dayOfWeek.value==1 && r.end==today && ChronoUnit.DAYS.between(r.start,r.end)<7)
            return Dates(r.start.minusDays(7),end)
        return Dates(end.minusDays(ChronoUnit.DAYS.between(r.start,r.end)),end)
    }

    private fun Point.proof()=source.proof(metric.label,"${value.fmt()} ${metric.unit}")
    private fun metricSummary(m:Metric,p:List<Point>):String {
        if(p.isEmpty()) return "${m.label}暂无数据。"
        val values=p.map { it.value }
        val avg=values.mean()
        if(m==Metric.Bed) {
            val minute=avg.setScale(0,RoundingMode.HALF_UP).toInt()%1440
            return "有 ${p.size} 晚记录，平均约 ${QuietHours.label(minute)} 入睡，其中 ${values.count { it.toInt()>=1440 }} 晚在零点或之后。"
        }
        if(p.size==1) return "${m.label}只记录了 1 天，${avg.fmt()} ${m.unit}。"
        val base="${m.label}有 ${p.size} 天记录，均值 ${avg.fmt()} ${m.unit}。"
        return base+"从 ${values.first().fmt()} 到 ${values.last().fmt()}，${delta(values.last()-values.first(),m.unit)}。"
    }

    fun report(data:InsightData,range:Dates,since:Boolean=false):Finding {
        val details=mutableListOf<Evidence>()
        val lines=mutableListOf<String>()
        val missing=mutableListOf<String>()
        val advice=mutableListOf<String>()
        val training=data.training(range)
        val sets=data.lifts.filter { it.day in range.start..range.end }.sumOf { it.sets }
        if(training.isEmpty()) missing.add("训练") else {
            lines.add("训练 ${training.size} 天"+if(sets>0) "，明确记下 $sets 组。" else "。")
            training.takeLast(2).forEach { (_,e) -> details.add(e.proof("训练",e.fields["训练内容"].orEmpty())) }
            if(sets==0) advice.add("下次训练按动作记下组数、重量和次数，方便对照。")
        }
        for(m in listOf(Metric.Weight,Metric.Waist,Metric.Sleep,Metric.Water,Metric.Smoke,Metric.Bed)) {
            val points=data.points(m,range)
            if(points.isEmpty()) {
                if(m!=Metric.Bed) missing.add(m.label)
                continue
            }
            lines.add(metricSummary(m,points))
            details.add(points.first().proof())
            if(points.size>1) details.add(points.last().proof())
            if(m==Metric.Weight && points.size==1) advice.add("下次在相近时段再记一次体重，方便比较。")
            if(m==Metric.Sleep && data.points(Metric.Bed,range).isEmpty()) advice.add("下次把入睡和起床时间一起记下，方便核对作息。")
        }
        val meals=data.meals.filter { it.first in range.start..range.end }.distinctBy { it.first }
        if(meals.isNotEmpty()) {
            lines.add("饮食有 ${meals.size} 天记录。")
            val last=meals.last().second
            details.add(last.proof("饮食",listOf("早餐","午餐","晚餐").mapNotNull { k ->
                last.fields[k]?.takeIf { it.isNotBlank() }?.let { "$k $it" }
            }.joinToString("，")))
        } else missing.add("饮食")
        val events=data.events.filter { it.first in range.start..range.end }
        if(events.isNotEmpty()) {
            lines.add("工作、项目和随记共 ${events.size} 条。最近一条是「${events.last().second.body.take(38)}」。")
            events.takeLast(3).forEach { (_,e) -> details.add(e.proof(e.title,e.body)) }
        } else missing.add("工作与随记")
        CategoryRecall.summary(data.rows, range, details)?.let { lines.add(it) }
        val intro=if(since) "从最早的训练记录 ${range.start} 算起，" else ""
        val text=if(lines.isEmpty()) "这段时间没有可汇总的明确记录。可以先记一项今天的实际情况。" else {
            val tip=data.relevantHint().ifBlank { advice.firstOrNull() ?: "下次继续用相同单位记录，方便跨期比较。" }
            intro+lines.joinToString("\n")+(if(missing.isEmpty()) "" else "\n缺少明确记录的项目有"+missing.joinToString("、")+"。")+"\n建议"+tip
        }
        return Finding(text,"阶段总结 · $range",details)
    }

    fun portrait(data:InsightData,key:String=""):Finding {
        val facts=data.facts.filterKeys { key.isEmpty() || it==key }
        val proofs=facts.map { (title,pair) -> pair.second.proof("已记录 · $title",pair.first) }.toMutableList()
        val lines=facts.map { (name,p) -> "$name · ${p.first.take(60)}" }.toMutableList()
        if(key.isEmpty() || key=="生活习惯") {
            val range=Dates(data.today.minusDays(29),data.today)
            val observed=mutableListOf<String>()
            val train=data.training(range)
            if(train.isNotEmpty()) {
                observed.add("有 ${train.size} 天训练记录")
                val e=train.last().second
                proofs.add(e.proof("观察依据 · 训练",e.fields["训练内容"].orEmpty()))
            }
            val common=data.lifts.filter { it.day>=range.start }.distinctBy { it.name to it.day }
                .groupBy { it.name }.maxByOrNull { it.value.size }
            if(common!=null && common.value.size>=2) {
                observed.add("${common.key}记了 ${common.value.size} 天")
                val lift=common.value.last()
                proofs.add(lift.source.proof("观察依据 · 动作",lift.summary))
            }
            for(m in listOf(Metric.Sleep,Metric.Weight,Metric.Waist,Metric.Smoke,Metric.Water)) {
                val p=data.points(m,range)
                if(p.isEmpty()) continue
                val v=p.last()
                observed.add(if(m==Metric.Sleep || m==Metric.Smoke || m==Metric.Water)
                    "${m.label}在 ${p.size} 天记录中平均 ${p.map { it.value }.mean().fmt()}${m.unit}"
                    else "${v.day} ${m.label} ${v.value.fmt()}${m.unit}")
                proofs.add(v.proof())
            }
            if(observed.isNotEmpty()) lines.add("近30天观察，"+observed.joinToString("，")+"。")
            if(key.isEmpty()) {
                val history=mutableListOf<String>()
                for(m in listOf(Metric.Weight,Metric.Waist)) {
                    val first=data.earliest(m) ?: continue
                    val last=data.prior(m,data.today.plusDays(1)) ?: continue
                    if(ChronoUnit.DAYS.between(first.day,last.day)<30) continue
                    history.add("${first.day} 至 ${last.day}，${m.label}${delta(last.value-first.value,m.unit)}")
                    proofs.add(first.proof())
                    proofs.add(last.proof())
                }
                val firstDay=data.trained.firstOrNull()?.first
                if(firstDay!=null && firstDay<range.start) {
                    val days=data.training(Dates(firstDay,data.today))
                    history.add("从 $firstDay 起累计记下 ${days.size} 个训练日")
                    val e=days.first().second
                    proofs.add(e.proof("最早训练",e.fields["训练内容"].orEmpty()))
                }
                if(history.isNotEmpty()) lines.add("长期变化，"+history.joinToString("。")+"。")
            }
        }
        return Finding(lines.joinToString("\n").ifEmpty { "没有找到明确资料。可说「个人画像，偏好，喜欢简短回答」。" },
            "个人画像 · 个人档案和有效记录",proofs)
    }

    fun feedback(record:VoiceRecord,settings:Settings):String {
        if(!settings.localMemory || settings.feedbackMode==FeedbackMode.Brief) return ""
        return runCatching {
            val day=java.time.Instant.ofEpochMilli(record.timestamp).atZone(Recall.zone).toLocalDate()
            val note=InsightParser.note(record.content,day) ?: return ""
            feedback(note,InsightData(LocalMemory.entries,day),settings.feedbackMode,record.id)
        }.getOrDefault("")
    }

    fun feedback(note:ParsedNote,data:InsightData,mode:FeedbackMode,id:String=""):String {
        if(mode==FeedbackMode.Brief) return ""
        val detailed=mode==FeedbackMode.Detailed
        val lines=mutableListOf<String>()
        val day=note.day
        val metric=note.values.keys.firstOrNull()
        val advice=data.relevantHint()
        when {
            note.fact!=null -> return "同步后可在个人画像中查看。"
            metric!=null -> {
                val v=note.values.getValue(metric)
                val prior=data.prior(metric,day)
                val same=data.points(metric,Dates(day,day)).singleOrNull()
                if(same!=null && same.value.compareTo(v)!=0 && (id.isBlank() || same.source.clientId!=id))
                    return "当天还有不同的数值，请核对后再比较。"
                if(metric==Metric.Sleep && Metric.Bed in note.values) lines.add("入睡到起床相隔 ${v.fmt()} 小时。")
                if(prior!=null && (prior.value.compareTo(v)!=0 || detailed)) {
                    val time=if(prior.day==day.minusDays(1)) "前一天" else prior.day.toString()
                    lines.add("${metric.label}比$time"+delta(v-prior.value,metric.unit)+"。")
                }
                val previous=data.points(metric,data.weekly(day.minusDays(7)))
                val recent=data.points(metric,data.weekly(day)).filter { it.day!=day }.map { it.value }+v
                if(recent.size>=3 && previous.size>=3 && (detailed || lines.isEmpty())) {
                    val diff=recent.mean()-previous.map { it.value }.mean()
                    if(detailed || diff.fmt()!="0") lines.add("近7天有 ${recent.size} 天数据，均值比前7天的 ${previous.size} 天"+delta(diff,metric.unit)+"。")
                } else if(detailed) lines.add("近7天有 ${recent.size} 天记录，均值 ${recent.mean().fmt()}${metric.unit}。")
            }
            note.training.isNotBlank() -> {
                val e=Entry(id,"daily",day.toString(),"","",note.training,emptyMap(),1,false,0)
                val lifts=InsightParser.lifts(note.training,day,e)
                if(lifts.isEmpty()) return if(detailed) "没有可比较的分组数据。" else ""
                lines.add("本次共 ${lifts.sumOf { it.sets }} 组。")
                for(lift in lifts) {
                    val previous=data.lifts.lastOrNull { it.day<day && it.name==lift.name } ?: continue
                    val diff=lift.compare(previous) ?: continue
                    if(diff==0 && !detailed) continue
                    lines.add("${lift.name}同重量同组数，总次数比上次"+delta(diff.toBigDecimal(),"次")+"。")
                    if(!detailed || lines.size>=4) break
                }
            }
            note.meal.isNotEmpty() && detailed -> {
                val days=data.meals.map { it.first }.filter { it in day.minusDays(6)..day }.toSet()+day
                lines.add("近7天有 ${days.size} 天饮食记录。")
            }
        }
        if(detailed && lines.isNotEmpty() && advice.isNotBlank()) {
            val related=when(metric) {
                Metric.Weight,Metric.Waist -> "腰围" in advice
                Metric.Sleep,Metric.Bed -> "起床" in advice
                Metric.Water -> "饮水" in advice
                Metric.Smoke -> "抽烟" in advice
                null -> note.training.isNotBlank() && "动作" in advice
            }
            if(related) lines.add(advice)
        }
        return lines.joinToString("")
    }
}
