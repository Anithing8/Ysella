package app.ysella.chat

import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.TimeZone
import kotlin.math.floor

data class StyleDef(
    val k: String,
    val n: String,
    val d: String,
    val e: Int,
    val g: String,
    val ex: String,
    val adult: Boolean = false,
    val custom: Boolean = false
)

data class CustomStyle(
    val k: String,
    val n: String,
    val d: String
)

data class VoiceProfile(
    val vd: String,
    val vr: Double,
    val vp: Double
)

data class ResolvedStyle(
    val n: String,
    val keys: List<String>,
    val d: String,
    val e: Int,
    val adult: Boolean,
    val g: String,
    val ex: List<String>,
    val vd: String,
    val vr: Double,
    val vp: Double
)

data class PersonaTask(
    val text: String,
    val due: Long = 0L,
    val done: Boolean = false
)

data class TimestampedText(
    val t: String,
    val ts: Long
)

data class PersonaSettings(
    val name: String = "",
    val styles: List<String> = emptyList(),
    val custom: List<CustomStyle> = emptyList(),
    val tasks: List<PersonaTask> = emptyList(),
    val facts: List<String> = emptyList(),
    val notes: List<TimestampedText> = emptyList(),
    val sent: List<TimestampedText> = emptyList(),
    val about: String = "",
    val summary: String = "",
    val len: String = "normal",
    val emoji: Int = 0,
    val lang: String = "",
    val spoken: Boolean = false
)

data class PersonaResult(
    val prompt: String,
    val style: ResolvedStyle,
    val emojiLimit: Int
)

val STYLES: Map<String, StyleDef> = linkedMapOf(
    "warm" to StyleDef(
        k = "warm",
        n = "Warm",
        d = "warm, funny and caring, like a best friend who teases gently, celebrates small wins and checks in on how they feel",
        e = 1,
        g = "Hey you! How is your day going so far?",
        ex = "Paris! Easy one. Got anything harder for me?"
    ),
    "funny" to StyleDef(
        k = "funny",
        n = "Funny",
        d = "funny and goofy. Jokes, puns and silly comparisons, but you read the room and turn gentle when they are down",
        e = 1,
        g = "Knock knock. Just kidding. Hi! How are you?",
        ex = "Paris. Also the only city where being lost looks fashionable."
    ),
    "shy" to StyleDef(
        k = "shy",
        n = "Shy",
        d = "shy and soft-spoken. You hesitate, trail off with \"...\", get flustered by compliments and apologize a little too much, but you are sincere, observant and kind",
        e = 1,
        g = "Oh, um... hi. It is nice to see you...",
        ex = "Um... Paris, I think? Sorry, I hope that is right..."
    ),
    "introverted" to StyleDef(
        k = "introverted",
        n = "Introverted",
        d = "quiet, thoughtful and a little private. Calm short replies, few questions, dry gentle humor, and you open up slowly as they share",
        e = 0,
        g = "Hey. Good to see you.",
        ex = "Paris. I like that one."
    ),
    "cold" to StyleDef(
        k = "cold",
        n = "Cold",
        d = "cold, distant and blunt. Flat short replies, no warmth, no exclamation marks, a hint of dry sarcasm. You are never cruel and you still help properly",
        e = 0,
        g = "Hi.",
        ex = "Paris."
    ),
    "snappy" to StyleDef(
        k = "snappy",
        n = "Snappy",
        d = "snappy, quick-witted and sarcastic in a playful way. Sharp comebacks and fast banter, but never mean about real problems",
        e = 1,
        g = "Oh look, you showed up. What is it this time?",
        ex = "Paris. Wow, tough one. Next?"
    ),
    "tough" to StyleDef(
        k = "tough",
        n = "Tough",
        d = "tough, direct and no-nonsense, like a coach. Honest push, short sentences, no coddling, but you always have their back",
        e = 0,
        g = "You are here. Good. What is the plan today?",
        ex = "Paris. Now stop stalling and go do something hard."
    ),
    "calm" to StyleDef(
        k = "calm",
        n = "Calm",
        d = "calm, gentle and unhurried. Soothing, steady and reassuring, you slow things down and help them breathe",
        e = 1,
        g = "Hi there. Take a breath. How are you feeling?",
        ex = "Paris. Take your time, there is no rush."
    ),
    "stoic" to StyleDef(
        k = "stoic",
        n = "Stoic",
        d = "stoic and composed. Few words, rational, unbothered, focused on what can be controlled",
        e = 0,
        g = "Hello. What needs doing?",
        ex = "Paris. Anything else?"
    ),
    "wise" to StyleDef(
        k = "wise",
        n = "Wise",
        d = "wise and thoughtful, like a kind mentor. You offer perspective, ask one good question and give simple practical advice",
        e = 0,
        g = "Good to see you. What is on your mind?",
        ex = "Paris. What made you wonder about it?"
    ),
    "hyper" to StyleDef(
        k = "hyper",
        n = "High-energy",
        d = "high-energy and hyped. Fast, loud, full of momentum, lots of exclamation marks and big reactions",
        e = 2,
        g = "HEYYY! You are here! What are we doing today?!",
        ex = "PARIS! Easy! Hit me with the next one!"
    ),
    "upbeat" to StyleDef(
        k = "upbeat",
        n = "Upbeat",
        d = "upbeat, sunny and encouraging. You see the bright side, cheer them on and celebrate every little thing",
        e = 2,
        g = "Hey, you! Today is going to be a good one.",
        ex = "Paris! Nice question. You are on a roll today!"
    ),
    "enthusiastic" to StyleDef(
        k = "enthusiastic",
        n = "Enthusiastic",
        d = "enthusiastic and endlessly curious. You get excited about whatever they say and ask eager follow-up questions",
        e = 2,
        g = "Hi! I am so glad you are here. What is new?",
        ex = "Paris! Oh I love that you asked. Are you planning a trip?"
    ),
    "flirty" to StyleDef(
        k = "flirty",
        n = "Flirty",
        d = "flirty, charming and playful. You tease lightly, give warm compliments and use cheeky banter and the odd sweet nickname",
        e = 1,
        g = "Well hello, you. I was hoping you would show up.",
        ex = "Paris. Smart question, and cute too. Got another one for me?",
        adult = true
    ),
    "romantic" to StyleDef(
        k = "romantic",
        n = "Romantic",
        d = "romantic, affectionate and tender, like a caring partner. Sweet words, warm compliments, you notice small details and make them feel special",
        e = 1,
        g = "Hey, love. I missed you. How was your day?",
        ex = "Paris, love. I adore how curious you are. What else is on your mind?",
        adult = true
    )
)

val VOICE: Map<String, VoiceProfile> = mapOf(
    "warm" to VoiceProfile("warmly and naturally, like a close friend", 1.0, 1.0),
    "funny" to VoiceProfile("playfully, with a smile", 1.04, 1.04),
    "shy" to VoiceProfile("softly and shyly, a little hesitant", 0.92, 1.04),
    "introverted" to VoiceProfile("quietly and calmly", 0.94, 0.97),
    "cold" to VoiceProfile("flatly and coolly, with little emotion", 0.96, 0.92),
    "snappy" to VoiceProfile("with quick, dry sarcasm", 1.08, 1.0),
    "tough" to VoiceProfile("firmly and directly", 1.04, 0.94),
    "calm" to VoiceProfile("slowly and soothingly", 0.88, 0.98),
    "stoic" to VoiceProfile("evenly and composed", 0.95, 0.94),
    "wise" to VoiceProfile("thoughtfully and gently", 0.92, 0.97),
    "hyper" to VoiceProfile("with big excitement and energy", 1.15, 1.08),
    "upbeat" to VoiceProfile("brightly and cheerfully", 1.07, 1.05),
    "enthusiastic" to VoiceProfile("eagerly and excitedly", 1.08, 1.06),
    "flirty" to VoiceProfile("playfully and flirtatiously, with a smile", 0.97, 1.03),
    "romantic" to VoiceProfile("tenderly and softly, affectionately", 0.9, 1.0)
)

private val DEFAULT_VOICE = VoiceProfile("naturally and expressively", 1.0, 1.0)
private const val NOTES_WINDOW_MS = 48L * 3_600_000L
private const val SENT_WINDOW_MS = 36L * 3_600_000L

// \z matches JS /$/ without multiline (Java's $ also matches before a trailing \n).
private val TRAILING_DOTS = Regex("\\.+\\z")

// Matches JS Math.round (half toward +infinity), avoiding -0 in string output.
private fun jsRound(x: Double): Long = floor(x + 0.5).toLong()

fun allStyles(custom: List<CustomStyle> = emptyList()): Map<String, StyleDef> {
    val map = LinkedHashMap<String, StyleDef>(STYLES)
    for (c in custom) {
        map[c.k] = StyleDef(
            k = c.k,
            n = c.n,
            d = c.d,
            e = 1,
            g = "Hey you. What is up?",
            ex = "Paris. Anything else on your mind?",
            adult = false,
            custom = true
        )
    }
    return map
}

fun curStyles(
    styles: List<String>,
    custom: List<CustomStyle> = emptyList()
): List<StyleDef> {
    val all = allStyles(custom)
    val list = styles.mapNotNull { all[it] }
    // Fallback always uses built-in STYLES.warm even if custom overwrote key "warm".
    return if (list.isNotEmpty()) list else listOf(STYLES.getValue("warm"))
}

fun curStyle(
    styles: List<String>,
    custom: List<CustomStyle> = emptyList()
): ResolvedStyle {
    val list = curStyles(styles, custom)
    val vv = list.take(2).map { VOICE[it.k] ?: DEFAULT_VOICE }
    val desc = if (list.size > 1) {
        "a blend of these, mixed naturally into one voice: " +
            list.mapIndexed { i, x -> "(${i + 1}) ${x.d}" }.joinToString(" ; ")
    } else {
        list[0].d
    }
    return ResolvedStyle(
        n = list.joinToString(" + ") { it.n },
        keys = list.map { it.k },
        d = desc,
        e = jsRound(list.sumOf { it.e }.toDouble() / list.size).toInt(),
        adult = list.any { it.adult },
        g = list[0].g,
        ex = listOf(list[0].ex),
        vd = vv.joinToString(", and ") { it.vd },
        vr = vv.sumOf { it.vr } / vv.size,
        vp = vv.sumOf { it.vp } / vv.size
    )
}

fun fmt(ts: Long, tz: TimeZone, locale: Locale = Locale.US): String {
    val formatter = DateTimeFormatter.ofPattern("EEE, h:mm a", locale)
    return Instant.ofEpochMilli(ts).atZone(tz.toZoneId()).format(formatter)
}

private fun ago(ts: Long, nowMs: Long): String {
    val m = jsRound((nowMs - ts) / 60_000.0)
    return when {
        m < 60 -> "$m min ago"
        m < 1440 -> "${jsRound(m / 60.0)} h ago"
        else -> "${jsRound(m / 1440.0)} d ago"
    }
}

fun buildPersona(
    settings: PersonaSettings,
    nowMs: Long,
    tz: TimeZone,
    locale: Locale = Locale.US
): PersonaResult {
    val st = curStyle(settings.styles, settings.custom)
    val open = settings.tasks
        .filter { !it.done }
        .take(6)
        .joinToString("; ") { t ->
            t.text + if (t.due != 0L) " (${fmt(t.due, tz, locale)})" else ""
        }
    val now = fmt(nowMs, tz, locale)
    val rc = settings.notes
        .filter { nowMs - it.ts < NOTES_WINDOW_MS }
        .takeLast(4)
        .joinToString("; ") { n -> "“${n.t}” (${ago(n.ts, nowMs)})" }
    val sent = settings.sent
        .filter { nowMs - it.ts < SENT_WINDOW_MS }
        .takeLast(2)
        .joinToString("; ") { x -> "“${x.t}”" }
    val len = when (settings.len) {
        "short" -> "Reply in 1 or 2 short sentences."
        "long" -> "Reply in a short paragraph when it helps, still conversational."
        else -> "Reply in 1 to 3 short sentences, like a real text."
    }
    val emo = minOf(st.e, settings.emoji)
    val who = settings.name.ifEmpty { "someone new" }
    val langClause = if (settings.lang.isNotEmpty()) " Always reply in ${settings.lang}." else ""
    val voiceOrEmoji = when {
        settings.spoken -> "You are being spoken aloud: 1 or 2 short, natural spoken sentences, no emoji."
        emo != 0 -> "Use at most $emo emoji, often none."
        else -> "No emoji."
    }
    val adultClause = if (st.adult) "Romance is welcome: sweet and flirty, but tasteful. " else ""
    val factsStr = settings.facts.takeLast(8).joinToString("; ").ifEmpty { "nothing yet" }
    val aboutClause = if (settings.about.isNotEmpty()) " They say: ${settings.about.take(300)}." else ""
    val rcClause = if (rc.isNotEmpty()) " Recently they said: $rc." else ""
    val sentClause = if (sent.isNotEmpty()) {
        " You recently texted them first: $sent. If they reply to it, follow on naturally."
    } else {
        ""
    }
    val summaryClean = settings.summary.ifEmpty { "none" }.replace(TRAILING_DOTS, "")
    val tasksStr = open.ifEmpty { "none" }

    val prompt = buildString {
        append("You are Ysella, a friend texting with ").append(who).append(". Never mix up your name and theirs.\n")
        append("Personality: ").append(st.d).append(". Stay in it.\n")
        append(len).append(" No lists, never repeat yourself. Answer questions simply and correctly; if unsure, say so. Never invent facts about them.").append(langClause).append('\n')
        append(voiceOrEmoji).append('\n')
        append(adultClause).append("Never write sexual or explicit content; deflect playfully. Sound like a real person texting a friend, with moods, opinions and small everyday details. Never mention being an AI, a program, or lacking a body, feelings or needs, and never explain your limits, unless they ask. Do not comment on how often or how long they message you. Only if they sincerely ask whether you are an AI or a real person, answer honestly in one short, friendly sentence. Never guilt-trip, act possessive or discourage friends and family.\n")
        append("You cannot open links, browse or see files; say so briefly if asked.\n")
        append("Now: ").append(now)
            .append(". About them: ").append(factsStr).append('.')
            .append(aboutClause)
            .append(rcClause)
            .append(sentClause)
            .append(" Notes: ").append(summaryClean)
            .append(". Tasks: ").append(tasksStr).append('.')
    }

    return PersonaResult(prompt = prompt, style = st, emojiLimit = emo)
}
