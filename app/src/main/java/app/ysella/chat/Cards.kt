package app.ysella.chat

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale
import java.util.TimeZone

internal fun loadLogoBitmap(context: Context): Bitmap? = try {
    context.assets.open("logo.png").use { BitmapFactory.decodeStream(it) }
} catch (_: Throwable) {
    null
}

private fun applyRiseIn(context: Context, view: View, durationMs: Long = 300L) {
    if (isReducedMotion(context)) return
    view.alpha = 0f
    view.translationY = dpF(context, 8f)
    view.animate()
        .alpha(1f)
        .translationY(0f)
        .setDuration(durationMs)
        .setInterpolator(DecelerateInterpolator())
        .start()
}

/**
 * Empty chat state matching renderEmpty() and #empty CSS in index.html.
 */
fun renderEmpty(
    context: Context,
    p: ThemeColors,
    name: String,
    onPrefill: (String) -> Unit,
    onSend: (String) -> Unit
): View {
    val root = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        val bottomPad = (context.resources.displayMetrics.heightPixels * 0.06f).toInt()
            .coerceAtLeast(dp(context, 32))
        setPadding(0, dp(context, 16), 0, bottomPad)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    val logoSize = dp(context, 60)
    val logoView = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        val bmp = loadLogoBitmap(context)
        if (bmp != null) {
            setImageBitmap(bmp)
        } else {
            background = flatOval(context, p.ac)
        }
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) {
                o.setOval(0, 0, v.width, v.height)
            }
        }
        clipToOutline = true
        contentDescription = null
    }
    root.addView(
        logoView,
        LinearLayout.LayoutParams(logoSize, logoSize).apply {
            bottomMargin = dp(context, 22)
        }
    )

    val greeting = "Hi${if (name.isNotEmpty()) ", $name" else ""}."
    root.addView(TextView(context).apply {
        text = greeting
        setTextColor(p.ink)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(32f, p.fs))
        typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        letterSpacing = -0.02f
        setLineSpacing(0f, 1.15f)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomMargin = dp(context, 8)
        }
    })

    root.addView(TextView(context).apply {
        text = "Say anything, or start with one of these."
        setTextColor(p.mut)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(16f, p.fs))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomMargin = dp(context, 22)
        }
    })

    val prompts: List<Pair<String, () -> Unit>> = listOf(
        "Remind me to drink water in an hour" to { onPrefill("Remind me to drink water in an hour") },
        "What do you remember about me?" to { onSend("What do you know about me?") },
        "Help me plan my day" to { onSend("Help me plan my day") }
    )

    for ((label, action) in prompts) {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(context, Palette.MIN_TOUCH)
            setPadding(dp(context, 16), dp(context, 15), dp(context, 16), dp(context, 15))
            background = pressBackground(
                flatRect(context, p.sf, Palette.R_ROW, p.ln),
                flatRect(context, p.sf2, Palette.R_ROW, p.ln)
            )
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
            addView(
                TextView(context).apply {
                    text = label
                    setTextColor(p.ink)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(15f, p.fs))
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            addView(
                LineIconView(context, LineIconKind.CHEVRON_RIGHT, tint = p.mut, strokeWidth24 = 2.0f),
                LinearLayout.LayoutParams(dp(context, 20), dp(context, 20)).apply {
                    leftMargin = dp(context, 12)
                }
            )
        }
        root.addView(
            row,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(context, 10)
            }
        )
    }

    applyRiseIn(context, root, durationMs = 300L)
    return root
}

/**
 * Starter-model download card matching needBrain(text) in index.html.
 * Polls download & model status every 1.5s while attached, shows progress, and invokes
 * onReadyToAnswer(pendingText) as soon as the model reaches "ready".
 */
fun needBrain(
    context: Context,
    store: Store,
    host: Host,
    nav: Nav,
    pendingText: String? = null,
    onReadyToAnswer: (String) -> Unit = {},
    onOtherOptions: () -> Unit = { nav.push("Brain") { pgBrain(context, store, host, nav) } }
): View {
    val p = Palette.resolve(context, store.state)
    val mainHandler = Handler(Looper.getMainLooper())
    var pending = pendingText.orEmpty()
    var answered = false
    var lastKey = ""
    var pollTask: Runnable? = null
    var unsubLlm: (() -> Unit)? = null

    val card = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = flatRect(context, p.sf, Palette.R_CARD, p.ln)
        setPadding(dp(context, 16), dp(context, 16), dp(context, 16), dp(context, 16))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(context, 14)
        }
    }

    val titleTv = TextView(context).apply {
        setTextColor(p.ink)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(16f, p.fs))
        typeface = Typeface.DEFAULT_BOLD
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomMargin = dp(context, 4)
        }
    }

    val subTv = TextView(context).apply {
        setTextColor(p.mut)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(14f, p.fs))
        setLineSpacing(0f, 1.35f)
    }

    val barViews = progressBar(context, p, 0)

    val actsRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(context, 14)
        }
    }

    card.addView(titleTv)
    card.addView(subTv)
    card.addView(barViews.root)
    card.addView(actsRow)

    fun stopWatchers() {
        pollTask?.let { mainHandler.removeCallbacks(it) }
        pollTask = null
        unsubLlm?.invoke()
        unsubLlm = null
    }

    fun checkReady(status: String): Boolean {
        if (!answered && status == "ready" && pending.isNotEmpty()) {
            answered = true
            val toSend = pending
            pending = ""
            stopWatchers()
            onReadyToAnswer(toSend)
            return true
        }
        return false
    }

    fun draw() {
        val ls = try { host.llmStatus() } catch (_: Throwable) { "none" }
        if (checkReady(ls)) return

        val d = parseDownloadStatus(try { host.downloadStatus() } catch (_: Throwable) { null })
        val dl = d.active
        val work = ls.startsWith("copying") || ls.startsWith("loading")
        val err = ls.startsWith("error")
        val key = when {
            dl -> "dl${d.state}"
            work -> "work"
            err -> "err"
            else -> "idle"
        }

        if (dl || work) {
            titleTv.text = "Getting Ysella ready"
            subTv.text = downloadStatusLine(d, ls)
            barViews.root.visibility = if (dl) View.VISIBLE else View.GONE
            barViews.setProgress(d.pct)
        } else if (err) {
            titleTv.text = "The model could not load"
            subTv.text = ls.drop(7)
            barViews.root.visibility = View.GONE
        } else {
            titleTv.text = "Ysella needs a model to reply"
            subTv.text = "Download the starter model once (547 MB). After that she works offline and answers your message right away."
            barViews.root.visibility = View.GONE
        }

        if (key == lastKey) return
        lastKey = key
        actsRow.removeAllViews()
        val gap = dp(context, Palette.BTNS_GAP)

        if (key == "idle" || key == "err") {
            val dlLabel = if (key == "err") "Download again" else "Download starter model"
            val dlBtn = btn(context, p, dlLabel, BtnKind.PRI) {
                if (startModelDownload(host, MODELS[0]) { e -> subTv.text = e }) {
                    draw()
                }
            }
            val otherBtn = btn(context, p, "Other options", BtnKind.SEC) {
                onOtherOptions()
            }
            actsRow.addView(dlBtn)
            actsRow.addView(
                otherBtn,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { leftMargin = gap }
            )
            actsRow.visibility = View.VISIBLE
        } else if (key == "dlrunning" || key == "dlpaused") {
            val cancelBtn = btn(context, p, "Cancel", BtnKind.SEC) {
                try { host.cancelDownload() } catch (_: Throwable) {}
                pending = ""
                draw()
            }
            actsRow.addView(cancelBtn)
            actsRow.visibility = View.VISIBLE
        } else {
            actsRow.visibility = View.GONE
        }
    }

    draw()

    unsubLlm = host.addLlmStatusListener { st ->
        mainHandler.post {
            if (!checkReady(st) && card.isAttachedToWindow) {
                draw()
            }
        }
    }

    val runner = object : Runnable {
        override fun run() {
            if (!card.isAttachedToWindow) {
                stopWatchers()
                return
            }
            draw()
            if (pollTask != null) {
                mainHandler.postDelayed(this, 1500L)
            }
        }
    }

    card.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) {
            if (pollTask == null && !answered) {
                pollTask = runner
                mainHandler.postDelayed(runner, 1500L)
            }
        }

        override fun onViewDetachedFromWindow(v: View) {
            stopWatchers()
        }
    })

    applyRiseIn(context, card, durationMs = 220L)
    return card
}

/**
 * Error card with optional retry button and Brain settings shortcut, matching errorCard(msg, retry) in index.html.
 */
fun errorCard(
    context: Context,
    store: Store,
    host: Host,
    nav: Nav,
    message: String?,
    onRetry: (() -> Unit)? = null,
    onDismiss: () -> Unit = {},
    onBrainSettings: () -> Unit = { nav.push("Brain") { pgBrain(context, store, host, nav) } }
): View {
    val p = Palette.resolve(context, store.state)
    val card = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = flatRect(context, p.sf, Palette.R_CARD, p.bad)
        setPadding(dp(context, 16), dp(context, 16), dp(context, 16), dp(context, 16))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(context, 14)
        }
    }

    card.addView(TextView(context).apply {
        text = message.orEmpty().ifEmpty { "Ysella could not reply." }
        setTextColor(p.ink)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(16f, p.fs))
        typeface = Typeface.DEFAULT_BOLD
        setLineSpacing(0f, 1.3f)
    })

    val acts = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(context, 14)
        }
    }
    if (onRetry != null) {
        acts.addView(
            btn(context, p, "Try again", BtnKind.PRI) {
                onDismiss()
                onRetry()
            }
        )
    }
    val brainBtn = btn(context, p, "Brain settings", BtnKind.SEC) { onBrainSettings() }
    acts.addView(
        brainBtn,
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            if (onRetry != null) leftMargin = dp(context, Palette.BTNS_GAP)
        }
    )
    card.addView(acts)

    applyRiseIn(context, card, durationMs = 220L)
    return card
}

/**
 * Day separator row (or status divider row) matching .ts in index.html.
 */
fun daySeparatorRow(
    context: Context,
    p: ThemeColors,
    label: String
): View = LinearLayout(context).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
    layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply {
        topMargin = dp(context, 26)
        bottomMargin = dp(context, 4)
    }

    val lineH = dp(context, 1)
    addView(
        View(context).apply { setBackgroundColor(p.ln) },
        LinearLayout.LayoutParams(0, lineH, 1f)
    )
    addView(TextView(context).apply {
        text = label.uppercase(Locale.getDefault())
        setTextColor(p.mut)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(11f, p.fs))
        typeface = Typeface.DEFAULT_BOLD
        letterSpacing = 0.08f
        setPadding(dp(context, 12), 0, dp(context, 12), 0)
    })
    addView(
        View(context).apply { setBackgroundColor(p.ln) },
        LinearLayout.LayoutParams(0, lineH, 1f)
    )
}

/**
 * "Ysella refreshed her memory" chat row matching compact() in index.html.
 */
fun memoryRefreshedRow(context: Context, p: ThemeColors): View =
    daySeparatorRow(context, p, MEMORY_REFRESH_NOTICE)

/**
 * Centered pill note row matching .ts.note in index.html.
 */
fun notePillRow(context: Context, p: ThemeColors, text: String): View = FrameLayout(context).apply {
    layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply {
        topMargin = dp(context, 16)
        bottomMargin = dp(context, 2)
    }
    addView(
        TextView(context).apply {
            this.text = text
            setTextColor(p.mut)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(13f, p.fs))
            background = flatPill(context, p.sf2)
            setPadding(dp(context, 14), dp(context, 5), dp(context, 14), dp(context, 5))
            gravity = Gravity.CENTER
        },
        FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER_HORIZONTAL
        )
    )
}

/**
 * Appends a day-separator row to [container] if [ts] belongs to a different day than [lastDay].
 * Returns the updated day label so callers need no global mutable state.
 */
fun sepFor(
    context: Context,
    p: ThemeColors,
    container: ViewGroup,
    ts: Long,
    lastDay: String,
    nowMs: Long = System.currentTimeMillis(),
    tz: TimeZone = TimeZone.getDefault(),
    locale: Locale = Locale.getDefault()
): String {
    val label = dayLabel(ts, nowMs, tz, locale)
    if (label != lastDay) {
        container.addView(daySeparatorRow(context, p, label))
    }
    return label
}

/**
 * Functional variant of sepFor: returns (newLastDay, separatorViewOrNull).
 */
fun sepFor(
    context: Context,
    p: ThemeColors,
    ts: Long,
    lastDay: String,
    nowMs: Long = System.currentTimeMillis(),
    tz: TimeZone = TimeZone.getDefault(),
    locale: Locale = Locale.getDefault()
): Pair<String, View?> {
    val label = dayLabel(ts, nowMs, tz, locale)
    return if (label != lastDay) {
        label to daySeparatorRow(context, p, label)
    } else {
        lastDay to null
    }
}

/**
 * Opening splash animation custom View matching #splash-css and #splash script in index.html:
 * - Flat dark ground (#111110), no glows or gradients
 * - Logo (104dp circle) settles in: 0..1000ms, scale 0.92 -> 1.0, alpha 0 -> 1, cubic-bezier(0.2, 0.7, 0.2, 1)
 * - Wordmark "Ysella" (36sp serif) tightens in: 350..1650ms, letter-spacing 0.36em -> -0.01em, alpha 0 -> 1
 * - Short rule (1dp tall, #efede7 @ 35% alpha) draws out: 900..1900ms, width 0 -> 48dp, CSS ease
 * - Holds at least 2100ms (hard cap 4500ms), then fades out over 500ms and invokes onFinished after 700ms.
 */
class SplashView(
    context: Context,
    private val logoBitmap: Bitmap? = loadLogoBitmap(context)
) : View(context) {
    private val easeOutCurve = PathInterpolator(0.2f, 0.7f, 0.2f, 1f)
    private val cssEase = PathInterpolator(0.25f, 0.1f, 0.25f, 1f)
    private val mainHandler = Handler(Looper.getMainLooper())

    private val logoPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val fallbackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Palette.SPLASH_INK
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.SPLASH_INK
        typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Palette.withAlpha(Palette.SPLASH_INK, 0.35f)
    }

    private val circularLogo: Bitmap? = logoBitmap?.let { makeCircularBitmap(it) }
    private val logoRect = RectF()

    private var elapsedMs: Float = 0f
    private var startTimeMs: Long = 0L
    private var started = false
    private var fading = false
    private var finished = false
    private var readyRequested = false

    private var seqAnim: ValueAnimator? = null
    private var fadeAnim: ValueAnimator? = null
    private var doneTask: Runnable? = null
    private var hardCapTask: Runnable? = null
    private var removeTask: Runnable? = null

    var onFadeStart: (() -> Unit)? = null
    var onFinished: (() -> Unit)? = null

    init {
        setBackgroundColor(Palette.SPLASH_BG)
        isClickable = true
        isFocusable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** Starts the single-sequence opening animation. If [autoFinish] is true, fades out at 2100ms. */
    fun start(autoFinish: Boolean = true) {
        if (started) return
        started = true
        startTimeMs = System.currentTimeMillis()

        val reduced = isReducedMotion(context)
        if (reduced) {
            elapsedMs = 2000f
            invalidate()
        } else {
            elapsedMs = 0f
            seqAnim?.cancel()
            seqAnim = ValueAnimator.ofFloat(0f, 1950f).apply {
                duration = 1950L
                interpolator = LinearInterpolator()
                addUpdateListener {
                    elapsedMs = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        val cap = Runnable { triggerFadeOut() }
        hardCapTask = cap
        mainHandler.postDelayed(cap, 4500L)

        if (autoFinish || readyRequested) {
            scheduleFadeAfterMinHold()
        }
    }

    /** Signals that app content is ready; waits out any remainder of the 2100ms minimum display time. */
    fun markReady() {
        readyRequested = true
        if (started) {
            scheduleFadeAfterMinHold()
        }
    }

    private fun scheduleFadeAfterMinHold() {
        if (fading || doneTask != null) return
        val remaining = (2100L - (System.currentTimeMillis() - startTimeMs)).coerceAtLeast(0L)
        val task = Runnable { triggerFadeOut() }
        doneTask = task
        mainHandler.postDelayed(task, remaining)
    }

    private fun triggerFadeOut() {
        if (fading || finished) return
        fading = true
        doneTask?.let { mainHandler.removeCallbacks(it) }
        hardCapTask?.let { mainHandler.removeCallbacks(it) }
        doneTask = null
        hardCapTask = null

        isClickable = false
        isFocusable = false
        onFadeStart?.invoke()

        if (isReducedMotion(context)) {
            alpha = 0f
            completeSplash()
            return
        }

        fadeAnim?.cancel()
        fadeAnim = ValueAnimator.ofFloat(alpha, 0f).apply {
            duration = 500L
            interpolator = cssEase
            addUpdateListener { alpha = it.animatedValue as Float }
            start()
        }
        val rm = Runnable { completeSplash() }
        removeTask = rm
        mainHandler.postDelayed(rm, 700L)
    }

    private fun completeSplash() {
        if (finished) return
        finished = true
        visibility = GONE
        (parent as? ViewGroup)?.removeView(this)
        onFinished?.invoke()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!started) start(autoFinish = true)
    }

    override fun onDetachedFromWindow() {
        seqAnim?.cancel()
        fadeAnim?.cancel()
        doneTask?.let { mainHandler.removeCallbacks(it) }
        hardCapTask?.let { mainHandler.removeCallbacks(it) }
        removeTask?.let { mainHandler.removeCallbacks(it) }
        seqAnim = null
        fadeAnim = null
        doneTask = null
        hardCapTask = null
        removeTask = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(cv: Canvas) {
        super.onDraw(cv)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val logoSz = dpF(context, 104f)
        val marginWordmark = dpF(context, 28f)
        val wordmarkPx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            36f,
            resources.displayMetrics
        )
        textPaint.textSize = wordmarkPx
        val fm = textPaint.fontMetrics
        val wordmarkH = wordmarkPx
        val marginRule = dpF(context, 20f)
        val ruleH = dpF(context, 1f).coerceAtLeast(1f)

        val totalH = logoSz + marginWordmark + wordmarkH + marginRule + ruleH
        val topY = (h - totalH) * 0.5f
        val cx = w * 0.5f

        // 1. Logo settles in (0..1000ms, scale 0.92 -> 1.0, alpha 0 -> 1)
        val pLogo = easeOutCurve.getInterpolation((elapsedMs / 1000f).coerceIn(0f, 1f))
        val logoScale = 0.92f + 0.08f * pLogo
        val logoCy = topY + logoSz * 0.5f
        val halfLogo = logoSz * 0.5f * logoScale
        logoRect.set(cx - halfLogo, logoCy - halfLogo, cx + halfLogo, logoCy + halfLogo)
        val logoAlpha = (pLogo * 255f).toInt().coerceIn(0, 255)
        if (circularLogo != null) {
            logoPaint.alpha = logoAlpha
            cv.drawBitmap(circularLogo, null, logoRect, logoPaint)
        } else {
            fallbackPaint.alpha = (logoAlpha * 0.18f).toInt()
            cv.drawCircle(cx, logoCy, halfLogo, fallbackPaint)
        }

        // 2. Wordmark tightens into place (350..1650ms, letter-spacing 0.36em -> -0.01em, alpha 0 -> 1)
        val rawWm = ((elapsedMs - 350f) / 1300f).coerceIn(0f, 1f)
        val pWm = easeOutCurve.getInterpolation(rawWm)
        val wmAlpha = (pWm * 255f).toInt().coerceIn(0, 255)
        if (wmAlpha > 0) {
            textPaint.alpha = wmAlpha
            textPaint.letterSpacing = 0.36f + (-0.01f - 0.36f) * pWm
            val wmTop = topY + logoSz + marginWordmark
            val baseline = wmTop + (wordmarkH - (fm.descent - fm.ascent)) * 0.5f - fm.ascent
            cv.drawText("Ysella", cx, baseline, textPaint)
        }

        // 3. Short rule draws under it (900..1900ms, width 0 -> 48dp, CSS ease)
        val rawLn = ((elapsedMs - 900f) / 1000f).coerceIn(0f, 1f)
        val pLn = cssEase.getInterpolation(rawLn)
        val ruleW = dpF(context, 48f) * pLn
        if (ruleW > 0.5f) {
            val ruleTop = topY + logoSz + marginWordmark + wordmarkH + marginRule
            cv.drawRect(cx - ruleW * 0.5f, ruleTop, cx + ruleW * 0.5f, ruleTop + ruleH, linePaint)
        }
    }

    private fun makeCircularBitmap(src: Bitmap): Bitmap {
        val sz = minOf(src.width, src.height).coerceAtLeast(1)
        val out = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val path = android.graphics.Path().apply {
            addCircle(sz * 0.5f, sz * 0.5f, sz * 0.5f, android.graphics.Path.Direction.CW)
        }
        canvas.clipPath(path)
        val left = (src.width - sz) / 2
        val top = (src.height - sz) / 2
        canvas.drawBitmap(
            src,
            android.graphics.Rect(left, top, left + sz, top + sz),
            android.graphics.Rect(0, 0, sz, sz),
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        )
        return out
    }
}
