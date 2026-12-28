package com.incxy.xiaoji

import java.time.ZonedDateTime
import java.time.temporal.TemporalAdjusters

/** Restrict commands to explicit reminder grammar so notes, diary entries and workout sets stay untouched. */
internal object ReminderParser {
    private const val num = "[零〇一二两三四五六七八九十0-9]{1,4}"
    private const val day = "今天|明天|后天|今晚|明早|每天|每日|工作日|每个工作日|周一到周五|周一至周五|(?:每|下)?(?:周|星期)[一二三四五六日天1-7]"
    private const val period = "凌晨|早上|上午|中午|下午|傍晚|晚上"
    private val relative = Regex("^(?:过)?(半|$num)(分钟|小时|个小时)(?:以)?后")
    private val clock = Regex("^($day)?($period)?($num)(?:[:：]([0-9]{2})|[点时](半|一刻|三刻|整|(?:$num)分?)?)")
    private val timeStart = Regex("^(?:$day|$period|过?(?:半|$num)(?:点|时|分钟|小时|个小时|[:：]))")
    private val change = Regex("^(取消|删除|完成)(?:一下)?(?:提醒|待办)[，,：: ]*(.+)$")
    private val todo = Regex("^(?:新增|添加|加入|新建)?待办(?:事项)?[，,：: ]*(.*)$")
    private val ask = Regex("^(?:查看|看看|查询|列出|我有|还有|有|我的)?(?:哪些|什么)?(?:提醒和待办|提醒|待办)(?:列表|清单|有哪些|有什么|还有哪些|事项有哪些)?$")
    private val punctuation = " ，,、。！!：:"
    private const val help = "没有设置。请说具体时间和内容，例如明天下午三点提醒我取快递。"

    private fun number(s: String): Int? {
        s.toIntOrNull()?.let { return it }
        val digits = "零一二三四五六七八九"
        val n = s.replace('两','二').replace('〇','零')
        if (n.all { it in digits }) return n.map { digits.indexOf(it) }.joinToString("").toIntOrNull()
        if (!Regex("[一二三四五六七八九]?十[一二三四五六七八九]?").matches(n)) return null
        return (n.substringBefore('十').firstOrNull()?.let { digits.indexOf(it) } ?: 1) * 10 +
            (n.substringAfter('十').firstOrNull()?.let { digits.indexOf(it) } ?: 0)
    }

    private fun compact(s: String) = s.replace(Regex("[，,、\\s]"),"")
    private data class Parsed(val at: ZonedDateTime, val frequency: Frequency, val rest: String)
    private fun parseTime(s: String, now: ZonedDateTime): Parsed? {
        relative.find(s)?.let {
            val (amount, unit) = it.destructured
            val minutes = if (amount == "半" && unit != "分钟") 30
                else (number(amount) ?: return null) * if (unit == "分钟") 1 else 60
            if (minutes !in 1..10080) return null
            return Parsed(now.plusMinutes(minutes.toLong()), Frequency.Once, s.drop(it.value.length))
        }
        val match = clock.find(s) ?: return null
        val (date, part, h, digital, m) = match.destructured
        var hour = number(h) ?: return null
        val minutes = when (val raw = digital.ifEmpty { m }) {
            "", "整" -> 0
            "半" -> 30
            "一刻" -> 15
            "三刻" -> 45
            else -> number(raw.removeSuffix("分")) ?: return null
        }
        if (hour !in 0..23 || minutes !in 0..59) return null
        when (part.ifEmpty { when (date) { "今晚" -> "晚上"; "明早" -> "早上"; else -> "" } }) {
            "下午","傍晚","晚上","中午" -> {
                if (hour !in 1..12) return null
                if (hour < 12) hour += 12 else if (part == "晚上" || date == "今晚") return null
            }
            "凌晨","早上","上午" -> {
                if (hour > 12) return null
                if (hour == 12 && part == "凌晨") hour = 0
            }
        }
        var target = now.toLocalDate()
        var frequency = Frequency.Once
        val weekdays = date.endsWith("工作日") || date in setOf("周一到周五","周一至周五")
        val week = !weekdays && (date.contains("周") || date.contains("星期"))
        when {
            date == "明天" || date == "明早" -> target = target.plusDays(1)
            date == "后天" -> target = target.plusDays(2)
            date == "每天" || date == "每日" -> frequency = Frequency.Daily
            weekdays -> frequency = Frequency.Weekdays
            week -> {
                val weekday = "一二三四五六日".indexOf(date.last().let { if (it=='天') '日' else it }) + 1
                val value = if (weekday > 0) weekday else date.last().digitToInt()
                val wanted = java.time.DayOfWeek.of(value)
                if (date.startsWith("每")) frequency = Frequency.Weekly
                target = if (date.startsWith("下")) target.plusWeeks(1).with(wanted)
                    else target.with(TemporalAdjusters.nextOrSame(wanted))
            }
        }
        var at = target.atTime(hour,minutes).atZone(now.zone)
        if (at <= now) {
            at = when {
                week -> at.plusWeeks(1)
                date.isBlank() || frequency != Frequency.Once -> at.plusDays(1)
                else -> return null
            }
        }
        if (frequency == Frequency.Weekdays) while (at.dayOfWeek.value > 5) at = at.plusDays(1)
        return Parsed(at,frequency,s.drop(match.value.length))
    }

    fun parse(text: String, now: ZonedDateTime = ZonedDateTime.now(), pending: MissingTime? = null,
              typed: Boolean = false): ReminderCommand? {
        val raw = text.trim { it in punctuation || it.isWhitespace() }
            .replaceFirst(Regex("^(?:请)?(?:帮我|给我)?(?:设置一个|设置|设个)?[，, ]*"),"")
        val s = compact(raw).trimEnd('？','?')
        if (ask.matches(s) || s in setOf("待办事项","查看待办事项","待办事项是什么","有哪些待办事项"))
            return ReminderCommand.ListOpen
        if (pending != null && s in setOf("添加待办","改成待办","只记待办"))
            return ReminderCommand.Add(Reminder(pending.title))
        if (pending != null && s in setOf("算了","取消","不设了"))
            return ReminderCommand.Help("好的，没有设置。")
        change.matchEntire(raw)?.let {
            return ReminderCommand.Change(it.groupValues[1]=="完成",it.groupValues[2].trim())
        }
        todo.matchEntire(raw)?.let { return ReminderCommand.Add(Reminder(it.groupValues[1].trim())) }
        if (s.startsWith("取消提醒") || s.startsWith("完成提醒")) return ReminderCommand.Help("请说出完整名称。")
        val marker = listOf("提醒我","提醒一下我","提醒一下","提醒").firstOrNull { it in s }
        val before = marker?.let { s.substringBefore(it) }.orEmpty()
        val explicit = marker != null && (before.isEmpty() || timeStart.containsMatchIn(before))
        if (!explicit && !typed && (pending == null || !timeStart.containsMatchIn(s))) return null
        if (!typed && !explicit && pending != null && parseTime(s,now)?.rest != "") return null
        if (s.length > 180 || raw.endsWith("？") || raw.endsWith("?") || s.endsWith("吗"))
            return ReminderCommand.Help(help)
        val after = if (explicit) s.substringAfter(marker!!) else s
        val timeText = if (before.isNotEmpty() && explicit) before else after
        val parsed = parseTime(timeText,now)
        if (parsed == null) {
            val prefix = Regex("^($day)?($period)?").find(timeText)!!.value
            val title = if (explicit && before.isNotEmpty()) after else timeText.drop(prefix.length)
            if (explicit && title.isNotBlank() && !timeStart.containsMatchIn(title) &&
                (before.isEmpty() || before == prefix) && !Regex("[0-9点时分周月号]").containsMatchIn(title))
                return ReminderCommand.Help("还没设置。请补充具体时间，或说添加待办。",MissingTime(prefix,originalTitle(raw,title)))
            return ReminderCommand.Help(help)
        }
        if (explicit && before.isNotEmpty() && parsed.rest.isNotEmpty()) return ReminderCommand.Help(help)
        val title = when {
            explicit && before.isNotEmpty() -> after
            !explicit && pending != null && parsed.rest.isEmpty() -> {
                val prefix = when {
                    Regex("^($day)").containsMatchIn(s) || relative.containsMatchIn(s) -> ""
                    Regex("^($period)").containsMatchIn(s) || ':' in s || '：' in s ->
                        Regex("^($day)").find(pending.prefix)?.value.orEmpty()
                    else -> pending.prefix
                }
                return parse(prefix+s+"提醒我"+pending.title,now)
            }
            else -> parsed.rest
        }.trim { it in punctuation }
        if (title.isBlank() || timeStart.containsMatchIn(title) || title.contains("提醒我") ||
            title.startsWith("分") || title.startsWith("后") || title.startsWith("秒"))
            return ReminderCommand.Help(help)
        return ReminderCommand.Add(Reminder(originalTitle(raw,title),parsed.at.toInstant().toEpochMilli(),parsed.frequency,now.zone.id))
    }

    // Match on compact ASR text, keep the original spelling and separators of the title.
    private fun originalTitle(raw: String, title: String): String {
        var start = raw.length
        var count = 0
        while (start > 0 && count < title.length) {
            val ch = raw[--start]
            if (!ch.isWhitespace() && ch != '，' && ch != ',' && ch != '、') count++
        }
        return raw.substring(start)
    }
}
