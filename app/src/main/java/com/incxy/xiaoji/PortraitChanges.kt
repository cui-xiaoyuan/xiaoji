package com.incxy.xiaoji

import java.time.LocalDate
import java.util.UUID

internal data class PortraitSource(val id:String, val version:Int, val day:String, val text:String) {
    constructor(entry: Entry, text: String): this(entry.id,entry.version,entry.day,text)
    val stamp get() = "$id@$version"
}

internal data class PortraitChange(
    val key:String, val old:PortraitSource?, val value:String, val why:String,
    val sources:List<PortraitSource>, val conflict:Boolean, val manual:Boolean = false
) {
    // Only the opaque source/version fingerprint is persisted for dismissed suggestions.
    val token = UUID.nameUUIDFromBytes(
        listOf(key,value,old?.stamp,sources.map { it.stamp }).joinToString("|").toByteArray()).toString()
    fun content(input:String):String? {
        val next=input.trim()
        if (next.isEmpty() || next.length>120 || next=="清除" || next==old?.text ||
            !MemoryTags.canSend("$key $next") || '\n' in next || '\r' in next) return null
        val body="个人画像，$key，$next"
        return body.takeIf { InsightParser.note(body,LocalDate.of(2000,1,1))?.fact == (key to next) }
    }
}

/** No mutation or remote inference here. Inferred changes are never facts until accepted. */
internal object PortraitChanges {
    private data class Claim(val key:String,val value:String,val topic:String,val negative:Boolean=false,
        val explicit:Boolean=false,val routine:Boolean=false,val manual:Boolean=false)
    private data class Hit(val claim:Claim,val row:Entry,val quote:String)
    private val lead=Regex("^(?:请)?(?:帮我|给我)?(?:记录一下|记一下|记录|记下|存一下|记一记|补记)[，,：: ]*")
    private val skip=Regex("我想|我会|我要|明年|等到|下次|下次再|试着|这次|只是今天|就今天|可能|大概|好像|也许|不确定|记不清|估计|如果|假如|要是|希望|准备|打算|计划|明天|下周|下个月|想要|想买|试试|暂时|偶尔|有时|建议|听说|据说|朋友|同事|爸[爸妈]?|妈妈|家人|别人|孩子|他说|她说|举例|比如|假设|测试|原来|以前|过去|曾经|去年|最好|应该|考虑|能否|别记|不要记|不用记|不想|没说|并非|不是说")
    private val split=Regex("[，,；;。！!\n]+")
    private val prefix=Regex("^(?:(?:我|本人|现在|最近|目前|如今|已经|从今天开始|从今天起|从现在开始|从现在起|这段时间|一直|平时|通常|每天|都|开始|改成|改为))+")
    private val change=Regex("现在|如今|目前|已经|最近|一直|平时|每天|习惯|不再|从今天开始|从今天起|从现在开始|从现在起|改成|改为|换成|开始|改上|不喜欢.+了$")
    private val preference=Regex("^(不再喜欢|不喜欢|讨厌|不爱|喜欢|偏爱|更喜欢|爱吃|不吃|不再吃|不喝|不再喝)(.{1,28}?)了?$")
    private val goal=Regex("^(?:我的?|当前|现在|主要|阶段|健身|训练|新的?|目前|最近|这段时间)*的?(?:目标|关注重点)(?:已经|现在|目前)?(?:调整为|改成|改为|换成|是|为|变成|变为|：|:)(.{1,45})$")
    private val gear=Regex("哑铃|杠铃|弹力带|跑步机|划船机|健身车|综合训练器|多功能站|龙门架|健身凳|瑜伽垫|壶铃|训练器械")
    private val acquired=Regex("买了|买到|添了|新增|新买|有了|家里有|家里多了|换了|换成")
    private val removed=Regex("卖掉|卖了|送人|没有了|坏了|不用了|不再用|搬走|不能用")
    private val shift=Regex("^(?:工作时间|工作|固定|只|改|成|换|开始|是|上|为|轮|了){0,6}(白班|夜班|早班|晚班|倒班|轮班|长白班)了?$")
    private val exercise=Regex("^(?:能|可以|能做|可以做|能完成|可以完成|不能|不能做|无法|做不了|没法做|无法完成|不可以做)(.{2,12}?)了?$")
    private val negative=Regex("不再|不喜欢|不爱|讨厌|不吃|不喝|不能|无法|做不了|没有|不用|坏了|卖掉|卖了|没法|不可以")
    private val routine=Regex("^(?:今天|昨天|我|早上|晚上|早晨|早起|每天|习惯|都会|会|坚持)*(?:在)?(早饭后|晚饭后|午饭后|早餐后|午餐后|晚餐后|睡前|起床后)?(散步|跑步|读书|看书|拉伸|喝水|冥想|午睡|晨跑|走路)(?:了|[一二三四五六七八九十半0-9]+(?:分钟|小时|公里)|了[一二三四五六七八九十半0-9]+(?:分钟|小时|公里))?$")
    private val bedtime=Regex("^(?:我|昨晚|昨天|晚上|每天|通常|习惯|大约|一般)*(凌晨|晚上)?([一二三四五六七八九十两0-9]{1,3}点半?)(?:左右)?(?:就|才)?(?:睡|睡觉|入睡|睡着)了?$")
    private val subjectWords=Regex("^(?:吃|喝|看|用|做)")
    private val prep=Regex("^(?:我|现在|最近|已|已经|每天|平时|通常|开始|改成|改为|从现在起)+")

    private val breakfast=Regex("^(?:我|今天|昨天|早上|每天|通常|平时|习惯)*(?:早餐|早饭)(?:吃了|吃的是|吃|喝了|喝|是|：|:)(.{1,24})$")
    private val pastChange=Regex("^(?:我)?(?:以前|之前|原来)(喜欢|不喜欢)(.{1,20}?)[，,；; ]*(?:但|但是)?(?:我)?现在(不喜欢|喜欢)(?:了)?[。！!]?$")
    private fun claim(text:String):Claim? {
        if(text.length !in 2..120) return null
        val q=Recall.clean(text)
        if (q.startsWith("你") || q.startsWith("他") || q.startsWith("她")) return null
        val core=q.replaceFirst(prefix,"")
        val changed=change.containsMatchIn(q)
        goal.matchEntire(text)?.let {
            val key=if("关注重点" in text) "关注重点" else "目标"
            return Claim(key,it.groupValues[1].trim(),key,explicit=true)
        }
        preference.matchEntire(core)?.let {
            val (verb,obj)=it.destructured
            if (obj in setOf("这个","那个","它","他","她","这样","什么") || "但是" in obj ||
                Regex("了没|了吧|对吧|行不行|的话|会不会").containsMatchIn(obj)) return null
            val stem=obj.replaceFirst(subjectWords,"").ifEmpty { obj }
            val verbNow=verb.replace("不再","不")
            return Claim("偏好",verbNow+obj,stem,negative.containsMatchIn(verb),changed)
        }
        shift.matchEntire(core)?.let {
            return Claim("生活习惯","上"+it.groupValues[1],"班次",explicit=changed)
        }
        val item=gear.find(core)?.value
        if (item!=null && !Regex("给别人|送给|帮人|代买|没买|没有买|借了|退了|退货").containsMatchIn(core) &&
            (acquired.containsMatchIn(core) || removed.containsMatchIn(core))) {
            val lost=removed.containsMatchIn(core)
            return Claim("训练条件",if(lost) text.removePrefix("我") else "有$item",item,lost,true)
        }
        exercise.matchEntire(core)?.let {
            val movement=Workout.names.firstOrNull { name -> it.groupValues[1].endsWith(name) } ?: return null
            return Claim("身体限制",core,movement,negative.containsMatchIn(core),changed,manual=true)
        }
        breakfast.matchEntire(text)?.let {
            return Claim("生活习惯","早餐吃"+it.groupValues[1],"早餐",routine=true)
        }
        routine.matchEntire(core)?.let {
            val value=it.groupValues[1]+it.groupValues[2]
            return Claim("生活习惯",value,value,explicit=changed && Regex("每天|习惯|一直").containsMatchIn(q),routine=true)
        }
        bedtime.matchEntire(core)?.let {
            val hour=it.groupValues[2]
            val part=if ("凌晨" in q) "凌晨" else if ("晚" in q) "晚上" else ""
            return Claim("生活习惯",part+hour+"睡觉","就寝时间",explicit="每天" in q,routine=true)
        }
        return null
    }

    private fun usable(body:String) = MemoryTags.canSend(body) && !skip.containsMatchIn(body) &&
        !PersonalAssistant.question(body) && !PersonalAssistant.vetoed(body) &&
        !body.replaceFirst(lead,"").startsWith("个人")
    fun clearStatement(text:String):Boolean = usable(text) && claim(text.trim().trimEnd('。','！','!'))!=null

    private fun related(part:String,c:Claim):Boolean = when(c.topic) {
        "目标","关注重点" -> true
        "班次" -> Regex("早班|白班|晚班|夜班|轮班|倒班").containsMatchIn(part)
        "就寝时间" -> Regex("点.*睡|入睡时间").containsMatchIn(part)
        else -> c.topic in part
    }

    fun scan(rows:List<Entry>,today:LocalDate):List<PortraitChange> {
        val valid=rows.filter { it.kind in setOf("voice","profile","notes") && !it.pending && !it.reference &&
            it.version>0 && (it.day.isBlank() || it.day<=today.toString()) }
        val data=InsightData(valid.filter { it.kind=="profile" || it.kind=="voice" &&
            it.body.trim().replaceFirst(lead,"").startsWith("个人") },today)
        val ambiguous=valid.filter { it.kind=="profile" && it.title==it.fields["项目"] }
            .groupingBy { it.title }.eachCount().filterValues { it>1 }.keys
        val from=today.minusDays(89).toString()
        val hits=mutableListOf<Hit>()
        fun add(row:Entry,quote:String,c:Claim) {
            if (c.value.length !in 1..90 || c.value=="清除" || c.key in ambiguous) return
            val boundary=data.lastPortrait[c.key] ?: data.facts[c.key]?.second
            if (boundary!=null && (row.seq<=boundary.seq || row.day<boundary.day)) return
            hits.add(Hit(c,row,quote))
        }
        for(row in valid) {
            if (row.kind=="profile" || row.day<from || row.body.length>800) continue
            val body=row.body.trim().replaceFirst(lead,"")
            val transition=pastChange.matchEntire(body)
            if (transition!=null) {
                val (before,obj,after)=transition.destructured
                if (before!=after && usable(after+obj))
                    claim(after+obj)?.let { add(row,body,it.copy(explicit=true)) }
                continue
            }
            if (!usable(row.body)) continue
            for (part in body.split(split)) {
                val quote=part.trim()
                claim(quote)?.let { add(row,quote,it) }
            }
        }
        // Count the actual daily field, not a linked voice copy whose value may since have changed.
        val daily=rows.filter { it.kind=="daily" && !it.reference && !it.pending && it.version>0 &&
            it.day in from..today.toString() }.associateBy { it.day }
        hits.removeAll { it.claim.topic=="早餐" && it.row.day in daily }
        for (row in daily.values) {
            val value=row.fields["早餐"]?.trim() ?: continue
            if (value.length in 1..24 && usable("早餐"+value) && !Regex("没有|没吃|不吃|未吃|^无$|^[-—/]+$").containsMatchIn(value))
                add(row,value,Claim("生活习惯","早餐吃"+value.removePrefix("吃了"),"早餐",routine=true))
        }
        val changes=mutableListOf<PortraitChange>()
        for(group in hits.groupBy { it.claim.key to it.claim.topic }.values) {
            val ordered=group.sortedWith(compareByDescending<Hit>{it.row.day}.thenByDescending{it.row.timestamp}.thenByDescending{it.row.seq})
            val last=ordered.first()
            val c=last.claim
            val prior=data.facts[c.key]
            val old=prior?.first.orEmpty()
            if(old.isNotBlank() && !MemoryTags.canSend(c.key+old)) continue
            val parts=old.split('；',';','，',',').map(String::trim).filter(String::isNotBlank)
            val same=parts.filter { related(it,c) }
            if (same.any { Recall.clean(it).replaceFirst(prep,"").trimEnd('了')==Recall.clean(c.value).trimEnd('了') }) continue
            val opposite=same.any { negative.containsMatchIn(it)!=c.negative }
            val previous=if(same.isEmpty() && !c.routine) ordered.firstOrNull { earlier ->
                earlier.row.id!=last.row.id && (earlier.claim.negative!=c.negative ||
                    c.topic in setOf("目标","关注重点","班次") && earlier.claim.value!=c.value)
            } else null
            val conflict=opposite || previous!=null || same.isNotEmpty() && c.topic in setOf("目标","关注重点","班次","就寝时间","早餐")
            if (same.isNotEmpty() && !conflict && c.key in setOf("偏好","训练条件","身体限制")) continue
            if (c.manual && !conflict && !c.negative) continue
            val streak=ordered.takeWhile { it.claim.value==c.value }.distinctBy { it.row.day }
            if (!c.explicit && !(conflict && !c.routine) && streak.size < if(c.routine) 3 else 2) continue
            val next=when {
                c.manual -> old
                same.isEmpty() -> listOf(old,c.value).filter(String::isNotBlank).joinToString("；")
                else -> (parts.filterNot { it in same } + c.value).joinToString("；")
            }
            val why=when {
                c.manual -> "能力描述有变化，请亲自核对，原有限制仍然有效"
                previous!=null -> "两次记录的说法不同，请核对现在的情况"
                conflict -> "新说法与当前画像可能不一致"
                streak.size>1 -> "最近有 ${streak.size} 天提到同一件事"
                else -> "最近明确提到了变化"
            }
            changes.add(PortraitChange(c.key,prior?.let { PortraitSource(it.second,it.first) },next,why,
                (if (previous==null) streak.take(3) else listOf(last,previous)).map { PortraitSource(it.row,it.quote) },conflict,c.manual))
        }
        return changes.sortedWith(compareByDescending<PortraitChange>{it.conflict}
            .thenByDescending { it.sources.first().day }).distinctBy { it.token }
    }
}
