package com.incxy.xiaoji

import org.junit.Assert.*
import org.junit.Test
import java.time.ZonedDateTime

class ReminderTest {
    private val now = ZonedDateTime.parse("2026-12-18T10:20:15+08:00[Asia/Shanghai]")
    private val ms = now.toInstant().toEpochMilli()
    private fun parse(text: String) = ReminderParser.parse(text,now)
    private fun add(text: String) = (parse(text) as ReminderCommand.Add).item
    private fun at(day: Int,hour: Int,minute: Int = 0) =
        now.withDayOfMonth(day).withHour(hour).withMinute(minute).withSecond(0).toInstant().toEpochMilli()

    @Test fun clocksAndDurations() {
        assertEquals(at(19,15),add("请帮我明天下午三点提醒我取快递。").next)
        assertEquals(at(19,15,30),add("提醒我，明天下午三点半，取快递").next)
        assertEquals(at(18,23,5),add("今天 23:05 提醒我睡觉").next)
        assertEquals(at(19,8,15),add("明早八点一刻提醒我出门").next)
        assertEquals(at(18,18,45),add("下午六点三刻提醒我做饭").next)
        assertEquals(at(19,8),add("八点提醒我浇花").next)
        assertEquals(at(20,10,12),add("后天十点十二分提醒我开会").next)
        assertEquals(ms+600_000,add("十分钟后提醒我喝水").next)
        assertEquals(ms+1_800_000,add("提醒我半小时后休息").next)
        assertEquals(ms+7_200_000,add("过两个小时后提醒我散步").next)
        assertEquals("取快递",add("明天15:00提醒我取快递").title)
    }
    @Test fun recurrenceAndWeekBoundaries() {
        assertEquals(at(21,9),add("工作日早上九点提醒我签到").next)
        assertEquals(at(25,9),add("每周五上午九点提醒我签到").next)
        assertEquals(at(18,15),add("周五下午三点提醒我交材料").next)
        assertEquals(at(21,9),add("下周一九点提醒我开会").next)
        assertEquals(at(20,9),add("星期天九点提醒我买菜").next)
        assertEquals(Frequency.Daily,add("每天晚上八点提醒我散步").frequency)
        assertEquals(Frequency.Once,add("下周一九点提醒我开会").frequency)
    }
    @Test fun ambiguousOrInvalidDoesNotSave() {
        for (s in listOf("提醒我明天交材料","提醒我取快递","今天八点提醒我浇花","明天25:05提醒我开会",
            "明天12:61提醒我开会","零分钟后提醒我喝水","明天八点和九点提醒我吃饭","每天早上提醒我跑步",
            "提醒我明天九点","明天下午三点提醒我买菜吗？","每天九点半小时后提醒我开会"))
            assertTrue(s,parse(s) is ReminderCommand.Help)
    }
    @Test fun clarifyAndDoNotHijackNotes() {
        val prompt=(parse("提醒我明天交材料") as ReminderCommand.Help).pending
        val follow=(ReminderParser.parse("下午三点",now,prompt) as ReminderCommand.Add).item
        assertEquals(at(19,15),follow.next)
        assertEquals("交材料",follow.title)
        for (s in listOf("记一下明天提醒我买菜","日记，今天妈妈提醒我早睡","第二组一样","明天下午三点有什么安排","我是谁","撤销上一步"))
            assertNull(s,parse(s))
        assertNull(ReminderParser.parse("开始训练",now,prompt))
        assertNull(ReminderParser.parse("明天下午三点天气怎么样",now,prompt))
        assertEquals("买牛奶、面包和 A4 纸",add("明天九点提醒我买牛奶、面包和 A4 纸").title)
        assertEquals(at(21,9),add("周一到周五早上九点提醒我读书").next)
        assertTrue(parse("有哪些提醒") is ReminderCommand.ListOpen)
        assertTrue(add("添加待办寄快递").todo)
        assertEquals("取快递",(ReminderParser.parse("明天下午三点取快递",now,typed=true) as ReminderCommand.Add).item.title)
    }
    @Test fun clarifyPeriodOrConvertToTodo() {
        val prompt=(parse("明天下午提醒我买牛奶、面包") as ReminderCommand.Help).pending
        fun follow(s: String) = (ReminderParser.parse(s,now,prompt) as ReminderCommand.Add).item
        assertEquals(at(19,15),follow("三点").next)
        assertEquals(at(19,15),follow("下午三点").next)
        assertEquals(at(19,15),follow("15:00").next)
        assertEquals("买牛奶、面包",follow("添加待办").title)
        assertTrue(follow("添加待办").todo)
    }

    @Test fun onlyExplicitCompletionClearsDueAndRetainsRepeat() {
        val r=add("每周五下午三点提醒我买菜")
        val book=ReminderBook(listOf(r))
        val finish=parse("完成提醒买菜")!!
        assertFalse(book.apply(finish,ms).second.changed)
        val due=book.advance(at(18,15))
        assertEquals(at(18,15),due.items.single().due)
        assertEquals(at(25,15),due.alarm)
        assertEquals(due,due.advance(at(18,16)))
        val done=due.apply(finish,at(18,16)).first
        assertNull(done.items.single().due)
        assertEquals(at(25,15),done.alarm)
        assertTrue(done.apply(parse("取消提醒买菜")!!,ms).first.items.isEmpty())
    }
    @Test fun duplicateStaleAndAmbiguousOperations() {
        val a=add("十分钟后提醒我喝水")
        val b=add("半小时后提醒我喝水")
        val book=ReminderBook(listOf(a))
        assertFalse(book.apply(parse("十分钟后提醒我喝水")!!,ms).second.changed)
        val two=book.apply(ReminderCommand.Add(b),ms).first
        assertFalse(two.apply(parse("取消提醒喝水")!!,ms).second.changed)
        val changed=book.apply(ReminderCommand.Replace(a,b),ms).first
        assertEquals(a.id,changed.items.single().id)
        assertFalse(changed.apply(ReminderCommand.Change(false,"喝水",a),ms).second.changed)
        assertNull(changed.advance(a.next!!).items.single().due)
        assertEquals(b.next,changed.advance(b.next!!).items.single().due)
        assertTrue(changed.advance(b.next!!).apply(parse("完成提醒喝水")!!,b.next!!).first.items.isEmpty())
    }
    @Test fun missedDaysCollapseAndWeekdaysSkipWeekend() {
        val r=add("工作日下午三点提醒我签到")
        assertEquals(at(21,15),r.advance(at(18,15)).next)
        val overdue=r.advance(at(27,20))
        assertEquals(at(25,15),overdue.due)
        assertEquals(at(28,15),overdue.next)
    }
    @Test fun noMorningCatchupOrLateNotification() {
        val q=QuietHours()
        fun ok(t: Long,n: Long=t)=Reminders.mayNotify(t,n,q,now.zone)
        assertFalse(ok(at(18,22)))
        assertFalse(ok(at(18,21,59),at(18,22)))
        assertFalse(ok(at(19,6,59),at(19,7)))
        assertFalse(ok(at(18,8),at(18,8,2)))
        assertTrue(Reminders.mayNotify(at(18,8),at(18,8,15),q,now.zone,fromAlarm=true))
        assertFalse(Reminders.mayNotify(at(18,8),at(18,8,15),QuietHours(485,490),now.zone,fromAlarm=true))
        assertFalse(Reminders.mayNotify(at(18,8),at(18,9),q,now.zone,fromAlarm=true))
        assertTrue(ok(at(18,7)))
        assertTrue(ok(at(18,21,59)))
        assertFalse(Reminders.mayNotify(ms,ms,QuietHours(0,0),now.zone))
    }
}
