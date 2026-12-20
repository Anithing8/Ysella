package app.ysella.chat

fun interface AiClient {
    fun ask(
        system: String,
        turns: List<ChatTurn>,
        user: String,
        maxTokens: Int,
        emoji: Int
    ): String
}

data class ChatMessage(
    val who: String,
    val text: String,
    val ts: Long
)

data class CompactState(
    val summary: String = "",
    val raw: List<ChatTurn> = emptyList(),
    val chat: List<ChatMessage> = emptyList()
)

enum class CompactionAction {
    NONE,
    IMMEDIATE,
    SCHEDULED
}

data class ReplyRequest(
    val system: String,
    val turns: List<ChatTurn>,
    val user: String,
    val maxTokens: Int,
    val emoji: Int,
    val replyLimit: Int,
    val allowEmptyRetry: Boolean
)

data class ReplyOutcome(
    val state: CompactState,
    val reply: String?,
    val errorMessage: String?,
    val retryable: Boolean,
    val sourcesLine: String?,
    val compaction: CompactionAction
)

data class CompactOutcome(
    val state: CompactState,
    val refreshed: Boolean,
    val notice: String?
)

const val CAP_HIT_MESSAGE =
    "The daily token limit you set has been reached. Raise it in Settings > Brain, or try again tomorrow."

const val CLOUD_COMPACT_DELAY_MS = 20_000L

const val MEMORY_REFRESH_NOTICE = "Ysella refreshed her memory"

private const val COMPACT_SYSTEM_PROMPT =
    "You turn chats into short memory notes. Output only the notes. Never add anything that is not in the chat. Never use emoji."

private const val SEED_USER_GREETING = "hey"
private const val SEED_USER_CAPITAL = "what's the capital of France?"
private const val CHAT_HISTORY_LIMIT = 80
private const val SUMMARY_MAX_CHARS = 700

fun isCapHit(cloudOn: Boolean, cap: Int, tokensUsedToday: Long): Boolean =
    cloudOn && cap > 0 && tokensUsedToday >= cap.toLong()

fun replyMax(lenSetting: String?, spoken: Boolean = false): Int =
    if (spoken || lenSetting == "short") 90 else if (lenSetting == "long") 400 else 160

fun replyLim(lenSetting: String?, spoken: Boolean = false): Int =
    if (spoken || lenSetting == "short") 400 else if (lenSetting == "long") 1800 else 900

fun clip(text: String, limit: Int): String {
    if (limit <= 0) return ""
    if (text.length <= limit) return text
    val c = text.substring(0, limit)
    val i = maxOf(
        c.lastIndexOf(". "),
        c.lastIndexOf("! "),
        c.lastIndexOf("? "),
        c.lastIndexOf(".\n")
    )
    return if (i > limit * 0.5) c.substring(0, i + 1) else c
}

fun buildReplyRequest(
    userText: String,
    state: CompactState,
    persona: String,
    lenSetting: String?,
    spoken: Boolean = false,
    cloudOn: Boolean = false,
    webContext: String = "",
    styleGreeting: String = "Hey you! How is your day going so far?",
    styleExample: String = "Paris! Easy one. Got anything harder for me?"
): ReplyRequest {
    // Small on-device models copy examples; cloud models skip seeds to save tokens.
    val seeds = if (cloudOn) {
        emptyList()
    } else {
        listOf(
            ChatTurn(SEED_USER_GREETING, styleGreeting),
            ChatTurn(SEED_USER_CAPITAL, styleExample)
        )
    }
    val turns = seeds + if (cloudOn) state.raw else state.raw.takeLast(4)
    val maxTokens = replyMax(lenSetting, spoken) + if (webContext.isNotEmpty()) 100 else 0
    return ReplyRequest(
        system = persona + webContext,
        turns = turns,
        user = userText,
        maxTokens = maxTokens,
        emoji = 0,
        replyLimit = replyLim(lenSetting, spoken),
        allowEmptyRetry = !cloudOn
    )
}

fun shouldRetryEmptyReply(
    rawResponse: String,
    cloudOn: Boolean,
    lastAiErr: String = "",
    emoji: Int = 0
): Boolean = tidy(rawResponse, emoji).length < 2 && !cloudOn && lastAiErr.isEmpty()

fun finishReply(
    raw: String,
    state: CompactState,
    userText: String,
    nowMs: Long,
    lenSetting: String? = "normal",
    spoken: Boolean = false,
    cloudOn: Boolean = false,
    lastAiErr: String = "",
    sources: List<String> = emptyList(),
    emoji: Int = 0
): ReplyOutcome {
    val cleaned = tidy(raw, emoji)
    val out = clip(cleaned, replyLim(lenSetting, spoken))
    if (out.length < 2) {
        val err = if (lastAiErr.isNotEmpty()) {
            "Ysella could not reply. $lastAiErr"
        } else {
            "Ysella did not answer."
        }
        return ReplyOutcome(
            state = state,
            reply = null,
            errorMessage = err,
            retryable = true,
            sourcesLine = null,
            compaction = CompactionAction.NONE
        )
    }
    val nextChat = (state.chat + ChatMessage(who = "ai", text = out, ts = nowMs))
        .takeLast(CHAT_HISTORY_LIMIT)
    val nextRaw = state.raw + ChatTurn(user = userText, assistant = out)
    val nextState = state.copy(chat = nextChat, raw = nextRaw)
    val sourcesLine = if (sources.isNotEmpty()) "Sources: ${sources.joinToString(", ")}" else null
    return ReplyOutcome(
        state = nextState,
        reply = out,
        errorMessage = null,
        retryable = false,
        sourcesLine = sourcesLine,
        compaction = compactionAction(nextState, cloudOn)
    )
}

fun runReply(
    userText: String,
    state: CompactState,
    persona: String,
    ai: AiClient,
    nowMs: Long,
    lenSetting: String? = "normal",
    spoken: Boolean = false,
    cloudOn: Boolean = false,
    webContext: String = "",
    sources: List<String> = emptyList(),
    styleGreeting: String = "Hey you! How is your day going so far?",
    styleExample: String = "Paris! Easy one. Got anything harder for me?",
    cap: Int = 0,
    tokensUsedToday: Long = 0L,
    lastAiErrProvider: () -> String = { "" }
): ReplyOutcome {
    if (isCapHit(cloudOn, cap, tokensUsedToday)) {
        return ReplyOutcome(
            state = state,
            reply = null,
            errorMessage = CAP_HIT_MESSAGE,
            retryable = false,
            sourcesLine = null,
            compaction = CompactionAction.NONE
        )
    }
    val req = buildReplyRequest(
        userText = userText,
        state = state,
        persona = persona,
        lenSetting = lenSetting,
        spoken = spoken,
        cloudOn = cloudOn,
        webContext = webContext,
        styleGreeting = styleGreeting,
        styleExample = styleExample
    )
    var rawResp = safeAsk(ai, req.system, req.turns, req.user, req.maxTokens, req.emoji)
    var err = lastAiErrProvider()
    if (shouldRetryEmptyReply(rawResp, cloudOn, err, req.emoji)) {
        rawResp = safeAsk(ai, req.system, req.turns, req.user, req.maxTokens, req.emoji)
        err = lastAiErrProvider()
    }
    return finishReply(
        raw = rawResp,
        state = state,
        userText = userText,
        nowMs = nowMs,
        lenSetting = lenSetting,
        spoken = spoken,
        cloudOn = cloudOn,
        lastAiErr = err,
        sources = sources,
        emoji = req.emoji
    )
}

fun compactionAction(state: CompactState, cloudOn: Boolean): CompactionAction {
    val chars = state.raw.sumOf { it.user.length + it.assistant.length } + state.summary.length
    val maxTurns = if (cloudOn) 7 else 5
    val maxChars = if (cloudOn) 2600 else 1800
    return if (state.raw.size > maxTurns || chars > maxChars) {
        if (cloudOn) CompactionAction.SCHEDULED else CompactionAction.IMMEDIATE
    } else {
        CompactionAction.NONE
    }
}

fun needsCompact(state: CompactState, cloudOn: Boolean): Boolean =
    compactionAction(state, cloudOn) != CompactionAction.NONE

fun compact(
    state: CompactState,
    ai: AiClient,
    cloudOn: Boolean = false,
    aiOn: Boolean = true,
    compacting: Boolean = false
): CompactOutcome {
    if (compacting || !aiOn) {
        return CompactOutcome(state = state, refreshed = false, notice = null)
    }
    val keepCount = if (cloudOn) 3 else 2
    val old = state.raw.dropLast(keepCount)
    val keep = state.raw.takeLast(keepCount)
    val convo = old.joinToString("\n") { "User: ${it.user}\nYsella: ${it.assistant}" }
    val userPrompt =
        "Old notes: ${state.summary.ifEmpty { "none" }}\n\nNew chat:\n$convo\n\nWrite the updated notes in under 90 words: facts about the user, their mood, plans, promises, ongoing topics."
    val text = tidy(safeAsk(ai, COMPACT_SYSTEM_PROMPT, emptyList(), userPrompt, 200, 0), 0)
    return if (text.length > 15) {
        CompactOutcome(
            state = state.copy(summary = text.take(SUMMARY_MAX_CHARS), raw = keep),
            refreshed = true,
            notice = MEMORY_REFRESH_NOTICE
        )
    } else if (state.raw.size > 10) {
        CompactOutcome(
            state = state.copy(raw = state.raw.takeLast(3)),
            refreshed = false,
            notice = null
        )
    } else {
        CompactOutcome(state = state, refreshed = false, notice = null)
    }
}

fun compactIfNeeded(
    state: CompactState,
    ai: AiClient,
    cloudOn: Boolean = false,
    aiOn: Boolean = true,
    compacting: Boolean = false
): CompactState {
    if (!needsCompact(state, cloudOn)) return state
    return compact(state, ai, cloudOn, aiOn, compacting).state
}

private fun safeAsk(
    ai: AiClient,
    system: String,
    turns: List<ChatTurn>,
    user: String,
    maxTokens: Int,
    emoji: Int
): String = try {
    ai.ask(system, turns, user, maxTokens, emoji)
} catch (_: Exception) {
    ""
}
