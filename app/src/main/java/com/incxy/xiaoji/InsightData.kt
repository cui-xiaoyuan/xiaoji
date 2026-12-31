package com.incxy.xiaoji

import java.time.LocalDate
import java.math.BigDecimal
import java.math.RoundingMode

internal enum class Metric(val label:String, val unit:String, val field:String) {
    Weight("体重","公斤","体重（kg）"), Waist("腰围","厘米","腰围（cm）"),
    Sleep("睡眠","小时","睡眠时长"), Water("饮水","毫升","饮水量"), Smoke("吸烟","支","吸烟量"),
    Bed("入睡时间","分","入睡时间")
}
internal fun BigDecimal.fmt() = setScale(2,RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
internal fun List<BigDecimal>.mean() = reduce(BigDecimal::add).divide(size.toBigDecimal(),6,RoundingMode.HALF_UP)
internal fun delta(d:BigDecimal,unit:String) = when {
    d.fmt()=="0" -> "持平"
    d.signum()>0 -> "增加 ${d.fmt()} $unit"
    else -> "减少 ${d.abs().fmt()} $unit"
}
internal fun Entry.proof(label:String,detail:String) = Evidence(
    listOf(day,label,if(pending) "待同步" else "").filter(String::isNotBlank).joinToString(" · "),
    detail.take(160),id.take(8)+" · v"+version)
internal data class Point(val day:LocalDate,val metric:Metric,val value:BigDecimal,val source:Entry)
internal data class Lift(val day:LocalDate,val name:String,val sets:Int,val detail:String,
                         val load:String?,val reps:Int?,val source:Entry) {
    fun compare(prior:Lift):Int? {
        if (prior.name!=name || sets!=prior.sets || load==null || prior.load!=load ||
            reps==null || prior.reps==null || prior.day>=day) return null
        return reps-prior.reps
    }
    val summary get() = "$name${sets}组$detail"
}
internal data class ParsedNote(val day:LocalDate,val values:Map<Metric,BigDecimal> = emptyMap(),
                               val training:String="",val meal:String="",val fact:Pair<String,String>?=null)

internal object InsightParser {
    private const val n = "[0-9零〇一二两三四五六七八九十百千]+"
    private const val decimal = "(?:[0-9]+(?:\\.[0-9]{1,2})?|[零〇一二两三四五六七八九十百]+(?:点[零〇一二两三四五六七八九]{1,2})?)"
    private val prefix = Regex("^(?:请)?(?:帮我)?(?:记一下|记录一下|记录|记下|存一下|记一记|补记)[，,：: ]*")
    private val measure = Regex("(体重|称了|称重|腰围)(?:是|为|有)?($decimal)(公斤|千克|kg|斤|厘米|公分|cm)",RegexOption.IGNORE_CASE)
    private val duration = Regex("(?:昨晚|昨天晚上|昨夜|昨个晚上)?(?:睡眠时长|睡眠|睡了|睡)(?:是|为|共)?($decimal)(?:个)?小时(半|(?:$n)分钟?)?")
    private val fluid = Regex("(?:共|总共|一共|累计)?(?:喝水|喝了|喝水量|饮水量|饮水)(?:是|为|了)?($decimal|[一二两三四五六七八九]千)(毫升|升|ml|l)水?",RegexOption.IGNORE_CASE)
    private val smoke = Regex("(?:共|总共|一共|累计)?(?:抽烟|抽|吸烟|吸|吸烟量)(?:是|为|了)?($n)(?:支|根|只)(?:烟|香烟)?")
    private val night = Regex("(?:昨天晚上|昨晚|昨夜|昨天|今天|晚上|凌晨)?($n)(?:点(半|(?:$n)分?)?|[:：]([0-9]{2}))(?:才)?(?:睡觉|睡着|入睡|睡)(?:了|的)?(?:今天)?(?:早上|上午|早晨)?($n)(?:点(半|(?:$n)分?)?|[:：]([0-9]{2}))(?:起床|起来|醒来|醒)(?:了|的)?")
    private val fact = Regex("^(?:个人画像|个人档案)[，,：: ]*(?:我的)?(身体限制|训练条件|身体情况|生活习惯|个人偏好|偏好|目标|关注重点|兴趣爱好)[，,：: ]*(?:是|为)?(.{1,120})$")
    val plans = Regex("计划|准备|打算|明天|建议|目标|模板|取消|没练|不练|未练|未完成|没完成|未训练|没有训练|不做|没做|预计|想要|下次|应该|假如|如果")
    private val exercise = Regex("^([一-鿿a-zA-Z]{2,14}?)($n)组([（(].+[）)])?$")
    private val amount = Regex("([0-9]{1,3}(?:\\.[0-9]{1,2})?)(公斤|千克|kg|斤)([0-9]{1,4})(次|个)",RegexOption.IGNORE_CASE)
    private val confirmed = Regex("已完成|完成了|已训练|练了|打卡|$n(?:组|次|分钟|公里|千米)|[×xX*][0-9]+")
    private fun num(v:String) = if (v.endsWith("千") && v.length==2) Workout.digits(v.take(1)).toBigDecimalOrNull()?.times(1000.toBigDecimal())
        else Workout.digits(v).toBigDecimalOrNull()
    private fun minute(raw:String) = when(raw) {
        "" -> 0
        "半" -> 30
        else -> num(raw.removeSuffix("钟").removeSuffix("分"))?.toInt()?.takeIf { it in 0..59 }
    }
    private fun hours(minutes:Int) = minutes.toBigDecimal().divide(60.toBigDecimal(),6,RoundingMode.HALF_UP)
    fun note(input:String,logged:LocalDate):ParsedNote? {
        if(input.length>16000) return null
        val text=input.trim().replaceFirst(prefix,"").trimEnd('。','！','!',',','，')
        fact.matchEntire(text)?.let {
            val value=it.groupValues[2].trim()
            if(value.isBlank() || Regex("[?？]|吗$|什么|有哪些|^呢$|如何|怎么样|^是$|^为$").containsMatchIn(value)) return null
            return ParsedNote(logged,fact=it.groupValues[1].replace("个人偏好","偏好") to value)
        }
        val full=text.replace(Regex("[\\s，,]"),"").removePrefix("我")
        if(Regex("什么|多少|[吗呢？?]|怎么样|如何|有没有").containsMatchIn(full)) return null
        val s=full.replaceFirst(Regex("^(今天|昨天|前天)?(早上|早晨|今早|晨起)?(我的|我)?"),"")
            .replaceFirst(Regex("^(体重|腰围|训练内容|早餐|午餐|晚餐|吸烟量|饮水量|睡眠)[：:]"),"$1")
        val day=when {
            full.startsWith("昨天") -> logged.minusDays(1)
            full.startsWith("前天") -> logged.minusDays(2)
            else -> logged
        }
        if (s.startsWith("训练内容") && s.length>4 && !plans.containsMatchIn(s)) return ParsedNote(day,training=s.drop(4))
        if (plans.containsMatchIn(s)) return null
        val meal=listOf("早餐","午餐","晚餐","早饭","午饭","晚饭").firstOrNull { s.startsWith(it) && s.length>2 }
        if (meal!=null) return ParsedNote(day,meal=meal.replace('饭','餐'))
        if(s.length>100) return null
        measure.matchEntire(s)?.let {
            val (label,v,unit)=it.destructured
            val m=if(label=="腰围") Metric.Waist else Metric.Weight
            if((m==Metric.Waist)!=(unit.lowercase() in listOf("厘米","公分","cm"))) return null
            val value=(num(v) ?: return null).divide(if(unit=="斤") 2.toBigDecimal() else BigDecimal.ONE)
            if(value.signum()<=0 || value>=1000.toBigDecimal()) return null
            return ParsedNote(day,mapOf(m to value))
        }
        night.matchEntire(full)?.let {
            val (h1,m1,d1,h2,m2,d2)=it.destructured
            var a=num(h1)?.toInt()?.takeIf { h -> h in 0..23 } ?: return null
            val b=num(h2)?.toInt()?.takeIf { h -> h in 0..12 } ?: return null
            if(a in 7..11 && Regex("晚上|昨晚|昨夜").containsMatchIn(full)) a+=12
            if(a==12 && ("晚" in full || "凌晨" in full)) a=0
            if(a in 7..17) return null
            val start=a*60+(minute(m1.ifBlank { d1 }) ?: return null)
            val elapsed=(b*60+(minute(m2.ifBlank { d2 }) ?: return null)-start+1440)%1440
            if(elapsed !in 1..960) return null
            return ParsedNote(logged,mapOf(Metric.Sleep to hours(elapsed),Metric.Bed to (if(start<720) start+1440 else start).toBigDecimal()))
        }
        val sleepText=(if(full.startsWith("昨天晚上")) full else s).replace("个半小时","个小时半")
        duration.matchEntire(sleepText)?.let {
            val (h,m)=it.destructured
            val value=(num(h) ?: return null)+hours(minute(m) ?: return null)
            if(value.signum()<=0 || value>24.toBigDecimal()) return null
            return ParsedNote(if(full.startsWith("昨天晚上")) logged else day,mapOf(Metric.Sleep to value))
        }
        fluid.matchEntire(s)?.let {
            val value=(num(it.groupValues[1]) ?: return null) * if(it.groupValues[2].lowercase() in setOf("升","l")) 1000.toBigDecimal() else BigDecimal.ONE
            if(value.signum()>=0 && value<100000.toBigDecimal()) return ParsedNote(day,mapOf(Metric.Water to value))
        }
        smoke.matchEntire(s)?.let {
            val value=num(it.groupValues[1]) ?: return null
            if(value.signum()>=0 && value<1000.toBigDecimal()) return ParsedNote(day,mapOf(Metric.Smoke to value))
        }
        if(s in setOf("没抽烟","没有抽烟","一支烟也没抽")) return ParsedNote(day,mapOf(Metric.Smoke to BigDecimal.ZERO))
        return null
    }

    fun completed(text:String) = !plans.containsMatchIn(text) && confirmed.containsMatchIn(text.replace(" ",""))
    fun lifts(text:String,day:LocalDate,row:Entry):List<Lift> {
        if (!completed(text)) return emptyList()
        return text.split('；',';','\n').mapNotNull { part ->
            val clean=part.trim().removePrefix("已完成").removePrefix("完成了").removePrefix("练了")
            val (name,count,detail)=exercise.matchEntire(clean)?.destructured ?: return@mapNotNull null
            val sets=num(count)?.toInt()?.takeIf { it in 1..150 } ?: return@mapNotNull null
            val inner=detail.drop(1).dropLast(1)
            val parts=if(inner.startsWith("每组")) List(sets){inner.drop(2)} else inner.split("、")
            val amounts=parts.mapNotNull { amount.matchEntire(it) }
            val loads=amounts.map {
                val kg=it.groupValues[1].toBigDecimal()
                if (it.groupValues[2]=="斤") kg.divide(2.toBigDecimal()) else kg
            }.map { it.fmt() }.distinct()
            val load=if(amounts.size==sets && parts.size==sets) loads.singleOrNull() else null
            Lift(day,name,sets,detail,load,if(load==null) null else amounts.sumOf { it.groupValues[3].toInt() },row)
        }
    }
}

/** Derive fresh projections from the current mirror. Don't persist a second copy of personal information. */
internal class InsightData(input:List<Entry>,val today:LocalDate) {
    val rows=input.filterNot { it.reference || it.pending }
    private val dated=rows.mapNotNull { row ->
        val day=runCatching { LocalDate.parse(row.day) }.getOrNull() ?: return@mapNotNull null
        if(day>today) null else day to row
    }.sortedBy { it.first }
    val daily=dated.filter { it.second.kind=="daily" }
    val events=dated.filter { it.second.kind in setOf("work","project","notes") }
    private val notes=dated.mapNotNull { (day,e) ->
        if (e.kind=="voice") InsightParser.note(e.body,day)?.let { it to e } else null
    }
    companion object {
        val factKeys=setOf("姓名","职业","兴趣爱好","家乡","身高","身体限制","身体情况","训练条件","生活习惯","偏好","目标","关注重点")
    }
    private val orderedFacts=notes.filter { it.first.fact!=null }.sortedWith(
        compareBy<Pair<ParsedNote,Entry>> { it.first.day }.thenBy { it.second.timestamp }.thenBy { it.second.seq })
    val lastPortrait = orderedFacts.associate { requireNotNull(it.first.fact).first to it.second }
    val facts:Map<String,Pair<String,Entry>> = buildMap {
        rows.filter { it.kind=="profile" && it.title in factKeys && it.fields["项目"]==it.title }
            .groupBy { it.title }.forEach { (key,group) ->
                val e=group.singleOrNull() ?: return@forEach
                val value=e.fields["内容"]?.trim()?.takeIf { it.isNotEmpty() } ?: return@forEach
                put(key,value to e)
            }
        // A deliberate "个人画像" entry updates one card. Never infer a limitation from ordinary chat.
        orderedFacts.forEach { (note,e) ->
            note.fact?.let { (key,value) ->
                if(key=="兴趣爱好" && e.title=="兴趣爱好" && containsKey(key)) return@let
                if(value=="清除") remove(key) else put(key,value to e)
            }
        }
    }
    val meals=daily.filter { (_,row) -> listOf("早餐","午餐","晚餐").any { k ->
        row.fields[k]?.let { it.isNotBlank() && !InsightParser.plans.containsMatchIn(it) }==true
    } }
    val trained=daily.filter { InsightParser.completed(it.second.fields["训练内容"].orEmpty()) }
    val lifts=trained.flatMap { (day,e) -> InsightParser.lifts(e.fields["训练内容"].orEmpty(),day,e) }
    private val series:Map<Metric,List<Point>> = buildList<Point> {
        val late=Regex("晚间称|睡前称|晚称|饭后称|餐后称|晚重")
        for((day,row) in daily) {
            for(m in Metric.entries) {
                val raw=row.fields[m.field]?.trim()?.lowercase() ?: continue
                if(m==Metric.Weight && late.containsMatchIn(row.fields["备注"].orEmpty())) continue
                val unit=when(m) {
                    Metric.Weight -> "kg|公斤"
                    Metric.Waist -> "cm|厘米"
                    Metric.Sleep -> "小时|h"
                    Metric.Water -> "毫升|ml"
                    Metric.Smoke -> "支|根"
                    else -> continue
                }
                val v=Regex("([0-9]{1,5}(?:\\.[0-9]{1,8})?)\\s*(?:$unit)?").matchEntire(raw)
                    ?.groupValues?.get(1)?.toBigDecimalOrNull() ?: continue
                if(v.signum()==0 && m !in setOf(Metric.Smoke,Metric.Water) || m==Metric.Sleep && v>24.toBigDecimal()) continue
                add(Point(day,m,v,row))
            }
        }
        // Body measurements have authoritative first-of-day columns. Never also count the linked voice copy.
        for((note,e) in notes) for((m,v) in note.values)
            if(m!=Metric.Weight && m!=Metric.Waist) add(Point(note.day,m,v,e))
    }.groupBy { it.metric }.mapValues { (_,points) ->
        points.groupBy { it.day }.values.mapNotNull { group ->
            val formal=group.filter { it.source.kind=="daily" }
            formal.ifEmpty { group }.singleOrNull()
        }.sortedBy { it.day }
    }
    fun earliest(m:Metric) = series[m].orEmpty().firstOrNull()
    fun points(m:Metric,range:Dates) = series[m].orEmpty().filter { it.day in range.start..range.end }
    fun prior(m:Metric,day:LocalDate) = series[m].orEmpty().lastOrNull { it.day<day }
    fun training(range:Dates) = trained.filter { it.first in range.start..range.end }.distinctBy { it.first }
    fun weekly(end:LocalDate) = Dates(end.minusDays(6),end)
    fun relevantHint():String {
        val focus=listOf("关注重点","目标","偏好").mapNotNull { facts[it]?.first }.joinToString(" ")
        return when {
            Regex("睡眠|作息|早睡").containsMatchIn(focus) -> "下次一起记下入睡和起床时间，方便比较作息。"
            Regex("饮水|喝水").containsMatchIn(focus) -> "每天报一次全天饮水总量，避免把分次饮水当全天。"
            Regex("吸烟|抽烟|戒烟").containsMatchIn(focus) -> "没抽烟的日子也记零支，方便比较。"
            Regex("体重|腰围|减脂").containsMatchIn(focus) -> "下次在相近时段同时记录体重和腰围，方便对照。"
            "身体限制" in facts || "训练条件" in facts || "训练" in focus -> "沿用能完成的动作，记清每组重量和次数，方便同条件比较。"
            else -> ""
        }
    }
}
