package com.incxy.xiaoji

internal enum class Interrupt {
    Stop, Listen, Question;

    companion object {
        val stop = setOf("停","停停","停停停","停止","停下","停一下","好了","够了","可以了","行了","行了行了","别说了","停止回答","不用说了","别念了",
            "先停","先停下","先停一下","停一停","暂停","停止播报","停止朗读","别读了","不要读了","别讲了","先别说了","不用念了","别再说了","打断一下","闭嘴")
        val listen = setOf("等一下","等等","先等等","你听我说","我说","等一等","不对","不是这个意思","打住","听我说","等会儿","等下","我插一句","先听我说","我还没说完")
        private val correction = Regex("^(?:等一下|等等|先等等|等下|等一等|你听我说|先听我说|听我说|我插一句|不对|不是这个意思|打住|停一下|先停一下|先停下|先停|别说了|别念了)[，,。！!、 ]*")
        private val question = Regex("^(?:我问的是|我是说|换个|我想|我要|只看|帮我|请问|再查|改成|改为|换成|告诉我|我指的是|那你|为什么|怎么|现在|重新|继续说|那明天|那昨天|那下周|讲重点|说重点|简短|简单说|说慢|说快|少说|直接说|换个话题|还有|具体|展开|只说)|呢$|吗$|什么|多少|哪[里个天]|几点|能不能")
        private val shortStop = Regex("^(?:请|你|先)?(?:停|停下|停一下|停一停|别说了|别读了|不用说了)(?:吧|啊|呀)?$")
        private val command = (stop + listen + setOf("听一下","降重点")).sortedByDescending(String::length)
        fun strip(text:String) = WakeDialogue.strip(text).trim().replaceFirst(correction,"")

        // The rolling window can straddle two TTS chunks and contain both voices.
        // Only remove a matching edge; shared words inside a real question must survive.
        fun separate(text:String, playback:String):String {
            val spoken=Recall.clean(playback)
            val raw=text.trim()
            val heard=Recall.clean(raw)
            if (heard.isBlank() || spoken.isBlank()) return raw
            if (heard=="停" && spoken!="停") return raw
            if (heard in spoken) return ""
            if (heard in command) return raw
            if (heard.startsWith("停") && heard.drop(1) in spoken && "停" !in spoken) return "停"
            val pos=raw.indices.filter { raw[it].isLetterOrDigit() }
            if (pos.size!=heard.length) return raw
            if (heard.startsWith("等一下") && heard.drop(3) in spoken && "等一下" !in spoken) return "等一下"
            val parts=heard.take(32)
            for (n in minOf(parts.length,heard.length-1) downTo 1) {
                val rest=heard.drop(n)
                if (parts.take(n) in spoken && (rest in command || n>=2 &&
                    (question.containsMatchIn(rest) || correction.containsMatchIn(rest) || WakeDialogue.verified(rest) || EventRecall.explicit(rest))))
                    return raw.substring(pos[n])
            }
            // Very short control words are often surrounded by two pieces of echo.
            for (word in command) {
                val i=heard.indexOf(word)
                if (i>=0 && word !in spoken && heard.removeRange(i,i+word.length) in spoken) return word
            }
            return raw
        }

        fun detect(text:String, playback:String):Interrupt? {
            val heard = Recall.clean(separate(text,playback))
            val spoken = Recall.clean(playback)
            if (heard.isEmpty()) return null
            if (heard in stop || shortStop.matches(heard) || heard=="听一下" && "停一下" !in spoken) return Stop
            if (heard in listen || WakeDialogue.nameOnly(heard) && WakeDialogue.verified(heard)) return Listen
            if (heard.length < 2) return null
            val pairs = heard.windowed(2)
            val overlap=pairs.count { it in spoken }
            if (overlap*2>=pairs.size && (overlap*4>=pairs.size*3 ||
                    !Regex("^(?:那|换成|改成|我问的是|不对|等一下)").containsMatchIn(heard))) return null
            return if (question.containsMatchIn(heard) || correction.containsMatchIn(heard) ||
                WakeDialogue.verified(heard) || EventRecall.explicit(heard) || heard=="降重点" ||
                Conversation.repeatAnswer(heard) || Conversation.asksSource(heard)) Question else null
        }
    }
}

/** Called on the recorder thread. Energy schedules a local decode, never an action. */
internal class PlaybackWindow {
    private var start = -1L
    private var lastSound = -1L
    private var next = 0L
    private var dueEnd = false
    private var loudFrames = 0
    fun next(now:Long, samples:FloatArray, voice:Boolean, ended:Boolean, busy:Boolean):Long? {
        var energy=0f
        for (sample in samples) energy+=sample*sample
        val loud = energy > .000016f * samples.size
        loudFrames=if (loud) (loudFrames+1).coerceAtMost(4) else 0
        if (voice || loudFrames>=3) {
            if (start<0) start=now
            lastSound=now
        }
        if (ended || start>=0 && now-lastSound>=120) dueEnd=true
        if (busy || !dueEnd && (start<0 || now<next || now-start<160)) return null
        val window=if (start<0) 760L else (now-start+320).coerceIn(540L,1360L)
        if (dueEnd) { start=-1; dueEnd=false }
        next=now+280
        return window
    }
}
