package com.incxy.xiaoji

import java.time.*
import java.time.format.DateTimeFormatter
import java.util.UUID

internal enum class Frequency(val label: String) {
    Once("单次"), Daily("每天"), Weekdays("周一至周五"), Weekly("每周")
}

internal data class Reminder(
    val title: String, val next: Long? = null, val frequency: Frequency = Frequency.Once,
    val zone: String = ZoneId.systemDefault().id, val due: Long? = null,
    val id: String = UUID.randomUUID().toString(), val version: Int = 1
) {
    val todo get() = next == null && due == null
    val repeating get() = frequency != Frequency.Once
    val canFinish get() = !repeating || due != null
    fun label(time: Long, local: ZoneId = ZoneId.systemDefault()): String {
        val at = Instant.ofEpochMilli(time).atZone(ZoneId.of(zone))
        return at.format(DateTimeFormatter.ofPattern("M月d日 HH:mm")) +
            (if (zone == local.id) "" else " $zone")
    }

    // Keep one outstanding occurrence per series. Advance from the intended wall time, never from delivery.
    fun advance(now: Long): Reminder {
        val first = next ?: return this
        if (first > now) return this
        if (!repeating) return copy(next = null, due = first, version = version + 1)
        val start = Instant.ofEpochMilli(first).atZone(ZoneId.of(zone))
        val today = Instant.ofEpochMilli(now).atZone(start.zone).toLocalDate()
        fun matches(day: LocalDate) = when (frequency) {
            Frequency.Weekly -> day.dayOfWeek == start.dayOfWeek
            Frequency.Weekdays -> day.dayOfWeek.value <= 5
            else -> true
        }
        fun timestamp(day: LocalDate) = day.atTime(start.toLocalTime()).atZone(start.zone).toInstant().toEpochMilli()
        var day = today
        while (!matches(day) || timestamp(day) > now) day = day.minusDays(1)
        val latest = timestamp(day)
        do { day = day.plusDays(1) } while (!matches(day))
        return copy(next = timestamp(day), due = latest, version = version + 1)
    }
}

internal data class MissingTime(val prefix: String, val title: String)

internal sealed interface ReminderCommand {
    data class Add(val item: Reminder) : ReminderCommand
    data class Change(val finish: Boolean, val title: String, val expected: Reminder? = null) : ReminderCommand
    data class Replace(val expected: Reminder, val item: Reminder) : ReminderCommand
    data class Help(val message: String, val pending: MissingTime? = null) : ReminderCommand
    data object ListOpen : ReminderCommand
}
internal data class ReminderResult(val message: String, val changed: Boolean = false, val pending: MissingTime? = null)
internal data class ReminderBook(val items: List<Reminder> = emptyList()) {
    val ordered get() = items.sortedWith(compareBy<Reminder> { it.due == null }.thenBy { it.due ?: it.next ?: Long.MAX_VALUE })
    val alarm get() = items.mapNotNull { it.next }.minOrNull()
    fun advance(now: Long) = ReminderBook(items.map { it.advance(now) })

    fun apply(cmd: ReminderCommand, now: Long): Pair<ReminderBook, ReminderResult> {
        fun say(text: String) = this to ReminderResult(text)
        fun update(rows: List<Reminder>, text: String) = ReminderBook(rows) to ReminderResult(text,true)
        val conflict = "列表已变化，请重新选择。"
        when (cmd) {
            is ReminderCommand.Help -> return this to ReminderResult(cmd.message, pending = cmd.pending)
            ReminderCommand.ListOpen -> {
                if (items.isEmpty()) return say("暂时没有提醒或待办。")
                return say("共${items.size}项。" + ordered.take(5).joinToString("。") {
                    val time = when {
                        it.due != null -> "待查看"
                        it.next != null -> it.label(it.next)
                        else -> "待办"
                    }
                    "$time，${it.title}"
                } + if (items.size > 5) "。其余请到提醒页查看。" else "。")
            }
            is ReminderCommand.Change -> {
                val item = cmd.expected?.let { if (it !in items) return say(conflict) else it }
                    ?: items.filter { it.title == cmd.title }.let {
                        if (it.size > 1) return say("有多项同名，请到提醒页选择。")
                        it.singleOrNull() ?: return say("找不到这个名称，请到提醒页查看。")
                    }
                if (!cmd.finish) return update(items - item,"已取消${item.title}。")
                if (!item.canFinish) return say("本次还没到时间。如需停止重复，请取消提醒。")
                if (!item.repeating) return update(items - item,"已完成${item.title}。")
                return update(items.map { if (it == item) it.copy(due=null,version=it.version+1) else it },
                    "已完成本次${item.title}，下次照常提醒。")
            }
            is ReminderCommand.Add, is ReminderCommand.Replace -> {
                val old = (cmd as? ReminderCommand.Replace)?.expected
                if (old != null && old !in items) return say(conflict)
                val r = if (cmd is ReminderCommand.Add) cmd.item else (cmd as ReminderCommand.Replace).item
                if (r.title.isBlank() || r.title.length > 100) return say("请填写 1 到 100 字的内容。")
                if (r.next != null && r.next <= now) return say("时间已经过去，请重新设置。")
                if (items.any { it != old && it.title == r.title && it.next == r.next && it.frequency == r.frequency && it.due == r.due })
                    return say("列表里已经有相同的项目了。")
                if (old == null && items.size >= 200) return say("已有 200 项，请先清理完成的项目。")
                val rows = if (old == null) items + r else items.map {
                    if (it == old) r.copy(id=it.id,version=it.version+1) else it
                }
                val message = if (r.next == null) "已加入待办，${r.title}。"
                    else "已设${r.frequency.label}提醒，${r.label(r.next)}，${r.title}。"
                return update(rows,message)
            }
        }
    }
}
