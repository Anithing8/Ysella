package app.ysella.chat

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import kotlin.math.abs

private val FREQ_LABELS = listOf("Off", "Rarely", "Regular", "Often")

private val BG_OPTIONS: List<Pair<String, String>> = listOf(
    "" to "Off",
    "petals" to "Petals",
    "garden" to "Meadow",
    "vine" to "Ivy",
    "rain" to "Rain",
    "pond" to "Pond",
    "canopy" to "Canopy",
    "snow" to "Snow"
)

private val FONT_SCALES: List<Pair<Double, String>> = listOf(
    0.92 to "Small",
    1.0 to "Normal",
    1.15 to "Large",
    1.3 to "Huge"
)

internal fun activeBrain(cfg: AiConfig): String = when {
    cfg.geminiOn -> "Gemini"
    cfg.groqOn -> "Groq"
    cfg.engine == "local" && cfg.hasModel -> "Built-in model"
    else -> "Not set"
}

internal fun resolveVoiceKind(state: AppState, cfg: AiConfig, localTtsStatus: String): String {
    val eng = state.voiceEngine.ifEmpty { if (cfg.hasVoiceKey) "natural" else "phone" }
    if (eng == "local" && localTtsStatus == "ready") return "local"
    if (eng == "natural" && cfg.hasVoiceKey) return "natural"
    return "phone"
}

internal fun effectiveStyleKeys(state: AppState): List<String> =
    if (state.styles.isNullOrEmpty()) {
        listOf(if (!state.style.isNullOrEmpty()) state.style else "warm")
    } else {
        state.styles
    }

internal fun bgSceneOf(state: AppState): String = state.bg ?: "petals"

internal fun applyLook(
    context: Context,
    state: AppState,
    host: Host,
    onLookChanged: () -> Unit = {}
): ThemeColors {
    val p = Palette.apply(context, state)
    try { host.bars(p.bgHex, p.bgHex, !p.dark) } catch (_: Throwable) {}
    onLookChanged()
    return p
}

private fun themeLabel(theme: String): String = when (theme) {
    "dark" -> "Dark"
    "light" -> "Light"
    else -> "System"
}

private fun memCount(state: AppState): String {
    val n = state.facts.size + state.notes.size
    return if (n > 0) "$n${if (n > 1) " items" else " item"}" else "Empty"
}

private fun voiceSummary(state: AppState, cfg: AiConfig, localTtsStatus: String): String =
    when (resolveVoiceKind(state, cfg, localTtsStatus)) {
        "natural" -> "Natural"
        "local" -> "My voice"
        else -> "Phone"
    }

private fun wakeSummary(host: Host): String {
    val w = parseWakeStatus(try { host.wakeStatus() } catch (_: Throwable) { null })
    return if (w.on) "Wake word on" else ""
}

private fun hostVersion(host: Host): String =
    try { host.appVersion().ifEmpty { "1.1" } } catch (_: Throwable) { "1.1" }

private fun pageCol(context: Context): LinearLayout = LinearLayout(context).apply {
    orientation = LinearLayout.VERTICAL
    layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    )
}

/**
 * Settings home screen matching pgSettings(b) in index.html.
 */
fun pgSettings(
    context: Context,
    store: Store,
    host: Host,
    nav: Nav,
    onLookChanged: () -> Unit = {}
): View {
    val s = store.state
    val p = Palette.resolve(context, s)
    val cfg = parseAiConfig(try { host.getAi() } catch (_: Throwable) { null })
    val localStatus = try { host.localStatus() } catch (_: Throwable) { "none" }
    val brain = activeBrain(cfg)
    val styleName = curStyle(effectiveStyleKeys(s), s.custom).n
    val vhistVal = if (s.vhist.isNotEmpty()) s.vhist.size.toString() else ""
    val padVal = if (s.pad.isNotEmpty()) s.pad.size.toString() else ""
    val focusRunning = (s.focusEnd ?: 0L) > System.currentTimeMillis()
    val freqLabel = FREQ_LABELS.getOrElse(s.proFreq) { FREQ_LABELS[0] }
    val ver = hostVersion(host)

    return pageCol(context).apply {
        addView(
            sec(
                context, p, "Ysella",
                li(
                    context, p, "Brain",
                    value = brain,
                    warn = brain == "Not set",
                    onClick = { nav.push("Brain") { pgBrain(context, store, host, nav) } }
                ),
                li(
                    context, p, "Personality",
                    value = styleName,
                    onClick = { nav.push("Personality") { pgStyles(context, store, host, nav) } }
                ),
                li(
                    context, p, "Voice",
                    value = voiceSummary(s, cfg, localStatus),
                    onClick = { nav.push("Voice") { pgVoice(context, store, host, nav) } }
                ),
                li(
                    context, p, "Voice assistant",
                    sub = "Language, accuracy and the wake word",
                    value = wakeSummary(host),
                    onClick = { nav.push("Voice assistant") { pgListen(context, store, host, nav) } }
                ),
                li(
                    context, p, "Default assistant",
                    sub = "Open Ysella from the power button or an edge swipe",
                    onClick = { try { host.openSettings("assist") } catch (_: Throwable) {} }
                ),
                li(
                    context, p, "Assistant abilities",
                    sub = "Calls, alarms, apps, music and more",
                    onClick = { try { host.openAbilities(p.dark) } catch (_: Throwable) {} }
                ),
                isFirst = true
            )
        )

        addView(
            sec(
                context, p, "You",
                li(
                    context, p, "Profile",
                    value = s.name.ifEmpty { "Not set" },
                    onClick = { nav.push("Profile") { pgProfile(context, store, host, nav) } }
                ),
                li(
                    context, p, "Memory",
                    value = memCount(s),
                    onClick = { nav.push("Memory") { pgMemory(context, store, host, nav) } }
                )
            )
        )

        addView(
            sec(
                context, p, "Tools",
                li(
                    context, p, "Search chats",
                    onClick = { nav.push("Search chats") { pgSearch(context, store, host, nav) } }
                ),
                li(
                    context, p, "Voice history",
                    value = vhistVal,
                    onClick = { nav.push("Voice history") { pgHistory(context, store, host, nav) } }
                ),
                li(
                    context, p, "Notes",
                    value = padVal,
                    onClick = { nav.push("Notes") { pgPad(context, store, host, nav) } }
                ),
                tog(
                    context, p,
                    title = "Look things up online",
                    sub = "Wikipedia, DuckDuckGo, Google News and weather. Personal chat never leaves the phone.",
                    on = s.web != false,
                    host = host,
                    hapticsEnabled = s.haptics
                ) { v ->
                    store.update { it.copy(web = v) }
                },
                li(
                    context, p, "Focus timer",
                    value = if (focusRunning) "Running" else "",
                    onClick = { nav.push("Focus timer") { pgFocus(context, store, host, nav) } }
                )
            )
        )

        addView(
            sec(
                context, p, "App",
                li(
                    context, p, "Notifications",
                    value = freqLabel,
                    onClick = { nav.push("Notifications") { pgNotif(context, store, host, nav) } }
                ),
                li(
                    context, p, "Appearance",
                    value = themeLabel(s.theme),
                    onClick = {
                        nav.push("Appearance") {
                            pgLook(context, store, host, nav, onLookChanged)
                        }
                    }
                ),
                li(
                    context, p, "Privacy and security",
                    onClick = { nav.push("Privacy and security") { pgPrivacy(context, store, host, nav) } }
                ),
                li(
                    context, p, "Backup and data",
                    onClick = { nav.push("Backup and data") { pgData(context, store, host, nav) } }
                ),
                li(
                    context, p, "About",
                    value = ver,
                    onClick = { nav.push("About") { pgAbout(context, store, host, nav) } }
                )
            )
        )
    }
}

/**
 * Animated background picker section matching pgBg(b) in index.html.
 * Can be rendered standalone or embedded inside pgLook.
 */
fun pgBg(
    context: Context,
    store: Store,
    host: Host,
    nav: Nav,
    onLookChanged: () -> Unit = {},
    isFirst: Boolean = false
): View {
    val s = store.state
    val p = Palette.resolve(context, s)
    val curScene = bgSceneOf(s)
    val curCalm = s.bgCalm ?: 1
    val gap = dp(context, 8)

    val grid = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(context, 10)
        }
        val rows = BG_OPTIONS.chunked(4)
        rows.forEachIndexed { rIdx, rowItems ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (rIdx > 0) topMargin = gap
                }
            }
            rowItems.forEachIndexed { cIdx, (value, label) ->
                val selected = curScene == value
                val cell = TextView(context).apply {
                    text = label
                    gravity = Gravity.CENTER
                    minimumHeight = dp(context, Palette.MIN_TOUCH)
                    setPadding(dp(context, 4), dp(context, 8), dp(context, 4), dp(context, 8))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(14f, p.fs))
                    setTextColor(if (selected) p.bg else p.ink)
                    background = if (selected) {
                        flatRect(context, p.ink, Palette.R_BG_CHIP, p.ink)
                    } else {
                        pressBackground(
                            flatRect(context, p.sf, Palette.R_BG_CHIP, p.ln),
                            flatRect(context, p.sf2, Palette.R_BG_CHIP, p.ln)
                        )
                    }
                    isClickable = true
                    isFocusable = true
                    isSelected = selected
                    setOnClickListener {
                        store.update { it.copy(bg = value) }
                        onLookChanged()
                        nav.refresh()
                        nav.toast(
                            if (value.isNotEmpty()) "Applied. Go back to the chat to see it."
                            else "Background off"
                        )
                    }
                }
                row.addView(
                    cell,
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                        if (cIdx > 0) leftMargin = gap
                    }
                )
            }
            addView(row)
        }
    }

    val calmSeg = seg(
        context, p,
        options = listOf(0 to "Vivid", 1 to "Balanced", 2 to "Calm"),
        current = curCalm
    ) { v ->
        store.update { it.copy(bgCalm = v) }
        onLookChanged()
        nav.refresh()
    }.apply {
        (layoutParams as LinearLayout.LayoutParams).bottomMargin = dp(context, 10)
    }

    return sec(
        context, p, "Background",
        grid,
        calmSeg,
        tog(
            context, p,
            title = "Show in chat",
            sub = "Behind the messages",
            on = s.bgChat != false,
            host = host,
            hapticsEnabled = s.haptics
        ) { v ->
            store.update { it.copy(bgChat = v) }
            onLookChanged()
        },
        tog(
            context, p,
            title = "Show in voice sheet",
            sub = "Behind the voice assistant",
            on = s.bgVoice != false,
            host = host,
            hapticsEnabled = s.haptics
        ) { v ->
            store.update { it.copy(bgVoice = v) }
            onLookChanged()
        },
        tog(
            context, p,
            title = "Stop in Battery saver",
            sub = "Off means it just runs slower",
            on = s.unknown.optBoolean("bgSaverStop", false),
            host = host,
            hapticsEnabled = s.haptics
        ) { v ->
            store.update { st -> st.copy(unknown = JSONObject(st.unknown.toString()).put("bgSaverStop", v)) }
            onLookChanged()
        },
        lead(
            context, p,
            "Calm softens the picture so text stays easy to read. In Battery saver the animation runs slower unless you stop it here."
        ),
        isFirst = isFirst
    )
}

/** Circular accent swatch matching .swc in index.html (40dp ring inside 44dp touch target). */
private class AccentSwatchView(
    context: Context,
    private val p: ThemeColors,
    private val swatchColor: Int,
    private val selected: Boolean
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val sz = dp(context, Palette.MIN_TOUCH)
        setMeasuredDimension(sz, sz)
    }

    override fun onDraw(cv: Canvas) {
        val cx = width * 0.5f
        val cy = height * 0.5f
        val ringW = dpF(context, if (selected) 2.5f else 1f)
        val outerR = dpF(context, 20f) - ringW * 0.5f
        val gapW = dpF(context, 3f)
        val fillR = (dpF(context, 20f) - gapW - dpF(context, 1f)).coerceAtLeast(1f)

        paint.style = Paint.Style.FILL
        paint.color = swatchColor
        cv.drawCircle(cx, cy, fillR, paint)

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = ringW
        paint.color = if (selected) p.ink else p.ln
        cv.drawCircle(cx, cy, outerR, paint)
    }
}

/**
 * Appearance screen matching pgLook(b) in index.html.
 */
fun pgLook(
    context: Context,
    store: Store,
    host: Host,
    nav: Nav,
    onLookChanged: () -> Unit = {}
): View {
    val s = store.state
    val p = Palette.resolve(context, s)
    val mainHandler = Handler(Looper.getMainLooper())

    val swatches = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(dp(context, 4), dp(context, 2), dp(context, 4), dp(context, 2))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(context, 14)
        }
        val items = listOf(
            Triple("", Palette.SWATCH_GRAPHITE, "Graphite"),
            Triple("clay", Palette.SWATCH_CLAY, "Clay"),
            Triple("forest", Palette.SWATCH_FOREST, "Forest"),
            Triple("ochre", Palette.SWATCH_OCHRE, "Ochre")
        )
        items.forEachIndexed { idx, (value, color, desc) ->
            val selected = s.accent == value
            val sw = AccentSwatchView(context, p, color, selected).apply {
                contentDescription = desc
                isClickable = true
                isFocusable = true
                isSelected = selected
                setOnClickListener {
                    store.update { it.copy(accent = value) }
                    applyLook(context, store.state, host, onLookChanged)
                    nav.refresh()
                }
            }
            addView(
                sw,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (idx > 0) leftMargin = dp(context, 10)
                }
            )
        }
    }

    val effectiveFs = if (s.fs <= 0.0) 1.0 else s.fs
    val currentFs = FONT_SCALES.minByOrNull { abs(it.first - effectiveFs) }?.first ?: 1.0
    val nativeOn = try { host.nativeChat() } catch (_: Throwable) { false }

    return pageCol(context).apply {
        addView(
            sec(
                context, p, "Theme",
                seg(
                    context, p,
                    options = listOf("" to "System", "light" to "Light", "dark" to "Dark"),
                    current = s.theme
                ) { v ->
                    store.update { it.copy(theme = v) }
                    applyLook(context, store.state, host, onLookChanged)
                    nav.refresh()
                },
                isFirst = true
            )
        )

        addView(sec(context, p, "Accent", swatches))

        addView(
            sec(
                context, p, "Text size",
                seg(
                    context, p,
                    options = FONT_SCALES,
                    current = currentFs
                ) { v ->
                    store.update { it.copy(fs = v) }
                    applyLook(context, store.state, host, onLookChanged)
                    nav.refresh()
                }
            )
        )

        addView(pgBg(context, store, host, nav, onLookChanged, isFirst = false))

        addView(
            sec(
                context, p, "Chat screen",
                tog(
                    context, p,
                    title = "Native chat (beta)",
                    sub = "Drawn by Android instead of the web page. Replies, memory and reminders work the same.",
                    on = nativeOn,
                    host = host,
                    hapticsEnabled = s.haptics
                ) { v ->
                    try { host.setNativeChat(v) } catch (_: Throwable) {}
                    nav.toast("Restarting…")
                    mainHandler.postDelayed({
                        try { host.relaunch() } catch (_: Throwable) {}
                    }, 400L)
                }
            )
        )

        addView(
            sec(
                context, p, "Feedback",
                tog(
                    context, p,
                    title = "Haptics",
                    sub = "A light tap on buttons",
                    on = s.haptics,
                    host = host,
                    hapticsEnabled = s.haptics
                ) { v ->
                    store.update { it.copy(haptics = v) }
                }
            )
        )
    }
}

/**
 * Privacy and security screen matching pgPrivacy(b) in index.html.
 */
fun pgPrivacy(
    context: Context,
    store: Store,
    host: Host,
    nav: Nav
): View {
    val s = store.state
    val p = Palette.resolve(context, s)
    val secInfo = parseSecurityInfo(try { host.security() } catch (_: Throwable) { null })
    val cfg = parseAiConfig(try { host.getAi() } catch (_: Throwable) { null })

    val dataText = if (cfg.cloudOn) {
        "You are using ${if (cfg.groqOn) "Groq" else "Gemini"}. Your messages, name, saved facts and open tasks are sent there to write each reply. Everything else stays on this phone. API keys are encrypted."
    } else {
        "Everything stays on this phone."
    }

    return pageCol(context).apply {
        addView(
            sec(
                context, p, "Lock",
                tog(
                    context, p,
                    title = "App lock",
                    sub = "Uses your phone’s PIN, pattern or fingerprint",
                    on = secInfo.lock,
                    host = host,
                    hapticsEnabled = s.haptics
                ) { v ->
                    val r = try { host.setLock(v) } catch (_: Throwable) { "ok" }
                    if (r == "no-lock") {
                        nav.toast("Set a screen lock on your phone first")
                        nav.refresh()
                        return@tog
                    }
                    nav.toast(if (v) "App lock on" else "App lock off")
                },
                tog(
                    context, p,
                    title = "Hide in app switcher",
                    sub = "Also blocks screenshots",
                    on = secInfo.secure,
                    host = host,
                    hapticsEnabled = s.haptics
                ) { v ->
                    try { host.setSecure(v) } catch (_: Throwable) {}
                    nav.toast(if (v) "Hidden" else "Visible")
                },
                isFirst = true
            )
        )

        addView(
            sec(
                context, p, "Location",
                tog(
                    context, p,
                    title = "Use my location",
                    sub = "For weather, places nearby and where you are. Not saved.",
                    on = try { host.locationAllowed() } catch (_: Throwable) { false },
                    host = host,
                    hapticsEnabled = s.haptics
                ) { v ->
                    if (v) host.requestLocation()
                    else { host.openAppSettings(); nav.toast("Turn Location off under Permissions") }
                }
            )
        )
        addView(
            sec(
                context, p, "Your data",
                lead(context, p, dataText),
                note2(
                    context, p,
                    "Voice typing may use your phone’s speech service. Natural voice sends only the sentence being spoken to Gemini."
                )
            )
        )

        addView(
            sec(
                context, p, "Chat history",
                arm(context, p, "Clear chat history") {
                    store.update { it.copy(chat = emptyList(), raw = emptyList()) }
                    try { host.onChatCleared() } catch (_: Throwable) {}
                    nav.toast("Chat cleared")
                    nav.pop()
                }
            )
        )
    }
}

/**
 * Backup and data screen matching pgData(b) and eraseAll(full) in index.html.
 */
fun pgData(
    context: Context,
    store: Store,
    host: Host,
    nav: Nav
): View {
    val s = store.state
    val p = Palette.resolve(context, s)
    val mainHandler = Handler(Looper.getMainLooper())
    val msgSlot = FrameLayout(context).apply {
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    fun showStatus(text: String, kind: MsgKind) {
        mainHandler.post {
            msgSlot.removeAllViews()
            msgSlot.addView(msgBox(context, p, text, kind))
        }
    }

    val unsubBackup = host.addBackupDoneListener { ok ->
        showStatus(
            if (ok) "Backup saved. It contains your API keys, so keep the file private."
            else "Could not save the backup.",
            if (ok) MsgKind.OK else MsgKind.BAD
        )
    }

    val unsubImport = host.addImportBackupListener { rawText ->
        try {
            val o = JSONObject(rawText)
            val appVal = o.opt("app")
            val stateObj = o.opt("state")
            if (appVal !is String || stateObj !is JSONObject) {
                throw IllegalArgumentException("Invalid backup format")
            }
            val stateJson = stateObj.toString()
            val imported = normalize(fromJson(stateJson), System.currentTimeMillis())
            store.update { imported }
            try { host.saveState(stateJson) } catch (_: Throwable) {}
            try { host.relaunch() } catch (_: Throwable) { nav.clear() }
        } catch (_: Throwable) {
            showStatus("That file is not a Ysella backup.", MsgKind.BAD)
        }
    }

    nav.registerCleanup {
        unsubBackup()
        unsubImport()
    }

    fun eraseAll(full: Boolean) {
        try { host.wipe(full) } catch (_: Throwable) {}
        try { host.relaunch() } catch (_: Throwable) {}
    }

    val backupRow = btns(
        context,
        btn(context, p, "Back up", BtnKind.SEC) {
            try {
                val payload = JSONObject()
                    .put("app", "ysella")
                    .put("v", 2)
                    .put("state", JSONObject(toJson(store.state)))
                    .toString()
                host.exportBackup(payload)
            } catch (_: Throwable) {
                showStatus("Works inside the Ysella app only.", MsgKind.BAD)
            }
        },
        btn(context, p, "Restore", BtnKind.SEC) {
            try {
                host.pickBackup()
            } catch (_: Throwable) {
                showStatus("Works inside the Ysella app only.", MsgKind.BAD)
            }
        }
    )

    return pageCol(context).apply {
        addView(
            sec(
                context, p, "Backup",
                lead(
                    context, p,
                    "Updating the app keeps your data. Make a backup before you uninstall or change phones. The backup includes your saved API keys, so keep the file private."
                ),
                backupRow,
                msgSlot,
                isFirst = true
            )
        )

        addView(
            sec(
                context, p, "Erase",
                lead(context, p, "Chats, memory, tasks, name and settings. The model and your keys stay."),
                arm(context, p, "Erase chats and memory") { eraseAll(false) },
                lead(context, p, "Everything above, plus the model, voice files and saved keys."),
                arm(context, p, "Erase everything") { eraseAll(true) }
            )
        )
    }
}

/**
 * About screen matching pgAbout(b) in index.html.
 */
fun pgAbout(
    context: Context,
    store: Store,
    host: Host,
    nav: Nav
): View {
    val p = Palette.resolve(context, store.state)
    val ver = hostVersion(host)

    val wordmark = TextView(context).apply {
        text = "Ysella"
        setTextColor(p.ink)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(40f, p.fs))
        typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        letterSpacing = -0.025f
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(context, 8)
            bottomMargin = dp(context, 6)
        }
    }

    val versionLead = lead(context, p, "Version $ver").apply {
        (layoutParams as LinearLayout.LayoutParams).topMargin = dp(context, 10)
    }

    return pageCol(context).apply {
        addView(sec(context, p, "", wordmark, versionLead, isFirst = true))
        addView(
            sec(
                context, p, "Credits",
                lead(
                    context, p,
                    "Qwen and Gemma models, MediaPipe, sherpa-onnx, eSpeak NG data and Piper voices belong to their authors. Gemini and Groq are used only when you add your own key."
                )
            )
        )
        addView(
            sec(
                context, p, "Please note",
                lead(
                    context, p,
                    "Ysella is an AI and can be wrong. Do not rely on her for medical, legal or financial decisions. In a crisis, contact a local emergency number or someone you trust."
                )
            )
        )
    }
}
