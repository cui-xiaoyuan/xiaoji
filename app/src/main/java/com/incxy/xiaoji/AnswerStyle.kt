package com.incxy.xiaoji

/** Use the full answer for explicit readback, corrections, and anything needing context. */
internal object AnswerStyle {
    private val detail=Regex("详细|展开|解释|具体|为什么|怎么|为啥|原因|分析|比较|对比|和.+比|分别|列出|全部|所有|步骤|总结|回顾|建议|安排|计划|推荐|注意|依据|来源|原文|复述|再说|说一遍|全文|朗读|还有|以及|并且|另外|顺便|讲讲|讲个|写一")
    private val simple=Regex("多长时间|几分钟|几分熟|多长|几条|几天|几次|几点|多久|多少|多重|哪天|在哪|放哪|谁|叫啥|什么时候|有没有|了吗|下雨吗|天气|气温|几度|星期几")
    private val caution=Regex("不能|但|如果|可能|建议|尚未|未核|未确认|确认不了|只查|暂时|无法|不确定|冲突|风险|注意|警告|危险|除非|不过|药|疼|痛|身体限制|过敏|就医|应当|安全")
    private val chatty=Regex("(?:如果你(?:还)?(?:想|需要|愿意)|需要我(?:再|继续|帮)|希望(?:这些|这能|对你)|还有什么(?:需要|想问)|如有其他问题)")
    private val clock=Regex("^(\\d{4}-\\d{2}-\\d{2}) (\\d{2}):(\\d{2}):\\d{2}$")
    private val duration=Regex("几点|啥时候|什么时候|哪天|哪一天")
    fun detailed(input:String) = detail.containsMatchIn(input) || input.count { it=='？' || it=='?' }>1
    // Separate impersonal how-to / quantity questions from requests about the user's past.
    private val practical=Regex("多久|多长时间|几分钟|多少分钟|多少时间|几小时|需要多长|多大火|几度合适|多大合适|几天能|用多少|要多少|需要多少|多少合适|能放多久|能用多久|用什么|怎么用|怎么做|怎么弄|怎么办理|怎么洗|怎么去掉|怎么处理|怎么保存|怎么换|怎么开|怎么调|如何使用|如何清洗|怎么选|怎么修|怎么安装|是什么意[思义]|有什么区别|有什么用|怎么算|等于多少|换算成|换算为")
    private val personal=Regex("上次|之前|已经|刚刚|过去|我.{0,5}多久没|多久没|昨天|前天|刚才|刚刚|那次|记录|档案|记忆|我记过|我说过|我吃过|我用了|我做了|习惯|我家|平时|我通常|我一般|我喜欢|适合我|记得|我定的|记了|我花了|对我|根据我|我的|我.{0,8}(?:过|了|做的|用的)|体重|腰围|睡眠|身体|病历|过敏|禁忌|锻炼|训练|健身|睡了|练了|最近|这周|上周|这个月")
    fun everyday(input:String):Boolean {
        val q=Recall.clean(input)
        return practical.containsMatchIn(q) && !personal.containsMatchIn(q) &&
            !Regex("联网|上网|查一下|搜一下|帮我查|天气|气温|实时|价格|多少钱|新闻|忘了|不知道|不清楚").containsMatchIn(q) &&
            !PersonalAssistant.vetoed(input) && SmartNote.command(input)==null
    }

    // Short substitutions belong to the active chat, never a completed personal note.
    private val refinement=Regex("^(?:那|那么|如果|要是|换成|改成|换作|改用|我是说|那如果|那换成|那改成)(?:.{1,16}呢|.{1,10}的话|.{1,10}可以吗|.{1,10}行吗|.{1,10}要多久)|^(?:换成|改成|改用|换作|我是说|那换成|那改成).{1,12}$|^.{1,8}的呢$|^(?:要|用|换|那)?[0-9一二两三四五六七八九十半]+(?:克|公斤|斤|个|块|分钟|小时|米|厘米|毫升|度)(?:呢|的呢|可以吗|行吗)?$")
    fun followUp(input:String,history:List<Pair<String,String>>):Boolean {
        val q=Recall.clean(input)
        if (history.isEmpty() || !refinement.matches(q) || personal.containsMatchIn(q) ||
            PersonalAssistant.vetoed(input) || SmartNote.command(input)!=null) return false
        return history.asReversed().firstOrNull { !refinement.matches(Recall.clean(it.first)) }
            ?.let { everyday(it.first) } == true
    }
    fun instruction(input:String,continuation:Boolean=false) = if (detailed(input)) {
        "只说明用户要求的部分。先给结论，再用必要的事实解释，省略寒暄和结尾追问。"
    } else if (continuation || everyday(input)) {
        "你是私人生活助理。只用一句口语回答具体问题。问多久就报起算点和时长，问用量就报数字和单位，问操作就说最短可行做法。只保留影响结果的必要条件和安全提示，不附背景、来源、前言、额外技巧或结尾追问。缺少关键条件时只问一句。"
    } else {
        "只回答当前问题，开口就给结果。简单问题用一句短话，通常不超过30字。问时间只报时间，问数量直接报数字和单位，问有没有先说结论。不要复述问题、交代检索过程、报来源或附送建议，不在末尾反问。保留影响结论的限定、安全提醒和不确定性，多问逐项答。"
    }

    fun spoken(input:String, answer:String, finding:Finding?=null, lookup:Lookup?=null, continuation:Boolean=false):String {
        if (input.isBlank() || detailed(input) || "确认修改" in answer || "确认删除" in answer ||
            "确认撤销" in answer || "确认更新画像" in answer || "确认学习" in answer) return answer
        if (lookup?.topic=="event" && duration.containsMatchIn(input) &&
            !Regex("什么事|说了什么|记了什么|多久|哪几|多少次").containsMatchIn(input) &&
            !answer.startsWith("只能确认")) {
            val event=finding?.items?.firstOrNull()?.label
            val m=event?.let { clock.matchEntire(it) }
            if (m!=null && answer.startsWith(event)) {
                val (day,hour,minute)=m.destructured
                val time=hour.toInt().toString()+"点"+(if (minute=="00") "整" else minute+"分")
                val value=when {
                    "哪天" in input || "哪一天" in input -> day
                    "几点" in input -> time
                    else -> "$day $time"
                }
                return if (Regex("记|说|提到").containsMatchIn(input)) "$value。" else "记录时间是$value。"
            }
        }
        if ("「" in answer || "」" in answer || caution.containsMatchIn(input)) return answer
        val end=answer.indexOfFirst { it in "。！？!?" }
        if (end<1 || end==answer.lastIndex) return answer
        val rest=answer.drop(end+1).trim()
        if (Regex("必须|务必|彻底|熟透|中心温度|安全|生食|不要|不能|至少|确保|当心|危险|禁忌|警告|注意|避免|谨防|中毒|过敏|不适合|除非|可能|未确认|无法确认|不确定").containsMatchIn(rest)) return answer
        if (chatty.find(rest)?.range?.first==0) return answer.take(end+1)
        if ((continuation || everyday(input)) && Regex("分钟|小时|秒|度|火|公斤|毫米|厘米|毫升|克|天|米").containsMatchIn(answer.take(end)) &&
            !Regex("如果|若|但是|不过|较大|较小|更厚|冷冻|还需|再蒸|再煮|然后|直到|焖|取决|视情况|不同").containsMatchIn(rest)) return answer.take(end+1)
        if (simple.containsMatchIn(input) && !everyday(input) && !caution.containsMatchIn(answer) &&
            !Regex("[，,、；;]|又|和|还是|是否|能否").containsMatchIn(input) &&
            Regex("[0-9]|有雨|没雨|下雨|不会下|是|没有|在").containsMatchIn(answer.take(end))) return answer.take(end+1)
        return answer
    }
}
