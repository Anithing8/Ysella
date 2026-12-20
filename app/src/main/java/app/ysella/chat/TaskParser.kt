// TaskParser.kt
package app.ysella.chat

import java.time.Instant
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.TimeZone
import kotlin.random.Random

enum class ScheduleKind { NONE, ONCE, REPEATING }

data class TaskSettings(
    val repeatOverride: Int? = null,
    val locale: Locale = Locale.getDefault(),
)

data class ParsedTime(
    val dueMs: Long?,
    val rest: String,
)

data class TaskItem(
    val id: Long,
    val text: String,
    val due: Long,
    val done: Boolean = false,
    val fired: Boolean = false,
    val rep: Int = 0,
)

data class TaskResult(
    val task: TaskItem,
    val reply: String,
    val scheduleKind: ScheduleKind,
)

private val WD = listOf(
    "sunday", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday"
)

private val RE_RELATIVE = Regex(
    """\bin (\d+|an?|half an) ?(min(?:ute)?s?|hours?|hrs?|h|days?|weeks?)\b""",
    RegexOption.IGNORE_CASE,
)
private val RE_A_OR_AN = Regex("""^an?$""", RegexOption.IGNORE_CASE)
private val RE_HALF = Regex("""half""", RegexOption.IGNORE_CASE)
private val RE_PM_HINT = Regex("""\b(tonight|evening|afternoon)\b""", RegexOption.IGNORE_CASE)
private val RE_TIME_AMPM = Regex("""\b(?:at )?(\d{1,2})(?::(\d{2}))?\s*(am|pm)\b""", RegexOption.IGNORE_CASE)
private val RE_TIME_AT = Regex("""\bat (\d{1,2})(?::(\d{2}))?\b""", RegexOption.IGNORE_CASE)
private val RE_TIME_24 = Regex("""\b(\d{1,2}):(\d{2})\b""")
private val RE_NOON = Regex("""\bnoon\b""", RegexOption.IGNORE_CASE)
private val RE_MIDNIGHT = Regex("""\bmidnight\b""", RegexOption.IGNORE_CASE)
private val RE_DAY_AFTER_TOMORROW = Regex("""\bday after tomorrow\b""", RegexOption.IGNORE_CASE)
private val RE_TOMORROW = Regex("""\btomorrow\b""", RegexOption.IGNORE_CASE)
private val RE_TODAY_TONIGHT = Regex("""\b(today|tonight)\b""", RegexOption.IGNORE_CASE)
private val RE_TONIGHT_RAW = Regex("""tonight""", RegexOption.IGNORE_CASE)
private val RE_WEEKDAY = Regex(
    """\b(?:on |next |this )?(sunday|monday|tuesday|wednesday|thursday|friday|saturday)s?\b""",
    RegexOption.IGNORE_CASE,
)
private val RE_THIS_PART = Regex("""\bthis (morning|afternoon|evening)\b""", RegexOption.IGNORE_CASE)

private val RE_EVERY_WEEKDAY = Regex(
    """\bevery (?:sun|mon|tues|wednes|thurs|fri|satur)day\b""",
    RegexOption.IGNORE_CASE,
)
private val RE_DAILY = Regex("""\b(every day|daily|each day)\b""", RegexOption.IGNORE_CASE)
private val RE_WEEKLY = Regex("""\b(every week|weekly|each week)\b""", RegexOption.IGNORE_CASE)
// Lookahead intentionally has no trailing \b, matching JS behavior on plurals like "every mondays"
private val RE_STRIP_EVERY_WD = Regex(
    """\bevery (?=(?:sun|mon|tues|wednes|thurs|fri|satur)day)""",
    RegexOption.IGNORE_CASE,
)
private val RE_STRIP_REPEAT_WORDS = Regex(
    """\b(every day|daily|each day|every week|weekly|each week)\b""",
    RegexOption.IGNORE_CASE,
)
private val RE_LEAD_CMD = Regex(
    """^\s*(?:please |can you |could you )?(?:remind me(?: to| about| of)?|set (?:a )?reminder(?: to| for| that)?|add (?:a )?(?:task|reminder|todo|to-?do)(?: to| that| for)?|add to (?:my )?(?:list|tasks|to-?do)|add)\s*[:,]?\s*""",
    RegexOption.IGNORE_CASE,
)
private val RE_TRAIL_LIST = Regex("""\s+(?:to|on|in) (?:my )?(?:list|tasks|to-?do list)\s*\z""", RegexOption.IGNORE_CASE)
private val RE_LEAD_TO = Regex("""^to\s+""", RegexOption.IGNORE_CASE)
private val RE_TRAIL_PREP = Regex("""\s+(?:on|at|by|for|in|every)\s*\z""", RegexOption.IGNORE_CASE)
private val RE_WS = Regex("""\s+""")
private val RE_TRAIL_PUNCT = Regex("""[.,!?\s]+\z""")

fun parseTask(
    raw: String,
    nowMs: Long,
    tz: TimeZone,
    settings: TaskSettings = TaskSettings(),
    random: Random = Random.Default,
): TaskResult {
    val wk = RE_EVERY_WEEKDAY.containsMatchIn(raw)
    val rep = settings.repeatOverride ?: when {
        RE_DAILY.containsMatchIn(raw) -> 1
        wk || RE_WEEKLY.containsMatchIn(raw) -> 7
        else -> 0
    }

    val cleanedRaw = raw
        .replaceFirst(RE_STRIP_EVERY_WD, "")
        .replace(RE_STRIP_REPEAT_WORDS, " ")

    val parsed = parseTime(cleanedRaw, nowMs, tz)
    val dd = parsed.dueMs ?: if (rep != 0) nextAt("09:00", nowMs, tz) else null

    var text = parsed.rest
        .replaceFirst(RE_LEAD_CMD, "")
        .replaceFirst(RE_TRAIL_LIST, "")
        .replaceFirst(RE_LEAD_TO, "")
        .replaceFirst(RE_TRAIL_PREP, "")
        .replace(RE_WS, " ")
        .replaceFirst(RE_TRAIL_PUNCT, "")
        .trim()
    if (text.isEmpty()) text = "that thing"

    val task = TaskItem(
        id = nowMs + random.nextInt(999),
        text = text,
        due = dd ?: 0L,
        done = false,
        fired = false,
        rep = if (dd != null) rep else 0,
    )

    val scheduleKind = when {
        dd == null -> ScheduleKind.NONE
        task.rep != 0 -> ScheduleKind.REPEATING
        else -> ScheduleKind.ONCE
    }

    val again = if (task.rep != 0) {
        " I\u2019ll repeat it " + if (task.rep == 1) "every day." else "every week."
    } else {
        ""
    }

    val reply = if (dd != null) {
        val formatted = formatDue(dd, tz, settings.locale)
        pick(
            listOf(
                "Done. I\u2019ll nudge you at $formatted to $text. Don\u2019t make me chase you.",
                "$formatted: $text. Locked in. I\u2019ll text you first.",
            ),
            random,
        ) + again
    } else {
        pick(
            listOf(
                "Added \u201C$text\u201D to your list. No deadline set.",
                "\u201C$text\u201D is on your list. Give me a time whenever you want a nudge.",
            ),
            random,
        )
    }

    return TaskResult(task = task, reply = reply, scheduleKind = scheduleKind)
}

internal fun parseTime(t: String, nowMs: Long, tz: TimeZone): ParsedTime {
    var rest = t
    fun cutLiteral(x: String) {
        rest = rest.replaceFirst(x, " ")
    }
    fun cutRegex(x: Regex) {
        rest = rest.replaceFirst(x, " ")
    }

    val relMatch = RE_RELATIVE.find(t)
    if (relMatch != null) {
        val g1 = relMatch.groupValues[1]
        val n = when {
            RE_A_OR_AN.matches(g1) -> 1.0
            RE_HALF.containsMatchIn(g1) -> 0.5
            else -> g1.toDouble()
        }
        val u = relMatch.groupValues[2].lowercase(Locale.ROOT)
        val unitMs = when {
            u.startsWith("w") -> 604_800_000L
            u.startsWith("d") -> 86_400_000L
            u.startsWith("h") -> 3_600_000L
            else -> 60_000L
        }
        // Pure epoch math, so relative offsets cross DST boundaries by exact elapsed time
        val due = nowMs + (n * unitMs).toLong()
        return ParsedTime(
            dueMs = due,
            rest = t.replaceFirst(relMatch.value, " ").replace(RE_WS, " ").trim(),
        )
    }

    var tm: Pair<Int, Int>? = null
    var ap = ""
    val pmHint = RE_PM_HINT.containsMatchIn(t)
    fun ok(h: Int, mi: Int, hasAmPm: Boolean): Boolean =
        mi <= 59 && if (hasAmPm) h in 1..12 else h <= 23

    val mAmPm = RE_TIME_AMPM.find(t)
    if (mAmPm != null && ok(mAmPm.groupValues[1].toInt(), mAmPm.groupValues[2].ifEmpty { "0" }.toInt(), true)) {
        tm = mAmPm.groupValues[1].toInt() to mAmPm.groupValues[2].ifEmpty { "0" }.toInt()
        ap = mAmPm.groupValues[3].lowercase(Locale.ROOT)
        cutLiteral(mAmPm.value)
    } else {
        val mAt = RE_TIME_AT.find(t)
        if (mAt != null && ok(mAt.groupValues[1].toInt(), mAt.groupValues[2].ifEmpty { "0" }.toInt(), false)) {
            tm = mAt.groupValues[1].toInt() to mAt.groupValues[2].ifEmpty { "0" }.toInt()
            cutLiteral(mAt.value)
        } else {
            val m24 = RE_TIME_24.find(t)
            if (m24 != null && ok(m24.groupValues[1].toInt(), m24.groupValues[2].toInt(), false)) {
                tm = m24.groupValues[1].toInt() to m24.groupValues[2].toInt()
                ap = "24"
                cutLiteral(m24.value)
            } else if (RE_NOON.containsMatchIn(t)) {
                tm = 12 to 0
                ap = "24"
                cutRegex(RE_NOON)
            } else if (RE_MIDNIGHT.containsMatchIn(t)) {
                tm = 0 to 0
                ap = "24"
                cutRegex(RE_MIDNIGHT)
            }
        }
    }

    if (tm != null && ap == "pm" && tm.first < 12) tm = (tm.first + 12) to tm.second
    if (tm != null && ap == "am" && tm.first == 12) tm = 0 to tm.second
    if (tm != null && ap.isEmpty() && pmHint && tm.first < 12) tm = (tm.first + 12) to tm.second

    var day: Int? = null
    var wd: Int? = null
    when {
        RE_DAY_AFTER_TOMORROW.containsMatchIn(t) -> {
            day = 2
            cutRegex(RE_DAY_AFTER_TOMORROW)
        }
        RE_TOMORROW.containsMatchIn(t) -> {
            day = 1
            cutRegex(RE_TOMORROW)
        }
        RE_TODAY_TONIGHT.containsMatchIn(t) -> {
            day = 0
            if (RE_TONIGHT_RAW.containsMatchIn(t) && tm == null) tm = 20 to 0
            cutRegex(RE_TODAY_TONIGHT)
        }
        else -> {
            val mWd = RE_WEEKDAY.find(t)
            if (mWd != null) {
                wd = WD.indexOf(mWd.groupValues[1].lowercase(Locale.ROOT))
                cutLiteral(mWd.value)
            } else {
                val mPart = RE_THIS_PART.find(t)
                if (mPart != null) {
                    day = 0
                    if (tm == null) {
                        tm = when (mPart.groupValues[1].lowercase(Locale.ROOT)) {
                            "morning" -> 9 to 0
                            "afternoon" -> 15 to 0
                            else -> 18 to 0
                        }
                    }
                    cutLiteral(mPart.value)
                }
            }
        }
    }

    if (tm == null && day == null && wd == null) return ParsedTime(dueMs = null, rest = t)

    val zone = tz.toZoneId()
    val nowZdt = Instant.ofEpochMilli(nowMs).atZone(zone)
    val off = when {
        day != null -> day
        wd != null -> (wd - (nowZdt.dayOfWeek.value % 7) + 7) % 7
        else -> 0
    }
    val h = tm?.first ?: 9
    val mi = tm?.second ?: 0

    // ZonedDateTime.of matches V8 Date: shifts forward across DST gaps and picks the earlier offset on overlaps
    var d = ZonedDateTime.of(nowZdt.toLocalDate().plusDays(off.toLong()), LocalTime.of(h, mi), zone)

    if (day == null && wd == null) {
        if (d.toInstant().toEpochMilli() <= nowMs) {
            if (ap.isEmpty() && h < 12) {
                d = ZonedDateTime.of(d.toLocalDate(), LocalTime.of(h + 12, d.minute), zone)
            }
            if (d.toInstant().toEpochMilli() <= nowMs) {
                d = ZonedDateTime.of(d.toLocalDate().plusDays(1), d.toLocalTime(), zone)
            }
        }
    } else if (d.toInstant().toEpochMilli() <= nowMs) {
        d = ZonedDateTime.of(d.toLocalDate().plusDays(if (wd != null) 7L else 1L), d.toLocalTime(), zone)
    }

    return ParsedTime(
        dueMs = d.toInstant().toEpochMilli(),
        rest = rest.replace(RE_WS, " ").trim(),
    )
}

private fun nextAt(hm: String?, nowMs: Long, tz: TimeZone): Long {
    val parts = (if (hm.isNullOrEmpty()) "20:00" else hm).split(':')
    val h = parts.getOrNull(0)?.toIntOrNull() ?: 20
    val m = parts.getOrNull(1)?.toIntOrNull() ?: 0
    val zone = tz.toZoneId()
    val nowZdt = Instant.ofEpochMilli(nowMs).atZone(zone)
    var d = ZonedDateTime.of(nowZdt.toLocalDate(), LocalTime.of(h, m), zone)
    if (d.toInstant().toEpochMilli() <= nowMs) {
        d = ZonedDateTime.of(d.toLocalDate().plusDays(1), d.toLocalTime(), zone)
    }
    return d.toInstant().toEpochMilli()
}

private fun formatDue(tsMs: Long, tz: TimeZone, locale: Locale): String {
    val zdt = Instant.ofEpochMilli(tsMs).atZone(tz.toZoneId())
    return DateTimeFormatter.ofPattern("EEE, h:mm a", locale).format(zdt)
}

private fun pick(options: List<String>, random: Random): String =
    options[random.nextInt(options.size)]
