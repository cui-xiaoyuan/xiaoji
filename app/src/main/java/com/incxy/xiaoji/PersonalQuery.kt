package com.incxy.xiaoji

import java.time.LocalDate

/** Only the current listening session owns this question. Re-read the library on each turn. */
internal data class PersonalQuery(
    val question: String,
    val filter: Lookup,
    val detail: String = "",
    val compare: Dates? = null,
    val advice: Advice? = null
) {
    val dates get() = filter.dates
    val category get() = filter.topic == "category"
    val counting get() = category && filter.count
    val search get() = if (dates == null) question else question.replace(period, "")
        .replace(Regex("^我(怎么样|情况如何|状态如何)[？?。]?$"), "我的近况")
    val requiresEvidence get() = advice != null || category || dates != null || detail.isNotBlank() ||
        history.containsMatchIn(question) || filter.topic in setOf("daily","work","project","voice","notes","all")

    fun invalidPeriod(text: String, now: LocalDate = LocalDate.now(Recall.zone)): String? {
        val q = Recall.clean(text)
        val next = change.matchEntire(q)?.groupValues?.get(1)
        val other = comparison.matchEntire(q)?.groupValues?.get(1)
        return when {
            next != null && Dates.parse(next,now) == null -> "没认出这个日期，请再说一次要查的时间。"
            other != null && Dates.parse(other,now) == null -> "没认出要比较的日期，请再说一次。"
            other != null && dates == null -> "请先说清第一个时间段，例如这周，再问我和哪个时间段比较。"
            other != null && Dates.parse(other,now) == dates -> "两次说的是同一个时间段，请换个时间比较。"
            else -> null
        }
    }

    fun follow(text: String, now: LocalDate = LocalDate.now(Recall.zone)): PersonalQuery? {
        val q = Recall.clean(text)
        val range = change.matchEntire(q)?.groupValues?.get(1)
        if (range != null) {
            val next = Dates.parse(range, now) ?: return null
            return copy(question = search, filter = filter.copy(dates = next), detail = "", compare = null)
        }
        val other = comparison.matchEntire(q)?.groupValues?.get(1)
        if (other != null && dates != null) {
            val target = Dates.parse(other, now) ?: return null
            return copy(detail = "", compare = target.takeUnless { it == dates })
        }
        if (!elaboration.matches(q)) return null
        return copy(filter = filter.copy(count = false), detail = text.take(80),
            advice = advice ?: Advice.match(question,text)?.takeIf { dates != null && !category })
    }

    companion object {
        private val period = Regex("(?:(?:最近|过去|近)(?:[0-9]{1,3}|一个|[一二两三四五六七八九十半])个?(?:天|周|星期|月|年)|上上周|上个?星期|上周|这周|本周|本星期|上个?月|本月|这个月|今年|去年|今天|昨天|前天|(?:[0-9]{4}年)?[0-9]{1,2}月(?:[0-9]{1,2}[日号])?|最近)")
        private val change = Regex("^(?:那|那么|那就)?(?:再看|只看|换成|改成|改为|我问的是|我是说)?(${period.pattern})(?:的呢|呢|怎么样|如何)?$")
        private val comparison = Regex("^(?:那)?(?:和|跟|与|对比|比)(${period.pattern})(?:相?比|对比|比起来|相比如何|比较一下)?(?:呢|怎么样|如何)?$")
        private val elaboration = Regex("^(?:那|所以|那么)?(?:为什么|为什么会这样|为啥|原因是什么|具体点|具体说说|详细说说|展开说说|还有吗|还有呢|还有什么|怎么办|怎么改善|怎么调整|(?:我)?(?:接下来)?(?:应该|该)?怎么(?:调整|安排)|接下来怎么办|怎么做|有什么建议|有什么办法|我该怎么办|我应该怎么做|能具体说说吗)(?:呢|啊)?$")
        private val history = Regex("记过|记得|上次|之前|以前|做过|我的记录|我的档案|我把|我放|我喜欢|我吃了|我睡了|我有没有|我说过|提过")
        private val analysis = Regex("为什么|为啥|适合|怎么安排|推荐|建议|原因|帮我分析|结合|根据|应该|怎么改善|怎么办|怎么调整|睡得怎么样|睡得好不好")
        private val qualitativeSleep = Regex("睡眠(?:质量)?(?:怎么样|如何|好不好|怎样)|睡得(?:如何|怎样)")
        private val precise = setOf("insight","portrait","weight","waist","training","event","profile","clarify")

        fun afterStats(previous: Lookup?, text: String, now: LocalDate): PersonalQuery? {
            if (previous == null || !elaboration.matches(Recall.clean(text))) return null
            val topic = when {
                previous.topic == "training" -> Advice.Training
                previous.topic == "insight" && previous.keyword in setOf("train","lift","best") -> Advice.Training
                previous.topic == "insight" && previous.keyword in setOf("Sleep","Bed") -> Advice.Sleep
                else -> return null
            }
            val subject = "我的" + topic.label + "记录"
            if (Advice.match(subject,text) != topic) return null
            val dates = previous.dates ?: Dates(now.minusDays(13),now)
            return PersonalQuery(subject,Lookup("personal",dates),detail=text.take(80),advice=topic)
        }

        fun start(text: String, plan: Lookup?, intent: PersonalIntent,
                  now: LocalDate = LocalDate.now(Recall.zone)): PersonalQuery? {
            if (Advice.skipPersonal(text) || AnswerStyle.everyday(text)) return null
            if (intent == PersonalIntent.Ask && plan?.topic != "clarify" && plan?.count != true) {
                Advice.match(text)?.let { topic ->
                    return PersonalQuery(text,Lookup("personal",Advice.window(text,now)),advice=topic)
                }
            }
            val sleep = plan?.keyword == "Sleep" && qualitativeSleep.containsMatchIn(Recall.clean(text))
            if (plan?.topic == "clarify" || plan?.topic in precise && !sleep && !analysis.containsMatchIn(text)) return null
            if (plan?.topic != "category" && !(PersonalAssistant.personal(text) &&
                    (intent == PersonalIntent.Ask || Recall.asks(text)))) return null
            val range = plan?.dates ?: Dates.parse(Recall.clean(text), now)
            return PersonalQuery(text, (plan ?: Lookup("personal")).copy(dates = range))
        }
    }
}
