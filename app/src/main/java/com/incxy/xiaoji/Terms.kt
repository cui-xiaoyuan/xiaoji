package com.incxy.xiaoji

internal object Terms {
    private val tech = Regex("查|搜|模型|更新|官网|发布|版本|接口|是什么|价格|人工智能|打开|下载|怎么用|API|AI|ChatGPT|Claude",RegexOption.IGNORE_CASE)
    private val ordinary = Regex("电源|直流|电压|电机|漫画|海洋|深海|海底|生物|生病|座位|潜水|华盛顿|电流")
    private fun word(pattern:String) = Regex("(?<![a-z0-9])(?:$pattern)(?![a-z0-9])",RegexOption.IGNORE_CASE)
    private val deep = word("deep[ .-]*(?:seek|sick|six|sea|seat|see|seig|siig|se|c|s)|迪普西克|迪普希克|滴普西克")
    private val dc = word("dc")
    private val variants = mapOf(
        word("git[ -]*hub|get hub|gid hub|gthub|gttopub|dhub") to "GitHub",
        word("chat[ -]*g[ .]*p[ .]*t") to "ChatGPT", word("open[ -]*ai") to "OpenAI",
        word("word[ -]*press") to "WordPress", word("a[ .]*p[ .]*i") to "API",
        word("codex") to "Codex", word("claude") to "Claude", word("gemini") to "Gemini",
        word("python") to "Python", word("my[ -]*sql") to "MySQL"
    )
    private val doubtful = Regex("[a-zA-Z]{2,}|迪普|滴普|迪皮|第普|地普|帝普|吉特哈布|踢皮|滴皮")
    fun review(text:String, enabled:Boolean):Boolean {
        if (!enabled || text.length !in 2..100 || Conversation.privateInput(text) ||
            Regex("提醒|记录|清单|上次|更正|撤销|补充|修改|删除|记住|保存|口令|账号|电话|刚才|刚刚|密码|私密|别上传|不要上传").containsMatchIn(text)) return false
        if (Conversation.route(text,true)==WebRoute.Off && !deep.matches(text.trim('。','？','.',' '))) return false
        return doubtful.containsMatchIn(text) || Regex("叫什么模型|哪个模型|什么模型|的官网|的API|的最新版本").containsMatchIn(text)
    }

    fun correct(text:String, learned:Map<String,String> = emptyMap()):String {
        var result = text
        for ((from,to) in learned.entries.sortedByDescending { it.key.length }) {
            result = word(Regex.escape(from)).replace(result) { to }
        }
        val solo = result.trim('。','？','.',' ')
        val context = tech.containsMatchIn(result) || deep.matches(solo)
        if (context && !ordinary.containsMatchIn(result)) {
            result = deep.replace(result,"DeepSeek")
            if (Regex("模型|更新|版本|API|人工智能|大语言").containsMatchIn(result))
                result = dc.replace(result,"DeepSeek")
        }
        for ((re,to) in variants) if (context || re.matches(solo)) result = re.replace(result,to)
        return result
    }

    // Only improve the name. Cloud recognition cannot change the surrounding command.
    fun compatible(local:String, cloud:String):Boolean {
        fun frame(text:String) = text.filter { it.isDigit() || it in '一'..'龥' }
        val names = Regex("DeepSeek|GitHub|ChatGPT|OpenAI|WordPress|Claude|Gemini|Codex|Python|MySQL|API",RegexOption.IGNORE_CASE)
        return cloud!=local && frame(local)==frame(cloud) && names.containsMatchIn(cloud) &&
            !privateSpeech(cloud) && names.findAll(local).all { cloud.contains(it.value,true) }
    }
    private fun privateSpeech(text:String) = Conversation.privateInput(text) || Regex("删除|撤销|更正|结束任务").containsMatchIn(text)

    fun rule(heard:String, correct:String):Boolean =
        heard.matches(Regex("[a-zA-Z0-9一-龥 .-]{2,24}")) && heard.any { it.isLetter() } &&
        correct.matches(Regex("[a-zA-Z][a-zA-Z0-9 .+-]{1,31}")) &&
        !heard.equals(correct,true) && !Conversation.privateInput(heard)
}
