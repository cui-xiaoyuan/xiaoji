package com.incxy.xiaoji

/** Only parse a complete utterance. Never infer a missing count from a different exercise. */
internal object Workout {
    internal val names = listOf("坐姿推胸","推胸","坐姿划船","划船","高位下拉","低位划船","蝴蝶机夹胸","夹胸",
        "坐姿蹬腿","坐蹬","蹬腿","腿屈伸","腿弯举","卷腹","二头弯举","弯举","三头下压","直臂下压",
        "侧平举","推肩","平板支撑","跪姿平板支撑","跪姿前臂平板","俯卧撑","卧推","硬拉","深蹲","引体向上",
        "哑铃弯举","哑铃推肩","哑铃卧推","拉伸","热身","快走","跑步","骑车","开合跳","臀桥","靠墙静蹲")
    private val exercise = Regex("^(?:做了|练了)?(" + names.sortedByDescending { it.length }.joinToString("|") + ")")
    private val selector = Regex("^(?:下一项|下一个动作|换成|换到|动作是|动作叫)([一-鿿A-Za-z]{2,14})$")
    private val excluded = Regex("计划|明天|准备|应该|建议|想要|不做|没做|没有|还没|取消|打算|多少|什么|怎么|几组|几次|[吗呢?？]|早餐|午餐|晚餐|体重|腰围|训练内容")
    private val mandarin = Regex("(?<![上这下])[零〇一二两三四五六七八九十百]+(?:点[零〇一二三四五六七八九]+)?(?=公斤|千克|斤|组|次|个|秒|分钟|kg)")
    private val order = Regex("^第([0-9]+)组")
    private val correction = Regex("^(?:刚才|刚刚)?(这组|这一组|上一组|第([0-9]+)组)(?:说错了|记错了)?(?:应该是|改为|改成|是|做了)(.+)$")
    private val load = Regex("^([0-9]{1,3}(?:\\.[0-9]{1,2})?)(公斤|千克|斤|kg)",RegexOption.IGNORE_CASE)
    private val reps = Regex("^(?:做了|做|坚持了)?([0-9]{1,4})(次|个|秒钟|秒|分钟)$")
    private val multiple = Regex("^(共做了|一共做了|做了)?([0-9]{1,2})组(?:每组(.+))?$")

    internal fun digits(source: String): String {
        val s = source.replace('两','二').replace('〇','零')
        val whole = s.substringBefore('点')
        val numbers = "零一二三四五六七八九"
        fun convert(digits: String) = digits.map { numbers.indexOf(it) }.joinToString("")
        val value = when {
            whole.all { it in numbers } -> convert(whole)
            Regex("([一二三四五六七八九]百)?([一二三四五六七八九]?十[一二三四五六七八九]?|零[一二三四五六七八九])").matches(whole) ||
                Regex("[一二三四五六七八九]百").matches(whole) -> {
                var total = 0
                var n = 0
                for (c in whole) {
                    if (c in numbers) n = numbers.indexOf(c) else {
                        total += n.coerceAtLeast(1) * if (c == '百') 100 else 10
                        n = 0
                    }
                }
                (total+n).toString()
            }
            else -> return source
        }
        return value + if ('点' in s) "." + convert(s.substringAfter('点')) else ""
    }

    private fun clean(text: String) = mandarin.replace(text.replace(Regex("[，、,。:：\\s]"),"")) { digits(it.value) }

    fun matches(text: String): Boolean {
        if (text.length > 120 || excluded.containsMatchIn(text)) return false
        val s = clean(text)
        return exercise.containsMatchIn(s) && (exercise.find(s)?.value == s || s.endsWith("组") ||
            Regex("(次|个|秒钟?|分钟|公斤|斤|kg|一样|相同)$").containsMatchIn(s)) ||
            selector.matches(s) || order.containsMatchIn(s) || correction.matches(s) ||
            s in listOf("再来1组","再加1组","加1组","下一组一样","一样","和上组一样","撤销上一组") ||
            multiple.matches(s) || reps.matches(s) || load.containsMatchIn(s) && Regex("(公斤|千克|斤|kg|次|个|秒钟?|分钟)$").containsMatchIn(s)
    }

    private fun amount(name: String, value: String): TaskLine? {
        val weight = load.find(value)
        if (weight != null && weight.groupValues[1].toDouble() <= 0) return null
        val rest = value.removePrefix(weight?.value.orEmpty())
        val count = reps.matchEntire(rest)
        if (rest.isNotEmpty() && count == null || count != null && count.groupValues[1].toInt() == 0) return null
        if (count == null && weight == null) return null
        val detail = count?.let { it.groupValues[1] + it.groupValues[2].replace("个","次").replace("秒钟","秒") }.orEmpty()
        val loadText = weight?.value?.lowercase()?.replace("kg","公斤")?.replace("千克","公斤").orEmpty()
        return TaskLine(name, detail, loadText)
    }

    // Process chained sets as one edit. Reject the entire utterance on an ordinal conflict.
    fun parse(task: TaskSession, text: String): Pair<TaskBody?,String> {
        val parts = text.split(Regex("(?<=[次个秒钟组样同])[，,。；; ]*(?=第[0-9一二三四五六七八九十两]+组)"))
        if (parts.size == 1) return one(task,text)
        var current = task
        for (part in parts) {
            val (body,_) = one(current,part)
            if (body == null) return null to "组号或内容不清楚，这句话没有写入，请逐组再说一次。"
            current = current.copy(body=body)
        }
        return current.body to "${current.exercise}已记${current.sets.size}组。"
    }

    private fun one(task: TaskSession, text: String): Pair<TaskBody?,String> {
        val s = clean(text)
        val sets = task.sets
        val lines = task.lines
        val help = "没有改动，请说动作、重量和次数，例如推胸三十公斤十二次。"
        if (s == "撤销上一组") {
            val last = sets.lastOrNull() ?: return null to "当前动作还没有组数。"
            return TaskBody(task.exercise,lines - last) to "已撤销${task.exercise}第${sets.size}组。"
        }
        correction.matchEntire(s)?.let { match ->
            val index = match.groupValues[2].ifEmpty { sets.size.toString() }.toIntOrNull()
            val old = index?.let { sets.getOrNull(it-1) } ?: return null to "当前动作找不到这一组。"
            val value = amount(task.exercise,match.groupValues[3]) ?: return null to help
            val fixed = old.copy(detail=value.detail.ifBlank { old.detail }, load=value.load.ifBlank { old.load })
            return TaskBody(task.exercise,lines.map { if (it.id == old.id) fixed else it }) to
                "${task.exercise}第${index}组改为${fixed.amount()}。"
        }
        val selected = selector.matchEntire(s)?.groupValues?.get(1)
        val move = exercise.find(s)
        val name = selected ?: move?.groupValues?.get(1) ?: task.exercise
        if (name.isEmpty()) return null to "先告诉我动作名称，例如下一项高位下拉。"
        val prior = lines.filter { it.name == name }
        var rest = s.removePrefix(move?.value.orEmpty())
        if (selected != null || rest.isEmpty()) return TaskBody(name,lines) to "好，$name。"
        val ordinal = order.find(rest)
        if (ordinal != null) {
            if (ordinal.groupValues[1].toIntOrNull() != prior.size+1)
                return null to "$name 已记${prior.size}组，请核对组号。"
            rest = rest.removePrefix(ordinal.value)
        }
        val batch = multiple.matchEntire(rest)
        val added = when {
            rest in setOf("再来1组","再加1组","加1组","下一组一样","一样","和上组一样","相同") -> {
                val old = lines.lastOrNull()?.takeIf { task.exercise == name && it.name == name }
                    ?: return null to "当前动作还没有可参照的一组。"
                listOf(TaskLine(name, old.detail, old.load))
            }
            batch != null && ordinal == null -> {
                val count = batch.groupValues[2].toInt()
                val total = batch.groupValues[1] in setOf("共做了","一共做了")
                if (total && count <= prior.size) return null to "已记${prior.size}组，没有新增。"
                val each = batch.groupValues[3]
                val item = if (each.isEmpty()) TaskLine(name) else amount(name, each) ?: return null to help
                val n = if (total) count - prior.size else count
                if (n !in 1..50) return null to "请核对组数。"
                List(n) { TaskLine(name,item.detail,item.load) }
            }
            else -> {
                val item = amount(name,rest) ?: return null to help
                if (item.detail.isBlank() && ordinal == null) return null to "还没有记组，请把重量和次数一起说。"
                listOf(item)
            }
        }
        val reply = if (added.size == 1) "${name}第${prior.size+1}组，${added.first().amount()}。"
            else "$name 已记${prior.size+added.size}组。"
        return TaskBody(name,lines+added) to reply
    }
}
