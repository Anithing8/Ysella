package app.ysella.chat

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.chrono.IsoChronology
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.TimeZone
import kotlin.math.floor

private const val WIKI_MAX_CHARS = 600
private const val DDG_MAX_CHARS = 300
private const val NEWS_MAX_ITEMS = 4
private const val VHIST_TURN_LIMIT = 60
private const val VHIST_SESSION_LIMIT = 40
private const val VHIST_TEXT_MAX_CHARS = 1200

private const val WEB_NOTES_HEADER =
    "\n\nLive web notes. Use them to answer, they may be incomplete. Put the answer in your first sentence, with the exact figure or fact. Name the source in a few words, like \"According to Wikipedia\". Never apologise and never say you are an AI or lack the number. If the notes do not contain the answer, say so in one short sentence.\n"

data class WebStatItem(
    val text: String
)

data class WebWikiItem(
    val title: String,
    val text: String
)

data class WebDdgItem(
    val text: String
)

data class WebNewsItem(
    val t: String,
    val s: String = ""
)

data class WebLookupResult(
    val weather: String? = null,
    val stat: WebStatItem? = null,
    val wiki: WebWikiItem? = null,
    val ddg: WebDdgItem? = null,
    val news: List<WebNewsItem> = emptyList(),
    val here: String? = null,
    val places: String? = null,
    val loc: String? = null
)

data class WebNotesResult(
    val ctx: String,
    val srcs: List<String>
) {
    val sourcesLine: String?
        get() = if (srcs.isNotEmpty()) "Sources: ${srcs.joinToString(", ")}" else null
}

data class HistPushResult(
    val history: List<VoiceHistorySession>,
    val activeSessionTs: Long?,
    val changed: Boolean
)

data class StateHistPushResult(
    val state: AppState,
    val activeSessionTs: Long?,
    val changed: Boolean
)

/** Parses a JSON payload from Host.webLookup / onWeb into a typed [WebLookupResult]. */
fun parseWebLookupResult(json: String?): WebLookupResult {
    if (json.isNullOrBlank()) return WebLookupResult()
    return try {
        val o = JSONObject(json)
        val weather = o.opt("weather")?.let { if (it == JSONObject.NULL) null else it.toString().ifEmpty { null } }
        val stat = (o.opt("stat") as? JSONObject)?.let { s ->
            WebStatItem(text = optJsonString(s, "text"))
        }
        val wiki = (o.opt("wiki") as? JSONObject)?.let { w ->
            WebWikiItem(title = optJsonString(w, "title"), text = optJsonString(w, "text"))
        }
        val ddg = (o.opt("ddg") as? JSONObject)?.let { d ->
            WebDdgItem(text = optJsonString(d, "text"))
        }
        val newsArr = o.opt("news") as? JSONArray
        val news = ArrayList<WebNewsItem>()
        if (newsArr != null) {
            for (i in 0 until newsArr.length()) {
                val n = newsArr.opt(i) as? JSONObject ?: continue
                news.add(WebNewsItem(t = optJsonString(n, "t"), s = optJsonString(n, "s")))
            }
        }
        WebLookupResult(weather = weather, stat = stat, wiki = wiki, ddg = ddg, news = news,
            here = optJsonString(o, "here").ifEmpty { null }, places = optJsonString(o, "places").ifEmpty { null },
            loc = optJsonString(o, "loc").ifEmpty { null })
    } catch (_: Exception) {
        WebLookupResult()
    }
}

/**
 * Turns web lookup results into the prompt notes block and source names,
 * matching webNotes(r) in index.html character for character.
 */
fun webNotes(r: WebLookupResult): WebNotesResult {
    val lines = ArrayList<String>(5)
    val srcs = ArrayList<String>(5)
    if (!r.weather.isNullOrEmpty()) {
        lines.add("Weather: ${r.weather}")
        srcs.add("Open-Meteo")
    }
    if (!r.here.isNullOrEmpty()) {
        lines.add("Current location: ${r.here}")
        srcs.add("Device location")
    }
    if (!r.places.isNullOrEmpty()) {
        lines.add(r.places)
        srcs.add("OpenStreetMap")
    }
    if (r.loc == "need") lines.add("Location access is needed for this and was just requested. Tell them to allow it, then ask again.")
    if (r.loc == "off") lines.add("Their location could not be read. Tell them to turn on Location on the phone, then ask again.")
    if (r.stat != null) {
        lines.add("Wikidata: ${r.stat.text}")
        srcs.add("Wikidata")
    }
    if (r.wiki != null) {
        lines.add("Wikipedia (${r.wiki.title}): ${r.wiki.text.take(WIKI_MAX_CHARS)}")
        srcs.add("Wikipedia")
    }
    if (r.ddg != null) {
        lines.add("DuckDuckGo: ${r.ddg.text.take(DDG_MAX_CHARS)}")
        srcs.add("DuckDuckGo")
    }
    if (r.news.isNotEmpty()) {
        val summary = r.news.take(NEWS_MAX_ITEMS).joinToString("; ") { n ->
            if (n.s.isNotEmpty()) "${n.t} (${n.s})" else n.t
        }
        lines.add("News headlines: $summary")
        srcs.add("Google News")
    }
    if (lines.isEmpty()) {
        return WebNotesResult(ctx = "", srcs = emptyList())
    }
    return WebNotesResult(ctx = WEB_NOTES_HEADER + lines.joinToString("\n"), srcs = srcs)
}

/** Convenience overload that parses a raw JSON string from Host.webLookup. */
fun webNotes(json: String?): WebNotesResult = webNotes(parseWebLookupResult(json))

/**
 * Formats a task's due time or returns "No time", matching dueLabel(t) in index.html.
 * Reuses fmt() from Persona.kt.
 */
fun dueLabel(
    task: TaskItem,
    tz: TimeZone = TimeZone.getDefault(),
    locale: Locale = Locale.getDefault()
): String = if (task.due != 0L) fmt(task.due, tz, locale) else "No time"

/** Time-of-day bucket matching hour() in index.html ("night", "morning", "afternoon", "evening"). */
fun hourOfDay(
    nowMs: Long = System.currentTimeMillis(),
    tz: TimeZone = TimeZone.getDefault()
): String {
    val h = Instant.ofEpochMilli(nowMs).atZone(tz.toZoneId()).hour
    return when {
        h < 5 -> "night"
        h < 12 -> "morning"
        h < 18 -> "afternoon"
        else -> "evening"
    }
}

/**
 * Localized short clock time (e.g. "8:00 PM" / "20:00"), matching
 * new Date(ts).toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' }) in index.html.
 */
fun fmtTime(
    ts: Long,
    tz: TimeZone = TimeZone.getDefault(),
    locale: Locale = Locale.getDefault()
): String {
    val pattern = DateTimeFormatterBuilder.getLocalizedDateTimePattern(
        null,
        FormatStyle.SHORT,
        IsoChronology.INSTANCE,
        locale
    )
    return Instant.ofEpochMilli(ts)
        .atZone(tz.toZoneId())
        .format(DateTimeFormatter.ofPattern(pattern, locale))
        .replace('\u202F', ' ')
        .replace('\u00A0', ' ')
}

/** Relative age label for notes/memory ("12 min ago", "3 h ago", "2 d ago"), matching ago(ts) in persona(). */
fun fmtAgo(ts: Long, nowMs: Long = System.currentTimeMillis()): String {
    val m = jsRoundLong((nowMs - ts) / 60_000.0)
    return when {
        m < 60L -> "$m min ago"
        m < 1440L -> "${jsRoundLong(m / 60.0)} h ago"
        else -> "${jsRoundLong(m / 1440.0)} d ago"
    }
}

/** Relative age label for wake-word status ("just now", "14 s ago", "3 min ago"), matching wakeStatusCard(). */
fun fmtWakeAgo(ts: Long, nowMs: Long = System.currentTimeMillis()): String {
    if (ts <= 0L) return ""
    val s = jsRoundLong((nowMs - ts) / 1000.0).coerceAtLeast(0L)
    return when {
        s < 5L -> "just now"
        s < 60L -> "$s s ago"
        else -> "${jsRoundLong(s / 60.0)} min ago"
    }
}

/** Two-digit zero-padded "HH:mm" formatter matching pad2() in index.html. */
fun fmtHourMin(hour: Int, minute: Int = 0): String =
    "${hour.toString().padStart(2, '0')}:${minute.toString().padStart(2, '0')}"

/**
 * Compact token count formatter matching k1(n) in index.html:
 * 999 -> "999", 1000 -> "1k", 1500 -> "1.5k", 1950 -> "2k".
 */
fun k1(n: Long): String {
    if (n < 1000L) return n.toString()
    val tenths = jsRoundLong(n / 100.0)
    val whole = tenths / 10L
    val frac = tenths % 10L
    return if (frac == 0L) "${whole}k" else "$whole.${frac}k"
}

fun k1(n: Int): String = k1(n.toLong())

/**
 * Pure voice-history session append matching histPush(who, text) in index.html.
 * Enforces limits: 1200 chars per turn, 60 turns per session, 40 sessions total.
 * Returns a new list and the active session timestamp without mutating inputs.
 */
fun histPush(
    history: List<VoiceHistorySession>,
    activeSessionTs: Long?,
    who: String,
    text: String?,
    nowMs: Long,
    assist: Boolean = true,
    vhistOn: Boolean? = null
): HistPushResult {
    if (!assist || vhistOn == false || text.isNullOrEmpty()) {
        return HistPushResult(history = history, activeSessionTs = activeSessionTs, changed = false)
    }
    val turn = VoiceHistoryTurn(
        who = if (who == "me") "me" else "ai",
        text = text.take(VHIST_TEXT_MAX_CHARS),
        ts = nowMs
    )
    if (activeSessionTs == null) {
        val next = (history + VoiceHistorySession(ts = nowMs, turns = listOf(turn)))
            .takeLast(VHIST_SESSION_LIMIT)
        return HistPushResult(history = next, activeSessionTs = nowMs, changed = true)
    }
    val idx = history.indexOfLast { it.ts == activeSessionTs }
    if (idx < 0) {
        val next = (history + VoiceHistorySession(ts = nowMs, turns = listOf(turn)))
            .takeLast(VHIST_SESSION_LIMIT)
        return HistPushResult(history = next, activeSessionTs = nowMs, changed = true)
    }
    val target = history[idx]
    val updatedSession = target.copy(turns = (target.turns + turn).takeLast(VHIST_TURN_LIMIT))
    val next = history
        .mapIndexed { i, session -> if (i == idx) updatedSession else session }
        .takeLast(VHIST_SESSION_LIMIT)
    return HistPushResult(history = next, activeSessionTs = activeSessionTs, changed = true)
}

/** Convenience overload applying [histPush] to an immutable [AppState]. */
fun histPush(
    state: AppState,
    activeSessionTs: Long?,
    who: String,
    text: String?,
    nowMs: Long,
    assist: Boolean = true
): StateHistPushResult {
    val res = histPush(
        history = state.vhist,
        activeSessionTs = activeSessionTs,
        who = who,
        text = text,
        nowMs = nowMs,
        assist = assist,
        vhistOn = state.vhistOn
    )
    return StateHistPushResult(
        state = if (res.changed) state.copy(vhist = res.history) else state,
        activeSessionTs = res.activeSessionTs,
        changed = res.changed
    )
}

/** Counts open (not done) tasks. */
fun tkBadgeCount(tasks: List<TaskItem>): Int = tasks.count { !it.done }

/** Formats the task badge text ("", "1".."9", "9+"), matching tkBadge() in index.html. */
fun tkBadge(tasks: List<TaskItem>): String {
    val n = tkBadgeCount(tasks)
    return when {
        n <= 0 -> ""
        n > 9 -> "9+"
        else -> n.toString()
    }
}

fun tkBadge(state: AppState): String = tkBadge(state.tasks)

/**
 * Day separator label ("Today", "Yesterday", or "Weekday, Mon D"), matching dayLabel(ts) in index.html.
 */
fun dayLabel(
    ts: Long,
    nowMs: Long = System.currentTimeMillis(),
    tz: TimeZone = TimeZone.getDefault(),
    locale: Locale = Locale.getDefault()
): String {
    val zone = tz.toZoneId()
    val d = Instant.ofEpochMilli(ts).atZone(zone).toLocalDate()
    val n = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    val df = ChronoUnit.DAYS.between(d, n)
    return when (df) {
        0L -> "Today"
        1L -> "Yesterday"
        else -> DateTimeFormatter.ofPattern("EEEE, MMM d", locale).format(d)
    }
}

/**
 * Pure day-separator decision: returns (newLastDay, labelToInsertOrNull).
 */
fun sepLabelFor(
    ts: Long,
    lastDay: String,
    nowMs: Long = System.currentTimeMillis(),
    tz: TimeZone = TimeZone.getDefault(),
    locale: Locale = Locale.getDefault()
): Pair<String, String?> {
    val label = dayLabel(ts, nowMs, tz, locale)
    return if (label != lastDay) label to label else lastDay to null
}

private fun jsRoundLong(x: Double): Long = floor(x + 0.5).toLong()

private fun optJsonString(obj: JSONObject, key: String): String {
    val v = obj.opt(key)
    return if (v == null || v == JSONObject.NULL) "" else v.toString()
}
