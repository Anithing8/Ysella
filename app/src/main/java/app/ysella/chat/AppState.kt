package app.ysella.chat

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class CheckinSettings(
    val on: Boolean = false,
    val t: String = "20:00"
)

data class VoiceHistoryTurn(
    val who: String,
    val text: String,
    val ts: Long
)

data class VoiceHistorySession(
    val ts: Long,
    val turns: List<VoiceHistoryTurn>
)

data class PersonaInputs(
    val name: String,
    val styles: List<String>,
    val custom: List<CustomStyle>,
    val tasks: List<TaskItem>,
    val notes: List<MemoryNote>,
    val sent: List<SentMessage>,
    val facts: List<String>,
    val about: String,
    val summary: String,
    val len: String,
    val emoji: Int,
    val lang: String
)

data class AppState(
    val name: String = "",
    val facts: List<String> = emptyList(),
    val tasks: List<TaskItem> = emptyList(),
    val chat: List<ChatMessage> = emptyList(),
    val last: Long = 0L,
    val theme: String = "",
    val summary: String = "",
    val raw: List<ChatTurn> = emptyList(),
    val styles: List<String>? = null,
    val custom: List<CustomStyle> = emptyList(),
    val adult: Boolean = false,
    val speak: Boolean = false,
    val rate: Double = 1.0,
    val voiceEngine: String = "",
    val nvoice: String = "Leda",
    val pvoice: String = "",
    val cap: Int = 0,
    val vpause: Long = 0L,
    val onboarded: Boolean = false,
    val accent: String = "",
    val fs: Double = 1.0,
    val enterSends: Boolean = true,
    val haptics: Boolean = true,
    val nolearn: Boolean = false,
    val notes: List<MemoryNote> = emptyList(),
    val welcome: Boolean = false,
    val about: String = "",
    val len: String = "normal",
    val emoji: Int = 0,
    val lang: String = "",
    val proFreq: Int = 0,
    val proFrom: Int = 10,
    val proTo: Int = 21,
    val bankAt: Long = 0L,
    val sent: List<SentMessage> = emptyList(),
    val checkin: CheckinSettings = CheckinSettings(),
    // Extended fields written dynamically to S across index.html
    val pad: List<PadNote> = emptyList(),
    val vhist: List<VoiceHistorySession> = emptyList(),
    val vhistOn: Boolean? = null,
    val web: Boolean? = null,
    val city: String? = null,
    val focusEnd: Long? = null,
    val pauseUntil: Long? = null,
    val remTone: String? = null,
    val ptt: Boolean? = null,
    val btAsked: Boolean? = null,
    val bg: String? = null,
    val bgCalm: Int? = null,
    val bgChat: Boolean? = null,
    val bgVoice: Boolean? = null,
    val style: String? = null,
    val unknown: JSONObject = JSONObject()
)

private const val NOTES_TTL_MS = 48L * 3_600_000L
private const val NOTES_MAX_ITEMS = 8
private const val FACTS_MAX_ITEMS = 40
private const val PAD_MAX_ITEMS = 100
private const val PAD_MAX_CHARS = 500
private const val CHAT_MAX_ITEMS = 80
private const val CHAT_AI_MAX_CHARS = 800
private const val RAW_AI_MAX_CHARS = 500
private const val SUMMARY_MAX_LEN = 700
private const val SENT_MAX_ITEMS = 3
private const val VHIST_MAX_SESSIONS = 40
private const val VHIST_MAX_TURNS = 60
private const val VHIST_TURN_MAX_CHARS = 1200

private val FACT_PREF_PREFIX_RE = Regex("^(?:likes|dislikes) ")
private val FACT_CLAUSE_SPLIT_RE = Regex(
    "[.!?;,]|\\s+(?:what|how|do you|and you|and what|why|but|because|also)\\b",
    RegexOption.IGNORE_CASE
)

private val ACCENT_MIGRATION = mapOf(
    "violet" to "",
    "indigo" to "",
    "plum" to "",
    "blue" to "",
    "teal" to "forest",
    "amber" to "ochre",
    "rose" to "clay"
)

private val KNOWN_STATE_KEYS = setOf(
    "name", "facts", "tasks", "chat", "last", "theme", "summary", "raw", "styles", "custom",
    "adult", "speak", "rate", "voiceEngine", "nvoice", "pvoice", "cap", "vpause", "onboarded",
    "accent", "fs", "enterSends", "haptics", "nolearn", "notes", "welcome", "about", "len",
    "emoji", "lang", "proFreq", "proFrom", "proTo", "bankAt", "sent", "checkin",
    "pad", "vhist", "vhistOn", "web", "city", "focusEnd", "pauseUntil", "remTone",
    "ptt", "btAsked", "bg", "bgCalm", "bgChat", "bgVoice", "style"
)

fun fromJson(json: String?): AppState {
    if (json.isNullOrBlank()) return AppState()
    val obj = try {
        JSONObject(json)
    } catch (_: Exception) {
        return AppState()
    }
    val defaults = AppState()
    val unknown = JSONObject()
    val keys = obj.keys()
    while (keys.hasNext()) {
        val k = keys.next()
        if (k !in KNOWN_STATE_KEYS) {
            unknown.put(k, copyJsonValue(obj.opt(k)))
        }
    }
    return AppState(
        name = optExactString(obj, "name", defaults.name),
        facts = optStringList(obj, "facts", defaults.facts),
        tasks = optTasks(obj, "tasks", defaults.tasks),
        chat = optChat(obj, "chat", defaults.chat),
        last = optExactLong(obj, "last", defaults.last),
        theme = optExactString(obj, "theme", defaults.theme),
        summary = optExactString(obj, "summary", defaults.summary),
        raw = optRaw(obj, "raw", defaults.raw),
        styles = optNullableStringList(obj, "styles"),
        custom = optCustomStyles(obj, "custom", defaults.custom),
        adult = optExactBoolean(obj, "adult", defaults.adult),
        speak = optExactBoolean(obj, "speak", defaults.speak),
        rate = optExactDouble(obj, "rate", defaults.rate),
        voiceEngine = optExactString(obj, "voiceEngine", defaults.voiceEngine),
        nvoice = optExactString(obj, "nvoice", defaults.nvoice),
        pvoice = optExactString(obj, "pvoice", defaults.pvoice),
        cap = optExactInt(obj, "cap", defaults.cap),
        vpause = optExactLong(obj, "vpause", defaults.vpause),
        onboarded = optExactBoolean(obj, "onboarded", defaults.onboarded),
        accent = optExactString(obj, "accent", defaults.accent),
        fs = optExactDouble(obj, "fs", defaults.fs),
        enterSends = optExactBoolean(obj, "enterSends", defaults.enterSends),
        haptics = optExactBoolean(obj, "haptics", defaults.haptics),
        nolearn = optExactBoolean(obj, "nolearn", defaults.nolearn),
        notes = optNotes(obj, "notes", defaults.notes),
        welcome = optExactBoolean(obj, "welcome", defaults.welcome),
        about = optExactString(obj, "about", defaults.about),
        len = optExactString(obj, "len", defaults.len),
        emoji = optExactInt(obj, "emoji", defaults.emoji),
        lang = optExactString(obj, "lang", defaults.lang),
        proFreq = optExactInt(obj, "proFreq", defaults.proFreq),
        proFrom = optExactInt(obj, "proFrom", defaults.proFrom),
        proTo = optExactInt(obj, "proTo", defaults.proTo),
        bankAt = optExactLong(obj, "bankAt", defaults.bankAt),
        sent = optSent(obj, "sent", defaults.sent),
        checkin = optCheckin(obj, "checkin", defaults.checkin),
        pad = optPad(obj, "pad", defaults.pad),
        vhist = optVhist(obj, "vhist", defaults.vhist),
        vhistOn = optNullableBoolean(obj, "vhistOn"),
        web = optNullableBoolean(obj, "web"),
        city = optNullableString(obj, "city"),
        focusEnd = optNullableLong(obj, "focusEnd"),
        pauseUntil = optNullableLong(obj, "pauseUntil"),
        remTone = optNullableString(obj, "remTone"),
        ptt = optNullableBoolean(obj, "ptt"),
        btAsked = optNullableBoolean(obj, "btAsked"),
        bg = optNullableString(obj, "bg"),
        bgCalm = optNullableInt(obj, "bgCalm"),
        bgChat = optNullableBoolean(obj, "bgChat"),
        bgVoice = optNullableBoolean(obj, "bgVoice"),
        style = optNullableString(obj, "style"),
        unknown = unknown
    )
}

fun toJson(state: AppState): String {
    val out = JSONObject()
    val uKeys = state.unknown.keys()
    while (uKeys.hasNext()) {
        val k = uKeys.next()
        if (k !in KNOWN_STATE_KEYS) {
            out.put(k, copyJsonValue(state.unknown.opt(k)))
        }
    }
    out.put("name", state.name)
    out.put("facts", JSONArray(state.facts))
    out.put("tasks", JSONArray().apply {
        for (t in state.tasks) {
            put(JSONObject().apply {
                put("id", t.id)
                put("text", t.text)
                put("due", t.due)
                put("done", t.done)
                put("fired", t.fired)
                put("rep", t.rep)
            })
        }
    })
    out.put("chat", JSONArray().apply {
        for (c in state.chat) {
            put(JSONObject().apply {
                put("who", c.who)
                put("text", c.text)
                put("ts", c.ts)
            })
        }
    })
    out.put("last", state.last)
    out.put("theme", state.theme)
    out.put("summary", state.summary)
    out.put("raw", JSONArray().apply {
        for (r in state.raw) {
            put(JSONObject().apply {
                put("u", r.user)
                put("a", r.assistant)
            })
        }
    })
    if (state.styles == null) {
        out.put("styles", JSONObject.NULL)
    } else {
        out.put("styles", JSONArray(state.styles))
    }
    out.put("custom", JSONArray().apply {
        for (c in state.custom) {
            put(JSONObject().apply {
                put("k", c.k)
                put("n", c.n)
                put("d", c.d)
            })
        }
    })
    out.put("adult", state.adult)
    out.put("speak", state.speak)
    putCleanDouble(out, "rate", state.rate)
    out.put("voiceEngine", state.voiceEngine)
    out.put("nvoice", state.nvoice)
    out.put("pvoice", state.pvoice)
    out.put("cap", state.cap)
    out.put("vpause", state.vpause)
    out.put("onboarded", state.onboarded)
    out.put("accent", state.accent)
    putCleanDouble(out, "fs", state.fs)
    out.put("enterSends", state.enterSends)
    out.put("haptics", state.haptics)
    out.put("nolearn", state.nolearn)
    out.put("notes", JSONArray().apply {
        for (n in state.notes) {
            put(JSONObject().apply {
                put("t", n.text)
                put("ts", n.ts)
            })
        }
    })
    out.put("welcome", state.welcome)
    out.put("about", state.about)
    out.put("len", state.len)
    out.put("emoji", state.emoji)
    out.put("lang", state.lang)
    out.put("proFreq", state.proFreq)
    out.put("proFrom", state.proFrom)
    out.put("proTo", state.proTo)
    out.put("bankAt", state.bankAt)
    out.put("sent", JSONArray().apply {
        for (s in state.sent) {
            put(JSONObject().apply {
                put("t", s.text)
                put("ts", s.ts)
            })
        }
    })
    out.put("checkin", JSONObject().apply {
        put("on", state.checkin.on)
        put("t", state.checkin.t)
    })
    if (state.pad.isNotEmpty()) {
        out.put("pad", JSONArray().apply {
            for (p in state.pad) {
                put(JSONObject().apply {
                    put("t", p.text)
                    put("ts", p.ts)
                })
            }
        })
    }
    if (state.vhist.isNotEmpty()) {
        out.put("vhist", JSONArray().apply {
            for (s in state.vhist) {
                put(JSONObject().apply {
                    put("ts", s.ts)
                    put("turns", JSONArray().apply {
                        for (t in s.turns) {
                            put(JSONObject().apply {
                                put("who", t.who)
                                put("text", t.text)
                                put("ts", t.ts)
                            })
                        }
                    })
                })
            }
        })
    }
    state.vhistOn?.let { out.put("vhistOn", it) }
    state.web?.let { out.put("web", it) }
    state.city?.let { out.put("city", it) }
    state.focusEnd?.let { out.put("focusEnd", it) }
    state.pauseUntil?.let { out.put("pauseUntil", it) }
    state.remTone?.let { out.put("remTone", it) }
    state.ptt?.let { out.put("ptt", it) }
    state.btAsked?.let { out.put("btAsked", it) }
    state.bg?.let { out.put("bg", it) }
    state.bgCalm?.let { out.put("bgCalm", it) }
    state.bgChat?.let { out.put("bgChat", it) }
    state.bgVoice?.let { out.put("bgVoice", it) }
    state.style?.let { out.put("style", it) }
    return out.toString()
}

fun normalize(state: AppState, nowMs: Long): AppState {
    val normalizedChat = state.chat
        .map { c ->
            val who = if (c.who != "me") "ai" else "me"
            val text = if (who == "ai") tidy(c.text, 2).take(CHAT_AI_MAX_CHARS) else c.text
            ChatMessage(who = who, text = text, ts = c.ts)
        }
        .takeLast(CHAT_MAX_ITEMS)

    val normalizedStyles = if (state.styles.isNullOrEmpty()) {
        listOf(if (!state.style.isNullOrEmpty()) state.style else "warm")
    } else {
        state.styles
    }

    val normalizedAccent = ACCENT_MIGRATION[state.accent] ?: state.accent

    val normalizedNotes = state.notes
        .filter { nowMs - it.ts < NOTES_TTL_MS }
        .takeLast(NOTES_MAX_ITEMS)

    val normalizedFacts = state.facts
        .map { f ->
            if (FACT_PREF_PREFIX_RE.containsMatchIn(f)) {
                f.split(FACT_CLAUSE_SPLIT_RE).first().trim()
            } else {
                f
            }
        }
        .filter { it.length > 6 }
        .distinct()
        .takeLast(FACTS_MAX_ITEMS)

    val normalizedRaw = state.raw.map { turn ->
        ChatTurn(user = turn.user, assistant = tidy(turn.assistant, 1).take(RAW_AI_MAX_CHARS))
    }

    val normalizedSummary = tidy(state.summary, 0).take(SUMMARY_MAX_LEN)

    val normalizedPad = state.pad
        .map { PadNote(text = it.text.take(PAD_MAX_CHARS), ts = it.ts) }
        .takeLast(PAD_MAX_ITEMS)

    val normalizedSent = state.sent.takeLast(SENT_MAX_ITEMS)

    val normalizedVhist = state.vhist
        .map { session ->
            VoiceHistorySession(
                ts = session.ts,
                turns = session.turns
                    .map { t ->
                        VoiceHistoryTurn(
                            who = if (t.who == "me") "me" else "ai",
                            text = t.text.take(VHIST_TURN_MAX_CHARS),
                            ts = t.ts
                        )
                    }
                    .takeLast(VHIST_MAX_TURNS)
            )
        }
        .takeLast(VHIST_MAX_SESSIONS)

    val normalizedPauseUntil = if (state.pauseUntil != null && state.pauseUntil > 0L && state.pauseUntil <= nowMs) {
        0L
    } else {
        state.pauseUntil
    }

    return state.copy(
        chat = normalizedChat,
        styles = normalizedStyles,
        accent = normalizedAccent,
        notes = normalizedNotes,
        facts = normalizedFacts,
        raw = normalizedRaw,
        summary = normalizedSummary,
        pad = normalizedPad,
        sent = normalizedSent,
        vhist = normalizedVhist,
        pauseUntil = normalizedPauseUntil
    )
}

fun AppState.toMemoryState(): MemoryState = MemoryState(
    name = name,
    facts = facts,
    notes = notes,
    nolearn = nolearn
)

fun AppState.withMemoryState(memory: MemoryState): AppState = copy(
    name = memory.name,
    facts = memory.facts,
    notes = memory.notes,
    nolearn = memory.nolearn
)

fun AppState.toRouterState(
    aiOn: Boolean,
    cloudProvider: CloudProvider,
    taskSettings: TaskSettings,
    locale: Locale = Locale.getDefault()
): RouterState = RouterState(
    name = name,
    facts = facts,
    notes = notes,
    pad = pad,
    tasks = tasks,
    summary = summary,
    raw = raw,
    nolearn = nolearn,
    aiOn = aiOn,
    cloudProvider = cloudProvider,
    locale = locale,
    taskSettings = taskSettings
)

fun AppState.withRouterState(router: RouterState): AppState = copy(
    name = router.name,
    facts = router.facts,
    notes = router.notes,
    pad = router.pad,
    tasks = router.tasks,
    summary = router.summary,
    raw = router.raw,
    nolearn = router.nolearn
)

fun AppState.toCompactState(): CompactState = CompactState(
    summary = summary,
    raw = raw,
    chat = chat
)

fun AppState.withCompactState(compact: CompactState): AppState = copy(
    summary = compact.summary,
    raw = compact.raw,
    chat = compact.chat
)

fun AppState.toBankState(): BankState = BankState(
    name = name,
    proFreq = proFreq,
    checkinOn = checkin.on,
    bankAt = bankAt,
    chat = chat,
    sent = sent
)

fun AppState.withBankState(bank: BankState): AppState = copy(
    bankAt = bank.bankAt,
    chat = bank.chat,
    sent = bank.sent
)

fun AppState.toPersonaInputs(): PersonaInputs = PersonaInputs(
    name = name,
    styles = if (styles.isNullOrEmpty()) listOf(if (!style.isNullOrEmpty()) style else "warm") else styles,
    custom = custom,
    tasks = tasks,
    notes = notes,
    sent = sent,
    facts = facts,
    about = about,
    summary = summary,
    len = len,
    emoji = emoji,
    lang = lang
)

fun AppState.withPersonaInputs(inputs: PersonaInputs): AppState = copy(
    name = inputs.name,
    styles = inputs.styles,
    custom = inputs.custom,
    tasks = inputs.tasks,
    notes = inputs.notes,
    sent = inputs.sent,
    facts = inputs.facts,
    about = inputs.about,
    summary = inputs.summary,
    len = inputs.len,
    emoji = inputs.emoji,
    lang = inputs.lang
)

private fun isFiniteNumber(v: Any?): Boolean = when (v) {
    is Double -> !v.isNaN() && !v.isInfinite()
    is Float -> !v.isNaN() && !v.isInfinite()
    is Number -> true
    else -> false
}

private fun optExactString(obj: JSONObject, key: String, default: String): String {
    val v = obj.opt(key)
    return if (v is String) v else default
}

private fun optNullableString(obj: JSONObject, key: String): String? {
    val v = obj.opt(key)
    return if (v is String) v else null
}

private fun optExactBoolean(obj: JSONObject, key: String, default: Boolean): Boolean {
    val v = obj.opt(key)
    return if (v is Boolean) v else default
}

private fun optNullableBoolean(obj: JSONObject, key: String): Boolean? {
    val v = obj.opt(key)
    return if (v is Boolean) v else null
}

private fun optExactInt(obj: JSONObject, key: String, default: Int): Int {
    val v = obj.opt(key)
    return if (isFiniteNumber(v)) (v as Number).toInt() else default
}

private fun optNullableInt(obj: JSONObject, key: String): Int? {
    val v = obj.opt(key)
    return if (isFiniteNumber(v)) (v as Number).toInt() else null
}

private fun optExactLong(obj: JSONObject, key: String, default: Long): Long {
    val v = obj.opt(key)
    return if (isFiniteNumber(v)) (v as Number).toLong() else default
}

private fun optNullableLong(obj: JSONObject, key: String): Long? {
    val v = obj.opt(key)
    return if (isFiniteNumber(v)) (v as Number).toLong() else null
}

private fun optExactDouble(obj: JSONObject, key: String, default: Double): Double {
    val v = obj.opt(key)
    return if (isFiniteNumber(v)) (v as Number).toDouble() else default
}

private fun optStringList(obj: JSONObject, key: String, default: List<String>): List<String> {
    val arr = obj.opt(key) as? JSONArray ?: return default
    val out = ArrayList<String>(arr.length())
    for (i in 0 until arr.length()) {
        val v = arr.opt(i)
        if (v is String) out.add(v)
    }
    return out
}

private fun optNullableStringList(obj: JSONObject, key: String): List<String>? {
    val arr = obj.opt(key) as? JSONArray ?: return null
    val out = ArrayList<String>(arr.length())
    for (i in 0 until arr.length()) {
        val v = arr.opt(i)
        if (v is String) out.add(v)
    }
    return out
}

private fun optTasks(obj: JSONObject, key: String, default: List<TaskItem>): List<TaskItem> {
    val arr = obj.opt(key) as? JSONArray ?: return default
    val out = ArrayList<TaskItem>(arr.length())
    for (i in 0 until arr.length()) {
        val item = arr.opt(i) as? JSONObject ?: continue
        out.add(
            TaskItem(
                id = optExactLong(item, "id", 0L),
                text = optExactString(item, "text", ""),
                due = optExactLong(item, "due", 0L),
                done = optExactBoolean(item, "done", false),
                fired = optExactBoolean(item, "fired", false),
                rep = optExactInt(item, "rep", 0)
            )
        )
    }
    return out
}

private fun optChat(obj: JSONObject, key: String, default: List<ChatMessage>): List<ChatMessage> {
    val arr = obj.opt(key) as? JSONArray ?: return default
    val out = ArrayList<ChatMessage>(arr.length())
    for (i in 0 until arr.length()) {
        val item = arr.opt(i) as? JSONObject ?: continue
        out.add(
            ChatMessage(
                who = optExactString(item, "who", "ai"),
                text = optExactString(item, "text", ""),
                ts = optExactLong(item, "ts", 0L)
            )
        )
    }
    return out
}

private fun optRaw(obj: JSONObject, key: String, default: List<ChatTurn>): List<ChatTurn> {
    val arr = obj.opt(key) as? JSONArray ?: return default
    val out = ArrayList<ChatTurn>(arr.length())
    for (i in 0 until arr.length()) {
        val item = arr.opt(i) as? JSONObject ?: continue
        out.add(
            ChatTurn(
                user = optExactString(item, "u", ""),
                assistant = optExactString(item, "a", "")
            )
        )
    }
    return out
}

private fun optCustomStyles(obj: JSONObject, key: String, default: List<CustomStyle>): List<CustomStyle> {
    val arr = obj.opt(key) as? JSONArray ?: return default
    val out = ArrayList<CustomStyle>(arr.length())
    for (i in 0 until arr.length()) {
        val item = arr.opt(i) as? JSONObject ?: continue
        out.add(
            CustomStyle(
                k = optExactString(item, "k", ""),
                n = optExactString(item, "n", ""),
                d = optExactString(item, "d", "")
            )
        )
    }
    return out
}

private fun optNotes(obj: JSONObject, key: String, default: List<MemoryNote>): List<MemoryNote> {
    val arr = obj.opt(key) as? JSONArray ?: return default
    val out = ArrayList<MemoryNote>(arr.length())
    for (i in 0 until arr.length()) {
        val item = arr.opt(i) as? JSONObject ?: continue
        out.add(
            MemoryNote(
                text = optExactString(item, "t", ""),
                ts = optExactLong(item, "ts", 0L)
            )
        )
    }
    return out
}

private fun optPad(obj: JSONObject, key: String, default: List<PadNote>): List<PadNote> {
    val arr = obj.opt(key) as? JSONArray ?: return default
    val out = ArrayList<PadNote>(arr.length())
    for (i in 0 until arr.length()) {
        val item = arr.opt(i) as? JSONObject ?: continue
        out.add(
            PadNote(
                text = optExactString(item, "t", ""),
                ts = optExactLong(item, "ts", 0L)
            )
        )
    }
    return out
}

private fun optSent(obj: JSONObject, key: String, default: List<SentMessage>): List<SentMessage> {
    val arr = obj.opt(key) as? JSONArray ?: return default
    val out = ArrayList<SentMessage>(arr.length())
    for (i in 0 until arr.length()) {
        val item = arr.opt(i) as? JSONObject ?: continue
        out.add(
            SentMessage(
                text = optExactString(item, "t", ""),
                ts = optExactLong(item, "ts", 0L)
            )
        )
    }
    return out
}

private fun optCheckin(obj: JSONObject, key: String, default: CheckinSettings): CheckinSettings {
    val item = obj.opt(key) as? JSONObject ?: return default
    return CheckinSettings(
        on = optExactBoolean(item, "on", default.on),
        t = optExactString(item, "t", default.t)
    )
}

private fun optVhist(obj: JSONObject, key: String, default: List<VoiceHistorySession>): List<VoiceHistorySession> {
    val arr = obj.opt(key) as? JSONArray ?: return default
    val out = ArrayList<VoiceHistorySession>(arr.length())
    for (i in 0 until arr.length()) {
        val item = arr.opt(i) as? JSONObject ?: continue
        val turnsArr = item.opt("turns") as? JSONArray
        val turns = ArrayList<VoiceHistoryTurn>()
        if (turnsArr != null) {
            for (j in 0 until turnsArr.length()) {
                val tObj = turnsArr.opt(j) as? JSONObject ?: continue
                turns.add(
                    VoiceHistoryTurn(
                        who = optExactString(tObj, "who", "ai"),
                        text = optExactString(tObj, "text", ""),
                        ts = optExactLong(tObj, "ts", 0L)
                    )
                )
            }
        }
        out.add(VoiceHistorySession(ts = optExactLong(item, "ts", 0L), turns = turns))
    }
    return out
}

private fun putCleanDouble(out: JSONObject, key: String, value: Double) {
    if (value == value.toLong().toDouble()) {
        out.put(key, value.toLong())
    } else {
        out.put(key, value)
    }
}

private fun copyJsonValue(value: Any?): Any = when (value) {
    null, JSONObject.NULL -> JSONObject.NULL
    is JSONObject -> JSONObject(value.toString())
    is JSONArray -> JSONArray(value.toString())
    else -> value
}
