package com.incxy.xiaoji

/** Local pointers survive the short listening timeout. Never export this buffer into AI prompts. */
internal class RecentDialogue {
    private data class Last(val at:Long,val user:String,val reply:String,val lookup:Lookup?,val time:Long=System.currentTimeMillis())
    @Volatile private var last:Last?=null
    fun clear() { last=null }
    fun note(at:Long,id:String) {
        last=Last(at,"","",Lookup("event",focus=id))
    }
    fun answered(at:Long,user:String,reply:String,lookup:Lookup?) {
        if (!EventRecall.asksLast(Recall.clean(user))) last=Last(at,user,reply,lookup)
    }
    private fun current(at:Long)=last?.takeIf { at-it.at in 0..300_000 }
    fun previous(at:Long,text:String):Lookup? {
        val q=Recall.clean(text)
        if (!Regex("^(?:那|再上|上一次|上一条|几点|什么时候|啥时候|哪天|刚才|刚刚|是几点|我什么时候说的)").containsMatchIn(q)) return null
        return current(at)?.lookup
    }
    fun mention(at:Long,plan:Lookup):Finding? {
        val saved=current(at) ?: return null
        if (saved.lookup!=null || plan.topic!="event" || plan.focus.isNotEmpty() || plan.offset>0 ||
            Recall.asks(saved.user) || !EventRecall.matches(saved.user,plan.keyword)) return null
        val label=EventRecall.time(saved.time)
        if (plan.dates?.includes(label.take(10))==false) return null
        return Finding("$label 你说过「${saved.user.take(140)}」。这句话没有存成笔记。","最近对话 · 仅本机")
    }
    fun quote(at:Long,input:String):Finding? {
        val q=Recall.clean(input)
        val saved=current(at) ?: return null
        if (!EventRecall.asksLast(q) || !Regex("刚才|刚刚|上句话|上一句").containsMatchIn(q)) return null
        val assistant=Regex("^(?:(?:刚才|刚刚)?你(?:刚才|刚刚)?(?:说|回答))").containsMatchIn(q)
        if (!assistant && !Regex("说|聊|问").containsMatchIn(q)) return null
        val text=if (assistant) saved.reply else saved.user
        if (text.isBlank()) return null
        return Finding((if(assistant) "我刚才回答的是" else "刚才我听到你说")+ "「"+text.take(140)+"」。","最近对话 · 仅本机")
    }
}
