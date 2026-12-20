package app.ysella.chat

import android.animation.ValueAnimator
import java.util.Locale
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import kotlin.math.abs

private const val VOICE_SHEET_PREVIEW_LINE = "Hey, it is me. How does this voice sound?"

private val MODEL_WORD_CAP_RE = Regex("\\b[a-z]")
private val MODEL_SEP_RE = Regex("[-_]+")

private val SHEET_LENS: List<Pair<String, String>> = listOf(
    "short" to "Short",
    "normal" to "Normal",
    "long" to "Long"
)

private val SHEET_PACES: List<Pair<Double, String>> = listOf(
    0.8 to "Slow",
    1.0 to "Normal",
    1.25 to "Fast"
)

private data class VoiceCarouselItem(
    val kind: String,
    val id: String,
    val name: String,
    val sub: String
)

private data class DropdownEntry<T>(
    val value: T,
    val label: String,
    val icon: LineIconKind? = null
)

/**
 * Native voice assistant sheet view matching #assist, #as-pop, #as-menu, and startAssist() in index.html.
 * Delegates all state transitions, timers, stop-words, quiet rounds, and watchdogs to [controller].
 */
class VoiceSheetView(
    context: Context,
    private val store: Store,
    private val host: Host,
    private val onSendVoiceText: (text: String, alts: List<String>) -> Unit,
    private val onCloseSheet: () -> Unit = { try { host.closeAssist() } catch (_: Throwable) {} },
    private val onOpenApp: () -> Unit = { try { host.openApp() } catch (_: Throwable) {} },
    private val backgroundSlotView: View? = null
) : FrameLayout(context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val sheetEase = PathInterpolator(0.2f, 0.8f, 0.2f, 1f)
    private var p: ThemeColors = Palette.resolve(context, store.state)
    private var aiCfg: AiConfig = AiConfig()
    private var localTtsStatus: String = "none"
    private var audioOutInfo: AudioOutputsInfo = AudioOutputsInfo()
    private var hasBackgroundActive: Boolean = false

    private lateinit var sheetFrame: FrameLayout
    private lateinit var sheetCol: LinearLayout
    private lateinit var handleView: View
    private lateinit var expandBtn: FrameLayout
    private lateinit var expandIcon: LineIconView
    private lateinit var outBtn: LinearLayout
    private lateinit var outIcon: LineIconView
    private lateinit var outChev: LineIconView
    private lateinit var settingsBtn: FrameLayout
    private lateinit var settingsIcon: LineIconView
    private lateinit var headingView: TextView
    private lateinit var statusScroll: ScrollView
    private lateinit var statusTextView: TextView
    private lateinit var micView: AssistMicButton
    private lateinit var brainChip: LinearLayout
    private lateinit var brainChipText: TextView
    private lateinit var brainChipIcon: LineIconView
    private lateinit var muteBtn: FrameLayout
    private lateinit var muteIcon: LineIconView
    private lateinit var closeBtn: FrameLayout
    private lateinit var closeIcon: LineIconView

    private lateinit var popupLayer: FrameLayout
    private lateinit var popupScrim: View
    private lateinit var popupSheet: LinearLayout
    private lateinit var popupTitle: TextView
    private lateinit var popupCloseBtn: FrameLayout
    private lateinit var popupCloseIcon: LineIconView
    private lateinit var popupBody: LinearLayout

    private lateinit var menuScrim: View
    private lateinit var menuCard: ScrollView
    private lateinit var menuList: LinearLayout

    private var watchdogTask: Runnable? = null
    private val scheduledTicks = ArrayList<Runnable>()
    private var unsubStore: (() -> Unit)? = null

    lateinit var controller: VoiceController
        private set

    init {
        setBackgroundColor(Color.TRANSPARENT)
        isClickable = true
        setOnClickListener { closeSheet() }
        contentDescription = "Ysella voice"

        refreshHostConfigs()
        controller = VoiceController(
            host = object : VoiceHost {
                override fun listen() {
                    try { host.listen() } catch (_: Throwable) {}
                }

                override fun stopListen() {
                    try { host.stopListen() } catch (_: Throwable) {}
                }

                override fun finishListen() {
                    try { host.finishListen() } catch (_: Throwable) {}
                }

                override fun stopSpeak() {
                    try { host.stopSpeak() } catch (_: Throwable) {}
                }

                override fun speakNatural(text: String, direction: String, voiceName: String) {
                    try { host.speakNatural(text, direction, voiceName) } catch (_: Throwable) {}
                }

                override fun speakLocal(prosodyJson: String, rate: Float) {
                    try { host.speakLocal(prosodyJson, rate) } catch (_: Throwable) {}
                }

                override fun speakPhone(prosodyJson: String): Boolean = try {
                    host.speakSeq(prosodyJson)
                    true
                } catch (_: Throwable) {
                    false
                }

                override fun send(text: String, alts: List<String>) {
                    onSendVoiceText(text, alts)
                }

                override fun close() {
                    onCloseSheet()
                }

                override fun onVpauseUpdated(vpauseMs: Long) {
                    store.update { it.copy(vpause = vpauseMs) }
                }

                override fun onStateChanged(state: VoiceUiState) {
                    mainHandler.post { renderControllerState(state) }
                }

                override fun scheduleTick(delayMs: Long) {
                    val r = object : Runnable {
                        override fun run() {
                            scheduledTicks.remove(this)
                            controller.onTick(System.currentTimeMillis())
                        }
                    }
                    scheduledTicks.add(r)
                    mainHandler.postDelayed(r, delayMs.coerceAtLeast(0L))
                }
            },
            config = buildVoiceConfig()
        )

        buildHierarchy()
        applyTheme()
        refreshAudioOutputs()
        refreshBrainChip()
        try { host.setPtt(store.state.ptt == true) } catch (_: Throwable) {}
        try { host.setRate(store.state.rate.toFloat()) } catch (_: Throwable) {}
        renderControllerState(controller.state)

        if (!isReducedMotion(context)) {
            sheetFrame.post {
                sheetFrame.translationY = sheetFrame.height.toFloat().coerceAtLeast(dpF(context, 320f))
                sheetFrame.animate()
                    .translationY(0f)
                    .setDuration(350L)
                    .setInterpolator(sheetEase)
                    .start()
            }
        }
    }

    /** Call when the sheet becomes visible to kick off the 450ms auto-start and 1.5s watchdog. */
    fun startSession() {
        syncConfig()
        controller.startAssist(System.currentTimeMillis())
        startWatchdog()
    }

    /** Stops voice, timers, and closes the assistant sheet. */
    fun closeSheet() {
        stopWatchdog()
        controller.endVoice(System.currentTimeMillis())
    }

    /** Handles hardware Back press: closes dropdown, then popup, else closes the voice sheet. */
    fun onBack(): Boolean {
        if (menuCard.visibility == VISIBLE) {
            closeDropdown()
            return true
        }
        if (popupLayer.visibility == VISIBLE) {
            closePopup()
            return true
        }
        closeSheet()
        return true
    }

    /** Forwarded from host Activity when Bluetooth permission request returns (window.onBtPerm). */
    fun onBluetoothPermissionResult() {
        refreshAudioOutputs()
        openSoundOutputMenu()
    }

    /** Forwarded from host Activity when microphone permission is granted. */
    fun onMicPermissionGranted() {
        syncConfig()
        controller.onMicPermissionGranted(System.currentTimeMillis())
    }

    fun onListenState(state: String) {
        controller.onListenState(state, System.currentTimeMillis())
    }

    fun onSpeech(text: String, isFinal: Boolean, alts: List<String> = emptyList()) {
        controller.onSpeech(text, isFinal, alts, System.currentTimeMillis())
    }

    fun onSpeechError(code: String) {
        controller.onSpeechError(code, System.currentTimeMillis())
    }

    fun onSpeakDone() {
        controller.onSpeakDone(System.currentTimeMillis())
    }

    fun onReplyReady(text: String) {
        syncConfig()
        controller.onReplyReady(text, System.currentTimeMillis())
    }

    fun onReplyError(message: String) {
        controller.onReplyError(message, System.currentTimeMillis())
    }

    fun onLookingUp() {
        controller.onLookingUp()
    }

    fun onNaturalFail(message: String) {
        controller.onNaturalFail(message, System.currentTimeMillis())
    }

    fun onLocalFail(message: String) {
        controller.onLocalFail(message, System.currentTimeMillis())
    }

    fun onLocalTtsStatus(status: String) {
        localTtsStatus = status
        syncConfig()
    }

    fun setBackgroundActive(active: Boolean) {
        if (hasBackgroundActive == active) return
        hasBackgroundActive = active
        applyTheme()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        unsubStore?.invoke()
        unsubStore = store.addListener {
            mainHandler.post {
                p = Palette.resolve(context, store.state)
                syncConfig()
                applyTheme()
                refreshBrainChip()
            }
        }
        startWatchdog()
    }

    override fun onDetachedFromWindow() {
        unsubStore?.invoke()
        unsubStore = null
        stopWatchdog()
        controller.onHidden(System.currentTimeMillis())
        super.onDetachedFromWindow()
    }

    private fun startWatchdog() {
        if (watchdogTask != null) return
        val r = object : Runnable {
            override fun run() {
                controller.onTick(System.currentTimeMillis())
                mainHandler.postDelayed(this, VoiceController.WATCHDOG_INTERVAL_MS)
            }
        }
        watchdogTask = r
        mainHandler.postDelayed(r, VoiceController.WATCHDOG_INTERVAL_MS)
    }

    private fun stopWatchdog() {
        watchdogTask?.let { mainHandler.removeCallbacks(it) }
        watchdogTask = null
        for (r in ArrayList(scheduledTicks)) {
            mainHandler.removeCallbacks(r)
        }
        scheduledTicks.clear()
    }

    private fun refreshHostConfigs() {
        aiCfg = parseAiConfig(try { host.getAi() } catch (_: Throwable) { null })
        localTtsStatus = try { host.localStatus().ifEmpty { "none" } } catch (_: Throwable) { "none" }
    }

    private fun syncConfig() {
        refreshHostConfigs()
        controller.updateConfig(buildVoiceConfig())
    }

    private fun buildVoiceConfig(): VoiceConfig {
        val s = store.state
        val capHit = if (aiCfg.cloudOn && s.cap > 0) {
            val u = parseUsageInfo(try { host.getUsage() } catch (_: Throwable) { null })
            u.totalTokens >= s.cap.toLong()
        } else {
            false
        }
        return VoiceConfig(
            assist = true,
            hasVoice = host.hasVoiceSupport(),
            speakReplies = s.speak,
            voiceEngine = s.voiceEngine,
            hasVoiceKey = aiCfg.hasVoiceKey,
            localTtsStatus = localTtsStatus,
            nvoice = s.nvoice.ifEmpty { "Leda" },
            rate = s.rate,
            vpause = s.vpause,
            capHit = capHit,
            ptt = s.ptt == true,
            style = curStyle(effectiveStyleKeys(s), s.custom)
        )
    }

    private fun buildHierarchy() {
        val screenH = resources.displayMetrics.heightPixels

        sheetFrame = FrameLayout(context).apply {
            minimumHeight = (screenH * 0.58f).toInt()
            isClickable = true
            val rad = dpF(context, Palette.R_ASSIST.toFloat())
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) {
                    o.setRoundRect(0, 0, v.width, v.height + rad.toInt(), rad)
                }
            }
            clipToOutline = true
        }

        if (backgroundSlotView != null) {
            (backgroundSlotView.parent as? ViewGroup)?.removeView(backgroundSlotView)
            sheetFrame.addView(
                backgroundSlotView,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            )
        }

        sheetCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(context, 20), dp(context, 10), dp(context, 20), dp(context, 20))
        }

        // Top handle + expand button (.as-top)
        val topBar = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(context, Palette.MIN_TOUCH)
            )
        }
        handleView = View(context)
        topBar.addView(
            handleView,
            LayoutParams(dp(context, 48), dp(context, 5), Gravity.CENTER)
        )
        expandIcon = LineIconView(context, LineIconKind.EXPAND, tint = p.mut, strokeWidth24 = 1.8f)
        expandBtn = FrameLayout(context).apply {
            contentDescription = "Open Ysella"
            isClickable = true
            isFocusable = true
            addView(expandIcon, LayoutParams(dp(context, 24), dp(context, 24), Gravity.CENTER))
            setOnClickListener {
                stopWatchdog()
                controller.stopVoice(null, System.currentTimeMillis())
                onOpenApp()
            }
        }
        topBar.addView(
            expandBtn,
            LayoutParams(dp(context, Palette.MIN_TOUCH), dp(context, Palette.MIN_TOUCH), Gravity.END or Gravity.CENTER_VERTICAL)
        )
        sheetCol.addView(topBar)

        // Tools row (.as-tools): sound output pill + voice settings button
        val toolsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(context, 2)
            }
        }
        outIcon = LineIconView(context, LineIconKind.SPEAKER, tint = p.ink, strokeWidth24 = 1.8f)
        outChev = LineIconView(context, LineIconKind.CHEVRON_DOWN, tint = p.ink, strokeWidth24 = 1.8f)
        outBtn = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            contentDescription = "Sound output"
            isClickable = true
            isFocusable = true
            setPadding(dp(context, 16), 0, dp(context, 16), 0)
            addView(outIcon, LinearLayout.LayoutParams(dp(context, 22), dp(context, 22)))
            addView(
                outChev,
                LinearLayout.LayoutParams(dp(context, 22), dp(context, 22)).apply {
                    leftMargin = dp(context, 6)
                }
            )
            setOnClickListener { onSoundOutputClick() }
        }
        toolsRow.addView(outBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(context, 48)))

        settingsIcon = LineIconView(context, LineIconKind.GEAR, tint = p.ink, strokeWidth24 = 1.8f)
        settingsBtn = FrameLayout(context).apply {
            contentDescription = "Voice settings"
            isClickable = true
            isFocusable = true
            addView(settingsIcon, LayoutParams(dp(context, 22), dp(context, 22), Gravity.CENTER))
            setOnClickListener { openVoiceSettingsPopup() }
        }
        toolsRow.addView(
            settingsBtn,
            LinearLayout.LayoutParams(dp(context, 48), dp(context, 48)).apply {
                leftMargin = dp(context, 10)
            }
        )
        sheetCol.addView(toolsRow)

        // Main content (.as-main): logo, "Let’s talk, Name", live status/reply text
        val mainArea = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            ).apply {
                topMargin = dp(context, 8)
            }
        }
        val logoSize = dp(context, 64)
        val logoView = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            val bmp = loadLogoBitmap(context)
            if (bmp != null) setImageBitmap(bmp) else background = flatOval(context, p.ac)
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) { o.setOval(0, 0, v.width, v.height) }
            }
            clipToOutline = true
        }
        mainArea.addView(logoView, LinearLayout.LayoutParams(logoSize, logoSize))

        headingView = TextView(context).apply {
            gravity = Gravity.CENTER
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            setLineSpacing(0f, 1.2f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(context, 14)
            }
        }
        mainArea.addView(headingView)

        statusTextView = TextView(context).apply {
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.35f)
            minLines = 1
        }
        statusScroll = object : ScrollView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val maxH = (resources.displayMetrics.heightPixels * 0.26f).toInt().coerceAtLeast(dp(context, 120))
                val constrained = MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST)
                super.onMeasure(widthMeasureSpec, constrained)
            }
        }.apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(context, 14)
            }
            addView(
                statusTextView,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            )
        }
        mainArea.addView(statusScroll)
        sheetCol.addView(mainArea)

        // Mic button (.as-mic, 88dp circle with pulse ring room)
        micView = AssistMicButton(context, p).apply {
            contentDescription = "Microphone"
            isClickable = true
            isFocusable = true
            setOnClickListener {
                if (store.state.ptt == true) return@setOnClickListener
                controller.onAssistMicTap(System.currentTimeMillis())
            }
            setOnTouchListener { v, ev ->
                if (store.state.ptt != true) return@setOnTouchListener false
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                        controller.onPttDown(System.currentTimeMillis())
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                        controller.onPttUp()
                        true
                    }
                    else -> true
                }
            }
        }
        sheetCol.addView(
            micView,
            LinearLayout.LayoutParams(dp(context, 112), dp(context, 112)).apply {
                topMargin = dp(context, 2)
                bottomMargin = dp(context, 10)
            }
        )

        // Bottom bar (.as-bar): brain chip, mute toggle, close button
        val bottomBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        brainChipText = TextView(context).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        brainChipIcon = LineIconView(context, LineIconKind.CHEVRON_UP_DOWN, tint = p.mut, strokeWidth24 = 1.8f)
        brainChip = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            contentDescription = "Choose model"
            isClickable = true
            isFocusable = true
            setPadding(dp(context, 22), 0, dp(context, 22), 0)
            addView(
                brainChipText,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            addView(
                brainChipIcon,
                LinearLayout.LayoutParams(dp(context, 18), dp(context, 18)).apply {
                    leftMargin = dp(context, 10)
                }
            )
            setOnClickListener { openModelChooserPopup() }
        }
        val maxChipW = (resources.displayMetrics.widthPixels * 0.55f).toInt()
        val chipWrap = FrameLayout(context).apply {
            addView(
                brainChip,
                LayoutParams(LayoutParams.WRAP_CONTENT, dp(context, 56), Gravity.START or Gravity.CENTER_VERTICAL)
            )
            brainChip.post {
                if (brainChip.width > maxChipW) {
                    brainChip.layoutParams = (brainChip.layoutParams as LayoutParams).apply { width = maxChipW }
                }
            }
        }
        bottomBar.addView(chipWrap, LinearLayout.LayoutParams(0, dp(context, 56), 1f))

        muteIcon = LineIconView(context, LineIconKind.SPEAKER, tint = p.ink, strokeWidth24 = 1.8f)
        muteBtn = FrameLayout(context).apply {
            contentDescription = "Spoken replies"
            isClickable = true
            isFocusable = true
            addView(muteIcon, LayoutParams(dp(context, 24), dp(context, 24), Gravity.CENTER))
            setOnClickListener { controller.toggleMute() }
        }
        bottomBar.addView(
            muteBtn,
            LinearLayout.LayoutParams(dp(context, 56), dp(context, 56)).apply {
                leftMargin = dp(context, 12)
            }
        )

        closeIcon = LineIconView(context, LineIconKind.CLOSE, tint = p.bg, strokeWidth24 = 1.8f)
        closeBtn = FrameLayout(context).apply {
            contentDescription = "Close"
            isClickable = true
            isFocusable = true
            addView(closeIcon, LayoutParams(dp(context, 24), dp(context, 24), Gravity.CENTER))
            setOnClickListener { closeSheet() }
        }
        bottomBar.addView(
            closeBtn,
            LinearLayout.LayoutParams(dp(context, 56), dp(context, 56)).apply {
                leftMargin = dp(context, 12)
            }
        )
        sheetCol.addView(bottomBar)

        sheetFrame.addView(
            sheetCol,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        )
        addView(
            sheetFrame,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
        )

        // Popup overlay (#as-pop)
        popupLayer = FrameLayout(context).apply {
            visibility = GONE
        }
        popupScrim = View(context).apply {
            isClickable = true
            setOnClickListener { closePopup() }
        }
        popupLayer.addView(popupScrim, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        popupSheet = object : LinearLayout(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val maxH = (resources.displayMetrics.heightPixels * 0.88f).toInt()
                val hSpec = MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST)
                super.onMeasure(widthMeasureSpec, hSpec)
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            setPadding(dp(context, 16), 0, dp(context, 16), dp(context, 16))
        }
        val popHead = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(context, 64))
        }
        popupCloseIcon = LineIconView(context, LineIconKind.CLOSE, tint = p.ink, strokeWidth24 = 1.8f)
        popupCloseBtn = FrameLayout(context).apply {
            contentDescription = "Close"
            isClickable = true
            isFocusable = true
            addView(popupCloseIcon, LayoutParams(dp(context, 26), dp(context, 26), Gravity.CENTER))
            setOnClickListener { closePopup() }
        }
        popHead.addView(
            popupCloseBtn,
            LayoutParams(dp(context, Palette.MIN_TOUCH), dp(context, Palette.MIN_TOUCH), Gravity.START or Gravity.CENTER_VERTICAL)
        )
        popupTitle = TextView(context).apply {
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
        popHead.addView(popupTitle, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        popupSheet.addView(popHead)

        popupBody = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(context, 8))
        }
        val popScroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            addView(popupBody, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        popupSheet.addView(popScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        popupLayer.addView(popupSheet, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        addView(popupLayer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        // Dropdown menu overlay (#as-mscrim & #as-menu)
        menuScrim = View(context).apply {
            visibility = GONE
            setBackgroundColor(Color.TRANSPARENT)
            isClickable = true
            setOnClickListener { closeDropdown() }
        }
        addView(menuScrim, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        menuList = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 6), dp(context, 6), dp(context, 6), dp(context, 6))
        }
        menuCard = object : ScrollView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val maxH = (resources.displayMetrics.heightPixels * 0.56f).toInt()
                val maxW = minOf((resources.displayMetrics.widthPixels * 0.86f).toInt(), dp(context, 320))
                val wSpec = MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST)
                val hSpec = MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST)
                super.onMeasure(wSpec, hSpec)
            }
        }.apply {
            visibility = GONE
            isVerticalScrollBarEnabled = false
            minimumWidth = dp(context, 200)
            addView(menuList, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        addView(menuCard, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    }

    private fun applyTheme() {
        val s = store.state
        p = Palette.resolve(context, s)
        val surfacePill = if (hasBackgroundActive) Palette.withAlpha(p.sf2, 0.78f) else p.sf2

        sheetFrame.background = flatTopSheet(context, p.bg, Palette.R_ASSIST)
        handleView.background = flatPill(context, p.off)
        expandIcon.tint = p.mut
        outBtn.background = flatPill(context, surfacePill)
        outIcon.tint = p.ink
        outChev.tint = p.ink
        settingsBtn.background = flatOval(context, surfacePill)
        settingsIcon.tint = p.ink

        headingView.text = "Let’s talk${if (s.name.isNotEmpty()) ", ${s.name}" else ""}"
        headingView.setTextColor(p.ink)
        headingView.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(28f, p.fs))

        statusTextView.setTextColor(p.mut)
        statusTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(16f, p.fs))

        micView.updateTheme(p, surfacePill)

        brainChip.background = flatPill(context, surfacePill)
        brainChipText.setTextColor(p.ink)
        brainChipText.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(16f, p.fs))
        brainChipIcon.tint = p.mut

        muteBtn.background = flatOval(context, surfacePill)
        muteIcon.tint = p.ink

        closeBtn.background = flatOval(context, p.ink)
        closeIcon.tint = p.bg

        popupScrim.setBackgroundColor(p.popScrim)
        popupSheet.background = flatTopSheet(context, p.bg, Palette.R_ASSIST)
        popupCloseIcon.tint = p.ink
        popupTitle.setTextColor(p.ink)
        popupTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(18f, p.fs))

        menuCard.background = flatRect(context, p.sf, 20, p.ln)
    }

    private fun renderControllerState(st: VoiceUiState) {
        statusTextView.text = st.displayText
        micView.setVisualState(active = st.voiceOn, holding = st.pttHolding)
        muteIcon.kind = if (st.muted) LineIconKind.SPEAKER_OFF else LineIconKind.SPEAKER
        muteIcon.invalidate()
    }

    // ----- Sound output menu -----

    private fun refreshAudioOutputs() {
        audioOutInfo = parseAudioOutputs(try { host.audioOutputs() } catch (_: Throwable) { null })
        val cur = audioOutInfo.items.firstOrNull { it.id == audioOutInfo.cur } ?: audioOutInfo.items.first()
        outIcon.kind = if (cur.bt) LineIconKind.BLUETOOTH else LineIconKind.SPEAKER
        outIcon.invalidate()
    }

    private fun onSoundOutputClick() {
        val btAsked = store.state.btAsked == true
        val hasPerm = try { host.hasBluetoothPerm() } catch (_: Throwable) { true }
        if (!btAsked && !hasPerm) {
            store.update { it.copy(btAsked = true) }
            try { host.askBluetooth() } catch (_: Throwable) {}
            return
        }
        openSoundOutputMenu()
    }

    private fun openSoundOutputMenu() {
        refreshAudioOutputs()
        val entries = audioOutInfo.items.map { item ->
            DropdownEntry(
                value = item.id,
                label = item.name,
                icon = if (item.bt) LineIconKind.BLUETOOTH else LineIconKind.SPEAKER
            )
        }
        showDropdown(outBtn, entries, audioOutInfo.cur) { picked ->
            val ok = try { host.setAudioOutput(picked.value) } catch (_: Throwable) { false }
            refreshAudioOutputs()
            if (!ok) {
                controller.showNote("Could not switch the sound output.")
            }
        }
    }

    // ----- Brain chip & model chooser popup -----

    private fun prettyModelName(model: String): String =
        model.substringAfterLast('/')
            .replace(MODEL_SEP_RE, " ")
            .replace(MODEL_WORD_CAP_RE) { it.value.uppercase(Locale.ROOT) }

    private fun brainName(): String = when {
        aiCfg.geminiOn -> prettyModelName(aiCfg.model)
        aiCfg.groqOn -> prettyModelName(aiCfg.qmodel)
        aiCfg.engine == "local" && aiCfg.hasModel -> "Built-in model"
        else -> "No brain set"
    }

    private fun refreshBrainChip() {
        refreshHostConfigs()
        brainChipText.text = brainName()
    }

    private fun openModelChooserPopup() {
        openPopup("Select model") { body ->
            refreshHostConfigs()
            fun finishPick() {
                refreshHostConfigs()
                refreshBrainChip()
                syncConfig()
                closePopup()
            }
            var any = false
            if (aiCfg.hasModel) {
                any = true
                body.addView(
                    popupPickRow(
                        title = "Built-in model",
                        sub = "Runs on your phone. Private and offline.",
                        selected = aiCfg.engine == "local"
                    ) {
                        try { host.useLocal() } catch (_: Throwable) {}
                        finishPick()
                    }
                )
            }
            if (aiCfg.hasKey) {
                val gl = if (aiCfg.model in GMODELS) GMODELS else listOf(aiCfg.model) + GMODELS
                for (m in gl) {
                    any = true
                    body.addView(
                        popupPickRow(
                            title = prettyModelName(m),
                            sub = "Gemini",
                            selected = aiCfg.geminiOn && aiCfg.model == m
                        ) {
                            try { host.useGemini("", m) } catch (_: Throwable) {}
                            finishPick()
                        }
                    )
                }
            }
            if (aiCfg.hasGroq) {
                val ql = if (aiCfg.qmodel in QMODELS) QMODELS else listOf(aiCfg.qmodel) + QMODELS
                for (m in ql) {
                    any = true
                    body.addView(
                        popupPickRow(
                            title = prettyModelName(m),
                            sub = "Groq",
                            selected = aiCfg.groqOn && aiCfg.qmodel == m
                        ) {
                            try { host.useGroq("", m) } catch (_: Throwable) {}
                            finishPick()
                        }
                    )
                }
            }
            if (!any) {
                body.addView(
                    popupNote("No brain is set up yet. Add a Gemini or Groq key, or download the built-in model, in Settings > Brain.")
                )
                body.addView(
                    btn(context, p, "Open Ysella", BtnKind.SEC, block = true) {
                        closePopup()
                        stopWatchdog()
                        controller.stopVoice(null, System.currentTimeMillis())
                        onOpenApp()
                    }
                )
            }
            body.addView(popupSectionTitle("Response length"))
            val curLen = store.state.len.ifEmpty { "normal" }
            val curLabel = (SHEET_LENS.firstOrNull { it.first == curLen } ?: SHEET_LENS[1]).second
            lateinit var lenValueTv: TextView
            val kv = popupKvRow("Length", curLabel) { anchor, valueTv ->
                lenValueTv = valueTv
                showDropdown(
                    anchor,
                    SHEET_LENS.map { DropdownEntry(it.first, it.second) },
                    store.state.len.ifEmpty { "normal" }
                ) { picked ->
                    store.update { it.copy(len = picked.value) }
                    lenValueTv.text = picked.label
                }
            }
            body.addView(kv)
        }
    }

    // ----- Voice settings popup (carousel, language, pace, mode) -----

    private fun paceOf(rate: Double): Double = when {
        abs(rate - 0.8) < 0.01 -> 0.8
        abs(rate - 1.25) < 0.01 -> 1.25
        else -> 1.0
    }

    private fun buildVoiceItems(): List<VoiceCarouselItem> {
        val out = ArrayList<VoiceCarouselItem>()
        if (aiCfg.hasVoiceKey) {
            for ((name, desc) in NATURAL_VOICES) {
                out.add(VoiceCarouselItem("natural", name, name, desc))
            }
        }
        if (localTtsStatus == "ready") {
            out.add(VoiceCarouselItem("local", "local", "My voice", "Offline"))
        }
        val raw = try { host.voices() } catch (_: Throwable) { "[]" }
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val name = o.optString("name", "")
                if (name.isEmpty()) continue
                val q = o.optInt("q", 0)
                val net = o.optBoolean("net", false)
                val sub = when {
                    q >= 500 -> "Best quality"
                    q >= 400 -> "High quality"
                    net -> "Online"
                    else -> "Offline"
                }
                out.add(VoiceCarouselItem("phone", name, "Phone ${i + 1}", sub))
            }
        } catch (_: Throwable) {}
        return out
    }

    private fun applyVoiceChoice(item: VoiceCarouselItem, preview: Boolean) {
        when (item.kind) {
            "natural" -> store.update { it.copy(voiceEngine = "natural", nvoice = item.id) }
            "local" -> store.update { it.copy(voiceEngine = "local") }
            else -> {
                store.update { it.copy(voiceEngine = "phone", pvoice = item.id) }
                try { host.setVoice(item.id) } catch (_: Throwable) {}
            }
        }
        syncConfig()
        if (!preview) return
        val s = store.state
        val style = curStyle(effectiveStyleKeys(s), s.custom)
        try {
            host.stopSpeak()
            when (item.kind) {
                "natural" -> host.speakNatural(VOICE_SHEET_PREVIEW_LINE, style.vd, item.id)
                "local" -> host.speakLocal(prosodyToJson(prosody(VOICE_SHEET_PREVIEW_LINE, style)), s.rate.toFloat())
                else -> host.speakSeq(prosodyToJson(prosody(VOICE_SHEET_PREVIEW_LINE, style)))
            }
        } catch (_: Throwable) {}
    }

    private fun openVoiceSettingsPopup() {
        openPopup("Voice settings") { body ->
            refreshHostConfigs()
            val s = store.state
            val items = buildVoiceItems()

            if (items.isNotEmpty()) {
                val kind = resolveVoiceKind(s, aiCfg, localTtsStatus)
                val curId = when (kind) {
                    "natural" -> s.nvoice.ifEmpty { "Leda" }
                    "local" -> "local"
                    else -> s.pvoice.ifEmpty { items.firstOrNull { it.kind == "phone" }?.id.orEmpty() }
                }
                var selectedIdx = items.indexOfFirst { it.kind == kind && it.id == curId }.coerceAtLeast(0)

                val cardW = dp(context, 230)
                val cardGap = dp(context, 14)
                val sidePad = ((resources.displayMetrics.widthPixels - cardW) / 2).coerceAtLeast(dp(context, 16))

                val carRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(sidePad, dp(context, 6), sidePad, dp(context, 10))
                }
                val carScroll = HorizontalScrollView(context).apply {
                    isHorizontalScrollBarEnabled = false
                    clipToPadding = false
                    addView(carRow, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
                }

                val dotsRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    minimumHeight = dp(context, 16)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply {
                        topMargin = dp(context, 6)
                        bottomMargin = dp(context, 16)
                    }
                }

                fun updateDots(activeIdx: Int) {
                    dotsRow.removeAllViews()
                    if (items.size > 8) {
                        dotsRow.addView(TextView(context).apply {
                            text = "${activeIdx + 1} / ${items.size}"
                            setTextColor(p.mut)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(14f, p.fs))
                        })
                        return
                    }
                    items.indices.forEach { j ->
                        val dot = View(context).apply {
                            background = flatOval(context, if (j == activeIdx) p.ink else p.off)
                        }
                        dotsRow.addView(
                            dot,
                            LinearLayout.LayoutParams(dp(context, 9), dp(context, 9)).apply {
                                if (j > 0) leftMargin = dp(context, 12)
                            }
                        )
                    }
                }

                val cardViews = ArrayList<LinearLayout>(items.size)
                fun paintCards() {
                    cardViews.forEachIndexed { j, cv ->
                        val on = j == selectedIdx
                        cv.background = flatRect(
                            context,
                            p.sf2,
                            36,
                            stroke = if (on) p.ac else p.ln,
                            strokeDp = if (on) 2f else 1f
                        )
                    }
                }

                fun scrollCardToCenter(i: Int, smooth: Boolean) {
                    val card = cardViews.getOrNull(i) ?: return
                    val targetX = (card.left + card.width / 2 - carScroll.width / 2).coerceAtLeast(0)
                    if (smooth && !isReducedMotion(context)) {
                        carScroll.smoothScrollTo(targetX, 0)
                    } else {
                        carScroll.scrollTo(targetX, 0)
                    }
                }

                items.forEachIndexed { idx, item ->
                    val card = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER
                        isClickable = true
                        isFocusable = true
                        addView(TextView(context).apply {
                            text = item.name
                            setTextColor(p.ink)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(26f, p.fs))
                            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
                        })
                        addView(TextView(context).apply {
                            text = item.sub
                            setTextColor(p.mut)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(14f, p.fs))
                            setPadding(0, dp(context, 6), 0, 0)
                        })
                        setOnClickListener {
                            selectedIdx = idx
                            paintCards()
                            scrollCardToCenter(idx, smooth = true)
                            updateDots(idx)
                            applyVoiceChoice(item, preview = true)
                        }
                    }
                    cardViews.add(card)
                    carRow.addView(
                        card,
                        LinearLayout.LayoutParams(cardW, cardW).apply {
                            if (idx > 0) leftMargin = cardGap
                        }
                    )
                }
                paintCards()
                updateDots(selectedIdx)

                carScroll.setOnScrollChangeListener { _, scrollX, _, _, _ ->
                    val center = scrollX + carScroll.width / 2
                    var best = 0
                    var bestDist = Int.MAX_VALUE
                    cardViews.forEachIndexed { i, cv ->
                        val dist = abs((cv.left + cv.width / 2) - center)
                        if (dist < bestDist) {
                            bestDist = dist
                            best = i
                        }
                    }
                    updateDots(best)
                }

                body.addView(carScroll)
                body.addView(dotsRow)
                mainHandler.postDelayed({ scrollCardToCenter(selectedIdx, smooth = false) }, 40L)
            } else {
                body.addView(
                    popupNote("No voices found. Install one in your phone’s text-to-speech settings.")
                )
            }

            // Language row
            var sp = parseSpeechPrefs(try { host.speechPrefs() } catch (_: Throwable) { null })
            val langs = speechLangs(sp.phone)
            val initLangLabel = (langs.firstOrNull { it.first == sp.lang } ?: langs[0]).second
            body.addView(
                popupKvRow("Language", initLangLabel) { anchor, valueTv ->
                    showDropdown(
                        anchor,
                        langs.map { DropdownEntry(it.first, it.second) },
                        sp.lang
                    ) { picked ->
                        try { host.setSpeechLang(picked.value) } catch (_: Throwable) {}
                        sp = sp.copy(lang = picked.value)
                        valueTv.text = picked.label
                    }
                }
            )

            // Pace row
            val curPace = paceOf(store.state.rate)
            val initPaceLabel = (SHEET_PACES.firstOrNull { it.first == curPace } ?: SHEET_PACES[1]).second
            body.addView(
                popupKvRow("Pace", initPaceLabel) { anchor, valueTv ->
                    showDropdown(
                        anchor,
                        SHEET_PACES.map { DropdownEntry(it.first, it.second) },
                        paceOf(store.state.rate)
                    ) { picked ->
                        store.update { it.copy(rate = picked.value) }
                        try { host.setRate(picked.value.toFloat()) } catch (_: Throwable) {}
                        syncConfig()
                        valueTv.text = picked.label
                    }
                }
            )

            // Mode section: Hands free / Push to talk
            body.addView(popupSectionTitle("Mode"))
            lateinit var handsFreeRow: LinearLayout
            lateinit var pttRow: LinearLayout
            fun applyMode(pttOn: Boolean) {
                store.update { it.copy(ptt = pttOn) }
                try { host.setPtt(pttOn) } catch (_: Throwable) {}
                syncConfig()
                stylePickRow(handsFreeRow, selected = !pttOn)
                stylePickRow(pttRow, selected = pttOn)
            }
            handsFreeRow = popupPickRow(
                title = "Hands free",
                sub = "Best for quiet environments",
                selected = store.state.ptt != true
            ) { applyMode(false) }
            pttRow = popupPickRow(
                title = "Push to talk",
                sub = "Hold to speak, release to send",
                selected = store.state.ptt == true
            ) { applyMode(true) }
            body.addView(handsFreeRow)
            body.addView(pttRow)
        }
    }

    // ----- Popup & Dropdown helpers -----

    private fun openPopup(title: String, build: (LinearLayout) -> Unit) {
        closeDropdown()
        controller.onPopupOpened()
        popupTitle.text = title
        popupBody.removeAllViews()
        build(popupBody)
        popupLayer.visibility = VISIBLE
        if (!isReducedMotion(context)) {
            popupScrim.alpha = 0f
            popupScrim.animate().alpha(1f).setDuration(200L).start()
            popupSheet.post {
                popupSheet.translationY = popupSheet.height.toFloat().coerceAtLeast(dpF(context, 240f))
                popupSheet.animate()
                    .translationY(0f)
                    .setDuration(300L)
                    .setInterpolator(sheetEase)
                    .start()
            }
        }
    }

    private fun closePopup() {
        closeDropdown()
        if (popupLayer.visibility != VISIBLE) return
        popupLayer.visibility = GONE
        popupBody.removeAllViews()
        controller.onPopupClosed(System.currentTimeMillis())
    }

    private fun closeDropdown() {
        menuCard.visibility = GONE
        menuScrim.visibility = GONE
        menuList.removeAllViews()
    }

    private fun <T> showDropdown(
        anchor: View,
        entries: List<DropdownEntry<T>>,
        current: T,
        onPick: (DropdownEntry<T>) -> Unit
    ) {
        menuList.removeAllViews()
        for (entry in entries) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(context, 48)
                setPadding(dp(context, 14), dp(context, 12), dp(context, 14), dp(context, 12))
                background = pressBackground(
                    flatRect(context, Color.TRANSPARENT, 14),
                    flatRect(context, p.sf2, 14)
                )
                isClickable = true
                isFocusable = true
                if (entry.icon != null) {
                    addView(
                        LineIconView(context, entry.icon, tint = p.ink, strokeWidth24 = 1.8f),
                        LinearLayout.LayoutParams(dp(context, 20), dp(context, 20)).apply {
                            rightMargin = dp(context, 12)
                        }
                    )
                }
                addView(
                    TextView(context).apply {
                        text = entry.label
                        setTextColor(p.ink)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(17f, p.fs))
                    },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                )
                if (entry.value == current) {
                    addView(
                        LineIconView(context, LineIconKind.CHECK, tint = p.ink, strokeWidth24 = 2.0f),
                        LinearLayout.LayoutParams(dp(context, 20), dp(context, 20)).apply {
                            leftMargin = dp(context, 12)
                        }
                    )
                }
                setOnClickListener {
                    closeDropdown()
                    onPick(entry)
                }
            }
            menuList.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        menuScrim.visibility = VISIBLE
        menuCard.visibility = VISIBLE
        menuCard.post {
            val rootLoc = IntArray(2)
            val anchorLoc = IntArray(2)
            getLocationOnScreen(rootLoc)
            anchor.getLocationOnScreen(anchorLoc)
            val ax = anchorLoc[0] - rootLoc[0]
            val ay = anchorLoc[1] - rootLoc[1]
            val aw = anchor.width
            val ah = anchor.height
            val mw = menuCard.width
            val mh = menuCard.height
            val margin = dp(context, 10)
            val gap = dp(context, 8)

            val left = (ax + aw - mw).coerceAtLeast(margin).coerceAtMost((width - mw - margin).coerceAtLeast(margin))
            val top = if (ay + ah + gap + mh > height - margin && ay - gap - mh > margin) {
                ay - gap - mh
            } else {
                (ay + ah + gap).coerceAtMost((height - margin - mh).coerceAtLeast(margin)).coerceAtLeast(margin)
            }
            val lp = menuCard.layoutParams as LayoutParams
            lp.leftMargin = left
            lp.topMargin = top
            menuCard.layoutParams = lp
        }
    }

    private fun popupPickRow(
        title: String,
        sub: String? = null,
        selected: Boolean,
        onClick: () -> Unit
    ): LinearLayout {
        val ck = LineIconView(context, LineIconKind.CHECK, tint = p.ink, strokeWidth24 = 2.0f).apply {
            visibility = if (selected) VISIBLE else INVISIBLE
        }
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(context, Palette.ROW_H)
            setPadding(dp(context, 18), dp(context, 16), dp(context, 18), dp(context, 16))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(context, 8)
            }
            isClickable = true
            isFocusable = true
            val textCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(context).apply {
                    text = title
                    setTextColor(p.ink)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(17f, p.fs))
                    typeface = Typeface.DEFAULT_BOLD
                })
                if (!sub.isNullOrEmpty()) {
                    addView(TextView(context).apply {
                        text = sub
                        setTextColor(p.mut)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(14f, p.fs))
                        setLineSpacing(0f, 1.25f)
                        setPadding(0, dp(context, 2), 0, 0)
                    })
                }
            }
            addView(textCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(
                ck,
                LinearLayout.LayoutParams(dp(context, 22), dp(context, 22)).apply {
                    leftMargin = dp(context, 12)
                }
            )
            tag = ck
            setOnClickListener { onClick() }
        }
        stylePickRow(row, selected)
        return row
    }

    private fun stylePickRow(row: LinearLayout, selected: Boolean) {
        row.background = flatRect(context, p.sf2, Palette.R_CARD, if (selected) p.ink else p.ln)
        (row.tag as? View)?.visibility = if (selected) VISIBLE else INVISIBLE
    }

    private fun popupKvRow(
        label: String,
        value: String,
        onClick: (anchor: View, valueTv: TextView) -> Unit
    ): LinearLayout {
        val valTv = TextView(context).apply {
            text = value
            setTextColor(p.mut)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(16f, p.fs))
            gravity = Gravity.END
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(context, Palette.ROW_H)
            setPadding(dp(context, 18), dp(context, 16), dp(context, 18), dp(context, 16))
            background = flatRect(context, p.sf2, Palette.R_CARD, p.ln)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(context, 8)
            }
            isClickable = true
            isFocusable = true
            addView(TextView(context).apply {
                text = label
                setTextColor(p.ink)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(17f, p.fs))
                typeface = Typeface.DEFAULT_BOLD
            })
            addView(
                valTv,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    leftMargin = dp(context, 12)
                }
            )
            addView(
                LineIconView(context, LineIconKind.CHEVRON_RIGHT, tint = p.mut, strokeWidth24 = 2.0f),
                LinearLayout.LayoutParams(dp(context, 22), dp(context, 22)).apply {
                    leftMargin = dp(context, 8)
                }
            )
            setOnClickListener { onClick(this, valTv) }
        }
    }

    private fun popupSectionTitle(text: String): TextView = TextView(context).apply {
        this.text = text
        setTextColor(p.ink)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(16f, p.fs))
        typeface = Typeface.DEFAULT_BOLD
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(context, 20)
            bottomMargin = dp(context, 8)
            leftMargin = dp(context, 4)
            rightMargin = dp(context, 4)
        }
    }

    private fun popupNote(text: String): TextView = TextView(context).apply {
        this.text = text
        setTextColor(p.mut)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(14f, p.fs))
        setLineSpacing(0f, 1.35f)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(context, 4)
            bottomMargin = dp(context, 12)
            leftMargin = dp(context, 4)
            rightMargin = dp(context, 4)
        }
    }
}

/**
 * Custom 88dp circular microphone button with flat outline pulse (1.8s) and PTT hold scale (1.07x),
 * matching .as-mic, .as-mic.on, and .as-mic.hold in index.html.
 */
private class AssistMicButton(
    context: Context,
    private var p: ThemeColors
) : FrameLayout(context) {
    private var idleFill: Int = p.sf2
    private var active: Boolean = false
    private var holding: Boolean = false
    private var pulsePhase: Float = 0f
    private var pulseAnim: ValueAnimator? = null

    private val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val micIcon = LineIconView(context, LineIconKind.MIC, tint = p.ink, strokeWidth24 = 1.8f)

    init {
        setWillNotDraw(false)
        addView(micIcon, LayoutParams(dp(context, 24), dp(context, 24), Gravity.CENTER))
    }

    fun updateTheme(colors: ThemeColors, surfaceFill: Int) {
        p = colors
        idleFill = surfaceFill
        updateIconTint()
        invalidate()
    }

    fun setVisualState(active: Boolean, holding: Boolean) {
        val changed = this.active != active || this.holding != holding
        this.active = active
        this.holding = holding
        updateIconTint()
        val targetScale = if (holding) 1.07f else 1f
        if (isReducedMotion(context)) {
            scaleX = targetScale
            scaleY = targetScale
        } else if (changed) {
            animate().scaleX(targetScale).scaleY(targetScale).setDuration(150L)
                .setInterpolator(DecelerateInterpolator()).start()
        }
        syncPulse()
        invalidate()
    }

    private fun updateIconTint() {
        micIcon.tint = if (holding) p.bg else p.ink
    }

    private fun syncPulse() {
        val wantPulse = active && !holding && !isReducedMotion(context) && isAttachedToWindow
        if (wantPulse) {
            if (pulseAnim == null) {
                pulseAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 1800L
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.REVERSE
                    addUpdateListener {
                        pulsePhase = it.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
            }
        } else {
            pulseAnim?.cancel()
            pulseAnim = null
            pulsePhase = 0f
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncPulse()
    }

    override fun onDetachedFromWindow() {
        pulseAnim?.cancel()
        pulseAnim = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(cv: Canvas) {
        val cx = width * 0.5f
        val cy = height * 0.5f
        val baseR = dpF(context, 44f) // 88dp diameter

        circlePaint.color = if (holding) p.ink else idleFill
        cv.drawCircle(cx, cy, baseR, circlePaint)

        if (active && !holding) {
            val offset = dpF(context, 4f + 5f * pulsePhase) // 4dp -> 9dp
            val ringAlpha = (1f - pulsePhase).coerceIn(0f, 1f)
            ringPaint.strokeWidth = dpF(context, 2f)
            ringPaint.color = Palette.withAlpha(p.ink, ringAlpha)
            cv.drawCircle(cx, cy, baseR + offset, ringPaint)
        }
    }
}
