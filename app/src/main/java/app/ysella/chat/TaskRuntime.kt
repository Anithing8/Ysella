package app.ysella.chat

import java.time.Instant
import java.time.chrono.IsoChronology
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.TimeZone
import kotlin.random.Random

// brain() handles only listing tasks and marking an open task done by 1-based index;
// delete/remove/clear actions live in the pgTasks UI only, not in brain().
private val LIST_TASKS_RE = Regex(
    "\\b(my tasks|task list|what('| i)?s (on )?my list|to-?do)",
    RegexOption.IGNORE_CASE
)
private val COMPLETE_TASK_RE = Regex(
    "\\b(?:done|finished|completed) (?:with )?(?:task )?#?(\\d+)\\b"
)

data class RescheduleItem(
    val taskId: Long,
    val newDue: Long,
    val text: String,
    val rep: Int
)

data class DueResult(
    val tasks: List<TaskItem>,
    val messages: List<String>,
    val reschedules: List<RescheduleItem>
)

data class TaskCommandResult(
    val reply: String,
    val tasks: List<TaskItem>,
    val cancelTaskId: Long? = null
)

private fun <T> pick(items: List<T>, random: Random): T =
    items[random.nextInt(items.size)]

// Mirrors JS fmt(ts): toLocaleString([], { weekday: 'short', hour: 'numeric', minute: '2-digit' }).
// Narrow/non-breaking spaces emitted by JDK 20+ CLDR are normalized to regular spaces.
internal fun formatTaskDue(ts: Long, tz: TimeZone, locale: Locale): String {
    val timePattern = DateTimeFormatterBuilder.getLocalizedDateTimePattern(
        null,
        FormatStyle.SHORT,
        IsoChronology.INSTANCE,
        locale
    )
    val formatter = DateTimeFormatter.ofPattern("EEE, $timePattern", locale)
    return Instant.ofEpochMilli(ts)
        .atZone(tz.toZoneId())
        .format(formatter)
        .replace('\u202F', ' ')
        .replace('\u00A0', ' ')
}

fun listTasks(
    tasks: List<TaskItem>,
    nowMs: Long = 0L,
    tz: TimeZone = TimeZone.getDefault(),
    locale: Locale = Locale.getDefault(),
    random: Random = Random.Default
): String {
    val open = tasks.filter { !it.done }
    if (open.isEmpty()) {
        return pick(
            listOf(
                "Your list is empty. Suspiciously productive of you.",
                "Nothing pending. Enjoy it while it lasts."
            ),
            random
        )
    }
    return "Here’s what’s open:\n" + open.mapIndexed { i, t ->
        val duePart = if (t.due != 0L) {
            val repPart = when (t.rep) {
                1 -> ", daily"
                7 -> ", weekly"
                else -> ""
            }
            " (${formatTaskDue(t.due, tz, locale)}$repPart)"
        } else {
            ""
        }
        "${i + 1}. ${t.text}$duePart"
    }.joinToString("\n")
}

fun reminderText(
    task: TaskItem,
    name: String,
    tone: String,
    random: Random = Random.Default
): String {
    val n = if (name.isNotEmpty()) "$name, " else ""
    val x = task.text
    val k = tone.ifEmpty { "plain" }
    if (k == "warm") {
        return pick(
            listOf(
                "Hey ${n}it’s time: $x.",
                "${n}this is your reminder: $x."
            ),
            random
        )
    }
    if (k == "playful") {
        return pick(
            listOf(
                "${n}psst. $x. Now, not in five minutes.",
                "Time for this one: $x. You’ve got it."
            ),
            random
        )
    }
    return "Reminder: $x."
}

fun advance(
    task: TaskItem,
    nowMs: Long,
    tz: TimeZone
): TaskItem {
    if (task.rep <= 0) return task
    val zone = tz.toZoneId()
    val start = Instant.ofEpochMilli(task.due).atZone(zone)
    val nowDate = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    val daysDiff = ChronoUnit.DAYS.between(start.toLocalDate(), nowDate)
    val rep = task.rep.toLong()
    // Jump close to nowMs in O(1), then step by calendar days so wall-clock time survives DST.
    var steps = if (daysDiff > rep) ((daysDiff / rep) - 1L) * rep else 0L
    var next = start.plusDays(steps)
    while (next.toInstant().toEpochMilli() <= nowMs) {
        steps += rep
        next = start.plusDays(steps)
    }
    return task.copy(due = next.toInstant().toEpochMilli(), fired = false)
}

fun checkDue(
    tasks: List<TaskItem>,
    nowMs: Long,
    tz: TimeZone,
    name: String,
    tone: String,
    random: Random = Random.Default
): DueResult {
    val updated = ArrayList<TaskItem>(tasks.size)
    val messages = mutableListOf<String>()
    val reschedules = mutableListOf<RescheduleItem>()

    for (t in tasks) {
        if (!t.done && !t.fired && t.due != 0L && t.due <= nowMs) {
            messages.add(reminderText(t, name, tone, random))
            if (t.rep > 0) {
                val advanced = advance(t, nowMs, tz)
                updated.add(advanced)
                reschedules.add(
                    RescheduleItem(
                        taskId = advanced.id,
                        newDue = advanced.due,
                        text = advanced.text,
                        rep = advanced.rep
                    )
                )
            } else {
                updated.add(t.copy(fired = true))
            }
        } else {
            updated.add(t)
        }
    }

    return DueResult(
        tasks = updated,
        messages = messages,
        reschedules = reschedules
    )
}

fun handleTaskCommand(
    lowerTrimmed: String,
    tasks: List<TaskItem>,
    nowMs: Long,
    tz: TimeZone,
    locale: Locale = Locale.getDefault(),
    random: Random = Random.Default
): TaskCommandResult? {
    if (LIST_TASKS_RE.containsMatchIn(lowerTrimmed)) {
        return TaskCommandResult(
            reply = listTasks(tasks, nowMs, tz, locale, random),
            tasks = tasks
        )
    }

    val m = COMPLETE_TASK_RE.find(lowerTrimmed) ?: return null
    val oneBased = m.groupValues[1].toIntOrNull() ?: return null
    return completeTask(tasks, oneBased, random)
}

fun completeTask(
    tasks: List<TaskItem>,
    oneBasedIndex: Int,
    random: Random = Random.Default
): TaskCommandResult? {
    val targetOpenIdx = oneBasedIndex - 1
    if (targetOpenIdx < 0) return null
    var openIdx = 0
    var targetPos = -1
    for (i in tasks.indices) {
        if (!tasks[i].done) {
            if (openIdx == targetOpenIdx) {
                targetPos = i
                break
            }
            openIdx++
        }
    }
    if (targetPos < 0) return null

    val target = tasks[targetPos]
    val updated = tasks.mapIndexed { i, item ->
        if (i == targetPos) item.copy(done = true) else item
    }
    val reply = pick(
        listOf(
            "Crossed off “${target.text}”. Look at you go.",
            "“${target.text}” is done. I’m a little proud."
        ),
        random
    )
    return TaskCommandResult(
        reply = reply,
        tasks = updated,
        cancelTaskId = target.id
    )
}
