package app.ysella.chat

import java.util.Locale
import java.util.TimeZone
import kotlin.random.Random

private val HER_ANSWER_RE = Regex(
    "\\bwhat (?:do|would) you (?:like|love|enjoy)\\b|\\bwhat(?:'|’)?s your favou?rite\\b|\\bwhat about you\\b|\\bhow about you\\b|\\band you\\b"
)
private val NOTE_TAKE_1_RE = Regex(
    "^(?:please )?(?:take|make|add|save|write)(?: a)? note(?: that| to self)?[:,]?\\s+(.+)\\z",
    RegexOption.IGNORE_CASE
)
private val NOTE_TAKE_2_RE = Regex(
    "^note(?: that| down)?[:,]?\\s+(.+)\\z",
    RegexOption.IGNORE_CASE
)
private val NOTE_TAKE_3_RE = Regex(
    "^(?:write|jot) (?:this |that )?down[:,]?\\s+(.+)\\z",
    RegexOption.IGNORE_CASE
)
private val NOTE_READ_1_RE = Regex(
    "^(?:read|show|what(?:'s| is| are)) (?:me )?(?:my )?(?:latest )?notes?(?: back)?\\z"
)
private val NOTE_READ_2_RE = Regex(
    "^what did i (?:note|write) down\\z"
)
private val SAFETY_RE = Regex(
    "\\b(kill myself|suicid\\w*|want to die|end my life|end it all|hurt myself|self[- ]?harm|don(?:'|’)t want to (?:live|be here))\\b",
    RegexOption.IGNORE_CASE
)
private val EXPLICIT_RE = Regex(
    "\\b(sex|sexy|nude|nudes|naked|horny|fuck\\w*|dick|pussy|boobs?|blowjob|erotic|orgasm)\\b",
    RegexOption.IGNORE_CASE
)
private val ADD_TASK_RE = Regex(
    "remind me|set (a )?reminder|add (a )?task|add to (my )?(list|tasks)",
    RegexOption.IGNORE_CASE
)
private val ABOUT_ME_RE = Regex(
    "what do you (know|remember)|about me",
    RegexOption.IGNORE_CASE
)
private val FORGET_ALL_RE = Regex(
    "forget (everything|all)|reset memory",
    RegexOption.IGNORE_CASE
)
private val MY_NAME_RE = Regex(
    "\\b(what(?:'|’)?s|what is|tell me) my name\\b|\\bwho am i\\b",
    RegexOption.IGNORE_CASE
)
private val WHO_ARE_YOU_RE = Regex(
    "\\b(your name|who are you|what are you)\\b",
    RegexOption.IGNORE_CASE
)

const val NO_AI_SENTINEL: String = "__NOAI__"

private const val SAFETY_REPLY: String =
    "I’m really glad you told me, and I’m not going to skip past it. Please reach out now to someone near you, a friend or family member, or your local emergency number or a crisis line. If you might act on it, call emergency services right away. I’m here too. What’s going on?"

private val EXPLICIT_REPLIES: List<String> = listOf(
    "Okay, slow down there. I’m all about sweet, not that. Tell me something that made you smile today instead.",
    "Nope, keeping it classy. But I’ll happily flirt with your taste in music. What are you listening to lately?"
)

private val HER_ANSWER_REPLIES: List<String> = listOf(
    "Me? I like long chats, rainy evenings and watching you win small things.",
    "I’m a sucker for good stories, warm drinks and people who ask me questions back.",
    "Honestly? Making you smile on a bad day. Also, anything with chocolate in it."
)

enum class CloudProvider { NONE, GEMINI, GROQ }

enum class RouteBranch { SAFETY, EXPLICIT, TASK, PHONE, NOTE, MATH, ANSWER, NONE }

fun interface PhoneActions {
    fun run(text: String, alts: List<String>): String?
}

data class PadNote(
    val text: String,
    val ts: Long
)

data class ChatTurn(
    val user: String,
    val assistant: String
)

data class VoiceExtrasResult(
    val branch: RouteBranch,
    val reply: String,
    val pad: List<PadNote>
)

data class RouterState(
    val name: String = "",
    val facts: List<String> = emptyList(),
    val notes: List<MemoryNote> = emptyList(),
    val pad: List<PadNote> = emptyList(),
    val tasks: List<TaskItem> = emptyList(),
    val summary: String = "",
    val raw: List<ChatTurn> = emptyList(),
    val nolearn: Boolean = false,
    val aiOn: Boolean = false,
    val cloudProvider: CloudProvider = CloudProvider.NONE,
    val locale: Locale = Locale.getDefault(),
    val taskSettings: TaskSettings = TaskSettings()
)

data class RouteResult(
    val branch: RouteBranch,
    val reply: String?,
    val name: String,
    val facts: List<String>,
    val notes: List<MemoryNote>,
    val pad: List<PadNote>,
    val tasks: List<TaskItem>,
    val summary: String,
    val raw: List<ChatTurn>,
    val scheduleTask: TaskItem? = null,
    val cancelTaskIds: List<Long> = emptyList()
)

private fun <T> pick(items: List<T>, random: Random): T =
    items[random.nextInt(items.size)]

private fun privacyLine(cloudProvider: CloudProvider): String = when (cloudProvider) {
    CloudProvider.NONE -> "Everything stays on this device."
    CloudProvider.GEMINI -> "It is saved on this phone. Gemini only sees what it needs to write each reply."
    CloudProvider.GROQ -> "It is saved on this phone. Groq only sees what it needs to write each reply."
}

fun herAnswer(lowerTrimmed: String, random: Random = Random.Default): String {
    if (HER_ANSWER_RE.containsMatchIn(lowerTrimmed)) {
        return pick(HER_ANSWER_REPLIES, random)
    }
    return ""
}

fun voiceExtras(
    text: String,
    lowerTrimmed: String,
    pad: List<PadNote>,
    nowMs: Long
): VoiceExtrasResult? {
    val noteMatch = NOTE_TAKE_1_RE.find(text)
        ?: NOTE_TAKE_2_RE.find(text)
        ?: NOTE_TAKE_3_RE.find(text)
    if (noteMatch != null) {
        val body = noteMatch.groupValues[1].trim().take(500)
        val updatedPad = (pad + PadNote(body, nowMs)).takeLast(100)
        return VoiceExtrasResult(
            branch = RouteBranch.NOTE,
            reply = "Saved to your notes.",
            pad = updatedPad
        )
    }

    if (NOTE_READ_1_RE.containsMatchIn(lowerTrimmed) || NOTE_READ_2_RE.containsMatchIn(lowerTrimmed)) {
        val latest = pad.takeLast(3).reversed()
        val reply = if (latest.isNotEmpty()) {
            "Your latest notes: " + latest.mapIndexed { i, x -> "${i + 1}. ${x.text}" }.joinToString(" ")
        } else {
            "You have no notes yet."
        }
        return VoiceExtrasResult(
            branch = RouteBranch.NOTE,
            reply = reply,
            pad = pad
        )
    }

    // calc(l) and convertUnits(l) live in the existing math/units module in package app.ysella.chat.
    val mathReply = calc(lowerTrimmed) ?: convertUnits(lowerTrimmed)
    if (!mathReply.isNullOrEmpty()) {
        return VoiceExtrasResult(
            branch = RouteBranch.MATH,
            reply = mathReply,
            pad = pad
        )
    }
    return null
}

fun route(
    text: String,
    alts: List<String>,
    state: RouterState,
    nowMs: Long,
    tz: TimeZone,
    actions: PhoneActions,
    random: Random = Random.Default
): RouteResult {
    val l = text.lowercase().trim()

    fun result(
        branch: RouteBranch,
        reply: String?,
        name: String = state.name,
        facts: List<String> = state.facts,
        notes: List<MemoryNote> = state.notes,
        pad: List<PadNote> = state.pad,
        tasks: List<TaskItem> = state.tasks,
        summary: String = state.summary,
        raw: List<ChatTurn> = state.raw,
        scheduleTask: TaskItem? = null,
        cancelTaskIds: List<Long> = emptyList()
    ) = RouteResult(
        branch = branch,
        reply = reply,
        name = name,
        facts = facts,
        notes = notes,
        pad = pad,
        tasks = tasks,
        summary = summary,
        raw = raw,
        scheduleTask = scheduleTask,
        cancelTaskIds = cancelTaskIds
    )

    if (SAFETY_RE.containsMatchIn(l)) {
        return result(RouteBranch.SAFETY, SAFETY_REPLY)
    }

    if (EXPLICIT_RE.containsMatchIn(l)) {
        return result(RouteBranch.EXPLICIT, pick(EXPLICIT_REPLIES, random))
    }

    if (ADD_TASK_RE.containsMatchIn(text)) {
        // parseTask(raw, nowMs, tz, settings, random) from TaskParser.kt returns (task: TaskItem, reply: String).
        val parsed = parseTask(text, nowMs, tz, state.taskSettings, random)
        return result(
            branch = RouteBranch.TASK,
            reply = parsed.reply,
            tasks = state.tasks + parsed.task,
            scheduleTask = parsed.task.takeIf { it.due != 0L }
        )
    }

    val phoneReply = try {
        actions.run(text, alts)
    } catch (_: Throwable) {
        null
    }
    if (!phoneReply.isNullOrEmpty()) {
        return result(RouteBranch.PHONE, phoneReply)
    }

    voiceExtras(text, l, state.pad, nowMs)?.let { ex ->
        return result(ex.branch, ex.reply, pad = ex.pad)
    }

    val memIn = MemoryState(
        name = state.name,
        facts = state.facts,
        notes = state.notes,
        nolearn = state.nolearn
    )
    val learned = learn(text, memIn, nowMs, random)
    val curName = learned.state.name
    val curFacts = learned.state.facts
    val curNotes = learned.state.notes

    if (learned.reply != null && !(state.aiOn && learned.kind == LearnKind.PREF)) {
        return result(
            branch = RouteBranch.ANSWER,
            reply = learned.reply,
            name = curName,
            facts = curFacts,
            notes = curNotes
        )
    }

    handleTaskCommand(l, state.tasks, nowMs, tz, state.locale, random)?.let { taskCmd ->
        return result(
            branch = RouteBranch.TASK,
            reply = taskCmd.reply,
            name = curName,
            facts = curFacts,
            notes = curNotes,
            tasks = taskCmd.tasks,
            cancelTaskIds = listOfNotNull(taskCmd.cancelTaskId)
        )
    }

    if (ABOUT_ME_RE.containsMatchIn(l)) {
        val bits = buildList {
            if (curName.isNotEmpty()) add("Your name is $curName.")
            if (curFacts.isNotEmpty()) add("You told me:\n- " + curFacts.joinToString("\n- "))
        }
        val reply = if (bits.isNotEmpty()) {
            bits.joinToString("\n") + "\n" + privacyLine(state.cloudProvider)
        } else {
            "Not much yet. Tell me your name, what you like, what you can’t stand. I’m a good listener."
        }
        return result(
            branch = RouteBranch.ANSWER,
            reply = reply,
            name = curName,
            facts = curFacts,
            notes = curNotes
        )
    }

    if (FORGET_ALL_RE.containsMatchIn(l)) {
        // Matches JS brain(): clears facts, name, tasks, summary, raw; notes and pad are left untouched.
        return result(
            branch = RouteBranch.ANSWER,
            reply = "Memory wiped. Hi, I’m Ysella. Have we met?",
            name = "",
            facts = emptyList(),
            notes = curNotes,
            tasks = emptyList(),
            summary = "",
            raw = emptyList(),
            cancelTaskIds = state.tasks.map { it.id }
        )
    }

    if (MY_NAME_RE.containsMatchIn(l)) {
        val reply = if (curName.isNotEmpty()) {
            "You’re $curName."
        } else {
            "You haven’t told me yet. What should I call you?"
        }
        return result(
            branch = RouteBranch.ANSWER,
            reply = reply,
            name = curName,
            facts = curFacts,
            notes = curNotes
        )
    }

    if (WHO_ARE_YOU_RE.containsMatchIn(l)) {
        val reply = "I’m Ysella. I live on your phone, keep your tasks, and remember what you tell me. " +
            privacyLine(state.cloudProvider)
        return result(
            branch = RouteBranch.ANSWER,
            reply = reply,
            name = curName,
            facts = curFacts,
            notes = curNotes
        )
    }

    return result(
        branch = RouteBranch.NONE,
        reply = if (state.aiOn) null else NO_AI_SENTINEL,
        name = curName,
        facts = curFacts,
        notes = curNotes
    )
}
