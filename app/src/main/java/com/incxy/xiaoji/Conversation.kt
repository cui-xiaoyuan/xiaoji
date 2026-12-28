package com.incxy.xiaoji

internal enum class WebRoute { Off, Search, Decide }

internal object Conversation {
    private val personal = Regex("我的|我之前|我上次|我以前|提醒我|待办|记忆|备用码|验证码|密钥|我把|我放|个人档案|你记得|日记|笔记|体重|腰围|健身|训练|病历|密码|手机号|身份证|地址是|记一下|记下来|帮我记|我刚才|我今天|我昨天|我家|[0-9]{8,}")
    private val avoid = Regex("(?:别|不要|不用|无需|禁止|不许|不能|不)(?:再)?(?:上网|联网|搜|查)|离线回答")
    private val live = Regex("联网|上网|网上|天气|气温|温度|多少度|几度|热不热|冷不冷|热吗|冷吗|下雨|降雨|带伞|台风|空气质量|雾霾|限行|新闻|热搜|最新|实时|股价|股票|汇率|油价|金价|比分|赛程|开奖|票房|发布会|价格|降价|多少钱|查一下|帮我查|查查|查询|搜一下|搜搜|搜索|百度|谷歌|官网|网址|最近.*(发布|更新)")
    private val location = Regex("^(?:帮我|给我)?(?:查一下|查查|查询)?(?:我把|我的)?(.{2,30}?)(?:放在?哪[儿里]?|放到哪里|放哪去了)(?:了|呢|啊)?$")
    private val follow = Regex("^(那|还有|换成|改成|只看|我只想|我问的是|我是说|它|这个|那个)|明天|后天|周末|呢[？?。]?$|降价")
    fun lookup(text:String, previous:Lookup?):Lookup? {
        val q = Recall.clean(text)
        location.matchEntire(q)?.let { return Lookup("all",keyword=it.groupValues[1]) }
        return Recall.plan(text,previous)
    }
    fun allowActions(interrupted:Boolean,text:String,webFollowUp:Boolean=false) =
        !interrupted && !(webFollowUp && text.startsWith("改成"))

    fun query(topic:String?,text:String,enabled:Boolean):String =
        if (topic!=null && enabled && follow.containsMatchIn(text) && !privateInput(text) &&
            !avoid.containsMatchIn(text) && lookup(text,null)==null) "$topic。追问，$text" else text

    fun privateInput(text:String) = EventRecall.explicit(text) || personal.containsMatchIn(text) ||
        (text.contains("记录") && !Regex("更新记录|发布记录|世界记录").containsMatchIn(text))
    fun route(text:String, enabled:Boolean):WebRoute = when {
        !enabled || privateInput(text) || avoid.containsMatchIn(text) || lookup(text,null)!=null -> WebRoute.Off
        live.containsMatchIn(text) -> WebRoute.Search
        Recall.asks(text) || Regex("介绍|说说|讲讲|看看|帮我|推荐|比较").containsMatchIn(text) -> WebRoute.Decide
        else -> WebRoute.Off
    }
}
