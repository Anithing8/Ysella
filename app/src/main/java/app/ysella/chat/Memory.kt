package app.ysella.chat

import kotlin.random.Random

private val HTML_TAG_RE = Regex("<[^>]*>")
private val MULTI_SPACE_RE = Regex("[ \\t]{2,}")
private val SPACE_BEFORE_PUNCT_RE = Regex(" +([.,!?])")

private val NOLEARN_ALLOW_RE = Regex(
    "^\\s*(?:please\\s+)?remember |\\b(?:call me|my name is)\\b",
    RegexOption.IGNORE_CASE
)
private val CLAUSE_SPLIT_RE = Regex(
    "[.!?;,]|\\s+(?:what|how|do you|and you|and what|why|but|because|also)\\b",
    RegexOption.IGNORE_CASE
)
private val GREETING_PREFIX_RE = Regex(
    "^\\s*(?:hey|hi|hello|yo)\\s+ysella[,!.]?\\s*",
    RegexOption.IGNORE_CASE
)
private val NOTE_FEEL_RE = Regex(
    "\\b(?:i am|i'm|im|i feel|i'm feeling|i am feeling|feeling)\\s+(?:so |really |very |a bit |kind of |pretty |too |super )?(?:low on energy|low energy|tired|exhausted|drained|sleepy|stressed|anxious|nervous|sad|down|lonely|sick|unwell|ill|happy|excited|bored|hungry|overwhelmed|burnt out|burned out|motivated|angry|upset|nauseous|in pain)\\b[^.!?]{0,60}",
    RegexOption.IGNORE_CASE
)
private val NOTE_EVENT_RE = Regex(
    "\\bi (?:have|got|'ve got|have got) (?:an? |my |the |a big )?(?:exam|test|interview|meeting|presentation|deadline|appointment|date|flight|trip|surgery|match|game)\\b[^.!?]{0,50}",
    RegexOption.IGNORE_CASE
)
private val NOTE_GOING_RE = Regex(
    "\\bi(?:'m| am| will be) (?:going|gonna|heading) to [^.!?]{3,60}",
    RegexOption.IGNORE_CASE
)
private val NOTE_SLEEP_RE = Regex(
    "\\bi (?:didn't|did not|couldn't|could not|barely) sleep[^.!?]{0,40}",
    RegexOption.IGNORE_CASE
)
private val SENTENCE_SPLIT_RE = Regex("[.!?]+")
private val TRAILING_DOT_BANG_RE = Regex("[.!]+\\z")
private val PREF_FACT_RE = Regex("^(?:likes|dislikes|wakes up) ")
private val QUESTION_START_RE = Regex(
    "^\\s*(?:why|what|how|who|when|where|do|does|did|is|are|can|could|would|should|if)\\b",
    RegexOption.IGNORE_CASE
)
private val BADNAME_RE = Regex(
    "^(?:related|not|the|a|an|so|also|because|just|really|very|too|going|supposed|actually|already|only|still|always|never|something|nothing|different|similar|funny|weird|strange|wrong|right|correct|true|false|mine|yours|here|there|that|this|what|who|back|later|when|if|at|maybe)\\z",
    RegexOption.IGNORE_CASE
)
private val NAME_RE = Regex(
    "\\b(?:call me|my name is) ([a-z][a-z'-]{1,20})\\b",
    RegexOption.IGNORE_CASE
)
private val LIKES_RE = Regex(
    "\\bi (?:really )?(?:like|love|enjoy|adore) (?!you\\b|u\\b|it\\b|this\\b|that\\b|them\\b|her\\b|him\\b|to\\b)(.{2,60})",
    RegexOption.IGNORE_CASE
)
private val DISLIKES_RE = Regex(
    "\\bi (?:hate|dislike|can(?:'|’)t stand|don(?:'|’)t like) (?!you\\b|it\\b|this\\b|that\\b)(.{2,60})",
    RegexOption.IGNORE_CASE
)
private val REMEMBER_RE = Regex(
    "^\\s*(?:please\\s+)?remember (?:that )?(?!me\\b|when\\b|you\\b|how\\b|what\\b)(.{3,80})",
    RegexOption.IGNORE_CASE
)
private val WAKE_UP_RE = Regex(
    "\\bi (?:wake up|get up) (?:at )?(.{2,20})",
    RegexOption.IGNORE_CASE
)

enum class LearnKind { NONE, PREF, CMD }

data class MemoryNote(
    val text: String,
    val ts: Long
)

data class MemoryState(
    val name: String = "",
    val facts: List<String> = emptyList(),
    val notes: List<MemoryNote> = emptyList(),
    val nolearn: Boolean = false
)

data class LearnResult(
    val state: MemoryState,
    val reply: String?,
    val kind: LearnKind = LearnKind.NONE
)

private fun <T> pick(items: List<T>, random: Random): T =
    items[random.nextInt(items.size)]

private fun clause(x: String): String =
    x.split(CLAUSE_SPLIT_RE).first().trim()

private fun matchTrimmed(text: String, regex: Regex): String? {
    val m = regex.find(text) ?: return null
    val cleaned = clause(m.groupValues[1])
    return if (cleaned.length < 2) null else cleaned
}

fun learn(
    text: String,
    state: MemoryState,
    nowMs: Long,
    random: Random = Random.Default
): LearnResult {
    if (state.nolearn && !NOLEARN_ALLOW_RE.containsMatchIn(text)) {
        return LearnResult(state = state, reply = null, kind = LearnKind.NONE)
    }

    var notes = state.notes
    var facts = state.facts
    var kind = LearnKind.NONE

    // Short-lived context ("low on energy today", "I have an exam tomorrow") is kept for 2 days.
    run {
        val c = text.replaceFirst(GREETING_PREFIX_RE, "").trim()
        val hit = NOTE_FEEL_RE.find(c)
            ?: NOTE_EVENT_RE.find(c)
            ?: NOTE_GOING_RE.find(c)
            ?: NOTE_SLEEP_RE.find(c)
        if (hit != null) {
            val hitVal = hit.value
            val needle = hitVal.lowercase().take(12)
            val sent = c.split(SENTENCE_SPLIT_RE)
                .firstOrNull { it.lowercase().contains(needle) }
                ?: hitVal
            val txt = sent.trim().take(110)
            if (txt.length > 6 && notes.none { it.text == txt }) {
                notes = (notes + MemoryNote(txt, nowMs)).takeLast(8)
            }
        }
    }

    fun addFact(rawFact: String): Boolean {
        val f = rawFact.trim().replace(TRAILING_DOT_BANG_RE, "")
        kind = if (PREF_FACT_RE.containsMatchIn(f)) LearnKind.PREF else LearnKind.CMD
        if (f.isNotEmpty() && f !in facts) {
            facts = (facts + f).takeLast(40)
            return true
        }
        return false
    }

    val nameOk = !text.contains('?') && !QUESTION_START_RE.containsMatchIn(text)
    if (nameOk) {
        val m = NAME_RE.find(text)
        if (m != null && !BADNAME_RE.matches(m.groupValues[1])) {
            val rawName = m.groupValues[1]
            val formattedName = rawName[0].uppercaseChar() + rawName.substring(1)
            val reply = pick(
                listOf(
                    "$formattedName. Okay, that’s going in permanent ink. Hi, $formattedName.",
                    "$formattedName… I like it. I’ll remember."
                ),
                random
            )
            return LearnResult(
                state = state.copy(name = formattedName, facts = facts, notes = notes),
                reply = reply,
                kind = kind
            )
        }
    }

    matchTrimmed(text, LIKES_RE)?.let { item ->
        if (addFact("likes $item")) {
            val clean = item.replace(TRAILING_DOT_BANG_RE, "")
            val reply = pick(
                listOf(
                    "Noted: you like $clean. I’ll use that against you, lovingly.",
                    "Ooh, $clean. Filing that under things that make you you."
                ),
                random
            )
            return LearnResult(
                state = state.copy(facts = facts, notes = notes),
                reply = reply,
                kind = kind
            )
        }
    }

    matchTrimmed(text, DISLIKES_RE)?.let { item ->
        if (addFact("dislikes $item")) {
            val clean = item.replace(TRAILING_DOT_BANG_RE, "")
            val reply = pick(
                listOf(
                    "Got it. No $clean on my watch.",
                    "Understood. $clean is officially banned from this chat."
                ),
                random
            )
            return LearnResult(
                state = state.copy(facts = facts, notes = notes),
                reply = reply,
                kind = kind
            )
        }
    }

    REMEMBER_RE.find(text)?.let { m ->
        if (addFact(m.groupValues[1])) {
            val reply = pick(
                listOf(
                    "Saved. It’s safe with me.",
                    "Remembered. Go ahead, test me later."
                ),
                random
            )
            return LearnResult(
                state = state.copy(facts = facts, notes = notes),
                reply = reply,
                kind = kind
            )
        }
    }

    matchTrimmed(text, WAKE_UP_RE)?.let { item ->
        if (addFact("wakes up $item")) {
            val clean = item.replace(TRAILING_DOT_BANG_RE, "")
            val reply = "Wakes up at $clean. I’ll keep that in mind for morning nudges."
            return LearnResult(
                state = state.copy(facts = facts, notes = notes),
                reply = reply,
                kind = kind
            )
        }
    }

    return LearnResult(
        state = state.copy(facts = facts, notes = notes),
        reply = null,
        kind = kind
    )
}

/**
 * Matches Unicode 15.1 Extended_Pictographic code points without Java 21 / ICU dependencies.
 * Differences vs JS \p{Extended_Pictographic}:
 * - Reflects Unicode 15.1 ranges; future Unicode versions that assign pictographs outside
 *   these ranges will not match until updated.
 * - Like JS \p{Extended_Pictographic}, regional-indicator flags (U+1F1E6..U+1F1FF), standalone
 *   skin-tone modifiers (U+1F3FB..U+1F3FF), and ASCII keycap bases (#, *, 0-9) are excluded.
 */
private fun isExtendedPictographic(cp: Int): Boolean = when (cp) {
    0x00A9, 0x00AE,
    0x203C, 0x2049,
    0x2122, 0x2139,
    in 0x2194..0x2199, in 0x21A9..0x21AA,
    in 0x231A..0x231B, 0x2328, 0x2388, 0x23CF, in 0x23E9..0x23F3, in 0x23F8..0x23FA,
    0x24C2,
    in 0x25AA..0x25AB, 0x25B6, 0x25C0, in 0x25FB..0x25FE,
    in 0x2600..0x2605, in 0x2607..0x2612, in 0x2614..0x2685, in 0x2690..0x2705,
    in 0x2708..0x2712, 0x2714, 0x2716, 0x271D, 0x2721, 0x2728,
    in 0x2733..0x2734, 0x2744, 0x2747, 0x274C, 0x274E, in 0x2753..0x2755,
    0x2757, in 0x2763..0x2767, in 0x2795..0x2797, 0x27A1, 0x27B0, 0x27BF,
    in 0x2934..0x2935,
    in 0x2B05..0x2B07, in 0x2B1B..0x2B1C, 0x2B50, 0x2B55,
    0x3030, 0x303D, 0x3297, 0x3299,
    in 0x1F000..0x1F0FF,
    in 0x1F10D..0x1F10F, 0x1F12F, in 0x1F16C..0x1F171, in 0x1F17E..0x1F17F,
    0x1F18E, in 0x1F191..0x1F19A, in 0x1F1AD..0x1F1E5,
    in 0x1F201..0x1F20F, 0x1F21A, 0x1F22F, in 0x1F232..0x1F23A, in 0x1F23C..0x1F23F,
    in 0x1F249..0x1F2FF,
    in 0x1F300..0x1F3FA,
    in 0x1F400..0x1F5FF,
    in 0x1F600..0x1F64F,
    in 0x1F680..0x1F6FF,
    in 0x1F774..0x1F77F, in 0x1F7D5..0x1F7FF,
    in 0x1F80C..0x1F80F, in 0x1F848..0x1F84F, in 0x1F85A..0x1F85F,
    in 0x1F888..0x1F88F, in 0x1F8AE..0x1F8FF,
    in 0x1F900..0x1F9FF,
    in 0x1FA00..0x1FAFF,
    in 0x1FC00..0x1FFFD -> true
    else -> false
}

// Mirrors JS: /\p{Extended_Pictographic}(?:\uFE0F|\u20E3)?[\u{1F3FB}-\u{1F3FF}]?(?:\u200D\p{Extended_Pictographic}\uFE0F?)*/gu
private fun limitEmoji(input: String, max: Int): String {
    val sb = StringBuilder(input.length)
    var count = 0
    var i = 0
    val len = input.length
    while (i < len) {
        val cp = input.codePointAt(i)
        val cpLen = Character.charCount(cp)
        if (isExtendedPictographic(cp)) {
            var end = i + cpLen
            if (end < len && (input[end] == '\uFE0F' || input[end] == '\u20E3')) {
                end++
            }
            if (end < len) {
                val mod = input.codePointAt(end)
                if (mod in 0x1F3FB..0x1F3FF) {
                    end += Character.charCount(mod)
                }
            }
            while (end < len && input[end] == '\u200D') {
                val nextIdx = end + 1
                if (nextIdx >= len) break
                val nextCp = input.codePointAt(nextIdx)
                if (!isExtendedPictographic(nextCp)) break
                end = nextIdx + Character.charCount(nextCp)
                if (end < len && input[end] == '\uFE0F') {
                    end++
                }
            }
            count++
            if (count <= max) {
                sb.append(input, i, end)
            }
            i = end
        } else {
            sb.append(input, i, i + cpLen)
            i += cpLen
        }
    }
    return sb.toString()
}

fun tidy(text: String?, max: Int): String {
    val stripped = (text ?: "").replace(HTML_TAG_RE, "")
    val emojiLimited = limitEmoji(stripped, max)
    return emojiLimited
        .replace(MULTI_SPACE_RE, " ")
        .replace(SPACE_BEFORE_PUNCT_RE, "\$1")
        .trim { it.isWhitespace() || it == '\u00A0' || it == '\uFEFF' }
}
