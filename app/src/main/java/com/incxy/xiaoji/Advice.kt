package com.incxy.xiaoji

import java.time.LocalDate

/** Scope a personal recommendation to the relevant parts of the current library. */
internal enum class Advice(val label: String, val fields: List<String>, private val subject: Regex) {
    Training("训练",listOf("训练内容"),
        Regex("训练|健身|锻炼|减脂|增肌|练什么|怎么练|如何练|练哪|练胸|练背|练腿|运动安排")),
    Food("饮食",listOf("早餐","午餐","晚餐"),
        Regex("饮食|早饭|早餐|午饭|午餐|晚餐|晚饭|夜宵|吃什么|怎么吃|吃点什么|食谱|一日三餐")),
    Sleep("睡眠",listOf("睡眠时长","入睡时间","起床时间","睡眠质量"),
        Regex("睡眠|睡好|失眠|入睡|熬夜|作息|睡得|睡觉|早醒"));

    companion object {
        private val personal = Regex("我|今天|今晚|今早|明天|明早|明晚|接下来|最近|这周|下周|在家|根据记录")
        private val ask = Regex("适合|怎么练|如何练|怎么安排|如何安排|该怎么|该如何|怎样安排|推荐|建议|怎么调整|如何调整|怎么改善|如何改善|怎么办|怎么才能|怎样才能|练什么|练哪|吃点?什么|怎么吃|能不能做|可以做|能做|帮我.{0,4}(?:安排|制定|规划|设计)|给我.{0,4}(?:安排|制定|规划|设计)")
        private val exclude = Regex("新闻|天气|联网|上网|搜索|教程|写一篇|写文章|翻译|别用我的|不要结合|不要参考|不要用我的")
        private val past = Regex("吃了|吃过|练了|练过|练的什么|吃的什么|几[次天条]|多少[次天条]|上次|之前|昨天|前天|去年")
        private val explicitAdvice = Regex("建议|适合|推荐|调整|改善|帮我安排|怎么办|接下来|明天|今晚")
        private val profileCard = Regex("^(?:(?:请)?(?:帮我)?(?:记一下|记录一下|记录|记下|存一下|记一记|补记))?个人(?:画像|档案)")
        private val fitnessGoal = Regex("减脂|增肌|体重|健身|训练|锻炼|运动|体能|力量|腰围|减重")
        private val restriction = Regex("限制|受限|不便|不能|手术|康复|障碍|禁忌|不适|疼|痛|损伤")
        private val equipment = Regex("器械|器材|健身房|居家|在家|哑铃|拉力|多功能站")
        private val foodGoal = Regex("减脂|增肌|体重|饮食|减重|营养|蛋白质|热量")
        private val diet = Regex("爱吃|不吃|喜欢吃|不喜欢吃|早餐|早饭|咖啡|喝茶|牛奶|喜欢喝|不喝|忌口|过敏|素食|口味|辣|甜食|饮食|食物|乳糖")
        private val sleepHabit = Regex("睡|起床|熬夜|作息|午休|早醒|倒班|夜班")
        private val trainingProfile = setOf("训练条件","健身器材","训练器材","训练设备","健身设备","运动器材")
        private val otherPerson = Regex("朋友|同事|家人|别人|他人|妈妈|爸爸|孩子|男友|女友|给他|给她|帮他|帮她")
        private val optOut = Regex("(?:别|不要|不用|无需|不)(?:再)?(?:用|看|参考|结合|查询|查|读取|调用)(?:我|我的|个人|我的个人|过去的|历史)?(?:记忆|记录|档案|资料|历史)|只讲通用|只说通用")
        private val unrelated = Regex("训练模型|模型训练|训练数据|训练集|机器学习|训练营|训练狗|练习")
        fun skipPersonal(text: String): Boolean {
            val q = Recall.clean(text)
            return optOut.containsMatchIn(q) || (unrelated.containsMatchIn(q) || otherPerson.containsMatchIn(q)) &&
                (ask.containsMatchIn(q) || PersonalAssistant.question(text) || q.startsWith("帮我"))
        }

        fun match(question: String, detail: String = ""): Advice? {
            val q = Recall.clean(question)
            val intent = Recall.clean(detail.ifBlank { question })
            if (!ask.containsMatchIn(intent) || !personal.containsMatchIn(q) || exclude.containsMatchIn(q) || skipPersonal(q)) return null
            if (detail.isBlank() && past.containsMatchIn(q) && !explicitAdvice.containsMatchIn(q) &&
                !Regex("根据|结合").containsMatchIn(q)) return null
            // Prefer the actual request when a sentence also mentions another topic.
            val focus = listOf(Food,Sleep,Training)
            val last = Recall.clean(question.split('，',',','。','；').last())
            return focus.firstOrNull { it.subject.containsMatchIn(last) }
                ?: focus.firstOrNull { it.subject.containsMatchIn(q) }
                ?: Training.takeIf { Workout.names.any(q::contains) }
        }

        fun window(text: String, today: LocalDate): Dates {
            // "今天" in "今天怎么练" is the target day, not the evidence window.
            val history = Recall.clean(text).replace("今天","")
            return Dates.parse(history,today) ?: Dates(today.minusDays(13),today)
        }
    }

    private fun priority(key: String, value: String): Int? = when (this) {
        Training -> when {
            key in setOf("身体限制","运动限制","运动禁忌") -> 0
            key in setOf("身体情况","健康情况","身体状况","病史") && restriction.containsMatchIn(value) -> 1
            key == "手术史" -> 1
            key in trainingProfile -> 2
            key in setOf("训练目标","健身目标") -> 3
            key in setOf("目标","关注重点") && fitnessGoal.containsMatchIn(value) -> 3
            key in setOf("偏好","生活习惯") && (equipment.containsMatchIn(value) || fitnessGoal.containsMatchIn(value)) -> 4
            else -> null
        }
        Food -> when {
            key in setOf("饮食禁忌","食物过敏","饮食偏好","忌口") -> 0
            key in setOf("偏好","生活习惯","身体限制","身体情况") && diet.containsMatchIn(value) -> 1
            key in setOf("目标","关注重点") && foodGoal.containsMatchIn(value) -> 2
            else -> null
        }
        Sleep -> when {
            key in setOf("作息","睡眠习惯","作息时间") -> 0
            key in setOf("偏好","目标","生活习惯","关注重点","身体情况") && sleepHabit.containsMatchIn(value) -> 1
            else -> null
        }
    }

    private fun profile(entries: List<Entry>, today: LocalDate): List<LibraryRow> {
        val candidates = entries.filter { it.kind == "profile" ||
            it.kind == "voice" && profileCard.containsMatchIn(Recall.clean(it.body)) }
        // Reuse the portrait's ordering, including later "清除" entries. Do not
        // reintroduce a cleared card from the original profile table.
        val facts = InsightData(candidates,today).facts.toMutableMap()
        candidates.filter { it.kind=="profile" && it.fields["项目"] == it.title && it.title !in InsightData.factKeys }
            .groupBy { it.title }.forEach { (key, group) ->
                val row = group.singleOrNull() ?: return@forEach
                val value = row.fields["内容"]?.trim()?.takeIf { it.isNotBlank() } ?: return@forEach
                facts[key] = value to row
            }
        return facts.mapNotNull { (key, pair) ->
            val (value,entry) = pair
            val rank = priority(key,value) ?: return@mapNotNull null
            if (value == "清除" || value.length > 300 || !MemoryTags.canSend("$key $value")) return@mapNotNull null
            rank to LibraryRow(entry.id,entry.version,"profile",key,entry.day,value,emptyMap(),emptyList())
        }.sortedBy { it.first }.take(5).map { it.second }
    }

    fun context(entries: List<Entry>, range: Dates, today: LocalDate): List<LibraryRow> {
        val current = entries.filter { !it.reference && !it.pending && it.version > 0 &&
            (it.day.isBlank() || it.day <= today.toString()) }
        val observations = current.asSequence().filter { it.kind=="daily" && range.includes(it.day) }
            .sortedByDescending { it.day }.mapNotNull { entry ->
                val lines = fields.mapNotNull fieldValue@{ field ->
                    val value = entry.fields[field]?.trim()?.takeIf { it.isNotEmpty() } ?: return@fieldValue null
                    "$field：$value"
                }
                val text = lines.joinToString("\n")
                if (text.length > 450 || !MemoryTags.canSend(text)) return@mapNotNull null
                LibraryRow(entry.id,entry.version,"daily",label+"记录",entry.day,text,emptyMap(),emptyList())
            }.take(5).toList()
        return profile(current,today) + observations
    }

    // With sync disabled the answer endpoint returns the daily text without field metadata.
    // Keep only complete single-line fields and never use unverified portrait cards.
    fun remoteObservation(row: LibraryRow): LibraryRow? {
        if (row.kind == "voice") return fragment(row)
        if (row.kind != "daily") return null
        val body = if (row.body.length >= 450) row.body.substringBeforeLast('\n',"") else row.body
        val text = body.lineSequence().filter { it.substringBefore('：') in fields && '：' in it }
            .joinToString("\n")
        if (!MemoryTags.canSend(text)) return null
        return row.copy(title=label+"记录",body=text,descriptions=emptyList())
    }

    // Preserve the user's corrected categories. Only use local segmentation for untagged notes.
    fun fragment(row: LibraryRow): LibraryRow? {
        if (row.kind != "voice" || profileCard.containsMatchIn(Recall.clean(row.body))) return null
        val tags = row.descriptions.ifEmpty {
            MemoryTags.local(row.body).tags.map { tag ->
                "${tag.category.label} · ${tag.state.label} · ${tag.quote(row.body)}"
            }
        }.filter { it.startsWith("$label · ") }.take(6)
        val parts = tags.map { it.split(" · ",limit=3).getOrNull(2) ?: return null }
        if (parts.isEmpty() || parts.any { it.isBlank() || it !in row.body }) return null
        val text = parts.joinToString("；")
        if (!MemoryTags.canSend(text) || tags.any { !MemoryTags.canSend(it) }) return null
        return row.copy(body=text,descriptions=tags)
    }
}
