package app.ysella.chat

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.random.Random

interface BankStore {
    fun readBank(): List<String>
    fun writeBank(items: List<String>)
}

fun interface InboxSource {
    fun takeInbox(): List<InboxMessage>
}

data class InboxMessage(
    val text: String,
    val ts: Long
)

data class SentMessage(
    val text: String,
    val ts: Long
)

data class BankState(
    val name: String = "",
    val proFreq: Int = 0,
    val checkinOn: Boolean = false,
    val bankAt: Long = 0L,
    val chat: List<ChatMessage> = emptyList(),
    val sent: List<SentMessage> = emptyList()
)

data class BankPrompt(
    val system: String,
    val user: String,
    val maxTokens: Int,
    val emoji: Int
)

data class TopUpResult(
    val count: Int,
    val bankAt: Long,
    val written: Boolean,
    val items: List<String>
)

data class BankPopResult(
    val message: String?,
    val remaining: List<String>
)

data class PullInboxResult(
    val chat: List<ChatMessage>,
    val sent: List<SentMessage>,
    val added: List<ChatMessage>,
    val changed: Boolean
)

const val BANK_MIN_SIZE = 4
const val BANK_MAX_ITEMS = 8
const val BANK_COOLDOWN_MS = 30L * 60_000L

private const val BANK_ASK_MAX_TOKENS = 140
private const val BANK_ASK_EMOJI = 1
private const val BANK_LINE_MIN_LEN = 8
private const val BANK_LINE_MAX_LEN = 240
private const val SENT_LIMIT = 3
private const val BANK_CHAT_LIMIT = 80

private val BANK_PREFIX_RE = Regex("^[\\s\\-*•\\d.)]+")
private val BANK_QUOTES_RE = Regex("^[\"“]+|[\"”]+\\z")

private val CHECKIN_TONE_MAP = mapOf(
    "warm" to "soft",
    "shy" to "soft",
    "calm" to "soft",
    "romantic" to "soft",
    "wise" to "soft",
    "funny" to "bright",
    "upbeat" to "bright",
    "hyper" to "bright",
    "enthusiastic" to "bright",
    "flirty" to "bright",
    "cold" to "cool",
    "stoic" to "cool",
    "tough" to "cool",
    "snappy" to "cool",
    "introverted" to "cool"
)

fun checkinTone(primaryStyleKey: String?): String =
    CHECKIN_TONE_MAP[primaryStyleKey] ?: "soft"

fun checkinText(
    name: String,
    primaryStyleKey: String?,
    random: Random = Random.Default
): String {
    val n = if (name.isNotEmpty()) name else "you"
    val options = when (checkinTone(primaryStyleKey)) {
        "bright" -> listOf(
            "Hey $n! How’s today treating you?",
            "$n, quick check-in: what made you smile today?"
        )
        "cool" -> listOf(
            "Checking in, $n. How did today go?",
            "$n. How’s your day?"
        )
        else -> listOf(
            "Hey $n. How was your day? I’m here if you want to talk.",
            "Thinking of you, $n. Tell me one good thing from today?"
        )
    }
    return options[random.nextInt(options.size)]
}

fun nextAt(
    hm: String?,
    nowMs: Long,
    zone: ZoneId = ZoneId.systemDefault()
): Long {
    val raw = if (hm.isNullOrEmpty()) "20:00" else hm
    val parts = raw.split(':')
    val h = parseJsNumberOrDefault(parts.getOrNull(0), 20)
    val m = parseJsNumberOrDefault(parts.getOrNull(1), 0)
    val now = Instant.ofEpochMilli(nowMs).atZone(zone)
    // Same as JS setHours(h, m, 0, 0): a wall-clock time, with overflow (25:00 = 01:00 next day).
    val total = h.toLong() * 60L + m.toLong()
    val days = Math.floorDiv(total, 1440L)
    val rem = Math.floorMod(total, 1440L).toInt()
    var candidate = ZonedDateTime.of(now.toLocalDate().plusDays(days), LocalTime.of(rem / 60, rem % 60), zone)
    if (candidate.toInstant().toEpochMilli() <= nowMs) {
        candidate = ZonedDateTime.of(candidate.toLocalDate().plusDays(1), candidate.toLocalTime(), zone)
    }
    return candidate.toInstant().toEpochMilli()
}

fun needsBankTopUp(
    bankSize: Int,
    proFreq: Int,
    checkinOn: Boolean,
    bankAt: Long,
    nowMs: Long,
    force: Boolean = false
): Boolean {
    val wanted = proFreq > 0 || checkinOn
    if (!wanted && !force) return false
    if (!force && (bankSize >= BANK_MIN_SIZE || nowMs - bankAt < BANK_COOLDOWN_MS)) return false
    return true
}

fun buildBankPrompt(persona: String, name: String): BankPrompt {
    val target = if (name.isNotEmpty()) name else "them"
    return BankPrompt(
        system = "$persona\nYou are writing texts you will send on your own, without being asked.",
        user = "Write 6 different texts you could send $target unprompted over the next few days. Each one is 1 or 2 sentences, in your personality. Some follow up on what they told you recently, others are a simple hello or a thoughtful question. No numbering, no quotes, one text per line.",
        maxTokens = BANK_ASK_MAX_TOKENS,
        emoji = BANK_ASK_EMOJI
    )
}

fun parseBankMessages(raw: String, emoji: Int = BANK_ASK_EMOJI): List<String> =
    tidy(raw, emoji)
        .split('\n')
        .map { line ->
            line.replaceFirst(BANK_PREFIX_RE, "")
                .replace(BANK_QUOTES_RE, "")
                .trim()
        }
        .filter { it.length in BANK_LINE_MIN_LEN..BANK_LINE_MAX_LEN }
        .distinct()
        .take(BANK_MAX_ITEMS)

fun topUpBank(
    persona: String,
    name: String,
    proFreq: Int,
    checkinOn: Boolean,
    bankAt: Long,
    aiOn: Boolean,
    nowMs: Long,
    store: BankStore?,
    ai: AiClient,
    force: Boolean = false,
    bankBusy: Boolean = false
): TopUpResult {
    if (bankBusy || !aiOn || store == null) {
        return TopUpResult(count = -1, bankAt = bankAt, written = false, items = emptyList())
    }
    val current = try {
        store.readBank()
    } catch (_: Exception) {
        emptyList()
    }
    val size = current.size
    if (!needsBankTopUp(size, proFreq, checkinOn, bankAt, nowMs, force)) {
        return TopUpResult(count = size, bankAt = bankAt, written = false, items = current)
    }
    return try {
        val prompt = buildBankPrompt(persona, name)
        val raw = ai.ask(prompt.system, emptyList(), prompt.user, prompt.maxTokens, prompt.emoji)
        val uniq = parseBankMessages(raw, prompt.emoji)
        if (uniq.isNotEmpty()) {
            store.writeBank(uniq)
            TopUpResult(count = uniq.size, bankAt = nowMs, written = true, items = uniq)
        } else {
            TopUpResult(count = 0, bankAt = bankAt, written = false, items = emptyList())
        }
    } catch (_: Exception) {
        TopUpResult(count = 0, bankAt = bankAt, written = false, items = emptyList())
    }
}

fun popBankMessage(
    store: BankStore,
    random: Random = Random.Default
): BankPopResult {
    val current = try {
        store.readBank()
    } catch (_: Exception) {
        return BankPopResult(message = null, remaining = emptyList())
    }
    if (current.isEmpty()) {
        return BankPopResult(message = null, remaining = emptyList())
    }
    val index = random.nextInt(current.size)
    val picked = current[index]
    val remaining = current.filterIndexed { i, _ -> i != index }
    store.writeBank(remaining)
    return BankPopResult(message = picked, remaining = remaining)
}

fun pullInbox(
    chat: List<ChatMessage>,
    sent: List<SentMessage>,
    inbox: InboxSource,
    nowMs: Long
): PullInboxResult {
    val items = try {
        inbox.takeInbox()
    } catch (_: Exception) {
        return PullInboxResult(chat = chat, sent = sent, added = emptyList(), changed = false)
    }
    if (items.isEmpty()) {
        return PullInboxResult(chat = chat, sent = sent, added = emptyList(), changed = false)
    }
    var nextChat = chat
    var nextSent = sent
    val added = ArrayList<ChatMessage>(items.size)
    for (m in items) {
        val msgTs = if (m.ts != 0L) m.ts else nowMs
        val msg = ChatMessage(who = "ai", text = m.text, ts = msgTs)
        added.add(msg)
        nextChat = (nextChat + msg).takeLast(BANK_CHAT_LIMIT)
        nextSent = (nextSent + SentMessage(text = m.text, ts = m.ts)).takeLast(SENT_LIMIT)
    }
    return PullInboxResult(chat = nextChat, sent = nextSent, added = added, changed = true)
}

private fun parseJsNumberOrDefault(part: String?, fallback: Int): Int {
    if (part == null) return fallback
    val trimmed = part.trim()
    if (trimmed.isEmpty()) return 0
    return trimmed.toIntOrNull() ?: fallback
}
