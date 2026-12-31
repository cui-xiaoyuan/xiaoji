package com.incxy.xiaoji

/** Search only the current, version-matched fragments. Never turn them into profile or measurement rows. */
internal object CategoryRecall {
    private fun classify(row: Entry) = RecordStore.notebook.value.entries.firstOrNull {
        it.id == row.clientId && it.version == row.version && it.content == row.body
    }?.classification ?: MemoryTags.local(row.body)

    private val vocabulary = mapOf("健身" to "训练", "锻炼" to "训练", "运动" to "训练",
        "吃饭" to "饮食", "吃了" to "饮食", "睡觉" to "睡眠", "情绪" to "心情",
        "身体情况" to "身体状态", "花销" to "收支", "消费" to "收支", "开销" to "收支",
        "想法" to "灵感")
    private val noExercise = Regex("没(?:有)?(?:去)?(?:练|训练|健身|锻炼|运动)|未训练")
    private val reasons = Regex("为什么|为啥|什么原因|原因是")
    private val categoryRequest = Regex("分类|标签|相关的?(?:记忆|内容|笔记)|类的?(?:记录|笔记)|方面的?(?:记录|笔记)|记了哪些|记过哪些|记过什么|记了什么|记过的|记下的")
    private val question = Regex("看看|查看|查询|查一下|找找|有哪些|什么|哪天|哪些|几条|多少条|怎么|情况|怎样|如何|呢$")
    private val stateOnly = Regex("计划|打算|待核实|不确定的|未发生|已发生|自述")

    fun plan(q: String, dates: Dates?, previous: Lookup?, typed: Boolean): Lookup? {
        if (EventRecall.explicit(q) || Regex("上网|联网|新闻|天气|提醒我|帮我写|如何改善|有什么建议|怎么改善").containsMatchIn(q)) return null
        val category = MemoryCategory.entries.firstOrNull { it.label in q }?.label
            ?: vocabulary.entries.firstOrNull { it.key in q }?.value
        val prior = previous?.takeIf { it.topic == "category" }
        val skipped = noExercise.containsMatchIn(q)
        val state = when {
            skipped -> MemoryState.Skipped
            "不确定的" in q -> MemoryState.Unclear
            "打算" in q -> MemoryState.Plan
            else -> MemoryState.entries.firstOrNull { it.label in q }
        }
        val follow = prior != null && (q.startsWith("那") || q.endsWith("呢"))
        val why = skipped && reasons.containsMatchIn(q)
        val specific = categoryRequest.containsMatchIn(q) ||
            (category != null && Regex("笔记|记忆").containsMatchIn(q)) ||
            (category != null && category !in setOf("工作","项目","训练","灵感") && "记录" in q) ||
            (stateOnly.containsMatchIn(q) && Regex("哪些|什么|查看|几条").containsMatchIn(q))
        val asked = question.containsMatchIn(q) || typed || q.endsWith("记录") || q.endsWith("笔记")
        val personal = "我" in q || dates != null || follow || typed
        val natural = personal && (skipped || (category in setOf("心情","身体状态","饮食","收支","灵感") &&
            Regex("怎么样|如何|吃了什么|有什么|有哪些|记了|情况").containsMatchIn(q)) ||
            ("睡眠质量" in q && "小时" !in q))
        if (category == null && state == null || !why && (!asked || !specific && !natural && !follow)) return null
        if (dates == null && Dates.specified(q)) return Lookup("clarify")
        return Lookup("category", dates ?: prior?.dates?.takeIf { follow },
            keyword = if (skipped) "训练" else category ?: prior?.keyword?.takeIf { follow }.orEmpty(),
            focus = state?.label.orEmpty(), count = Regex("几条|多少条").containsMatchIn(q), recent = why)
    }

    fun answer(plan: Lookup, rows: List<Entry>): Finding {
        val matches = rows.asSequence().filter {
            it.kind == "voice" && !it.reference && (plan.dates == null || plan.dates.includes(it.day))
        }.sortedWith(compareByDescending<Entry> { it.day }.thenByDescending { it.timestamp }.thenByDescending { it.seq })
            .mapNotNull { row ->
                val tags = classify(row).tags.filter {
                    (plan.keyword.isBlank() || it.category.label == plan.keyword) &&
                        (plan.focus.isBlank() || it.state.label == plan.focus)
                }
                if (tags.isEmpty()) null else row to tags
            }.toList()
        val subject = listOf(plan.keyword, plan.focus).filter { it.isNotBlank() }.joinToString(" · ")
        val source = "分类笔记 · $subject · 按记录日期"
        if (matches.isEmpty()) return Finding("没找到符合条件的分类笔记。", source)
        val items = matches.take(5).map { (row,tags) ->
            val pieces = tags.joinToString("；") { it.state.label + " · " + it.quote(row.body) }
            row.proof(subject, if (plan.recent) row.body else pieces)
        }
        val latest = matches.first()
        val answer = when {
            plan.count -> "有 ${matches.size} 条笔记符合条件。"
            plan.recent -> {
                val linked = matches.take(5).firstOrNull { (row, _) ->
                    Regex("因为.{1,48}(所以|导致|就|没|未)|所以.{0,8}(没|未)|没.{1,8}是因为").containsMatchIn(row.body)
                }
                if (linked == null) "有 ${matches.size} 条笔记提到没训练。最近一条写的是「${latest.first.body.take(96)}」。无法确定原因。"
                else "${linked.first.day} 记下的原话是「${linked.first.body.take(108)}」。"
            }
            else -> "找到 ${matches.size} 条笔记。${latest.first.day} 记下的是「${items.first().text.take(120)}」。"
        }
        return Finding(answer, source, items)
    }

    fun summary(rows: List<Entry>, range: Dates, evidence: MutableList<Evidence>): String? {
        val mixed = rows.filter { it.kind == "voice" && !it.reference && !it.pending && range.includes(it.day) }
            .map { it to classify(it).tags }
            .filter { (_, tags) -> tags.map { it.category }.distinct().size > 1 }
            .sortedByDescending { it.first.timestamp }
        if (mixed.isEmpty()) return null
        val groups = mixed.flatMap { it.second }.groupingBy { it.category.label }.eachCount()
        val labels = groups.entries.sortedByDescending { it.value }.take(5).joinToString("、") { it.key + it.value + "段" }
        mixed.take(2).forEach { (entry, tags) ->
            evidence.add(entry.proof("分类笔记", tags.joinToString("；") {
                "${it.category.label} · ${it.state.label} · ${it.quote(entry.body)}"
            }))
        }
        return "有 ${mixed.size} 条笔记涉及多个主题，包含$labels。分段只统计提及次数。"
    }
}
