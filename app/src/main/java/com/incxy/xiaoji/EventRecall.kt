package com.incxy.xiaoji

import java.time.Instant
import java.time.format.DateTimeFormatter

/** Read the current projection and the phone's writes together. Corrections supersede the original ASR. */
internal object EventRecall {
    private val clock = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(Recall.zone)
    fun time(ts:Long) = clock.format(Instant.ofEpochMilli(ts))

    fun merge(rows:List<Entry>, book:Notebook, changed:Set<String>, removed:Set<String>):List<Entry> {
        val local = book.entries.filter { it.id in book.pendingIds || it.id in changed }
            .associateBy { it.id }.toMutableMap()
        if (local.isEmpty() && removed.isEmpty()) return rows
        return buildList {
            for (row in rows) {
                if (row.kind != "voice") { add(row); continue }
                val id = row.clientId.ifBlank { row.id }
                if (id in removed) continue
                val note = local[id]
                if (note == null || row.version >= note.version) {
                    local.remove(id)
                    add(row)
                }
            }
            for (note in local.values) {
                add(Entry(note.serverId.ifBlank { note.id }, "voice", time(note.timestamp).take(10),
                    note.type, "小记", note.content, emptyMap(), note.version, false, 0,
                    note.id, note.timestamp, note.raw, note.id in book.pendingIds))
            }
        }
    }

    private val whenAsked = Regex("什么时候|啥时候|几点(?:钟)?|哪一天|哪天|几时|多久前|多长时间前")
    private val recent = Regex("刚才|刚刚|方才|上句话|上一句")
    private val askLast = Regex("(?:那|所以)?(?:我|你|还|记得|帮我|让你|刚刚|刚才|上次|上一条|上一句|上句话|之前|最后一次|刚|的|是|都|给你|跟你|对你|有没有|在|那条|笔记|记录|说|问|回答|记|做|干|嘛|聊|提到|保存|过|了|下|什么|啥|内容|事情|事|吗|呢|啊|呀|来着)++")
    private val timeOnly = Regex("(?:那|是|我|你|在|刚才|刚刚|说|记|记录|的|了|呢|啊|呀|来着|那条|这条|那次|这次|具体|时间|多少|钟|几分|时候)*")
    private val fillers = Regex("^(?:那|请问|你还记得|你知道|告诉我|帮我查一下|上一次|上次|最近一次|最近|最后一次|之前|以前|刚刚|刚才|我|有没有|是否|是不是|是|在|记录了|说过|说的|提到过|记过|记了|关于)+")
    private val endings = Regex("(?:是|来着|过吗|了吗|的吗|没有|了没|的|了|吗|呢|呀|啊|过|的时候|的时间|的记录)+$")
    private val mentioned = Regex("我(?:之前|以前|刚才|上次|刚刚)?(?:有没有|有没|是否|是不是|说过|提到过|记过)|你还记得我|我.+(?:过吗|了没|了吗)$")
    private val dateWords = Regex("今天|昨天|前天|上周|上个月|这个月|本周|这周|最近[一二两三四五六七八九十0-9]+个?[天周月]|(?:[0-9]{4}年)?[0-9]{1,2}月(?:[0-9]{1,2}[号日])?")
    private val command = Regex("^(?:请)?(?:帮我|给我)?(?:记录一下|记一下|记录|记下|记一记|存一下|备忘|补记)")
    fun explicit(input:String):Boolean {
        val q=Recall.clean(input)
        if (Regex("^(?:你|我)?(?:还记得|我上次|我之前|我让你|刚才我让你|我刚才让你)").containsMatchIn(q)) return false
        if (Regex("^(?:记录|记下)(?:了|的|过|里|中|有|是|什么|几|多少|在哪|时间|内容)").containsMatchIn(q)) return false
        return command.containsMatchIn(q) || Regex("^帮我记(?!得)").containsMatchIn(q)
    }
    fun asksLast(q:String) = askLast.matches(q) && ("什么" in q || "啥" in q || "干嘛" in q || "上一条" in q) &&
        (recent.containsMatchIn(q) || "上次" in q || "记得" in q || "最后一次" in q)

    fun plan(q:String, date:Dates?, previous:Lookup?):Lookup? {
        val timed = whenAsked.containsMatchIn(q)
        val short = timed && timeOnly.matches(q.replace(whenAsked,""))
        val before = q in setOf("那上一次呢","再上一次呢","那上次呢","再上一条","上一条呢","之前那次呢","那之前呢")
        val prior = previous?.takeIf { it.topic=="event" }
        if (before && prior!=null) return prior.copy(offset=prior.offset+1,focus="",recent=false)
        if (short && prior!=null) return prior
        if (short && previous!=null && previous.topic!="voice") return null
        if (short && (previous!=null || recent.containsMatchIn(q) || "记" in q || "说" in q))
            return Lookup("event",previous?.dates,recent=previous==null)
        if (prior?.focus?.isNotEmpty()==true && Regex("(?:那)?我(?:现在|刚才|刚刚)?在(?:做什么|干什么|干嘛|做啥)(?:呢|啊)?").matches(q)) return prior
        if (asksLast(q)) return if (recent.containsMatchIn(q) && !prior?.focus.isNullOrEmpty()) prior
            else Lookup("event",date,recent=recent.containsMatchIn(q))
        if (timed && prior!=null && q in setOf("具体几点","时间呢","是什么时候的")) return prior
        val personal = "我" in q || date!=null || "上次" in q || "记录" in q || prior!=null
        if (!personal || Regex("明天|后天|天气|建议|应该|适合|可以|能不能|为什么|提醒我|计划怎么").containsMatchIn(q)) return null
        if (!timed && !mentioned.containsMatchIn(q) && !Regex("上一次|上次.+时间|最后一次").containsMatchIn(q)) return null
        if (date==null && Dates.specified(q)) return Lookup("clarify")
        val term = q.replace(dateWords,"").replace(whenAsked,"").replace(fillers,"").replace(endings,"")
        if (term.length !in 2..48 || Regex("什么|多少|怎么|哪[里儿]|几天|几次|变化|是谁|名字").containsMatchIn(term)) return null
        return Lookup("event",date,term,recent=recent.containsMatchIn(q))
    }

    private fun normalize(s:String) = Recall.clean(s).replace(command,"").replace(Regex("[了着过的]"),"")
    fun matches(text:String, term:String):Boolean {
        val key = normalize(term)
        return key.length>=2 && key in normalize(text)
    }
    private val speculative = Regex("打算|计划|准备|明天|要去|想要|没有|还没|不再|以后|下次|提醒我|不要|不想|没|将要")
    fun answer(plan:Lookup, rows:List<Entry>, now:Long):Finding {
        val term=plan.keyword
        val hits=rows.asSequence().filter { r ->
            r.kind=="voice" && !r.reference && (plan.focus.isEmpty() || plan.focus==r.clientId || plan.focus==r.id) &&
                (plan.dates==null || plan.dates.includes(r.day)) && (!plan.recent || now-r.timestamp in 0..300_000) }
            .mapNotNull { row ->
                val text = when {
                    term.isBlank() || matches(row.body,term) -> row.body
                    row.version<=1 && matches(row.raw,term) -> row.raw
                    else -> return@mapNotNull null
                }
                row to text
            }.sortedWith(compareByDescending<Pair<Entry,String>> { it.first.day }
                .thenByDescending { it.first.timestamp }.thenByDescending { it.first.seq }).toList()
        val source = listOf("本机笔记",term,plan.dates?.toString().orEmpty(),if(plan.recent) "最近 5 分钟" else "")
            .filter { it.isNotEmpty() }.joinToString(" · ")
        val confirmed=hits.filterNot { speculative.containsMatchIn(it.second) }
        val ranked=if (term.isBlank() || confirmed.isEmpty()) hits else confirmed
        val items=ranked.drop(plan.offset).take(5).map { (row,body) ->
            val label=if (row.timestamp>0) time(row.timestamp) else row.day.ifBlank { "时间未知" }
            val start=if(term.isBlank()) 0 else (body.indexOf(term)-30).coerceAtLeast(0)
            Evidence(label+(if(row.pending) " · 待同步" else ""),body.drop(start).take(170),
                row.id.take(8)+if(row.pending) " · 仅在手机" else " · v"+row.version)
        }
        val first=items.firstOrNull() ?: return Finding(when {
            plan.offset>0 -> "没有查到更早的相关记录。"
            plan.focus.isNotEmpty() -> "刚才那条记录已经不在当前笔记里了。"
            plan.recent -> "最近五分钟没查到这条笔记。"
            else -> "没有查到相关笔记，无法确认。"
        },source)
        val quote=first.text.replaceFirst(Regex("^(?:帮我)?(?:记一下|记录一下|记录|记下|存一下)[，,。：: ]*"),"")
            .take(98).trimEnd('。','，','！')
        val caution=if (term.isNotBlank() && confirmed.isEmpty()) "只能确认你提过这件事。" else ""
        return Finding("${caution}${first.label} 记下的是「$quote」。",source,items)
    }
}
