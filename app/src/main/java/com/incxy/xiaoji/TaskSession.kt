package com.incxy.xiaoji

import java.time.Instant
import java.time.ZoneId
import java.util.UUID

internal enum class TaskKind(val title: String, val start: String, val example: String) {
    Workout("训练", "开始训练", "推胸，三十公斤，十二次"),
    Shopping("购物清单", "新建购物清单", "加上牛奶、面包"),
    Diary("日记", "开始写日记", "日记，今天在河边散步")
}

internal data class TaskLine(
    val name: String, val detail: String = "", val load: String = "",
    val checked: Boolean = false, val id: String = UUID.randomUUID().toString()
) {
    fun amount() = (load + detail).ifBlank { "只记组数" }
}

internal data class TaskBody(val exercise: String = "", val lines: List<TaskLine> = emptyList())

internal data class TaskSession(
    val kind: TaskKind, val started: Long, val touched: Long = started,
    val paused: Boolean = false, val body: TaskBody = TaskBody(), val previous: TaskBody? = null,
    val id: String = UUID.randomUUID().toString(), val version: Int = 1
) {
    val lines get() = body.lines
    val exercise get() = body.exercise
    val sets get() = lines.filter { it.name == exercise }
    fun day(time: Long) = Instant.ofEpochMilli(time).atZone(ZoneId.of("Asia/Shanghai")).toLocalDate()
    fun expired(now: Long) = kind == TaskKind.Workout && day(now) != day(started)
    fun stopped(now: Long) = paused || now - touched !in 0L until 45*60_000L || expired(now)
    fun summary() = when (kind) {
        TaskKind.Workout -> lines.groupBy { it.name }.entries.joinToString("，") { (name, sets) -> "$name${sets.size}组" }
        TaskKind.Shopping -> "共${lines.size}项，待买${lines.count { !it.checked }}项"
        TaskKind.Diary -> "共${lines.size}段，${lines.sumOf { it.name.length }}字"
    }

    // Match the existing phone_notes classifier. Empty exercises never count as completed.
    fun note(): String = when (kind) {
        TaskKind.Workout -> "训练内容：已完成" + lines.groupBy { it.name }.entries.joinToString("；") { (name, sets) ->
            val amounts = sets.map { it.amount() }
            val detail = when {
                amounts.all { it == "只记组数" } -> ""
                amounts.distinct().size == 1 -> "（每组${amounts.first()}）"
                else -> amounts.joinToString("、","（","）")
            }
            "$name${sets.size}组$detail"
        }
        TaskKind.Shopping -> "随记：购物清单\n" + lines.joinToString("\n") { (if (it.checked) "已买 " else "待买 ") + it.name }
        TaskKind.Diary -> "随记：日记\n" + lines.joinToString("\n") { it.name }
    }
}

internal data class TaskStep(val next: TaskSession?, val reply: String, val completed: TaskSession? = null)

internal object Tasks {
    private val starts = mapOf("开始健身模式" to TaskKind.Workout, "开始健身" to TaskKind.Workout,
        "开始训练模式" to TaskKind.Workout, "开始训练" to TaskKind.Workout,
        "开始购物清单" to TaskKind.Shopping, "新建购物清单" to TaskKind.Shopping,
        "开始写日记" to TaskKind.Diary, "开始日记模式" to TaskKind.Diary, "开始日记" to TaskKind.Diary)
    private val controls = Regex("^(?:暂停|继续|结束|保存|查看|撤销上一步|撤销上一组|今天练完了|练完了|训练进度|还要买什么|买完了|写完日记了|现在第几组|我做了几组|我练了几组)(?:任务|训练|健身|日记|购物清单|上次训练)?$")

    // If the task key cannot be opened, keep unrelated notes and questions available.
    fun mayBeTask(text: String) = starts.keys.any { text.startsWith(it) } ||
        controls.matches(text.trimEnd('。','？','?','！')) || Workout.matches(text) ||
        Regex("^(日记|加上|再加上|添加|还要买|买到了|买好了|已买|取消勾选|移除|删掉|撤销任务)").containsMatchIn(text)

    fun apply(task: TaskSession?, input: String, now: Long): TaskStep? {
        val text = input.trim().trimEnd('。','！','!','，',',').trim()
        val key = text.trimEnd('？','?')
        fun answer(msg: String) = TaskStep(task, msg)
        val start = starts.entries.firstOrNull { text.startsWith(it.key) }
        if (start != null) {
            val tail = text.removePrefix(start.key).trimStart('，',',','。',' ',':','：')
            if (tail.isNotEmpty() && (start.value != TaskKind.Workout || !Workout.matches(tail))) return null
            if (task != null) return answer("还有未结束的${task.kind.title}，请先继续或结束它。")
            val fresh = TaskSession(start.value, now)
            if (tail.isNotEmpty()) return workout(fresh, tail, now)
            return TaskStep(fresh, when (fresh.kind) {
                TaskKind.Workout -> "开始训练，先练什么？"
                TaskKind.Shopping -> "清单建好了，可以说加上牛奶。"
                TaskKind.Diary -> "开始写日记，每段可以说日记写下，再说内容。"
            })
        }
        if (task == null) {
            if ((controls.matches(key) && key.length > 2 && !key.startsWith("查看") && key !in setOf("我练了几组","我做了几组")) ||
                Regex("^(?:刚才)?第.+组(?:一样|相同)$").matches(key))
                return answer("没有进行中的任务。")
            return null
        }
        val title = task.kind.title
        val status = if (task.expired(now)) "上次训练已跨天，请先结束训练，再开始今天的训练。"
            else if (task.stopped(now)) "$title 已暂停，请说继续$title。" else ""
        if (key == "查看任务" || key == "查看$title" ||
            task.kind == TaskKind.Workout && key in setOf("训练进度","现在第几组","我做了几组","我练了几组") ||
            task.kind == TaskKind.Shopping && key == "还要买什么") {
            val info = when {
                task.lines.isEmpty() -> "还没添加内容"
                task.kind == TaskKind.Shopping -> task.lines.filterNot { it.checked }.joinToString("、") { it.name }
                    .ifBlank { "都买齐了" }
                else -> task.summary()
            }
            return answer("$info。$status")
        }
        if (task.kind == TaskKind.Shopping && text == "买完了" && task.lines.any { !it.checked })
            return answer("还有未勾选的物品，要按当前状态保存请说结束购物清单。")
        if (text in listOf("结束$title", "结束任务", "保存$title") ||
            task.kind == TaskKind.Shopping && text == "买完了" && task.lines.all { it.checked } ||
            task.kind == TaskKind.Workout && text in setOf("今天练完了","练完了","结束健身") ||
            task.kind == TaskKind.Diary && text == "写完日记了") {
            if (task.lines.isEmpty()) return TaskStep(null, "已结束，没有内容要保存。")
            val missing = if (task.exercise.isNotEmpty() && task.sets.isEmpty()) "${task.exercise}还没记组数。" else ""
            return TaskStep(null, task.summary()+"。"+missing, task)
        }
        if (text in listOf("暂停","暂停任务","暂停$title"))
            return TaskStep(task.copy(paused = true, version = task.version+1), "已暂停$title。")
        if (text in listOf("继续","继续任务","继续$title","继续上次$title")) {
            if (task.expired(now)) return answer(status)
            return TaskStep(task.copy(paused = false, touched = now, version = task.version+1),
                "继续$title。" + if (task.exercise.isBlank()) "" else "现在是${task.exercise}，已记${task.sets.size}组。")
        }
        if (text == "撤销上一步" || text == "撤销任务上一步") {
            val prior = task.previous ?: return answer("没有可撤销的任务操作。")
            return TaskStep(task.copy(body = prior, previous = null, version = task.version+1),
                "已撤销上一步。")
        }
        if (task.kind == TaskKind.Workout && Workout.matches(text)) {
            if (status.isNotEmpty()) return answer(status)
            return workout(task, text, now)
        }
        if (task.kind == TaskKind.Shopping) {
            val match = Regex("^(加上|再加上|添加|还要买|买到了|买好了|已买|取消勾选|移除|删掉)(.+)$").matchEntire(text)
            if (match != null && !Regex("什么|多少|[吗呢？?]$").containsMatchIn(text)) {
                if (status.isNotEmpty()) return answer(status)
                val names = match.groupValues[2].split('、','，',',').map { it.trim() }.filter { it.isNotBlank() }.distinct()
                if (names.isEmpty() || names.any { it.length > 60 }) return answer("请说简短的物品名称。")
                val action = match.groupValues[1]
                val lines = task.lines
                val result = if (action in setOf("加上","再加上","添加","还要买")) {
                    lines + names.filter { name -> lines.none { it.name == name } }.map { TaskLine(it) }
                } else {
                    if (names.any { name -> lines.none { it.name == name } }) return answer("清单里没找到对应物品，没有改动。")
                    lines.mapNotNull { when {
                        it.name !in names -> it
                        action in setOf("移除","删掉") -> null
                        else -> it.copy(checked = action != "取消勾选")
                    } }
                }
                if (result == lines) return answer("清单没有变化。")
                return change(task, TaskBody(lines=result), now, "清单已更新，还要买${result.count { !it.checked }}项。")
            }
        }
        if (task.kind == TaskKind.Diary) {
            val match = Regex("^(?:日记[，,：: ]+|日记写下|日记追加|日记记下)(.+)$",RegexOption.DOT_MATCHES_ALL)
                .matchEntire(input.trim())
            if (match != null) {
                if (status.isNotEmpty()) return answer(status)
                val paragraph = match.groupValues[1].trim()
                if (paragraph.isBlank()) return answer("请说日记内容。")
                val lines = task.lines + TaskLine(paragraph)
                return change(task, TaskBody(lines=lines), now, "已记第${lines.size}段。")
            }
        }
        if (controls.matches(key) && key.length > 2) return answer("当前任务是$title。")
        return null
    }

    private fun workout(task: TaskSession, text: String, now: Long): TaskStep {
        val (body, reply) = Workout.parse(task, text)
        return if (body == null) TaskStep(task, reply) else change(task, body, now, reply)
    }

    private fun change(task: TaskSession, body: TaskBody, now: Long, reply: String): TaskStep {
        val updated = task.copy(body=body, touched=now, previous=task.body, version=task.version+1)
        val limit = if (task.kind == TaskKind.Workout) 500 else 15000
        if (body.lines.size > 150 || updated.note().length > limit)
            return TaskStep(task, "本次内容太长，这一步没有保存，请先结束任务再新建。")
        return TaskStep(updated,reply)
    }
}
