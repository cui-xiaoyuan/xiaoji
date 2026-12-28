package com.incxy.xiaoji

internal enum class Interrupt {
    Stop, Listen, Question;

    companion object {
        val stop = setOf("停","停停","停停停","停止","停下","停一下","好了","够了","可以了","行了","行了行了","别说了","停止回答","不用说了","别念了")
        val listen = setOf("等一下","等等","先等等","你听我说","我说","等一等","不对","不是这个意思","打住")
        private val correction = Regex("^(?:等一下|等等|先等等|你听我说|不对|不是这个意思)[，,。！! ]*")
        private val question = Regex("^(?:我问的是|我是说|换个|我想|我要|只看|帮我查|请问|再查|改成|告诉我|我指的是|那你|为什么|怎么|现在|重新|继续说)|呢$|吗$|什么|多少|哪[里个天]|几点|能不能")
        fun strip(text:String) = text.trim().replaceFirst(correction,"")
        fun detect(text:String, playback:String):Interrupt? {
            val heard = Recall.clean(text)
            val spoken = Recall.clean(playback)
            if (heard=="停" && spoken!="停") return Stop
            if (heard.isEmpty() || heard in spoken) return null
            if (heard in stop) return Stop
            if (heard in listen || WakeDialogue.verified(heard)) return Listen
            if (heard.length < 3) return null
            // Reject fuzzy fragments of our own speech before treating a question as external.
            val pairs = heard.windowed(2)
            if (pairs.count { it in spoken }*2 >= pairs.size) return null
            return if (question.containsMatchIn(heard) || correction.containsMatchIn(heard)) Question else null
        }
    }
}
