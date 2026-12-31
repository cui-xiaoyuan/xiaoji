package com.incxy.xiaoji

/** KWS supplies acoustic evidence first. Only accept these homophones for the second pass. */
internal object WakeDialogue {
    private val name = Regex("[大达][肥飞菲非斐费][鱼余渔于雨宇语玉俞虞瑜与]")
    private val prefix = Regex("^[\\s，,。！!?？、.]*([大达]?[，、,。 ]*[肥飞菲非斐费][，、,。 ]*[鱼余渔于雨宇语玉俞虞瑜与])[\\s，,。！!?？、.]*")
    private val owner = Regex("(?:你(?:还)?(?:知不知道|知道|记得|认识|能告诉我)|告诉我|请问|那你知道|你说)?(?:我是谁|我叫什么(?:名字)?|我的名字(?:是(?:什么|啥))?|我叫啥(?:名字)?|我的姓名是什么)(?:吗|嘛|呢|呀|啊)?")

    private fun compact(text: String) = text.filter { it.isLetterOrDigit() }
    fun verified(text: String) = name.containsMatchIn(compact(text))
    fun strip(text: String): String {
        val value = text.trim()
        val match = prefix.find(value) ?: return value
        val head = compact(match.groupValues[1])
        if (head.endsWith("与") && head.length < 3) return value
        return value.drop(match.value.length).trim()
    }
    // Segmented ASR may truncate the first syllable or split a very short follow-up.
    // Use a longer local decode only for these two exact intents, never as a note body.
    fun resolveShort(text: String, retry: () -> String): String {
        val direct = strip(text)
        if (compact(direct) in setOf("你好","哈喽","在吗") || asksOwner(direct) || nameOnly(direct) || compact(direct).length > 8) return direct
        val full = retry()
        if (!verified(full)) return direct
        val after = strip(full)
        return when {
            asksOwner(after) -> after
            nameOnly(after) && compact(direct).length <= 3 -> ""
            else -> direct
        }
    }

    fun asksOwner(text: String) = owner.matches(compact(text))
    fun nameOnly(text: String) = compact(text).let {
        it.isEmpty() || name.matches(it) ||
            it in setOf("为鱼","给鱼","鱼","余","于","雨","渔","肥鱼","飞鱼","大鱼","喂","嗯","啊")
    }
    fun shouldAcknowledge(manual: Boolean, confirmed: Boolean, acknowledged: Boolean,
                          hasSpeech: Boolean, elapsed: Long) =
        !manual && confirmed && !acknowledged && !hasSpeech && elapsed >= 380L

    fun identityAnswer(lookup: () -> String?): String = runCatching {
        val value = lookup()
        if (value.isNullOrBlank()) "个人档案里还没有明确的姓名。"
        else "你是$value。"
    }.getOrDefault("暂时连不上个人记忆库，请稍后再问我。")
}
