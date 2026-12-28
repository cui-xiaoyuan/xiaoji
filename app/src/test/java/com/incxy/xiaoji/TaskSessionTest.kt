package com.incxy.xiaoji

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class TaskSessionTest {
    private var now = Instant.parse("2026-12-17T03:00:00Z").toEpochMilli()
    private var task: TaskSession? = null
    private fun say(text: String): TaskStep {
        val step = checkNotNull(Tasks.apply(task,text,now)) { text }
        task = step.next
        return step
    }
    private val active get() = requireNotNull(task)

    @Test fun exampleFromDesign() {
        say("开始训练。")
        say("坐姿推胸，三十公斤，十二次。")
        now += 120_000
        say("第二组一样")
        assertEquals(2,active.sets.size)
        assertNotEquals(active.sets[0].id,active.sets[1].id)
        say("刚才第二组说错了，是十次。")
        assertEquals(listOf("30公斤12次","30公斤10次"),active.sets.map { it.amount() })
        say("下一项高位下拉")
        say("第二组一样")
        say("加一组")
        assertEquals(0,active.sets.size)
        val end = say("今天练完了")
        assertTrue(end.reply.contains("高位下拉还没记组数"))
        assertEquals("训练内容：已完成坐姿推胸2组（30公斤12次、30公斤10次）",end.completed?.note())
        assertNull(task)
        assertNull(say("今天练完了").completed)
    }

    @Test fun multipleInOneTurnAndUndo() {
        say("开始训练，推胸，30.5kg，12次。")
        val before = active.lines
        say("四组，每组十二次")
        assertEquals(5,active.lines.size)
        assertEquals("12次",active.sets.last().amount())
        say("撤销上一步")
        assertEquals(before,active.lines)
        say("共做了四组")
        say("共做了四组")
        assertEquals(4,active.lines.size)
        assertEquals("只记组数",active.sets.last().amount())
        say("刚才这组是十次")
        assertEquals("10次",active.sets.last().amount())
        say("撤销上一组")
        assertEquals(3,active.lines.size)
    }

    @Test fun noDriftOnRepeatedOrMissingOrdinal() {
        say("开始训练")
        say("推胸，三十二点五公斤，十二次")
        say("第一组一样")
        say("第三组十次")
        say("第三组改成十次")
        assertEquals(1,active.lines.size)
        assertEquals("32.5公斤12次",active.lines.single().amount())
        say("下一项跪姿平板支撑")
        say("三十秒")
        assertEquals("30秒",active.sets.single().amount())
    }

    @Test fun pauseIdleAndDateChange() {
        say("开始训练")
        say("推胸十次")
        say("暂停")
        say("第二组一样")
        assertEquals(1,active.lines.size)
        say("继续训练")
        now += 45*60_000
        say("第二组一样")
        assertEquals(1,active.lines.size)
        say("继续")
        say("第二组一样")
        now = Instant.parse("2026-12-17T16:00:00Z").toEpochMilli()
        assertTrue(say("继续训练").reply.contains("跨天"))
        say("第三组一样")
        assertEquals(2,say("结束训练").completed!!.lines.size)
    }

    @Test fun unrelatedSpeechStaysOutsideTask() {
        say("开始训练")
        for (s in listOf("记一下，备用钥匙在餐桌","昨天训练了多久","天气怎么样","今天早上体重八十公斤",
            "灵感，改个名字","推胸怎么练","我明天准备做推胸十次","刚才说错了，是十次","我上周练了几天")) {
            assertNull(s,Tasks.apply(task,s,now))
        }
        assertNull(say("结束训练").completed)
    }

    @Test fun shoppingMatchesWholeNames() {
        say("新建购物清单")
        say("加上牛奶、酸奶，面包")
        say("加上牛奶")
        say("买到了奶")
        assertFalse(active.lines.any { it.checked })
        say("买到了牛奶")
        assertEquals("酸奶、面包。",say("还要买什么？").reply)
        say("移除面包")
        assertEquals("随记：购物清单\n已买 牛奶\n待买 酸奶",say("结束购物清单").completed!!.note())
    }

    @Test fun diaryRequiresExplicitParagraphs() {
        say("开始写日记")
        say("日记，今天去散步了。")
        say("开始训练")
        assertEquals(TaskKind.Diary,active.kind)
        assertNull(Tasks.apply(task,"今天星期几",now))
        say("日记追加第二段。")
        assertEquals("随记：日记\n今天去散步了。\n第二段。",say("保存日记").completed!!.note())
    }

    @Test fun chainedSetsAreAtomic() {
        say("开始训练。坐姿推胸，三十公斤，十二次。第二组一样")
        assertEquals(2,active.lines.size)
        say("第三组十次，第五组一样")
        assertEquals(2,active.lines.size)
        say("撤销上一步")
        assertTrue(active.lines.isEmpty())
    }

    @Test fun relativeSetNames() {
        say("开始训练模式")
        say("推胸十二次")
        say("下一组一样")
        say("上一组改成十一次")
        say("这一组是九次")
        assertEquals(listOf("12次","9次"),active.lines.map { it.detail })
        say("再来一组")
        assertEquals(3,active.lines.size)
        say("撤销上一组")
        assertEquals(2,active.lines.size)
    }
}
