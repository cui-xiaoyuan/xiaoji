package com.incxy.xiaoji

import java.time.LocalDate
import java.time.ZoneId
import java.math.BigDecimal

internal data class Dates(val start: LocalDate, val end: LocalDate) {
    fun includes(day: String) = day in start.toString()..end.toString()
    override fun toString() = if (start==end) "$start" else "$start 至 $end"
    companion object {
        private val period = Regex("最近|过去|近[0-9一二三四五六七八九十]|上上周|上个星期|上星期|上周|这周|本周|本星期|上个月|上月|本月|这个月|今年|去年|今天|昨天|前天|[0-9]+月")
        fun specified(q: String) = period.containsMatchIn(q)
        fun parse(q: String, now: LocalDate): Dates? {
            val monday=now.minusDays(now.dayOfWeek.value-1L)
            val first=now.withDayOfMonth(1)
            val rolling=Regex("(?:最近|过去|近)([0-9]{1,3}|一个|一|两|二|三|四|五|六|七|八|九|十|半)个?(天|周|星期|月|年)").find(q)
            if (rolling!=null) {
                val raw=rolling.groupValues[1]
                val n=raw.toLongOrNull() ?: when(raw) {
                    "一个" -> 1L
                    "两" -> 2L
                    "半" -> 0L
                    else -> "零一二三四五六七八九十".indexOf(raw).toLong()
                }
                val unit=rolling.groupValues[2]
                if (raw=="半") return when(unit) {
                    "年" -> Dates(now.minusMonths(6).plusDays(1),now)
                    "月" -> Dates(now.minusDays(14),now)
                    else -> null
                }
                if (n<=0) return null
                return Dates(when(unit) {
                    "天" -> now.minusDays(n)
                    "周","星期" -> now.minusWeeks(n)
                    "月" -> now.minusMonths(n)
                    else -> now.minusYears(n)
                }.plusDays(1),now)
            }
            val explicit=Regex("(?:(\\d{4})年)?(\\d{1,2})月(?:(\\d{1,2})[日号])?").find(q)
            if (explicit!=null) return runCatching {
                val m=LocalDate.of(explicit.groupValues[1].toIntOrNull() ?: now.year, explicit.groupValues[2].toInt(),1)
                val day=explicit.groupValues[3].toIntOrNull()
                if (day==null) Dates(m,m.plusMonths(1).minusDays(1))
                else m.withDayOfMonth(day).let { Dates(it,it) }
            }.getOrNull()
            return when {
                "前天" in q -> now.minusDays(2).let { Dates(it,it) }
                "昨天" in q -> now.minusDays(1).let { Dates(it,it) }
                "今天" in q -> Dates(now,now)
                "上上周" in q -> Dates(monday.minusWeeks(2),monday.minusDays(8))
                Regex("上周|上个?星期").containsMatchIn(q) -> Dates(monday.minusWeeks(1),monday.minusDays(1))
                Regex("本周|这周|本星期").containsMatchIn(q) -> Dates(monday,now)
                Regex("上个?月").containsMatchIn(q) -> Dates(first.minusMonths(1),first.minusDays(1))
                Regex("这个月|本月").containsMatchIn(q) -> Dates(first,now)
                "去年" in q -> Dates(now.withDayOfYear(1).minusYears(1),now.withDayOfYear(1).minusDays(1))
                "今年" in q -> Dates(now.withDayOfYear(1),now)
                "最近" in q -> Dates(now.minusDays(29),now)
                else -> null
            }
        }
    }
}

internal data class Lookup(val topic: String,val dates: Dates? = null,val keyword: String = "",val count: Boolean = false,
                           val focus:String="", val recent:Boolean=false, val offset:Int=0)
internal data class Evidence(val label: String,val text: String,val ref: String)
internal data class Finding(val answer: String,val source: String,val items: List<Evidence> = emptyList()) {
    fun explain(): String = if (source.isEmpty()) "上一条回答没有可以核实的记忆来源。"
        else "依据是$source。" + items.take(2).joinToString("，") { it.label }.let { if (it.isEmpty()) "" else "可以查到$it。" }
}
internal object Recall {
    val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    fun clean(s:String) = s.filter { it.isLetterOrDigit() }.lowercase()
    private val end = setOf("好了","好啦","没事了","不用了","退下吧","结束对话","就这样","再见","别说了","先别说了","停止","好的","谢谢","不聊了")
    fun stop(q:String) = clean(q) in end
    fun source(q:String) = Regex("你?怎么知道的?|你从哪[里儿]知道的|依据是什么|来源是什么|有什么依据|哪里看到的|我什么时候说的|哪天记的|查看来源|出处|哪条记录|你是怎么知道的").matches(clean(q))
    private val question = Regex("啥时候|几点|我多高|介绍我|你了解我|我上次|我以前|我之前有没有|吗|什么|[哪谁几怎]|多少|多久|如何|有没|记得|知道|查查|查一下|帮我查|回顾|告诉我|总结|统计|变化|情况|是不是|说说|呢$|了没|看一下|看看|对我了解|介绍一下|[？?]")
    fun asks(q:String) = question.containsMatchIn(q)
    private val profiles=linkedMapOf("家乡" to "家乡","老家" to "家乡","哪里人" to "家乡","哪儿人" to "家乡",
        "职业" to "职业","做什么工作" to "职业","干什么工作" to "职业","兴趣" to "兴趣爱好","爱好" to "兴趣爱好",
        "学历" to "学历","身高" to "身高","我多高" to "身高","时区" to "时区","姓名" to "姓名")
    private val location=Regex("(?:我把|我的|我上次把|之前的)?(.{2,14}?)(?:放在?哪[里儿]?|在哪[里儿]?|放到哪[里儿]?|放哪去了)(?:了|呢|啊)?$")
    private val counters=Regex("多少条|几条|总数|一共记")
    private val training=Regex("健身|锻炼|训练|练了|练过|运动了|练几天")
    fun plan(input:String, previous:Lookup?=null, now:LocalDate=LocalDate.now(zone), typed:Boolean=false):Lookup? {
        val q=clean(input)
        if (q.isEmpty()) return null
        val date=Dates.parse(q,now)
        val whenOnly=q.replace(Regex("^(那么|再看|换成|那就|那)|呢$"),"")
        if (previous!=null && date!=null && Regex("^(?:最近|过去|近)?(?:[上这本前昨今去个一二两三四五六七八九十半0-9]+)(?:年|个月|月|周|星期|天|月[0-9]+[日号])$").matches(whenOnly))
            return previous.copy(dates=date,focus=if(previous.topic=="category" || previous.topic=="insight" && previous.keyword=="lift") previous.focus else "",recent=false,offset=0)
        val search=Regex("^(?:帮我|给我)?(?:搜一下记忆|搜索记忆|查一下记忆|查记忆|找一下记录|搜索记录|查一下记录)").find(q)
        if (search!=null) {
            val term=q.removePrefix(search.value).removePrefix("关于").removeSuffix("的记录")
            return if (term.length>=2) Lookup("all",keyword=term) else Lookup("clarify")
        }
        CategoryRecall.plan(q,date,previous,typed)?.let { return it }
        Insights.plan(q,date,previous,now,typed)?.let { return it }
        EventRecall.plan(q,date,previous)?.let { return it }
        val ask=typed || asks(input) || previous!=null && (q.startsWith("那") || date!=null)
        if (!ask) return null
        val profile=profiles.entries.firstOrNull { it.key in q }?.value
        val personal=typed || "我" in q || previous!=null || date!=null || "记录" in q || "档案" in q
        if (WakeDialogue.asksOwner(input)) return Lookup("profile",keyword="姓名")
        if (personal && profile!=null) return Lookup("profile",keyword=profile)
        if (Regex("你对我了解|个人档案|介绍一下我|关于我你知道|你了解我|你知道我什么|个人资料").containsMatchIn(q))
            return Lookup("profile")
        val topic=when {
            personal && "腰围" in q -> "waist"
            personal && "体重" in q -> "weight"
            personal && training.containsMatchIn(q) && !q.contains("计划") -> "training"
            "训练计划" in q || "健身计划" in q -> "fitness"
            personal && Regex("项目|开发了|网站想法").containsMatchIn(q) -> "project"
            personal && "工作" in q -> "work"
            personal && Regex("随记|灵感|想法").containsMatchIn(q) -> "notes"
            personal && Regex("早餐|午餐|晚餐|吃了|每日记录").containsMatchIn(q) -> "daily"
            Regex("语音记录|记了几|记了什么|记了多少|记过什么|上次说|上次记").containsMatchIn(q) -> "voice"
            else -> ""
        }
        if (topic.isNotEmpty()) {
            if (date==null && Dates.specified(q)) return Lookup("clarify")
            val dates=date ?: previous?.dates?.takeIf { q.startsWith("那") || "呢" in q }
            val keyword=when {
                topic=="daily" -> listOf("早餐","午餐","晚餐").firstOrNull { it in q }.orEmpty()
                topic=="project" && "网站" in q -> "网站"
                else -> ""
            }
            return Lookup(topic,dates,keyword,counters.containsMatchIn(q))
        }
        val item=location.matchEntire(q)?.groupValues?.get(1)
        if (item!=null && ("我" in q || Regex("钥匙|眼镜|遥控|证件|钱包|耳机|充电|抽屉").containsMatchIn(item)))
            return Lookup("all",date,item)
        val explicit=Regex("^(?:我以前有没有提到过|我之前有没有提到过|你还记得|我以前提过|我之前说过)").find(q)
        if (explicit!=null || typed) return Lookup("all",date,q.removePrefix(explicit?.value.orEmpty()).removeSuffix("吗"))
        return null
    }
    private val labels=mapOf("voice" to "语音记录","daily" to "每日记录","project" to "项目","work" to "工作",
        "profile" to "个人档案","fitness" to "训练资料","notes" to "随记")
    private fun Entry.evidence(text:String=body, name:String=labels[kind] ?: kind) = Evidence(
        listOf(if (timestamp>0) EventRecall.time(timestamp) else day,if (pending) "待同步" else name,if (reference) "参考" else if(kind in setOf("project","work")) title.take(16) else "")
            .filter(String::isNotBlank).joinToString(" · "),text.take(170),id.take(8)+" · v"+version)
    private val skip=Regex("计划|准备|打算|明天|未练|没练|不练|未训练|没有训练|没训练|取消|未完成|没有完成|休息日|建议|目标|模板|暂停|未运动|没做|没完成|拟练")
    private val done=Regex("已完成|完成了|已训练|练了|打卡|[0-9一二三四五六七八九十两]+\\s*(组|次|分钟|公里|千米)|[×xX*]\\s*\\d+")
    fun answer(query:Lookup,rows:List<Entry>):Finding {
        if (query.topic=="insight" || query.topic=="portrait") return Insights.answer(query,rows)
        if (query.topic=="category") return CategoryRecall.answer(query,rows)
        if (query.topic=="event") return EventRecall.answer(query,rows,System.currentTimeMillis())
        val (topic,dates,key,count)=query
        if (topic=="clarify") return Finding("请再说一次要查的日期或关键词。","")
        val selected=rows.filter { dates==null || dates.includes(it.day) }
            .sortedWith(compareByDescending<Entry>{it.day}.thenByDescending{it.timestamp}.thenByDescending{it.seq})
        val range=dates?.toString() ?: "全部日期"
        if (topic=="profile") {
            val titles=if (key.isEmpty()) listOf("姓名","职业","兴趣爱好","家乡") else listOf(key)
            val items=titles.mapNotNull { t ->
                val r=selected.singleOrNull { !it.reference && it.kind=="profile" && it.section=="一、基本信息" &&
                    it.title==t && it.fields["项目"]==t } ?: return@mapNotNull null
                val v=r.fields["内容"]?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                r.evidence(v,t)
            }
            return Finding(if (items.isEmpty()) "档案里没有找到明确的资料。" else
                items.joinToString("，",postfix="。") { it.label+"是"+it.text.take(50) },"个人档案 · 基本信息",items)
        }
        if (topic in listOf("training","weight","waist")) {
            val days=selected.filter { it.kind=="daily" && !it.reference && it.day.isNotBlank() }.groupBy { it.day }
            val source="每日记录 · $range"
            if (topic=="training") {
                var unclear=0
                val valid=days.mapNotNull { (_,entries) ->
                    val texts=entries.mapNotNull { e -> e.fields["训练内容"]?.trim()?.takeIf { it.isNotEmpty() }?.let { e to it } }
                    val hit=texts.firstOrNull { !skip.containsMatchIn(it.second) && done.containsMatchIn(it.second) }
                    if (hit==null && texts.any { !Regex("(无|休息|未训练|没练|没有训练|休息日|[-—/])。?").matches(it.second) }) unclear++
                    hit?.first?.evidence(hit.second,"训练")
                }
                val note=if(unclear>0) "另有 "+unclear+" 天无法确认，未计入。" else ""
                return Finding("有明确训练记录的共 "+valid.size+" 天。"+note,source,valid.take(5))
            }
            val weight=topic=="weight"
            val field=if(weight) "体重（kg）" else "腰围（cm）"
            val unit=if(weight) "公斤" else "厘米"
            val name=if(weight) "体重" else "腰围"
            val re=Regex("(\\d{1,4}(?:\\.\\d{1,8})?)\\s*"+(if(weight) "(?:kg|公斤)?" else "(?:cm|厘米)?"),RegexOption.IGNORE_CASE)
            var skipped=0
            val valid=days.mapNotNull { (_,entries) ->
                val lines=entries.filter { !it.fields[field].isNullOrBlank() }
                val e=lines.singleOrNull()
                val raw=e?.fields?.get(field)?.trim().orEmpty()
                val value=re.matchEntire(raw)?.groupValues?.get(1)?.toBigDecimalOrNull()
                if (e==null || value==null || value<=BigDecimal.ZERO ||
                    weight && Regex("晚间称|睡前称|晚称|饭后称|餐后称|晚重").containsMatchIn(e.fields["备注"].orEmpty())) {
                    if (lines.isNotEmpty()) skipped++
                    null
                } else value to e.evidence(raw,field)
            }
            val note=if(skipped==0) "" else "另有 $skipped 天数据不明确，已略过。"
            if(valid.isEmpty()) return Finding("没有找到可比较的"+name+"数据。"+note,source)
            val last=valid.first().first
            val first=valid.last().first
            val diff=last-first
            val change=when(diff.signum()) { 0 -> "没有变化"; 1 -> "增加 $diff $unit"; else -> "减少 "+diff.abs()+" "+unit }
            val answer=if(valid.size==1 || dates==null) "最近一次$name 是 $last $unit。" else
                "有 "+valid.size+" 天记录，$name 从 $first $unit 到 $last $unit，$change。"
            return Finding(answer+note,source,listOf(valid.first().second,valid.last().second).distinct())
        }
        val hits=selected.filter { r ->
            (if(topic=="all") r.kind in labels.keys else r.kind==topic) &&
                (!r.reference || topic in listOf("notes","fitness") || topic=="all" && key.isNotBlank()) &&
                (if(key.isBlank()) true else if(topic=="daily") !r.fields[key].isNullOrBlank()
                    else key in clean(r.body+" "+r.title+" "+r.section))
        }
        val source=(labels[topic] ?: "本地记忆")+" · "+range
        val items=hits.take(5).map { r ->
            val start=(r.body.indexOf(key,ignoreCase=true)-22).coerceAtLeast(0)
            r.evidence(if (topic=="daily" && key.isNotEmpty()) key+" "+r.fields[key] else r.body.drop(start))
        }
        val answer=when {
            hits.isEmpty() -> "没有找到符合条件的记录。"
            count -> "共找到 "+hits.size+" 条记录。"
            else -> (if (hits.size>1) "找到 "+hits.size+" 条，最近一条是" else "找到一条，")+
                items.first().label+"，"+items.first().text.take(86)
        }
        return Finding(answer,source,items)
    }
}
