package com.incxy.xiaoji

internal enum class WebRoute { Off, Search, Decide }

/** Only the current dialogue owns this. No private records or assistant text in search queries. */
internal data class WebContext(val query: String, val source: String = "") {
    fun sources(): Finding {
        if (source.isBlank()) return Finding("上次搜索还没有可用的网页来源。", "")
        val sites = source.lines().map { it.substringBefore(" · ").removePrefix("www.") }
            .filter(String::isNotBlank).distinct()
        val summary = if (sites.isEmpty()) "网页标题和日期显示在屏幕上。"
            else "上次搜索返回的网页来自${sites.take(3).joinToString("、")}。"
        return Finding(summary, source)
    }
}

internal object Conversation {
    private val personal = Regex("我的|我之前|我上次|我以前|提醒我|待办|记忆|备用码|验证码|密钥|我把|我放|个人档案|你记得|日记|笔记|体重|腰围|健身|训练|病历|密码|手机号|身份证|地址是|记一下|记下来|帮我记|我刚才|我刚刚|我适合|我最近|我上周|我这周|我以前|我昨晚|我有没有|我平时|我吃了|我睡|我喜欢|我今天|我昨天|我家|[0-9]{8,}")
    private val avoid = Regex("(?:别|不要|不用|无需|禁止|不许|不能|不)(?:再)?(?:上网|联网|搜|查)|离线回答")
    private val live = Regex("联网|上网|网上|天气|气温|温度|多少度|几度|热不热|冷不冷|热吗|冷吗|下雨|降雨|带伞|台风|空气质量|雾霾|限行|新闻|热搜|最新|实时|股价|股票|汇率|油价|金价|比分|赛程|开奖|票房|发布会|价格|降价|多少钱|查一下|帮我查|查查|查询|搜一下|搜搜|搜索|百度|谷歌|官网|网址|最近.*(发布|更新)")
    private val location = Regex("^(?:帮我|给我)?(?:查一下|查查|查询)?(?:我把|我的)?(.{2,30}?)(?:放在?哪[儿里]?|放到哪里|放哪去了)(?:了|呢|啊)?$")
    private val follow = Regex("^(那|还有|换成|改成|改为|只看|我只想|我问的是|我是说|它|这个|那个|有没有降价|再查一下)|呢$")
    private val weather = Regex("天气|气温|温度|多少度|几度|会不会下雨|会下雨|下雨|降雨|需要带伞|要带伞|带伞|空气质量|湿度|风力|冷不冷|热不热")
    private const val day = "大后天|后天|明天|今天|周末|(?:本|这|下)?周[一二三四五六日天]"
    private const val part = "早上|上午|中午|下午|傍晚|晚上|夜里|凌晨"
    private val dateWord = Regex(day)
    private val partWord = Regex(part)
    private val dateOnly = Regex("^(?:那|那就|换成|改成|改为|我问的是)?($day)(?:呢|的呢|怎么样|如何)?$")
    private val cityChange = Regex("^(?:那就|那)?(?:改成|换成|改为|我问的是|我是说|不对应该是|不对是)([一-龥]{2,8}?)(?:呢)?$")
    private val shortCity = Regex("^那?([一-龥]{2,4})呢$")
    private val refinement = Regex("^(?:改成|改为|不对是|不对应该是)")
    private val newSubject = Regex("新闻|股价|汇率|比分|油价|价格|官网|股票|热搜|赛程|金价")
    private val weatherPrefix = Regex("^(?:请|帮我|给我|联网|上网|查查|查一下|看一下|看看|查询|搜索|搜一下|那)+")
    private val briefWeather = Regex(
        "^(?:那就|那|改成|换成|改为|我问的是)?($day)?($part)?(?:的)?" +
            "(天气|会不会下雨|会下雨吗|下雨吗|要带伞吗|需要带伞吗|几度|多少度|气温|风力|冷不冷|热不热|空气质量|湿度)?" +
            "(?:呢|怎么样|如何)?$"
    )
    private val otherDetail = Regex("温差|风速|降温|降水|穿什么|带什么|怎么办|情况|原因|为什么")
    private val replay = Regex("^(?:请|麻烦)?(?:你)?(?:再说一遍|再讲一遍|再念一遍|再读一遍|重复一遍|重复一下|刚才没听清|没听清再说一遍)$")
    fun repeatAnswer(text: String) = replay.matches(Recall.clean(text))
    fun asksSource(text: String) = Recall.source(text) || Recall.clean(text) in setOf(
        "来源呢", "来源", "哪个网站", "从哪查的", "在哪查的", "你在哪查的", "数据来源是什么", "有出处吗")

    fun lookup(text:String, previous:Lookup?):Lookup? {
        val q = Recall.clean(text)
        location.matchEntire(q)?.let { return Lookup("all",keyword=it.groupValues[1]) }
        // A dated statement after a question starts a new record. Passing a prior
        // lookup here would make Recall treat the date alone as a follow-up.
        val freshFact = previous != null && !Recall.asks(text) &&
            PersonalAssistant.intent(text,follow=true) == PersonalIntent.Save
        return Recall.plan(text,if (freshFact) null else previous)
    }
    fun allowActions(interrupted: Boolean, text: String, webFollowUp: Boolean = false) =
        !interrupted && !(webFollowUp && isRefinement(text))

    fun isRefinement(text: String) = refinement.containsMatchIn(Recall.clean(text))

    fun query(topic: String?, text: String, enabled: Boolean): String {
        if (topic.isNullOrBlank() || !enabled || privateInput(topic) || privateInput(text) || avoid.containsMatchIn(text) ||
            lookup(text, null) != null || repeatAnswer(text) || asksSource(text)) return text
        val q = Recall.clean(text)
        val base = Recall.clean(topic.substringBefore("。追问，")).replaceFirst(weatherPrefix, "")
        val metric = weather.find(base)?.value
        if (metric != null) {
            if (newSubject.containsMatchIn(q)) return text
            val prefix = base.substringBefore(metric).trimEnd('的', '会', '要')
            val city = prefix.replace(dateWord, "").replace(partWord, "").trim('的')
            val oldDay = dateWord.find(base)?.value.orEmpty()
            val oldPart = partWord.find(base)?.value.orEmpty()
            briefWeather.matchEntire(q)?.let { match ->
                val (nextDay, nextPart, nextMetric) = match.destructured
                if (nextDay.isNotEmpty() || nextPart.isNotEmpty() || nextMetric.isNotEmpty()) {
                    return city + nextDay.ifEmpty { oldDay } + nextPart.ifEmpty { oldPart } +
                        nextMetric.ifEmpty { metric }
                }
            }
            val place = (cityChange.matchEntire(q) ?: shortCity.matchEntire(q))?.groupValues?.get(1)
            if (place != null && !weather.containsMatchIn(place) && !dateWord.containsMatchIn(place) &&
                !partWord.containsMatchIn(place) && !otherDetail.containsMatchIn(place)) {
                return place + oldDay + oldPart + metric
            }
        }
        // An independent question replaces the subject, even if it mentions tomorrow.
        if (weather.containsMatchIn(q)) return text
        if (!follow.containsMatchIn(q) && !dateOnly.matches(q)) return text
        if (q.startsWith("那") && Regex("新闻|股价|汇率|比分|油价").containsMatchIn(q) &&
            !q.startsWith("那它")) return text
        val parts = topic.split("。追问，")
        val context = (listOf(parts.first().take(48)) + parts.drop(1).takeLast(1).map { it.take(24) })
            .joinToString("。追问，")
        return "$context。追问，${text.take(128 - context.length - 4)}"
    }

    fun privateInput(text:String) = EventRecall.explicit(text) || personal.containsMatchIn(text) || Advice.match(text) != null ||
        (text.contains("记录") && !Regex("更新记录|发布记录|世界记录").containsMatchIn(text))
    fun permitsWeb(text:String) = MemoryTags.canSend(text) && !privateInput(text) &&
        !avoid.containsMatchIn(text) && !location.matches(Recall.clean(text)) &&
        !Regex("档案|住址|电话|邮箱|银行卡|我叫|我住|我是谁|我曾|我刚|我上次|我说过|我在哪|我吃过|我买了|放在哪|放哪了").containsMatchIn(text)
    fun route(text:String, enabled:Boolean):WebRoute = when {
        !enabled || privateInput(text) || avoid.containsMatchIn(text) || lookup(text,null)!=null -> WebRoute.Off
        live.containsMatchIn(text) -> WebRoute.Search
        Recall.asks(text) || Regex("介绍|说说|讲讲|看看|帮我|推荐|比较").containsMatchIn(text) -> WebRoute.Decide
        else -> WebRoute.Off
    }
}
