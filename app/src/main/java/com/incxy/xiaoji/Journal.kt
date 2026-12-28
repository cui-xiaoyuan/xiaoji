package com.incxy.xiaoji

internal data class Revision(val version: Int, val at: String, val body: String)
internal data class Edit(val mode: String, val text: String = "")
internal data class EditResult(val message: String, val saved: Boolean, val removed: Boolean = false)
internal class JournalRejected(val status: Int) : Exception()

internal object Journal {
    private val correction = Regex("^(?:大肥鱼[，, ]*)?(?:刚才|刚刚)?(?:我)?(?:说错了|说错啦|记错了|改错了|更正一下|更正刚才那条|(?:把)?刚才那条(?:记录)?改成|不对[，, ]*(?:是|应该是)|改成|改为)[，,。:：\\s]*(?:应该是|改成|改为|是)?[，,。:：\\s]*(.*)$")
    private val supplement = Regex("^(?:给刚才那条(?:记录)?)?(?:再)?补充(?:一下|一点)?[，,。:：\\s]*(.*)$")
    private val undo = Regex("^(?:帮我)?撤[销消](?:刚才|刚刚|上次|上一条|刚才那条|刚才那次|刚刚那条)?(?:的)?(?:记录|修改|更正|补充|操作|那条|那次修改)?$")
    private val mutation = Regex("^(?:请|帮我)?(?:删除|撤[销消]|更正|修改|改掉|取消记录|删掉)")
    fun command(input: String): Edit? {
        val text=input.trim().trimEnd('。','！','!','，',',')
        if (text.endsWith("吗") || text.endsWith('？') || text.endsWith('?')) return null
        if (undo.matches(text)) return Edit("undo")
        for ((regex,mode) in listOf(correction to "replace",supplement to "supplement")) {
            val match=regex.matchEntire(text) ?: continue
            val body=match.groupValues[1].trim()
            return Edit(mode,body)
        }
        return if (mutation.containsMatchIn(text)) Edit("clarify") else null
    }

    fun continuation(prompt:Edit, input:String):Edit? {
        val clean=Recall.clean(input)
        if (clean in setOf("取消","不改了","算了","没事","不补充了","不用改了","先不改","不用","取消修改") ||
            Recall.stop(input) || Recall.asks(input) || clean.isBlank()) return null
        val explicit=command(input)
        if (explicit!=null) return explicit.takeIf { it.mode==prompt.mode && it.text.isNotBlank() }
        if (Regex("^(帮我|记一下|记录|查|大肥鱼)").containsMatchIn(clean)) return null
        val content=input.trim().trimEnd('。','！','!').replaceFirst(Regex("^(应该是|是)[，, ]*"),"")
        if (content.isBlank()) return null
        return prompt.copy(text=content)
    }

    // Keep numeric and structured notes out of the general chat and polishing prompts.
    private val tag=Regex("^(?:帮我)?(?:记一下|记录一下|记录|记下|存一下|记一记|补记)?[，,：: ]*(?:(?:今天|昨天|前天)?(?:早上|早晨|今早|晨起)?(?:我的|我)?(?:体重|腰围|称了|称重|早饭|早餐|午餐|午饭|晚饭|晚餐|训练内容)|(?:灵感|工作|项目|随记|个人档案)[，,：: ]|(?:给|为)我的个人档案(?:新增|添加|补充))")
    fun structured(input:String) = tag.containsMatchIn(input) &&
        !Regex("什么|多少|[吗呢？?]|变化|情况|几次|几天|几斤|几公斤|怎么样|如何|有没有|哪里|为何|为什么|比上|对比|计划|应该|明天").containsMatchIn(input)

    fun acknowledgement(record: VoiceRecord): String = when(record.type) {
        "体重（kg）" -> "体重已记好"
        "腰围（cm）" -> "腰围已记好"
        "兴趣爱好" -> "已补充到个人档案"
        "早餐","午餐","晚餐","训练内容" -> record.type+"已记好"
        "工作","灵感","项目","随记" -> "已记入"+record.type
        else -> "已记录"
    }
}
