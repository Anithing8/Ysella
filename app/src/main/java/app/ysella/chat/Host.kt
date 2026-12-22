package app.ysella.chat

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject

/**
 * Reactive state store shared by all native screens.
 */
interface Store {
    val state: AppState
    fun update(block: (AppState) -> AppState)
    fun addListener(l: () -> Unit): () -> Unit
}

/**
 * Native bridge replacing every Android.xxx(...) call from index.html.
 * JSON strings stay String; method names match the JS bridge verbatim.
 * Action-only methods provide default no-op bodies.
 */
interface Host {
    // --- App, state & system UI ---
    fun appVersion(): String = "1.1"
    fun loadState(): String? = null
    fun saveState(json: String) {}
    fun bars(statusBg: String, navBg: String, lightIcons: Boolean) {}
    fun haptic() {}
    fun copy(text: String) {}
    fun shareText(text: String) {}
    fun openUrl(url: String) {}
    fun openSettings(section: String) {}
    fun openAbilities(dark: Boolean) {}
    fun openApp() {}
    fun relaunch() {}
    fun powerSave(): Boolean = false

    // --- Alarms & tasks ---
    fun schedule(id: String, dueMs: Long, text: String) {}
    fun scheduleRep(id: String, dueMs: Long, text: String, repDays: Int) {}
    fun cancel(id: String) {}

    // --- Phone actions & web lookup ---
    fun runAction(text: String): String? = null
    fun runActionAlts(text: String, altsJson: String): String? = null
    fun webLookup(id: String, query: String, kinds: String) {}

    // --- Brain & built-in model ---
    fun getAi(): String = "{}"
    fun llmStatus(): String = "none"
    fun ask(id: String, payloadJson: String) {}
    fun downloadStatus(): String = "{\"state\":\"none\"}"
    fun downloadModel(url: String, name: String, file: String, sizeBytes: Long): String =
        "This works inside the Ysella app."
    fun cancelDownload() {}
    fun useLocal() {}
    fun removeModel() {}
    fun pickModel() {}

    // --- Cloud providers & API keys ---
    fun useGemini(key: String, model: String): String = ""
    fun testGemini(key: String, model: String) {}
    fun forgetKey() {}
    fun useGroq(key: String, model: String): String = ""
    fun testGroq(key: String, model: String) {}
    fun forgetGroq() {}
    fun setKey(slot: String, value: String) {}
    fun clearKey(slot: String) {}
    fun setFailover(on: Boolean) {}

    // --- Usage ---
    fun getUsage(): String = "{\"tin\":0,\"tout\":0,\"treq\":0,\"vin\":0,\"vout\":0,\"vreq\":0}"

    // --- Voice output (TTS: natural, local Piper, phone) ---
    fun voices(): String = "[]"
    fun setVoice(name: String) {}
    fun setRate(rate: Float) {}
    fun speakSeq(seqJson: String) {}
    fun speakNatural(text: String, direction: String, voiceName: String) {}
    fun speakLocal(seqJson: String, rate: Float) {}
    fun stopSpeak() {}
    fun localStatus(): String = "none"
    fun pickVoiceFiles() {}
    fun removeLocalVoice() {}
    fun openTtsSettings() {}

    // --- Speech recognition & assistant sheet ---
    fun listen() {}
    fun stopListen() {}
    fun finishListen() {}
    fun speechPrefs(): String = "{\"lang\":\"\",\"online\":true,\"phone\":\"en-US\"}"
    fun setSpeechLang(tag: String) {}
    fun setSpeechOnline(on: Boolean) {}
    fun setPtt(on: Boolean) {}
    fun closeAssist() {}

    // --- Wake word ---
    fun wakeStatus(): String =
        "{\"supported\":false,\"mic\":false,\"overlay\":false,\"battery\":false,\"on\":false,\"word\":\"ysella\",\"ondevice\":false,\"heard\":[]}"
    fun setWake(on: Boolean, word: String): String = ""
    fun wakeVariants(): String = "[]"
    fun setWakeVariants(variantsJson: String) {}
    fun trainWake() {}
    fun clearWakeHeard() {}
    fun openOverlaySettings() {}
    fun openBatterySettings() {}

    // --- Audio routing & Bluetooth ---
    fun audioOutputs(): String =
        "{\"items\":[{\"id\":-1,\"name\":\"Speaker\",\"bt\":false}],\"cur\":-1}"
    fun setAudioOutput(id: Int): Boolean = false
    fun hasBluetoothPerm(): Boolean = false
    fun askBluetooth() {}

    // --- Notifications, proactive bank & inbox ---
    fun proactiveInfo(): String = "{\"freq\":0,\"sh\":10,\"eh\":21,\"bank\":0,\"notif\":true}"
    fun setProactive(freq: Int, fromHour: Int, toHour: Int) {}
    fun ensureProactive() {}
    fun testProactive(): String = "empty"
    fun setBank(itemsJson: String) {}
    fun takeInbox(): String = "[]"

    // --- Privacy & security ---
    fun security(): String = "{\"lock\":false,\"secure\":false}"
    fun setLock(on: Boolean): String = "ok"
    fun setSecure(on: Boolean) {}

    // --- Backup & data ---
    fun exportBackup(json: String) {}
    fun pickBackup() {}
    fun wipe(full: Boolean) {}

    // --- Native chat toggle & legacy WebView bridge ---
    fun nativeChat(): Boolean = false
    fun setNativeChat(on: Boolean) {}
    fun nLog(json: String) {}
    fun nPage(open: Boolean) {}

    // --- Optional native lifecycle & async callback hooks (all default no-op) ---
    fun hasVoiceSupport(): Boolean = true
    fun locationAllowed(): Boolean = false
    fun requestLocation() {}
    fun openAppSettings() {}
    fun isOnline(): Boolean = true
    fun onChatCleared() {}
    fun onTopUpBank(force: Boolean, onDone: (count: Int) -> Unit) { onDone(0) }
    fun addCloudTestListener(l: (ok: Boolean, message: String) -> Unit): () -> Unit = {}
    fun addWakeTrainListener(l: (results: List<String>?, status: String) -> Unit): () -> Unit = {}
    fun addWakeMicListener(l: () -> Unit): () -> Unit = {}
    fun addBackupDoneListener(l: (ok: Boolean) -> Unit): () -> Unit = {}
    fun addImportBackupListener(l: (json: String) -> Unit): () -> Unit = {}
    fun addLlmStatusListener(l: (status: String) -> Unit): () -> Unit = {}
    fun addLocalTtsListener(l: (status: String) -> Unit): () -> Unit = {}
}

// --- Typed parsers for Host JSON payloads ---

data class AiConfig(
    val engine: String = "local",
    val hasKey: Boolean = false,
    val hint: String = "",
    val model: String = "gemini-3.1-flash-lite",
    val hasModel: Boolean = false,
    val hasGroq: Boolean = false,
    val qhint: String = "",
    val qmodel: String = "llama-3.3-70b-versatile",
    val g2: String = "",
    val q2: String = "",
    val hasVoiceKey: Boolean = false,
    val v: String = "",
    val v2: String = "",
    val failover: Boolean = true
) {
    val geminiOn: Boolean get() = engine == "gemini" && hasKey
    val groqOn: Boolean get() = engine == "groq" && hasGroq
    val cloudOn: Boolean get() = geminiOn || groqOn
    fun aiOn(llmStatus: String): Boolean = cloudOn || (engine == "local" && llmStatus == "ready")
}

data class UsageInfo(
    val tin: Int = 0,
    val tout: Int = 0,
    val treq: Int = 0,
    val vin: Int = 0,
    val vout: Int = 0,
    val vreq: Int = 0
) {
    val totalTokens: Long get() = tin.toLong() + tout + vin + vout
}

data class DownloadStatus(
    val state: String = "none",
    val pct: Int = 0,
    val got: Long = 0L,
    val total: Long = 0L,
    val msg: String = ""
) {
    val active: Boolean get() = state == "running" || state == "paused" || state == "installing"
}

data class ProactiveInfo(
    val freq: Int = 0,
    val sh: Int = 10,
    val eh: Int = 21,
    val bank: Int = 0,
    val notif: Boolean = true
)

data class SpeechPrefs(
    val lang: String = "",
    val online: Boolean = true,
    val phone: String = "en-US"
)

data class WakeStatus(
    val supported: Boolean = false,
    val mic: Boolean = false,
    val overlay: Boolean = false,
    val battery: Boolean = false,
    val on: Boolean = false,
    val word: String = "ysella",
    val state: String = "",
    val stateAt: Long = 0L,
    val ondevice: Boolean = false,
    val heard: List<String> = emptyList()
)

data class SecurityInfo(
    val lock: Boolean = false,
    val secure: Boolean = false
)

data class AudioOutputItem(
    val id: Int,
    val name: String,
    val bt: Boolean
)

data class AudioOutputsInfo(
    val items: List<AudioOutputItem> = listOf(AudioOutputItem(-1, "Speaker", false)),
    val cur: Int = -1
)

fun parseAiConfig(json: String?): AiConfig {
    if (json.isNullOrBlank()) return AiConfig()
    return try {
        val o = JSONObject(json)
        AiConfig(
            engine = o.optString("engine", "local"),
            hasKey = o.optBoolean("hasKey", false),
            hint = o.optString("hint", ""),
            model = o.optString("model", "gemini-3.1-flash-lite").ifEmpty { "gemini-3.1-flash-lite" },
            hasModel = o.optBoolean("hasModel", false),
            hasGroq = o.optBoolean("hasGroq", false),
            qhint = o.optString("qhint", ""),
            qmodel = o.optString("qmodel", "llama-3.3-70b-versatile").ifEmpty { "llama-3.3-70b-versatile" },
            g2 = o.optString("g2", ""),
            q2 = o.optString("q2", ""),
            hasVoiceKey = o.optBoolean("hasVoiceKey", false),
            v = o.optString("v", ""),
            v2 = o.optString("v2", ""),
            failover = o.optBoolean("failover", true)
        )
    } catch (_: Throwable) {
        AiConfig()
    }
}

fun parseUsageInfo(json: String?): UsageInfo {
    if (json.isNullOrBlank()) return UsageInfo()
    return try {
        val o = JSONObject(json)
        UsageInfo(
            tin = o.optInt("tin", 0),
            tout = o.optInt("tout", 0),
            treq = o.optInt("treq", 0),
            vin = o.optInt("vin", 0),
            vout = o.optInt("vout", 0),
            vreq = o.optInt("vreq", 0)
        )
    } catch (_: Throwable) {
        UsageInfo()
    }
}

fun parseDownloadStatus(json: String?): DownloadStatus {
    if (json.isNullOrBlank()) return DownloadStatus()
    return try {
        val o = JSONObject(json)
        DownloadStatus(
            state = o.optString("state", "none"),
            pct = o.optInt("pct", 0),
            got = o.optLong("got", 0L),
            total = o.optLong("total", 0L),
            msg = o.optString("msg", "")
        )
    } catch (_: Throwable) {
        DownloadStatus()
    }
}

fun parseProactiveInfo(json: String?): ProactiveInfo {
    if (json.isNullOrBlank()) return ProactiveInfo()
    return try {
        val o = JSONObject(json)
        ProactiveInfo(
            freq = o.optInt("freq", 0),
            sh = o.optInt("sh", 10),
            eh = o.optInt("eh", 21),
            bank = o.optInt("bank", 0),
            notif = o.optBoolean("notif", true)
        )
    } catch (_: Throwable) {
        ProactiveInfo()
    }
}

fun parseSpeechPrefs(json: String?): SpeechPrefs {
    if (json.isNullOrBlank()) return SpeechPrefs()
    return try {
        val o = JSONObject(json)
        SpeechPrefs(
            lang = o.optString("lang", ""),
            online = o.optBoolean("online", true),
            phone = o.optString("phone", "en-US").ifEmpty { "en-US" }
        )
    } catch (_: Throwable) {
        SpeechPrefs()
    }
}

fun parseWakeStatus(json: String?): WakeStatus {
    if (json.isNullOrBlank()) return WakeStatus()
    return try {
        val o = JSONObject(json)
        val heardArr = o.optJSONArray("heard")
        val heard = ArrayList<String>()
        if (heardArr != null) {
            for (i in 0 until heardArr.length()) {
                val s = heardArr.optString(i, "")
                if (s.isNotEmpty()) heard.add(s)
            }
        }
        WakeStatus(
            supported = o.optBoolean("supported", false),
            mic = o.optBoolean("mic", false),
            overlay = o.optBoolean("overlay", false),
            battery = o.optBoolean("battery", false),
            on = o.optBoolean("on", false),
            word = o.optString("word", "ysella").ifEmpty { "ysella" },
            state = o.optString("state", ""),
            stateAt = o.optLong("stateAt", 0L),
            ondevice = o.optBoolean("ondevice", false),
            heard = heard
        )
    } catch (_: Throwable) {
        WakeStatus()
    }
}

fun parseSecurityInfo(json: String?): SecurityInfo {
    if (json.isNullOrBlank()) return SecurityInfo()
    return try {
        val o = JSONObject(json)
        SecurityInfo(
            lock = o.optBoolean("lock", false),
            secure = o.optBoolean("secure", false)
        )
    } catch (_: Throwable) {
        SecurityInfo()
    }
}

fun parseAudioOutputs(json: String?): AudioOutputsInfo {
    if (json.isNullOrBlank()) return AudioOutputsInfo()
    return try {
        val o = JSONObject(json)
        val arr = o.optJSONArray("items")
        val items = ArrayList<AudioOutputItem>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val it = arr.optJSONObject(i) ?: continue
                items.add(
                    AudioOutputItem(
                        id = it.optInt("id", -1),
                        name = it.optString("name", "Speaker"),
                        bt = it.optBoolean("bt", false)
                    )
                )
            }
        }
        val safeItems = if (items.isEmpty()) listOf(AudioOutputItem(-1, "Speaker", false)) else items
        AudioOutputsInfo(items = safeItems, cur = o.optInt("cur", -1))
    } catch (_: Throwable) {
        AudioOutputsInfo()
    }
}

/**
 * Single-Activity back stack, page scaffold host, pill toast, and confirmation/sheet helper.
 */
class Nav(
    private val context: Context,
    private val pageContainer: FrameLayout,
    private val overlayContainer: FrameLayout = pageContainer,
    private val paletteProvider: () -> ThemeColors = { Palette.current() },
    private val onStackChanged: (hasPages: Boolean) -> Unit = {}
) {
    private data class Entry(
        val title: String,
        val showHeader: Boolean,
        val build: () -> View
    )

    private val stack = ArrayList<Entry>()
    private val cleanups = ArrayList<() -> Unit>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var currentScroll: ScrollView? = null
    private var activeSheet: View? = null
    private var activeToast: View? = null
    private var toastHideTask: Runnable? = null

    val isEmpty: Boolean get() = stack.isEmpty()
    val depth: Int get() = stack.size

    fun push(title: String, build: () -> View) {
        stack.add(Entry(title = title, showHeader = true, build = build))
        renderTop(preserveScroll = false)
        onStackChanged(true)
    }

    /** Push a full-bleed page with no Back header (used by first-run onboarding). */
    fun pushFull(build: () -> View) {
        stack.add(Entry(title = "", showHeader = false, build = build))
        renderTop(preserveScroll = false)
        onStackChanged(true)
    }

    fun pop() {
        if (stack.isEmpty()) return
        runCleanups()
        stack.removeAt(stack.size - 1)
        if (stack.isEmpty()) {
            currentScroll = null
            pageContainer.removeAllViews()
            pageContainer.visibility = View.GONE
            onStackChanged(false)
        } else {
            renderTop(preserveScroll = false)
            onStackChanged(true)
        }
    }

    /** Rebuild the visible top page while preserving its vertical scroll offset. */
    fun refresh() {
        if (stack.isEmpty()) return
        renderTop(preserveScroll = true)
    }

    fun clear() {
        dismissSheet()
        runCleanups()
        stack.clear()
        currentScroll = null
        pageContainer.removeAllViews()
        pageContainer.visibility = View.GONE
        onStackChanged(false)
    }

    /** Handle hardware/gesture back: dismisses an active sheet first, else pops the top page. */
    fun onBack(): Boolean {
        if (activeSheet != null) {
            dismissSheet()
            return true
        }
        if (stack.isNotEmpty()) {
            pop()
            return true
        }
        return false
    }

    /** Register a teardown callback (pollers, listeners) for the currently visible page. */
    fun registerCleanup(cleanup: () -> Unit) {
        cleanups.add(cleanup)
    }

    fun toast(msg: String) {
        if (msg.isEmpty()) return
        mainHandler.post {
            toastHideTask?.let { mainHandler.removeCallbacks(it) }
            activeToast?.let { (it.parent as? ViewGroup)?.removeView(it) }
            val p = paletteProvider()
            val v = buildToastPill(context, p, msg)
            val lp = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply {
                bottomMargin = dp(context, 92)
                leftMargin = dp(context, 24)
                rightMargin = dp(context, 24)
            }
            try {
                overlayContainer.visibility = View.VISIBLE
                overlayContainer.addView(v, lp)
                activeToast = v
                if (!isReducedMotion(context)) {
                    v.alpha = 0f
                    v.translationY = dpF(context, 10f)
                    v.animate().alpha(1f).translationY(0f).setDuration(180L).start()
                }
                val hide = Runnable {
                    val cur = activeToast
                    if (cur === v) {
                        if (!isReducedMotion(context)) {
                            v.animate().alpha(0f).translationY(dpF(context, 10f)).setDuration(180L)
                                .withEndAction {
                                    (v.parent as? ViewGroup)?.removeView(v)
                                    if (activeToast === v) activeToast = null
                                }.start()
                        } else {
                            (v.parent as? ViewGroup)?.removeView(v)
                            activeToast = null
                        }
                    }
                }
                toastHideTask = hide
                mainHandler.postDelayed(hide, 2200L)
            } catch (_: Throwable) {
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun confirm(
        title: String,
        message: String,
        confirmLabel: String = "Confirm",
        cancelLabel: String = "Cancel",
        danger: Boolean = false,
        onConfirm: () -> Unit
    ) {
        showSheet { dismiss ->
            val p = paletteProvider()
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                if (title.isNotEmpty()) {
                    addView(TextView(context).apply {
                        text = title
                        setTextColor(p.ink)
                        setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, sp(18f, p.fs))
                        typeface = android.graphics.Typeface.create(
                            android.graphics.Typeface.SERIF,
                            android.graphics.Typeface.BOLD
                        )
                        setPadding(dp(context, 4), 0, dp(context, 4), dp(context, 6))
                    })
                }
                if (message.isNotEmpty()) {
                    addView(TextView(context).apply {
                        text = message
                        setTextColor(p.mut)
                        setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, sp(14f, p.fs))
                        setLineSpacing(0f, 1.35f)
                        setPadding(dp(context, 4), 0, dp(context, 4), dp(context, 8))
                    })
                }
                val cancelBtn = btn(context, p, cancelLabel, BtnKind.SEC) { dismiss() }
                val okBtn = btn(
                    context,
                    p,
                    confirmLabel,
                    if (danger) BtnKind.DANGER else BtnKind.PRI
                ) {
                    dismiss()
                    onConfirm()
                }
                addView(btns(context, cancelBtn, okBtn))
            }
        }
    }

    fun showSheet(build: (dismiss: () -> Unit) -> View) {
        dismissSheet()
        val p = paletteProvider()
        val root = FrameLayout(context).apply {
            setBackgroundColor(p.scrim)
            isClickable = true
            isFocusable = true
            setOnClickListener { dismissSheet() }
        }
        val sheet = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = flatTopSheet(context, p.sf, Palette.R_SHEET)
            setPadding(dp(context, 16), dp(context, 12), dp(context, 16), dp(context, 16))
            isClickable = true
            val handle = View(context).apply {
                background = flatPill(context, p.off)
            }
            addView(
                handle,
                LinearLayout.LayoutParams(dp(context, 38), dp(context, 4)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    bottomMargin = dp(context, 14)
                }
            )
            addView(build { dismissSheet() })
        }
        val maxW = dp(context, Palette.MAX_PAGE_W)
        val sheetLp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        )
        root.addView(sheet, sheetLp)
        sheet.post {
            if (sheet.width > maxW) {
                sheet.layoutParams = (sheet.layoutParams as FrameLayout.LayoutParams).apply {
                    width = maxW
                }
            }
        }
        overlayContainer.visibility = View.VISIBLE
        overlayContainer.addView(
            root,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        activeSheet = root
        if (!isReducedMotion(context)) {
            root.alpha = 0f
            root.animate().alpha(1f).setDuration(180L).start()
            sheet.translationY = dpF(context, 48f)
            sheet.animate().translationY(0f).setDuration(200L).start()
        }
    }

    fun dismissSheet() {
        val cur = activeSheet ?: return
        activeSheet = null
        (cur.parent as? ViewGroup)?.removeView(cur)
    }

    private fun runCleanups() {
        val copy = ArrayList(cleanups)
        cleanups.clear()
        for (c in copy) {
            try { c() } catch (_: Throwable) {}
        }
    }

    private fun renderTop(preserveScroll: Boolean) {
        val prevY = if (preserveScroll) currentScroll?.scrollY ?: 0 else 0
        runCleanups()
        val entry = stack.lastOrNull() ?: return
        val p = paletteProvider()
        val content = entry.build()
        val hostView: View
        if (entry.showHeader) {
            val scaffold = pageScaffold(context, p, entry.title, onBack = { pop() }, content = content)
            currentScroll = scaffold.scrollView
            hostView = scaffold.root
        } else {
            val scroll = ScrollView(context).apply {
                isFillViewport = true
                isVerticalScrollBarEnabled = false
                setBackgroundColor(p.bg)
                val body = FrameLayout(context).apply {
                    setPadding(
                        dp(context, Palette.PAGE_PAD_H),
                        dp(context, Palette.PAGE_PAD_TOP),
                        dp(context, Palette.PAGE_PAD_H),
                        dp(context, Palette.PAGE_PAD_BOT)
                    )
                    addView(
                        content,
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    )
                }
                addView(
                    body,
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                )
            }
            currentScroll = scroll
            hostView = scroll
        }
        pageContainer.removeAllViews()
        pageContainer.visibility = View.VISIBLE
        pageContainer.addView(
            hostView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        if (!preserveScroll && !isReducedMotion(context)) {
            hostView.alpha = 0f
            hostView.animate().alpha(1f).setDuration(160L).start()
        }
        if (preserveScroll && prevY > 0) {
            currentScroll?.post { currentScroll?.scrollTo(0, prevY) }
        }
    }
}
