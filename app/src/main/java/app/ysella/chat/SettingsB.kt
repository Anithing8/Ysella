package app.ysella.chat

import android.content.Context
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.roundToLong

data class ModelSpec(
    val id: String,
    val name: String,
    val file: String,
    val size: Long,
    val sub: String,
    val url: String
)

val MODELS: List<ModelSpec> = listOf(
    ModelSpec(
        id = "q05",
        name = "Qwen2.5 0.5B",
        file = "Qwen2.5-0.5B-Instruct_multi-prefill-seq_q8_ekv1280.task",
        size = 547_000_000L,
        sub = "547 MB. Fast. Simple answers, more mistakes.",
        url = "https://huggingface.co/litert-community/Qwen2.5-0.5B-Instruct/resolve/main/Qwen2.5-0.5B-Instruct_multi-prefill-seq_q8_ekv1280.task"
    ),
    ModelSpec(
        id = "q15",
        name = "Qwen2.5 1.5B",
        file = "Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv1280.task",
        size = 1_625_493_432L,
        sub = "1.6 GB. Slower, noticeably smarter. Needs about 3 GB of free memory.",
        url = "https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct/resolve/main/Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv1280.task"
    )
)

val GMODELS: List<String> = listOf(
    "gemini-3.1-flash-lite",
    "gemini-3.5-flash",
    "gemini-2.5-flash",
    "gemini-2.5-flash-lite"
)

val QMODELS: List<String> = listOf(
    "llama-3.3-70b-versatile",
    "llama-3.1-8b-instant",
    "openai/gpt-oss-20b",
    "openai/gpt-oss-120b"
)

internal val NATURAL_VOICES: List<Pair<String, String>> = listOf(
    "Leda" to "Youthful",
    "Aoede" to "Breezy",
    "Zephyr" to "Bright",
    "Kore" to "Firm",
    "Sulafat" to "Warm",
    "Despina" to "Smooth"
)

private const val VOICE_PREVIEW_LINE = "Hey, it is me. How does this voice sound?"

private data class PhoneVoiceInfo(
    val name: String,
    val q: Int,
    val net: Boolean
)

/**
 * Speech recognition language options matching speechLangs(phone) in index.html.
 */
fun speechLangs(phone: String): List<Pair<String, String>> = listOf(
    "" to "Phone language ($phone)",
    "en-IN" to "English (India)",
    "en-US" to "English (US)",
    "en-GB" to "English (UK)",
    "en-AU" to "English (Australia)",
    "en-CA" to "English (Canada)",
    "hi-IN" to "Hindi",
    "bn-IN" to "Bengali",
    "ta-IN" to "Tamil",
    "te-IN" to "Telugu",
    "mr-IN" to "Marathi",
    "gu-IN" to "Gujarati",
    "kn-IN" to "Kannada",
    "ml-IN" to "Malayalam",
    "pa-IN" to "Punjabi",
    "ur-PK" to "Urdu",
    "es-ES" to "Spanish",
    "es-MX" to "Spanish (Mexico)",
    "fr-FR" to "French",
    "de-DE" to "German",
    "it-IT" to "Italian",
    "pt-BR" to "Portuguese (Brazil)",
    "pt-PT" to "Portuguese (Portugal)",
    "nl-NL" to "Dutch",
    "ru-RU" to "Russian",
    "tr-TR" to "Turkish",
    "ar-SA" to "Arabic",
    "id-ID" to "Indonesian",
    "vi-VN" to "Vietnamese",
    "th-TH" to "Thai",
    "ja-JP" to "Japanese",
    "ko-KR" to "Korean",
    "zh-CN" to "Chinese (Mandarin)",
    "yue-HK" to "Cantonese"
)

internal fun formatBytesMb(bytes: Long): String =
    if (bytes >= 1_000_000_000L) String.format(Locale.US, "%.1f GB", bytes / 1_000_000_000.0)
    else "${(bytes / 1_000_000.0).roundToLong()} MB"

internal fun localModelLine(llmStatus: String, hasModel: Boolean): String = when {
    llmStatus == "ready" -> "Loaded and ready."
    llmStatus == "loading" -> "Loading…"
    llmStatus.startsWith("copying") -> "Preparing ${llmStatus.drop(8)}"
    llmStatus.startsWith("error") -> "Could not load: ${llmStatus.drop(7)}"
    hasModel -> "Saved on this phone."
    else -> "No model yet."
}

internal fun downloadStatusLine(d: DownloadStatus, llmStatus: String): String = when {
    d.state == "installing" -> "Installing…"
    d.state == "paused" -> "${d.msg.ifEmpty { "Paused" }} · ${d.pct}%"
    d.total > 0L -> "Downloading ${d.pct}% · ${formatBytesMb(d.got)} of ${formatBytesMb(d.total)}"
    llmStatus.startsWith("copying") -> "Preparing ${llmStatus.drop(8)}"
    llmStatus == "loading" -> "Loading model…"
    else -> "Starting download…"
}

internal fun startModelDownload(
    host: Host,
    model: ModelSpec,
    onError: (String) -> Unit
): Boolean {
    val result = try {
        host.downloadModel(model.url, model.name, model.file, model.size)
    } catch (_: Throwable) {
        "This works inside the Ysella app."
    }
    if (result != "ok") {
        onError(result)
        return false
    }
    return true
}

internal fun localTtsLine(lt: String): String = when {
    lt == "ready" -> "Your voice is loaded and ready."
    lt == "loading" -> "Loading your voice…"
    lt.startsWith("copying") -> "Copying ${lt.drop(8)}"
    lt.startsWith("error") -> "Could not load it: ${lt.drop(7)}"
    else -> "No voice added yet."
}

internal fun syncCheckin(state: AppState, host: Host) {
    try {
        if (state.checkin.on) {
            val primaryKey = curStyle(effectiveStyleKeys(state), state.custom).keys.firstOrNull()
            val due = nextAt(
                state.checkin.t.ifEmpty { "20:00" },
                System.currentTimeMillis(),
                ZoneId.systemDefault()
            )
            host.scheduleRep("checkin", due, checkinText(state.name, primaryKey), 1)
        } else {
            host.cancel("checkin")
        }
    } catch (_: Throwable) {}
}

private fun pad2(n: Int): String = n.toString().padStart(2, '0')

private fun formatShortTime(tsMs: Long): String =
    Instant.ofEpochMilli(tsMs)
        .atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault()))

private fun parsePhoneVoices(json: String?): List<PhoneVoiceInfo> {
    if (json.isNullOrBlank()) return emptyList()
    return try {
        val arr = JSONArray(json)
        val out = ArrayList<PhoneVoiceInfo>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = o.optString("name", "")
            if (name.isNotEmpty()) {
                out.add(PhoneVoiceInfo(name = name, q = o.optInt("q", 0), net = o.optBoolean("net", false)))
            }
        }
        out
    } catch (_: Throwable) {
        emptyList()
    }
}

private fun parseStringArray(json: String?): List<String> {
    if (json.isNullOrBlank()) return emptyList()
    return try {
        val arr = JSONArray(json)
        val out = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) {
            val s = arr.optString(i, "")
            if (s.isNotEmpty()) out.add(s)
        }
        out
    } catch (_: Throwable) {
        emptyList()
    }
}

private fun pageCol(context: Context): LinearLayout = LinearLayout(context).apply {
    orientation = LinearLayout.VERTICAL
    layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    )
}

private fun keyBox(
    context: Context,
    p: ThemeColors,
    host: Host,
    nav: Nav,
    slot: String,
    label: String,
    hintTxt: String,
    placeholder: String,
    onAfter: () -> Unit
): LinearLayout = LinearLayout(context).apply {
    orientation = LinearLayout.VERTICAL
    val input = inp(
        context, p,
        type = InputKind.PASSWORD,
        placeholder = if (hintTxt.isNotEmpty()) "Saved $hintTxt. Paste to replace." else placeholder
    )
    addView(fld(context, p, label, input))
    val saveBtn = btn(context, p, "Save key", BtnKind.SEC) {
        val v = input.text.toString().trim()
        if (v.isEmpty()) return@btn
        try { host.setKey(slot, v) } catch (_: Throwable) {}
        nav.toast("Key saved")
        onAfter()
    }
    if (hintTxt.isNotEmpty()) {
        val removeBtn = btn(context, p, "Remove", BtnKind.SEC) {
            try { host.clearKey(slot) } catch (_: Throwable) {}
            onAfter()
        }
        addView(btns(context, saveBtn, removeBtn))
    } else {
        addView(btns(context, saveBtn))
    }
}

private fun failoverRow(
    context: Context,
    p: ThemeColors,
    store: Store,
    host: Host,
    failoverOn: Boolean
): LinearLayout = sec(
    context, p, "",
    tog(
        context, p,
        title = "Switch to the backup key at the limit",
        sub = "Only used when a backup key is saved",
        on = failoverOn,
        host = host,
        hapticsEnabled = store.state.haptics
    ) { v ->
        try { host.setFailover(v) } catch (_: Throwable) {}
    },
    note2(
        context, p,
        "Limits belong to a project, not a key, so a backup helps only if it comes from a different project. Use your own keys and follow the provider’s terms."
    ),
    inAdv = true
)

/**
 * Brain settings screen matching pgBrain(b) in index.html.
 */
fun pgBrain(
    context: Context,
    store: Store,
    host: Host,
    nav: Nav
): View {
    val root = pageCol(context)
    val mainHandler = Handler(Looper.getMainLooper())
    var pickedModel = MODELS[0]
    var pollTask: Runnable? = null
    var unsubLlm: (() -> Unit)? = null

    fun stopLocalObservers() {
        pollTask?.let { mainHandler.removeCallbacks(it) }
        pollTask = null
        unsubLlm?.invoke()
        unsubLlm = null
    }

    nav.registerCleanup { stopLocalObservers() }
    root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) {}
        override fun onViewDetachedFromWindow(v: View) { stopLocalObservers() }
    })

    fun rebuild() {
        stopLocalObservers()
        root.removeAllViews()
        val s = store.state
        val p = Palette.resolve(context, s)
        val cfg = parseAiConfig(try { host.getAi() } catch (_: Throwable) { null })
        val ls = try { host.llmStatus() } catch (_: Throwable) { "none" }
        val act = activeBrain(cfg)

        root.addView(
            lead(
                context, p,
                if (act == "Not set") "Ysella needs a brain to reply. Pick one below."
                else "Ysella is using $act."
            )
        )

        val d = parseDownloadStatus(try { host.downloadStatus() } catch (_: Throwable) { null })
        val localWork = ls.startsWith("copying") || ls.startsWith("loading") || ls == "loading"
        val builtInChildren = ArrayList<View>()

        if (d.active || localWork) {
            val statusRow = msgBox(context, p, downloadStatusLine(d, ls), MsgKind.NEUTRAL, busy = true)
            val statusText = statusRow.getChildAt(statusRow.childCount - 1) as? TextView
            val prog = progressBar(context, p, d.pct)
            builtInChildren.add(statusRow)
            builtInChildren.add(prog.root)
            if (d.active && d.state != "installing") {
                val cancelBtn = btn(context, p, "Cancel download", BtnKind.SEC) {
                    try { host.cancelDownload() } catch (_: Throwable) {}
                    rebuild()
                }.apply {
                    (layoutParams as LinearLayout.LayoutParams).topMargin = dp(context, 10)
                }
                builtInChildren.add(cancelBtn)
            }
            val runner = object : Runnable {
                override fun run() {
                    val curD = parseDownloadStatus(try { host.downloadStatus() } catch (_: Throwable) { null })
                    val curLs = try { host.llmStatus() } catch (_: Throwable) { "none" }
                    val curWork = curLs.startsWith("copying") || curLs.startsWith("loading") || curLs == "loading"
                    if (curD.active || curWork) {
                        statusText?.text = downloadStatusLine(curD, curLs)
                        prog.setProgress(curD.pct)
                        mainHandler.postDelayed(this, 1000L)
                    } else {
                        pollTask = null
                        rebuild()
                    }
                }
            }
            pollTask = runner
            mainHandler.postDelayed(runner, 1000L)
        } else if (cfg.hasModel) {
            val installedRow = li(context, p, "Installed", sub = localModelLine(ls, cfg.hasModel))
            builtInChildren.add(installedRow)
            unsubLlm = host.addLlmStatusListener { newStatus ->
                mainHandler.post {
                    val textCol = installedRow.getChildAt(0) as? LinearLayout
                    val subTv = textCol?.getChildAt(1) as? TextView
                    subTv?.text = localModelLine(newStatus, true)
                }
            }
            if (cfg.engine != "local") {
                val useBtn = btn(context, p, "Use built-in model", BtnKind.PRI, block = true) {
                    try { host.useLocal() } catch (_: Throwable) {}
                    nav.toast("Using built-in model")
                    rebuild()
                }.apply {
                    (layoutParams as LinearLayout.LayoutParams).topMargin = dp(context, 14)
                }
                builtInChildren.add(useBtn)
            }
            builtInChildren.add(
                arm(context, p, "Remove model file") {
                    try { host.removeModel() } catch (_: Throwable) {}
                    rebuild()
                }
            )
        } else {
            for (m in MODELS) {
                builtInChildren.add(
                    choice(context, p, m.name, m.sub, pickedModel.id == m.id) {
                        pickedModel = m
                        rebuild()
                    }
                )
            }
            val errSlot = FrameLayout(context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            val dlBtn = btn(context, p, "Download ${pickedModel.name}", BtnKind.PRI, block = true) {
                val ok = startModelDownload(host, pickedModel) { err ->
                    errSlot.removeAllViews()
                    errSlot.addView(msgBox(context, p, err, MsgKind.BAD))
                }
                if (ok) rebuild()
            }.apply {
                (layoutParams as LinearLayout.LayoutParams).topMargin = dp(context, 14)
            }
            builtInChildren.add(dlBtn)
            builtInChildren.add(errSlot)
            builtInChildren.add(
                note2(context, p, "Wi-Fi is recommended. The download continues if you leave the app.")
            )
            if (ls.startsWith("error")) {
                builtInChildren.add(
                    msgBox(context, p, "Could not load the last model: ${ls.drop(7)}", MsgKind.BAD)
                )
            }
        }

        val pickBtn = btn(context, p, "Choose a model file from storage", BtnKind.GHOST) {
            try {
                host.pickModel()
            } catch (_: Throwable) {
                nav.toast("Open this in the Ysella app")
            }
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(context, 6)
        }
        builtInChildren.add(pickBtn)

        root.addView(sec(context, p, "Built-in model", *builtInChildren.toTypedArray()))

        val gemVal = when {
            cfg.engine == "gemini" && cfg.hasKey -> "In use"
            cfg.hasKey -> "Key saved"
            else -> "Not set"
        }
        val groqVal = when {
            cfg.engine == "groq" && cfg.hasGroq -> "In use"
            cfg.hasGroq -> "Key saved"
            else -> "Not set"
        }
        root.addView(
            sec(
                context, p, "Online",
                li(context, p, "Gemini", value = gemVal) {
                    nav.push("Gemini") { pgCloud(context, store, host, nav, groq = false) }
                },
                li(context, p, "Groq", value = groqVal) {
                    nav.push("Groq") { pgCloud(context, store, host, nav, groq = true) }
                }
            )
        )
    }

    rebuild()
    return root
}

/**
 * Gemini / Groq cloud brain settings screen matching pgCloud(b, q) in index.html.
 */
fun pgCloud(
    context: Context,
    store: Store,
    host: Host,
    nav: Nav,
    groq: Boolean
): View {
    val s = store.state
    val p = Palette.resolve(context, s)
    val cfg = parseAiConfig(try { host.getAi() } catch (_: Throwable) { null })
    val mainHandler = Handler(Looper.getMainLooper())

    val nm = if (groq) "Groq" else "Gemini"
    val has = if (groq) cfg.hasGroq else cfg.hasKey
    val hint = if (groq) cfg.qhint else cfg.hint
    val model = if (groq) cfg.qmodel else cfg.model
    val using = cfg.engine == (if (groq) "groq" else "gemini") && has
    val modelsList = if (groq) QMODELS else GMODELS

    val leadText = (
        if (using) "Ysella is using $nm."
        else if (has) "Key saved. Not in use."
        else "Add a key to use $nm."
    ) + " Your messages are sent to ${if (groq) "Groq" else "Google"} to write each reply."

    val keyInput = inp(
        context, p,
        type = InputKind.PASSWORD,
        placeholder = if (has) "Saved $hint. Paste to replace." else if (groq) "Starts with gsk_" else "Starts with AIza"
    )
    val modelInput = inp(context, p, type = InputKind.TEXT, value = model)

    val msgSlot = FrameLayout(context).apply {
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    fun showMsg(text: String, kind: MsgKind = MsgKind.NEUTRAL, busy: Boolean = false) {
        mainHandler.post {
            msgSlot.removeAllViews()
            msgSlot.addView(msgBox(context, p, text, kind, busy))
        }
    }

    val unsubTest = host.addCloudTestListener { ok, m ->
        showMsg(m, if (ok) MsgKind.OK else MsgKind.BAD, busy = false)
    }
    nav.registerCleanup { unsubTest() }

    val freeKeyBtn = btn(context, p, "Get a free key", BtnKind.GHOST) {
        val url = if (groq) "https://console.groq.com/keys" else "https://aistudio.google.com/apikey"
        try { host.openUrl(url) } catch (_: Throwable) {}
    }.apply {
        (layoutParams as LinearLayout.LayoutParams).topMargin = dp(context, 4)
    }

    val actionRow = btns(
        context,
        btn(context, p, "Test", BtnKind.SEC) {
            val kv = keyInput.text.toString().trim()
            if (kv.isEmpty() && !has) {
                showMsg("Paste a key first.", MsgKind.BAD)
                return@btn
            }
            showMsg("Testing…", MsgKind.NEUTRAL, busy = true)
            try {
                val mv = modelInput.text.toString().trim()
                if (groq) host.testGroq(kv, mv) else host.testGemini(kv, mv)
            } catch (_: Throwable) {
                showMsg("Works inside the Ysella app only.", MsgKind.BAD)
            }
        },
        btn(context, p, if (using) "Save" else "Use $nm", BtnKind.PRI) {
            val kv = keyInput.text.toString().trim()
            if (kv.isEmpty() && !has) {
                showMsg("Paste a key first.", MsgKind.BAD)
                return@btn
            }
            val mv = modelInput.text.toString().trim()
            val r = try {
                if (groq) host.useGroq(kv, mv) else host.useGemini(kv, mv)
            } catch (_: Throwable) {
                ""
            }
            if (r != "ok") {
                showMsg("Could not save the key.", MsgKind.BAD)
                return@btn
            }
            nav.toast("Using $nm")
            mainHandler.postDelayed({
                try { host.onTopUpBank(false) {} } catch (_: Throwable) {}
            }, 3000L)
            nav.pop()
        }
    )

    val modelAdv = adv(context, p, "Model") { box ->
        box.addView(fld(context, p, "Model name", modelInput))
        val flow = ChipFlowLayout(context)
        fun syncChips() {
            val curText = modelInput.text.toString().trim()
            flow.removeAllViews()
            for (m in modelsList) {
                flow.addView(
                    chip(context, p, m, curText == m) {
                        modelInput.setText(m)
                        modelInput.setSelection(m.length)
                    }
                )
            }
        }
        modelInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { syncChips() }
            override fun afterTextChanged(s: Editable?) {}
        })
        syncChips()
        box.addView(flow)
    }

    val backupAdv = adv(context, p, "Backup key") { box ->
        box.addView(
            keyBox(
                context, p, host, nav,
                slot = if (groq) "qkey2" else "gkey2",
                label = "Backup $nm key",
                hintTxt = if (groq) cfg.q2 else cfg.g2,
                placeholder = "Second key",
                onAfter = { nav.refresh() }
            )
        )
        box.addView(failoverRow(context, p, store, host, cfg.failover))
    }

    val usageAdv = adv(context, p, "Usage and daily limit") { box ->
        val usageJson = try { host.getUsage() } catch (_: Throwable) { null }
        if (!usageJson.isNullOrBlank()) {
            val u = parseUsageInfo(usageJson)
            val voicePart = if (u.vreq > 0) {
                ". Voice audio: ${k1(u.vin + u.vout)} tokens."
            } else {
                "."
            }
            box.addView(
                note2(
                    context, p,
                    "Today: ${k1(u.tin)} in, ${k1(u.tout)} out, ${u.treq} requests$voicePart"
                )
            )
        }
        box.addView(cap(context, p, "Daily limit"))
        box.addView(
            seg(
                context, p,
                options = listOf(0 to "Off", 20_000 to "20k", 50_000 to "50k", 100_000 to "100k"),
                current = s.cap
            ) { v ->
                store.update { it.copy(cap = v) }
                nav.refresh()
            }
        )
        box.addView(
            note2(
                context, p,
                "Ysella stops using the online brain once chat and voice together reach the limit."
            )
        )
    }

    return pageCol(context).apply {
        addView(lead(context, p, leadText))
        addView(
            sec(
                context, p, "API key",
                fld(context, p, "Key", keyInput),
                freeKeyBtn,
                msgSlot,
                actionRow
            )
        )
        if (has) {
            addView(
                sec(
                    context, p, "",
                    btn(context, p, "Remove saved key", BtnKind.GHOST) {
                        try {
                            if (groq) host.forgetGroq() else host.forgetKey()
                        } catch (_: Throwable) {}
                        nav.pop()
                    }
                )
            )
        }
        addView(sec(context, p, "More", modelAdv, backupAdv, usageAdv))
    }
}

/**
 * Voice output settings screen matching pgVoice(b) in index.html.
 */
fun pgVoice(
    context: Context,
    store: Store,
    host: Host,
    nav: Nav
): View {
    val s = store.state
    val p = Palette.resolve(context, s)
    val cfg = parseAiConfig(try { host.getAi() } catch (_: Throwable) { null })
    val lt = try { host.localStatus().ifEmpty { "none" } } catch (_: Throwable) { "none" }
    val nat = cfg.hasVoiceKey
    val cur = s.voiceEngine.ifEmpty { if (nat) "natural" else "phone" }
    val eng = if (cur == "natural" && !nat) "phone" else cur
    val paused = System.currentTimeMillis() < s.vpause
    val style = curStyle(effectiveStyleKeys(s), s.custom)
    val mainHandler = Handler(Looper.getMainLooper())

    fun pickEngine(k: String) {
        if (k == "natural" && !nat) {
            nav.toast("Add a Gemini key first")
            return
        }
        store.update { it.copy(voiceEngine = k) }
        nav.refresh()
    }

    val col = pageCol(context)

    col.addView(
        sec(
            context, p, "",
            tog(
                context, p,
                title = "Read replies aloud",
                sub = "Ysella speaks every reply",
                on = s.speak,
                host = host,
                hapticsEnabled = s.haptics
            ) { v ->
                store.update { it.copy(speak = v) }
                if (!v) try { host.stopSpeak() } catch (_: Throwable) {}
            },
            isFirst = true
        )
    )

    if (!host.hasVoiceSupport()) {
        col.addView(note2(context, p, "Voice works inside the Ysella app."))
    }

    col.addView(
        sec(
            context, p, "Voice",
            choice(
                context, p,
                title = "Natural",
                sub = "Expressive. Needs a Gemini key and internet.",
                checked = eng == "natural",
                value = if (nat) (if (paused) "Paused" else "") else "Needs key"
            ) { pickEngine("natural") },
            choice(
                context, p,
                title = "My voice",
                sub = "Your own Piper voice file. Offline.",
                checked = eng == "local",
                value = when (lt) {
                    "ready" -> ""
                    "loading" -> "Loading"
                    else -> "No file"
                }
            ) { pickEngine("local") },
            choice(
                context, p,
                title = "Phone",
                sub = "Your phone’s own voice. Offline.",
                checked = eng == "phone"
            ) { pickEngine("phone") }
        )
    )

    val engineChildren = ArrayList<View>()
    when (eng) {
        "natural" -> {
            if (paused) {
                engineChildren.add(
                    msgBox(
                        context, p,
                        "Natural voice is off until ${formatShortTime(s.vpause)} (limit reached).",
                        MsgKind.BAD
                    )
                )
                val turnOnBtn = btn(context, p, "Turn on now", BtnKind.SEC) {
                    store.update { it.copy(vpause = 0L) }
                    nav.refresh()
                }.apply {
                    (layoutParams as LinearLayout.LayoutParams).topMargin = dp(context, 10)
                }
                engineChildren.add(turnOnBtn)
            }
            engineChildren.add(cap(context, p, "Voice"))
            val flow = ChipFlowLayout(context)
            val currentNvoice = s.nvoice.ifEmpty { "Leda" }
            for ((v, d) in NATURAL_VOICES) {
                flow.addView(
                    chip(context, p, "$v · $d", currentNvoice == v) {
                        store.update { it.copy(nvoice = v) }
                        try { host.speakNatural(VOICE_PREVIEW_LINE, style.vd, v) } catch (_: Throwable) {}
                        nav.refresh()
                    }
                )
            }
            engineChildren.add(flow)
        }
        "local" -> {
            val stCap = cap(context, p, localTtsLine(lt))
            engineChildren.add(stCap)
            val unsubLt = host.addLocalTtsListener { newLt ->
                mainHandler.post {
                    stCap.text = localTtsLine(newLt)
                    if ((newLt == "ready") != (lt == "ready") || (newLt == "none") != (lt == "none")) {
                        nav.refresh()
                    }
                }
            }
            nav.registerCleanup { unsubLt() }

            val pickBtn = btn(
                context, p,
                if (lt == "ready" || lt == "loading") "Replace files" else "Add voice files",
                BtnKind.PRI
            ) {
                try {
                    host.pickVoiceFiles()
                } catch (_: Throwable) {
                    stCap.text = "Works inside the Ysella app only."
                }
            }
            if (lt == "ready") {
                val prevBtn = btn(context, p, "Preview", BtnKind.SEC) {
                    try {
                        host.speakLocal(prosodyToJson(prosody(VOICE_PREVIEW_LINE, style)), s.rate.toFloat())
                    } catch (_: Throwable) {}
                }
                engineChildren.add(btns(context, pickBtn, prevBtn))
            } else {
                engineChildren.add(btns(context, pickBtn))
            }
            if (lt != "none") {
                val removeBtn = btn(context, p, "Remove voice", BtnKind.GHOST) {
                    try { host.removeLocalVoice() } catch (_: Throwable) {}
                    nav.refresh()
                }.apply {
                    (layoutParams as LinearLayout.LayoutParams).topMargin = dp(context, 4)
                }
                engineChildren.add(removeBtn)
            }
            engineChildren.add(
                note2(context, p, "Select both files of the voice together: the .onnx file and its .json file.")
            )
        }
        else -> {
            val list = parsePhoneVoices(try { host.voices() } catch (_: Throwable) { null })
            if (list.isEmpty()) {
                engineChildren.add(
                    note2(context, p, "No voices found. Install one in your phone’s text-to-speech settings.")
                )
            } else {
                engineChildren.add(cap(context, p, "Voice"))
                val flow = ChipFlowLayout(context)
                val selectedName = s.pvoice.ifEmpty { list[0].name }
                list.forEachIndexed { idx, v ->
                    val qTag = when {
                        v.q >= 500 -> " · best"
                        v.q >= 400 -> " · high"
                        else -> ""
                    }
                    val netTag = if (v.net) " · online" else ""
                    flow.addView(
                        chip(context, p, "Voice ${idx + 1}$qTag$netTag", selectedName == v.name) {
                            store.update { it.copy(pvoice = v.name) }
                            try {
                                host.setVoice(v.name)
                                host.speakSeq(prosodyToJson(prosody(VOICE_PREVIEW_LINE, style)))
                            } catch (_: Throwable) {}
                            nav.refresh()
                        }
                    )
                }
                engineChildren.add(flow)
            }
            val ttsBtn = btn(context, p, "Phone voice settings", BtnKind.SEC, block = true) {
                try { host.openTtsSettings() } catch (_: Throwable) {}
            }.apply {
                (layoutParams as LinearLayout.LayoutParams).topMargin = dp(context, 14)
            }
            engineChildren.add(ttsBtn)
        }
    }
    col.addView(sec(context, p, "", *engineChildren.toTypedArray()))

    val curRate = when {
        abs(s.rate - 0.8) < 0.01 -> 0.8
        abs(s.rate - 1.25) < 0.01 -> 1.25
        else -> 1.0
    }
    val speedAdv = adv(context, p, "Speed") { box ->
        box.addView(
            seg(
                context, p,
                options = listOf(0.8 to "Slow", 1.0 to "Normal", 1.25 to "Fast"),
                current = curRate
            ) { r ->
                store.update { it.copy(rate = r) }
                try { host.setRate(r.toFloat()) } catch (_: Throwable) {}
                nav.refresh()
            }
        )
        box.addView(note2(context, p, "Applies to My voice and Phone."))
    }

    val voiceKeysAdv = adv(context, p, "Natural voice keys") { box ->
        box.addView(
            note2(
                context, p,
                "Natural voice uses your Gemini chat key unless you save a separate voice key. A key from another Google project keeps voice and chat limits apart."
            )
        )
        box.addView(keyBox(context, p, host, nav, "vkey", "Voice key", cfg.v, "Starts with AIza") { nav.refresh() })
        if (nat) {
            box.addView(keyBox(context, p, host, nav, "vkey2", "Backup voice key", cfg.v2, "Second key") { nav.refresh() })
            box.addView(failoverRow(context, p, store, host, cfg.failover))
        }
    }

    col.addView(sec(context, p, "More", speedAdv, voiceKeysAdv))
    col.addView(
        note2(
            context, p,
            "Voice typing uses your phone’s speech service. Some phones send audio to Google unless an offline language pack is installed."
        )
    )
    return col
}

private fun wakeStatusCard(
    context: Context,
    p: ThemeColors,
    host: Host,
    nav: Nav,
    initial: WakeStatus
): LinearLayout {
    val box = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = flatRect(context, p.sf, Palette.R_ROW, p.ln)
        setPadding(dp(context, 14), dp(context, 12), dp(context, 14), dp(context, 12))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(context, 12)
        }
    }
    val mainHandler = Handler(Looper.getMainLooper())
    var pollTask: Runnable? = null

    fun agoText(ts: Long): String {
        if (ts <= 0L) return ""
        val sec = ((System.currentTimeMillis() - ts) / 1000.0).roundToLong().coerceAtLeast(0L)
        return when {
            sec < 5L -> "just now"
            sec < 60L -> "$sec s ago"
            else -> "${(sec / 60.0).roundToLong()} min ago"
        }
    }

    fun draw() {
        val d = try {
            val raw = host.wakeStatus()
            if (raw.isNotBlank()) parseWakeStatus(raw) else initial
        } catch (_: Throwable) {
            initial
        }
        box.removeAllViews()

        val titleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply {
                text = d.state.ifEmpty { "Not started" }
                setTextColor(p.ink)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(15f, p.fs))
                typeface = Typeface.DEFAULT_BOLD
            })
            if (d.stateAt > 0L) {
                addView(TextView(context).apply {
                    text = agoText(d.stateAt)
                    setTextColor(p.mut)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(13f, p.fs))
                    setPadding(dp(context, 6), 0, 0, 0)
                })
            }
        }
        box.addView(titleRow)

        fun statusRow(ok: Boolean, text: String, actionLabel: String? = null, onFix: (() -> Unit)? = null) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(context, if (!ok && onFix != null) Palette.MIN_TOUCH else 34)
                val dot = View(context).apply {
                    background = flatOval(context, if (ok) p.ok else p.bad)
                }
                addView(
                    dot,
                    LinearLayout.LayoutParams(dp(context, 9), dp(context, 9)).apply {
                        rightMargin = dp(context, 10)
                    }
                )
                addView(
                    TextView(context).apply {
                        this.text = text
                        setTextColor(p.ink)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(14f, p.fs))
                    },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                )
                if (!ok && onFix != null && actionLabel != null) {
                    addView(TextView(context).apply {
                        this.text = actionLabel
                        setTextColor(p.ac)
                        typeface = Typeface.DEFAULT_BOLD
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(14f, p.fs))
                        gravity = Gravity.CENTER
                        minimumHeight = dp(context, Palette.MIN_TOUCH)
                        minimumWidth = dp(context, Palette.MIN_TOUCH)
                        setPadding(dp(context, 8), 0, dp(context, 4), 0)
                        isClickable = true
                        isFocusable = true
                        setOnClickListener { onFix() }
                    })
                }
            }
            box.addView(row)
        }

        statusRow(d.mic, "Microphone allowed")
        statusRow(d.overlay, "Can open over other apps", "Allow") {
            try { host.openOverlaySettings() } catch (_: Throwable) {}
        }
        statusRow(d.battery, "Allowed to run in the background", "Allow") {
            try { host.openBatterySettings() } catch (_: Throwable) {}
        }

        fun hintText(t: String) = TextView(context).apply {
            text = t
            setTextColor(p.mut)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(13f, p.fs))
            setLineSpacing(0f, 1.3f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(context, 6)
            }
        }

        box.addView(
            hintText(
                if (d.ondevice) "Speech engine: on this phone. Audio stays here."
                else "Speech engine: your phone’s speech service. Audio may be sent to its provider. Install the offline English pack in the Google app to keep it on the phone."
            )
        )
        box.addView(
            hintText(
                if (d.heard.isNotEmpty()) "Heard lately: " + d.heard.joinToString(", ") { "“$it”" }
                else "Say something and it will show here, so you can see what she hears."
            )
        )
        if (d.heard.isNotEmpty()) {
            box.addView(TextView(context).apply {
                text = "Clear"
                setTextColor(p.ac)
                typeface = Typeface.DEFAULT_BOLD
                setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(14f, p.fs))
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(context, Palette.MIN_TOUCH)
                setPadding(0, 0, dp(context, 12), 0)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    try { host.clearWakeHeard() } catch (_: Throwable) {}
                    draw()
                }
            })
        }
    }

    fun stopPoll() {
        pollTask?.let { mainHandler.removeCallbacks(it) }
        pollTask = null
    }

    draw()
    val runner = object : Runnable {
        override fun run() {
            if (!box.isAttachedToWindow) {
                stopPoll()
                return
            }
            draw()
            mainHandler.postDelayed(this, 1500L)
        }
    }
    pollTask = runner
    mainHandler.postDelayed(runner, 1500L)

    nav.registerCleanup { stopPoll() }
    box.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) {}
        override fun onViewDetachedFromWindow(v: View) { stopPoll() }
    })
    return box
}

/**
 * Voice assistant / speech & wake-word screen matching pgListen(b) in index.html.
 */
fun pgListen(
    context: Context,
    store: Store,
    host: Host,
    nav: Nav
): View {
    val s = store.state
    val p = Palette.resolve(context, s)
    val sp = parseSpeechPrefs(try { host.speechPrefs() } catch (_: Throwable) { null })
    val wk = parseWakeStatus(try { host.wakeStatus() } catch (_: Throwable) { null })
    val mainHandler = Handler(Looper.getMainLooper())
    var trainUnsub: (() -> Unit)? = null
    var trainStepTask: Runnable? = null

    fun stopTrain() {
        trainStepTask?.let { mainHandler.removeCallbacks(it) }
        trainStepTask = null
        trainUnsub?.invoke()
        trainUnsub = null
    }

    val unsubMic = host.addWakeMicListener {
        mainHandler.post {
            val curWord = parseWakeStatus(try { host.wakeStatus() } catch (_: Throwable) { null }).word
            try { host.setWake(true, curWord.ifEmpty { "ysella" }) } catch (_: Throwable) {}
            nav.refresh()
        }
    }
    nav.registerCleanup {
        unsubMic()
        stopTrain()
    }

    fun setWake(on: Boolean, word: String) {
        val r = try {
            host.setWake(on, word.ifEmpty { "ysella" })
        } catch (_: Throwable) {
            nav.toast("Works inside the app")
            nav.refresh()
            return
        }
        if (r == "nosupport") nav.toast("Needs Android 13 or newer with the offline speech pack")
        else if (r == "nomic") nav.toast("Allow the microphone, then switch it on")
        nav.refresh()
    }

    fun startTrain(word: String, msgView: TextView, goBtn: TextView) {
        stopTrain()
        val label = word.replaceFirstChar { it.uppercaseChar() }
        val plain = word.lowercase(Locale.ROOT).replace(Regex("[^a-z]"), "")
        var n = 0
        var tries = 0
        val got = ArrayList<String>()
        setBtnEnabled(goBtn, false)

        lateinit var step: () -> Unit
        step = {
            msgView.text = "Say “$label” (${n + 1} of 3)"
            try {
                host.trainWake()
            } catch (_: Throwable) {
                msgView.text = "Works inside the Ysella app only."
                setBtnEnabled(goBtn, true)
                stopTrain()
            }
        }

        trainUnsub = host.addWakeTrainListener { list, st ->
            mainHandler.post {
                if (st == "ready") {
                    msgView.text = "Listening… say “$label” (${n + 1} of 3)"
                    return@post
                }
                if (st == "permission" || st == "unavailable") {
                    msgView.text = if (st == "permission") {
                        "Allow the microphone first: turn the wake word on once, then train."
                    } else {
                        "This phone has no speech engine to train with."
                    }
                    setBtnEnabled(goBtn, true)
                    stopTrain()
                    return@post
                }
                if (st == "done" && !list.isNullOrEmpty()) {
                    got.addAll(list.take(4))
                    n++
                    tries = 0
                    if (n < 3) {
                        msgView.text = "Good. Again (${n + 1} of 3)"
                        val r = Runnable { step() }
                        trainStepTask = r
                        mainHandler.postDelayed(r, 900L)
                        return@post
                    }
                    val set = LinkedHashSet<String>()
                    val nonAz = Regex("[^a-z]")
                    val splitAz = Regex("[^a-z]+")
                    for (x in got) {
                        val lower = x.lowercase(Locale.ROOT)
                        set.add(lower.replace(nonAz, ""))
                        for (w in lower.split(splitAz)) set.add(w)
                    }
                    val vars = set.filter { it.length in 4..18 && it != plain }.take(12)
                    try { host.setWakeVariants(JSONArray(vars).toString()) } catch (_: Throwable) {}
                    stopTrain()
                    setBtnEnabled(goBtn, true)
                    nav.refresh()
                    return@post
                }
                if (++tries < 3) {
                    msgView.text = "I did not catch that. Say “$label” again (${n + 1} of 3)"
                    val r = Runnable { step() }
                    trainStepTask = r
                    mainHandler.postDelayed(r, 900L)
                } else {
                    msgView.text = "Could not hear you. Check the microphone and try again."
                    setBtnEnabled(goBtn, true)
                    stopTrain()
                }
            }
        }
        step()
    }

    val col = pageCol(context)
    if (!host.hasVoiceSupport()) {
        col.addView(note2(context, p, "Voice input works inside the Ysella app."))
    }

    col.addView(
        sec(
            context, p, "Recognition",
            tog(
                context, p,
                title = "Best accuracy",
                sub = "Uses your phone’s online speech service, which understands accents and names better. Turn off to keep all listening on the phone.",
                on = sp.online,
                host = host,
                hapticsEnabled = s.haptics
            ) { v ->
                try { host.setSpeechOnline(v) } catch (_: Throwable) {}
            },
            isFirst = host.hasVoiceSupport()
        )
    )

    val langs = speechLangs(sp.phone)
    val langChildren = ArrayList<View>(langs.size + 1)
    langChildren.add(
        cap(context, p, "Pick the accent or language you speak. It helps with names and short commands.").apply {
            (layoutParams as LinearLayout.LayoutParams).bottomMargin = dp(context, 10)
        }
    )
    for ((k, name) in langs) {
        langChildren.add(
            choice(context, p, name, checked = sp.lang == k) {
                try { host.setSpeechLang(k) } catch (_: Throwable) {}
                nav.refresh()
            }
        )
    }
    col.addView(sec(context, p, "Language", *langChildren.toTypedArray()))

    val curWord = wk.word.ifEmpty { "ysella" }
    val capWord = curWord.replaceFirstChar { it.uppercaseChar() }
    val wordInput = inp(context, p, InputKind.TEXT, placeholder = "ysella", value = curWord)
    var lastCommittedWord = curWord
    fun commitWordIfChanged() {
        val next = wordInput.text.toString().trim().lowercase(Locale.ROOT)
        if (wk.on && next != lastCommittedWord) {
            lastCommittedWord = next
            setWake(true, next)
        }
    }
    wordInput.setOnEditorActionListener { _, actionId, _ ->
        if (actionId == EditorInfo.IME_ACTION_DONE) {
            commitWordIfChanged()
            true
        } else {
            false
        }
    }
    val origFocus = wordInput.onFocusChangeListener
    wordInput.setOnFocusChangeListener { v, hasFocus ->
        origFocus?.onFocusChange(v, hasFocus)
        if (!hasFocus) commitWordIfChanged()
    }

    val wakeChildren = ArrayList<View>()
    wakeChildren.add(
        tog(
            context, p,
            title = "Say “$capWord” to start",
            sub = "Listens while the phone is on and unlocked.",
            on = wk.on,
            host = host,
            hapticsEnabled = s.haptics
        ) { v ->
            setWake(v, wordInput.text.toString().trim().lowercase(Locale.ROOT))
        }
    )
    wakeChildren.add(fld(context, p, "Wake word", wordInput))
    wakeChildren.add(
        note2(context, p, "If she does not react, type the word the way it sounds when you say it, for example “isela”.")
    )

    if (wk.supported) {
        val vars = parseStringArray(try { host.wakeVariants() } catch (_: Throwable) { null })
        val tmsg = cap(
            context, p,
            if (vars.isNotEmpty()) {
                "Learned ${vars.size} way${if (vars.size > 1) "s" else ""} you say it."
            } else {
                "Say her name three times so she learns how you say it. This helps most with accents."
            }
        )
        lateinit var goBtn: TextView
        goBtn = btn(
            context, p,
            if (vars.isNotEmpty()) "Train again" else "Train wake word",
            BtnKind.SEC,
            block = true
        ) {
            val w = wordInput.text.toString().trim().ifEmpty { curWord }
            startTrain(w, tmsg, goBtn)
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(context, 10)
        }
        wakeChildren.add(tmsg)
        wakeChildren.add(goBtn)
        if (vars.isNotEmpty()) {
            val resetBtn = btn(context, p, "Reset training", BtnKind.GHOST, block = true) {
                try { host.setWakeVariants("[]") } catch (_: Throwable) {}
                nav.refresh()
            }.apply {
                (layoutParams as LinearLayout.LayoutParams).topMargin = dp(context, 4)
            }
            wakeChildren.add(resetBtn)
        }
    }

    if (!wk.supported) {
        wakeChildren.add(
            msgBox(context, p, "This phone has no speech recognition service, so the wake word cannot work.", MsgKind.BAD)
        )
    }
    if (wk.supported && wk.on) {
        wakeChildren.add(wakeStatusCard(context, p, host, nav, wk))
    } else if (wk.on && !wk.overlay) {
        wakeChildren.add(
            msgBox(
                context, p,
                "Allow “Display over other apps” so Ysella can open when you say her name. Without it, you get a notification to tap.",
                MsgKind.BAD
            )
        )
        val allowBtn = btn(context, p, "Allow display over other apps", BtnKind.SEC, block = true) {
            try { host.openOverlaySettings() } catch (_: Throwable) {}
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(context, 10)
        }
        wakeChildren.add(allowBtn)
    }

    col.addView(sec(context, p, "Wake word", *wakeChildren.toTypedArray()))
    return col
}

/**
 * Notifications screen matching pgNotif(b) in index.html.
 */
fun pgNotif(
    context: Context,
    store: Store,
    host: Host,
    nav: Nav
): View {
    var s = store.state
    val p = Palette.resolve(context, s)
    val mainHandler = Handler(Looper.getMainLooper())
    var pi = parseProactiveInfo(try { host.proactiveInfo() } catch (_: Throwable) { null })
    val cfg = parseAiConfig(try { host.getAi() } catch (_: Throwable) { null })
    val ls = try { host.llmStatus() } catch (_: Throwable) { "none" }
    val aiOn = cfg.aiOn(ls)

    val fromHourDefault = if (s.proFrom > 0) s.proFrom else 10
    val toHourDefault = if (s.proTo > 0) s.proTo else 21

    val now = System.currentTimeMillis()
    val pauseUntil = s.pauseUntil ?: 0L
    val paused = pauseUntil > now
    if (pauseUntil > 0L && !paused) {
        store.update { it.copy(pauseUntil = 0L) }
        s = store.state
        try { host.setProactive(s.proFreq, fromHourDefault, toHourDefault) } catch (_: Throwable) {}
        pi = parseProactiveInfo(try { host.proactiveInfo() } catch (_: Throwable) { null })
    }

    val col = pageCol(context)

    if (!pi.notif) {
        val openNotifBtn = btn(context, p, "Open notification settings", BtnKind.SEC) {
            try { host.openSettings("notif") } catch (_: Throwable) {}
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(context, 10)
        }
        col.addView(
            sec(
                context, p, "",
                msgBox(context, p, "Notifications are turned off for Ysella.", MsgKind.BAD),
                openNotifBtn,
                isFirst = true
            )
        )
    }

    val s1Children = ArrayList<View>()
    s1Children.add(lead(context, p, "Ysella texts you first as a notification. The brain writes each message."))

    val f = if (paused) s.proFreq else pi.freq
    if (paused) {
        s1Children.add(
            li(
                context, p, "Paused",
                value = "until ${fmt(pauseUntil, TimeZone.getDefault(), Locale.getDefault())}"
            )
        )
        s1Children.add(
            btn(context, p, "Resume now", BtnKind.SEC, block = true) {
                store.update { it.copy(pauseUntil = 0L) }
                try { host.setProactive(store.state.proFreq, fromHourDefault, toHourDefault) } catch (_: Throwable) {}
                nav.refresh()
            }.apply {
                (layoutParams as LinearLayout.LayoutParams).topMargin = dp(context, 10)
            }
        )
    }

    s1Children.add(
        seg(
            context, p,
            options = listOf(0 to "Off", 1 to "Rarely", 2 to "Regular", 3 to "Often"),
            current = f
        ) { v ->
            store.update { it.copy(pauseUntil = 0L, proFreq = v) }
            try { host.setProactive(v, fromHourDefault, toHourDefault) } catch (_: Throwable) {}
            if (v > 0) {
                try { host.onTopUpBank(true) {} } catch (_: Throwable) {}
            }
            nav.refresh()
        }
    )

    if (f > 0) {
        var curFrom = fromHourDefault
        var curTo = toHourDefault
        fun saveQuietHours() {
            store.update { it.copy(proFrom = curFrom, proTo = curTo) }
            try { host.setProactive(store.state.proFreq, curFrom, curTo) } catch (_: Throwable) {}
            nav.toast("Saved")
        }
        val f1 = inp(
            context, p,
            type = InputKind.TIME,
            value = "${pad2(curFrom)}:00"
        ) { t ->
            curFrom = t.take(2).toIntOrNull() ?: 10
            saveQuietHours()
        }
        val f2 = inp(
            context, p,
            type = InputKind.TIME,
            value = "${pad2(curTo)}:00"
        ) { t ->
            curTo = t.take(2).toIntOrNull() ?: 21
            saveQuietHours()
        }
        val pair = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(context, 14)
            }
            val gap = dp(context, 10)
            addView(
                fld(context, p, "From", f1),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            addView(
                fld(context, p, "Until", f2),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    leftMargin = gap
                }
            )
        }
        s1Children.add(pair)
        s1Children.add(
            li(
                context, p, "Ready to send",
                value = "${pi.bank}${if (pi.bank == 1) " message" else " messages"}"
            )
        )
        if (!aiOn) {
            s1Children.add(
                msgBox(context, p, "Set up a brain first. Without one Ysella cannot write messages.", MsgKind.BAD)
            )
        } else {
            lateinit var writeBtn: TextView
            writeBtn = btn(context, p, "Write messages", BtnKind.SEC) {
                setBtnEnabled(writeBtn, false)
                writeBtn.text = "Writing…"
                host.onTopUpBank(true) { n ->
                    mainHandler.post {
                        nav.toast(if (n > 0) "$n messages ready" else "Could not write messages")
                        nav.refresh()
                    }
                }
            }
            val testBtn = btn(context, p, "Send a test", BtnKind.SEC) {
                val r = try { host.testProactive() } catch (_: Throwable) { "empty" }
                nav.toast(if (r == "ok") "Sent. Check your notifications" else "No messages ready yet")
                nav.refresh()
            }
            s1Children.add(btns(context, writeBtn, testBtn))
        }
        if (!paused) {
            s1Children.add(cap(context, p, "Pause messages"))
            s1Children.add(
                seg(
                    context, p,
                    options = listOf(0 to "Keep on", 1 to "1 day", 7 to "1 week"),
                    current = 0
                ) { v ->
                    if (v == 0) return@seg
                    store.update { it.copy(pauseUntil = System.currentTimeMillis() + v * 86_400_000L) }
                    try { host.setProactive(0, curFrom, curTo) } catch (_: Throwable) {}
                    nav.toast("Paused")
                    nav.refresh()
                }
            )
        }
        s1Children.add(
            note2(
                context, p,
                "Messages also appear in the chat when you open the app. New ones are written whenever you use Ysella."
            )
        )
    }

    col.addView(sec(context, p, "Messages from Ysella", *s1Children.toTypedArray(), isFirst = pi.notif))

    val ck = s.checkin
    val checkinTime = ck.t.ifEmpty { "20:00" }
    val s2Children = ArrayList<View>()
    s2Children.add(
        tog(
            context, p,
            title = "Check in once a day",
            sub = "Uses a message from Ysella when one is ready",
            on = ck.on,
            host = host,
            hapticsEnabled = s.haptics
        ) { v ->
            store.update { it.copy(checkin = CheckinSettings(on = v, t = checkinTime)) }
            syncCheckin(store.state, host)
            if (v) try { host.onTopUpBank(false) {} } catch (_: Throwable) {}
            nav.refresh()
        }
    )
    if (ck.on) {
        val timeInput = inp(context, p, type = InputKind.TIME, value = checkinTime) { t ->
            val nextTime = t.ifEmpty { "20:00" }
            store.update { it.copy(checkin = CheckinSettings(on = true, t = nextTime)) }
            syncCheckin(store.state, host)
            nav.toast("Saved")
        }
        s2Children.add(fld(context, p, "Time", timeInput))
    }
    col.addView(sec(context, p, "Daily check-in", *s2Children.toTypedArray()))

    val remTone = s.remTone.orEmpty().ifEmpty { "plain" }
    val remSeg = seg(
        context, p,
        options = listOf("plain" to "Plain", "warm" to "Warm", "playful" to "Playful"),
        current = remTone
    ) { v ->
        store.update { it.copy(remTone = v) }
        nav.refresh()
    }.apply {
        (layoutParams as LinearLayout.LayoutParams).bottomMargin = dp(context, 14)
    }
    col.addView(
        sec(
            context, p, "Reminders",
            cap(context, p, "Wording of reminders in the chat"),
            remSeg,
            li(context, p, "Open tasks") {
                nav.push("Tasks") { pgTasks(context, store, host, nav) }
            },
            li(context, p, "Notification settings", sub = "If reminders do not arrive") {
                try { host.openSettings("notif") } catch (_: Throwable) {}
            },
            li(context, p, "Allow exact reminders", sub = "Android 12 and newer") {
                try { host.openSettings("alarm") } catch (_: Throwable) {}
            }
        )
    )
    return col
}
