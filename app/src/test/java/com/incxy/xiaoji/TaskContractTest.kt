package com.incxy.xiaoji

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.LocalDate

class TaskContractTest {
    // Used by memory/test_task_contract.py. No device credentials or real records.
    @Test fun exportSyntheticSummaries() {
        val now = Instant.parse("2026-12-17T03:00:00Z").toEpochMilli()
        val dir = File("build/task-samples").apply { mkdirs() }
        fun finish(vararg commands: String): String {
            var task: TaskSession? = null
            for (command in commands) task = requireNotNull(Tasks.apply(task, command, now)?.next)
            val done = requireNotNull(Tasks.apply(task, "结束任务", now)?.completed)
            val note = done.note()
            File(dir,done.kind.name+".txt").writeText(note)
            return note
        }
        val workout = finish("开始训练","推胸，30公斤，12次","第二组一样","第二组改成十次","下一项高位下拉")
        assertEquals("训练内容：已完成推胸2组（30公斤12次、30公斤10次）",workout)
        val row = Entry("test","daily","2026-12-17","","","",
            mapOf("训练内容" to workout.substringAfter("：")),1,false,1)
        val plan = requireNotNull(Recall.plan("我今天训练了几天",null,LocalDate.parse(row.day)))
        assertTrue(Recall.answer(plan,listOf(row)).answer.contains("共 1 天"))
        assertTrue(finish("开始写日记","日记写下第一段。","日记，第二段。").contains("第一段。\n第二段。"))
        assertTrue(finish("新建购物清单","加上苹果、面包","买到了面包").contains("待买 苹果\n已买 面包"))
    }
}
