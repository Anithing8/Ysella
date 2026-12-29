package app.ysella.chat

import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * The fully native brain. It does what send(), brain(), aiReply() and compact() did in the web page:
 * routes a message (safety, reminders, phone commands, notes, maths, memory), and otherwise builds the
 * prompt, asks the chosen engine and saves the reply. The Kotlin pieces it calls are the ported ones.
 */
class NativeBrain(
    private val store: NativeStore,
    private val host: Host,
    private val onChange: () -> Unit
) {
    private val ui = Handler(Looper.getMainLooper())
    private val seq = AtomicInteger(0)

    // what the screen shows besides the saved messages
    @Volatile var busy = false; private set
    @Volatile var streaming: String? = null; private set
    @Volatile var status: String = ""; private set
    @Volatile var error: String? = null; private set
    @Volatile var needBrainFor: String? = null; private set
    @Volatile var sources: String? = null; private set
    private var retryText: String? = null

    private class Waiter {
        val sb = StringBuilder()
        var err: String? = null
        var failed = false
        var onPartial: ((String) -> Unit)? = null
        val latch = CountDownLatch(1)
    }
    private class WebWaiter { var json: String? = null; val latch = CountDownLatch(1) }
    private class AskResult(val text: String, val error: String?)

    private val waiters = ConcurrentHashMap<String, Waiter>()
    private val webWaiters = ConcurrentHashMap<String, WebWaiter>()

    private fun changed() { ui.post { onChange() } }

    /** The engines and the web lookup report back through here. Returns true when the call was ours. */
    fun handleCall(c: JsCall): Boolean {
        when (c.name) {
            "onTok" -> {
                val w = waiters[c.str(0)] ?: return false
                val piece = c.str(1)
                if (piece.isNotEmpty()) { w.sb.append(piece); w.onPartial?.invoke(w.sb.toString()) }
                if (c.bool(2)) { w.failed = c.bool(3); w.latch.countDown() }
            }
            "onAiErr" -> { val w = waiters[c.str(0)] ?: return false; w.err = c.str(1) }
            "onWeb" -> { val w = webWaiters[c.str(0)] ?: return false; w.json = c.str(1); w.latch.countDown() }
            else -> return false
        }
        return true
    }

    // ---------- public actions ----------

    fun send(text: String, alts: List<String> = emptyList()) {
        val t = text.trim()
        if (t.isEmpty() || busy) return
        error = null; needBrainFor = null; sources = null
        val now = System.currentTimeMillis()
        store.update { it.copy(chat = (it.chat + ChatMessage("me", t, now)).takeLast(80), last = now) }
        retryText = t
        busy = true
        changed()
        Thread { run(t, alts, false) }.start()
    }

    fun retry() {
        val t = retryText ?: return
        if (busy) return
        error = null; needBrainFor = null
        busy = true
        changed()
        Thread { run(t, emptyList(), true) }.start()
    }

    fun clearError() { error = null; changed() }

    /** Adds a message from Ysella that did not come from the AI (welcome text, due reminders). */
    fun say(text: String, speak: Boolean = false) {
        val now = System.currentTimeMillis()
        store.update { it.copy(chat = (it.chat + ChatMessage("ai", text, now)).takeLast(80), last = now) }
        changed()
        if (speak) speakAloud(text)
    }

    private fun voiceKind(engine: String, hasKey: Boolean, local: String): String {
        val e = if (engine.isEmpty()) (if (hasKey) "natural" else "phone") else engine
        return if (e == "local" && local == "ready") "local" else if (e == "natural" && hasKey) "natural" else "phone"
    }

    /** "Read replies aloud": speaks a reply with the chosen voice, the same way the web chat did. */
    fun readAloud(text: String) = speakAloud(text, true)

    @Volatile private var refilling = false

    /** Adds messages Ysella sent by notification, then writes more ahead of time if the store is low. */
    fun syncMessages() {
        try {
            val arr = org.json.JSONArray(host.takeInbox().ifBlank { "[]" })
            val got = (0 until arr.length()).map { arr.getJSONObject(it) }.map { it.optString("t") to it.optLong("ts") }
            if (got.isNotEmpty()) {
                store.update { s -> s.copy(
                    chat = (s.chat + got.map { ChatMessage("ai", it.first, it.second) }).takeLast(80),
                    sent = (s.sent + got.map { SentMessage(it.first, it.second) }).takeLast(3)) }
                changed()
            }
        } catch (_: Throwable) {}
        if (refilling) return
        refilling = true
        Thread {
            try {
                val st = store.state
                val size = org.json.JSONObject(host.proactiveInfo()).optInt("bank")
                val bank = object : BankStore {
                    override fun readBank(): List<String> = List(size) { "" }
                    override fun writeBank(items: List<String>) { host.setBank(org.json.JSONArray(items).toString()) }
                }
                val persona = buildPersona(PersonaSettings(
                    name = st.name, styles = st.styles ?: emptyList(), custom = st.custom,
                    tasks = st.tasks.map { PersonaTask(it.text, it.due, it.done) },
                    facts = st.facts, notes = st.notes.map { TimestampedText(it.text, it.ts) },
                    sent = st.sent.map { TimestampedText(it.text, it.ts) },
                    about = st.about, summary = st.summary, len = st.len, emoji = st.emoji, lang = st.lang, spoken = false
                ), System.currentTimeMillis(), TimeZone.getDefault(), Locale.getDefault())
                val ai = AiClient { system, turns, user, maxTokens, _ -> askBlocking(system, turns, user, maxTokens, null).text }
                val r = topUpBank(persona.prompt, st.name, st.proFreq, st.checkin.on, st.bankAt, true,
                    System.currentTimeMillis(), bank, ai)
                if (r.written) store.update { it.copy(bankAt = r.bankAt) }
            } catch (_: Throwable) {} finally { refilling = false }
        }.start()
    }

    private fun speakAloud(text: String, always: Boolean = false) {
        try {
            val st = store.state
            if (!st.speak && !always) return
            val c = cleanSpeech(text)
            if (c.isBlank()) return
            val cfg = parseAiConfig(host.getAi())
            val style = curStyle(st.styles ?: emptyList(), st.custom)
            when (voiceKind(st.voiceEngine, cfg.hasVoiceKey, host.localStatus())) {
                "natural" -> if (System.currentTimeMillis() >= st.vpause) host.speakNatural(c, emoDirection(c, style), st.nvoice)
                "local" -> host.speakLocal(prosodyToJson(prosody(c, style)), st.rate.toFloat())
                else -> host.speakSeq(prosodyToJson(prosody(c, style)))
            }
        } catch (_: Throwable) {}
    }

    /** Called every few seconds: shows reminders that are due while the app is open. */
    fun checkDueNow() {
        val st = store.state
        val now = System.currentTimeMillis()
        val r = checkDue(st.tasks, now, TimeZone.getDefault(), st.name, st.remTone ?: "plain")
        if (r.messages.isEmpty() && r.reschedules.isEmpty()) return
        store.update { it.copy(tasks = r.tasks) }
        for (rs in r.reschedules) {
            try { host.scheduleRep(rs.taskId.toString(), rs.newDue, rs.text, rs.rep) } catch (_: Throwable) {}
        }
        for (m in r.messages) say(m, false)
    }

    // ---------- the work ----------

    private fun run(t: String, alts: List<String>, isRetry: Boolean) {
        try {
            if (!isRetry) {
                if (routeIt(t, alts)) return
            }
            askAi(t)
        } catch (e: Throwable) {
            error = e.message ?: "Something went wrong."
        } finally {
            busy = false; streaming = null; status = ""
            changed()
        }
    }

    /** Returns true when the message was answered without the AI. */
    private fun routeIt(t: String, alts: List<String>): Boolean {
        val st = store.state
        val now = System.currentTimeMillis()
        val cfg = parseAiConfig(try { host.getAi() } catch (_: Throwable) { null })
        val aiOn = cfg.aiOn(try { host.llmStatus() } catch (_: Throwable) { "" })
        val loc = Locale.getDefault()
        val rs = RouterState(
            name = st.name, facts = st.facts, notes = st.notes, pad = st.pad, tasks = st.tasks,
            summary = st.summary, raw = st.raw, nolearn = st.nolearn, aiOn = aiOn,
            cloudProvider = if (cfg.geminiOn) CloudProvider.GEMINI else if (cfg.groqOn) CloudProvider.GROQ else CloudProvider.NONE,
            locale = loc, taskSettings = TaskSettings(null, loc)
        )
        val actions = PhoneActions { text, a ->
            val r = try { if (a.isEmpty()) host.runAction(text) else host.runActionAlts(text, JSONArray(a).toString()) } catch (_: Throwable) { null }
            if (r.isNullOrBlank()) null else r
        }
        val res = route(t, alts, rs, now, TimeZone.getDefault(), actions)
        store.update {
            it.copy(name = res.name, facts = res.facts, notes = res.notes, pad = res.pad,
                tasks = res.tasks, summary = res.summary, raw = res.raw)
        }
        res.scheduleTask?.let { task ->
            try {
                if (task.rep > 0) host.scheduleRep(task.id.toString(), task.due, task.text, task.rep)
                else host.schedule(task.id.toString(), task.due, task.text)
            } catch (_: Throwable) {}
        }
        for (id in res.cancelTaskIds) { try { host.cancel(id.toString()) } catch (_: Throwable) {} }
        val reply = res.reply
        return when {
            reply == NO_AI_SENTINEL -> { needBrainFor = t; true }
            reply != null -> { say(reply, true); true }
            else -> false
        }
    }

    private fun askAi(t: String) {
        val st = store.state
        val now = System.currentTimeMillis()
        val tz = TimeZone.getDefault()
        val loc = Locale.getDefault()
        val cfg = parseAiConfig(try { host.getAi() } catch (_: Throwable) { null })
        val cloud = cfg.cloudOn

        // web lookup (weather, facts, news) when the question calls for it
        var webCtx = ""
        var srcs: List<String> = emptyList()
        val plan = webPlan(t, WebSettings(webEnabled = st.web != false, lookupAvailable = true,
            city = if (try { host.locationAllowed() } catch (_: Throwable) { false }) "here" else st.city ?: ""))
        if (plan != null) {
            status = "Looking it up…"; changed()
            if (plan.updatedCity != null) store.update { it.copy(city = plan.updatedCity) }
            val json = lookup(plan)
            if (json != null) { val n = webNotes(json); webCtx = n.ctx; srcs = n.srcs }
            if (webCtx.isBlank() && plan.kinds.contains("weather")) {
                val where = if (plan.q == "here") "where you are" else plan.q.ifBlank { "there" }
                say("I could not find the weather for $where. Check the spelling or try just the city name.", true)
                return
            }
        }

        val persona = buildPersona(
            PersonaSettings(
                name = st.name, styles = st.styles ?: emptyList(), custom = st.custom,
                tasks = st.tasks.map { PersonaTask(it.text, it.due, it.done) },
                facts = st.facts, notes = st.notes.map { TimestampedText(it.text, it.ts) },
                sent = st.sent.map { TimestampedText(it.text, it.ts) },
                about = st.about, summary = st.summary, len = st.len, emoji = st.emoji, lang = st.lang, spoken = false
            ),
            now, tz, loc
        )
        val cs = CompactState(st.summary, st.raw, st.chat)
        val req = buildReplyRequest(
            userText = t, state = cs, persona = persona.prompt, lenSetting = st.len, spoken = false,
            cloudOn = cloud, webContext = webCtx,
            styleGreeting = persona.style.g,
            styleExample = persona.style.ex.firstOrNull() ?: "Paris! Easy one. Got anything harder for me?"
        )

        status = ""
        streaming = ""
        changed()
        var ar = askBlocking(req.system, req.turns, req.user, req.maxTokens) { part -> streaming = part; changed() }
        var outcome = finishReply(ar.text, cs, t, System.currentTimeMillis(), st.len, false, cloud, ar.error ?: "", srcs, persona.emojiLimit)
        if (outcome.reply == null && outcome.retryable && req.allowEmptyRetry) {
            streaming = ""
            ar = askBlocking(req.system, req.turns, req.user, req.maxTokens) { part -> streaming = part; changed() }
            outcome = finishReply(ar.text, cs, t, System.currentTimeMillis(), st.len, false, cloud, ar.error ?: "", srcs, persona.emojiLimit)
        }

        val reply = outcome.reply
        if (reply == null) {
            error = outcome.errorMessage ?: ar.error ?: "I could not get a reply."
            return
        }
        store.update { it.copy(chat = outcome.state.chat, raw = outcome.state.raw, summary = outcome.state.summary) }
        sources = outcome.sourcesLine
        speakAloud(reply)
        when (outcome.compaction) {
            CompactionAction.IMMEDIATE -> compactNow(cloud)
            CompactionAction.SCHEDULED -> ui.postDelayed({ Thread { compactNow(cloud) }.start() }, 1500)
            CompactionAction.NONE -> {}
        }
    }

    private fun compactNow(cloud: Boolean) {
        try {
            val s = store.state
            val ai = AiClient { system, turns, user, maxTokens, _ -> askBlocking(system, turns, user, maxTokens, null).text }
            val out = compact(CompactState(s.summary, s.raw, s.chat), ai, cloud, true, false)
            store.update { it.copy(summary = out.state.summary, raw = out.state.raw) }
        } catch (_: Throwable) {}
    }

    // ---------- talking to the engines ----------

    private fun askBlocking(system: String, turns: List<ChatTurn>, user: String, max: Int, partial: ((String) -> Unit)?): AskResult {
        val id = "n" + seq.incrementAndGet()
        val w = Waiter()
        w.onPartial = partial
        waiters[id] = w
        val arr = JSONArray()
        for (t in turns) arr.put(JSONObject().put("u", t.user).put("a", t.assistant))
        val payload = JSONObject().put("system", system).put("turns", arr).put("user", user).put("max", max)
        try { host.ask(id, payload.toString()) } catch (e: Throwable) { waiters.remove(id); return AskResult("", e.message ?: "Could not start the reply.") }
        val finished = w.latch.await(90, TimeUnit.SECONDS)
        waiters.remove(id)
        val err = when {
            !finished -> "The reply took too long."
            w.failed -> w.err ?: "Something went wrong."
            else -> null
        }
        return AskResult(w.sb.toString(), err)
    }

    private fun lookup(plan: WebPlanResult): String? {
        val id = "w" + seq.incrementAndGet()
        val w = WebWaiter()
        webWaiters[id] = w
        try { host.webLookup(id, plan.q, plan.kinds) } catch (_: Throwable) { webWaiters.remove(id); return null }
        w.latch.await(22, TimeUnit.SECONDS)
        webWaiters.remove(id)
        return w.json
    }
}
