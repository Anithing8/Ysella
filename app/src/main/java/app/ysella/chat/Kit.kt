package app.ysella.chat

import android.animation.ValueAnimator
import android.app.TimePickerDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Handler
import android.os.Looper
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.LinearInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale

private val LIST_ROW_TAG = Any()

enum class BtnKind { PRI, SEC, GHOST, DANGER }

enum class MsgKind { NEUTRAL, OK, BAD }

enum class InputKind { TEXT, PASSWORD, SEARCH, TIME, MULTILINE }

enum class LineIconKind {
    BACK,
    CHEVRON_RIGHT,
    CHEVRON_DOWN,
    CHEVRON_UP_DOWN,
    CHECK,
    CLOSE,
    EXPAND,
    MIC,
    SPEAKER,
    SPEAKER_OFF,
    BLUETOOTH,
    GEAR,
    WAVE,
    TASKS,
    SLIDERS,
    SEND
}

/** Small hand-drawn line icons (24x24 viewport) matching index.html SVGs and ChatActivity.kt. */
class LineIconView(
    context: Context,
    var kind: LineIconKind,
    tint: Int = Palette.ink,
    private val strokeWidth24: Float = 1.8f
) : View(context) {
    var tint: Int = tint
        set(value) {
            field = value
            invalidate()
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val rect = RectF()

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val s = minOf(w, h) / 24f
        val ox = (w - 24f * s) * 0.5f
        val oy = (h - 24f * s) * 0.5f
        paint.color = tint
        paint.strokeWidth = strokeWidth24 * s

        fun x(v: Float) = ox + v * s
        fun y(v: Float) = oy + v * s

        when (kind) {
            LineIconKind.BACK -> {
                cv.drawLine(x(15f), y(5f), x(8f), y(12f), paint)
                cv.drawLine(x(8f), y(12f), x(15f), y(19f), paint)
            }
            LineIconKind.CHEVRON_RIGHT -> {
                cv.drawLine(x(9f), y(6f), x(15f), y(12f), paint)
                cv.drawLine(x(15f), y(12f), x(9f), y(18f), paint)
            }
            LineIconKind.CHEVRON_DOWN -> {
                cv.drawLine(x(6f), y(9f), x(12f), y(15f), paint)
                cv.drawLine(x(12f), y(15f), x(18f), y(9f), paint)
            }
            LineIconKind.CHEVRON_UP_DOWN -> {
                cv.drawLine(x(8f), y(9f), x(12f), y(5f), paint)
                cv.drawLine(x(12f), y(5f), x(16f), y(9f), paint)
                cv.drawLine(x(8f), y(15f), x(12f), y(19f), paint)
                cv.drawLine(x(12f), y(19f), x(16f), y(15f), paint)
            }
            LineIconKind.CHECK -> {
                cv.drawLine(x(5f), y(12.5f), x(9.5f), y(17f), paint)
                cv.drawLine(x(9.5f), y(17f), x(19f), y(7f), paint)
            }
            LineIconKind.CLOSE -> {
                cv.drawLine(x(6f), y(6f), x(18f), y(18f), paint)
                cv.drawLine(x(18f), y(6f), x(6f), y(18f), paint)
            }
            LineIconKind.EXPAND -> {
                cv.drawLine(x(14f), y(4f), x(20f), y(4f), paint)
                cv.drawLine(x(20f), y(4f), x(20f), y(10f), paint)
                cv.drawLine(x(20f), y(4f), x(13f), y(11f), paint)
                cv.drawLine(x(10f), y(20f), x(4f), y(20f), paint)
                cv.drawLine(x(4f), y(20f), x(4f), y(14f), paint)
                cv.drawLine(x(4f), y(20f), x(11f), y(13f), paint)
            }
            LineIconKind.MIC -> {
                rect.set(x(9f), y(3f), x(15f), y(15f))
                cv.drawRoundRect(rect, 3f * s, 3f * s, paint)
                rect.set(x(5f), y(4f), x(19f), y(18f))
                cv.drawArc(rect, 0f, 180f, false, paint)
                cv.drawLine(x(12f), y(18f), x(12f), y(21f), paint)
            }
            LineIconKind.SPEAKER, LineIconKind.SPEAKER_OFF -> {
                // Speaker trapezoid: M4 9v6h4l5 4V5L8 9H4z
                cv.drawLine(x(4f), y(9f), x(4f), y(15f), paint)
                cv.drawLine(x(4f), y(15f), x(8f), y(15f), paint)
                cv.drawLine(x(8f), y(15f), x(13f), y(19f), paint)
                cv.drawLine(x(13f), y(19f), x(13f), y(5f), paint)
                cv.drawLine(x(13f), y(5f), x(8f), y(9f), paint)
                cv.drawLine(x(8f), y(9f), x(4f), y(9f), paint)
                rect.set(x(13.5f), y(8.5f), x(18.5f), y(15.5f))
                cv.drawArc(rect, -55f, 110f, false, paint)
                rect.set(x(15f), y(5.5f), x(22f), y(18.5f))
                cv.drawArc(rect, -55f, 110f, false, paint)
                if (kind == LineIconKind.SPEAKER_OFF) {
                    cv.drawLine(x(3f), y(3f), x(21f), y(21f), paint)
                }
            }
            LineIconKind.BLUETOOTH -> {
                cv.drawLine(x(7f), y(7f), x(17f), y(17f), paint)
                cv.drawLine(x(17f), y(17f), x(12f), y(22f), paint)
                cv.drawLine(x(12f), y(22f), x(12f), y(2f), paint)
                cv.drawLine(x(12f), y(2f), x(17f), y(7f), paint)
                cv.drawLine(x(17f), y(7f), x(7f), y(17f), paint)
            }
            LineIconKind.GEAR -> {
                cv.drawCircle(x(12f), y(12f), 3.2f * s, paint)
                cv.drawCircle(x(12f), y(12f), 7.2f * s, paint)
                for (deg in 0 until 360 step 45) {
                    val rad = Math.toRadians(deg.toDouble())
                    val cos = Math.cos(rad).toFloat()
                    val sin = Math.sin(rad).toFloat()
                    cv.drawLine(x(12f + cos * 7.2f), y(12f + sin * 7.2f), x(12f + cos * 9.8f), y(12f + sin * 9.8f), paint)
                }
            }
            LineIconKind.WAVE -> {
                cv.drawLine(x(4f), y(10f), x(4f), y(14f), paint)
                cv.drawLine(x(8f), y(6f), x(8f), y(18f), paint)
                cv.drawLine(x(12f), y(3f), x(12f), y(21f), paint)
                cv.drawLine(x(16f), y(7f), x(16f), y(17f), paint)
                cv.drawLine(x(20f), y(10f), x(20f), y(14f), paint)
            }
            LineIconKind.TASKS -> {
                cv.drawCircle(x(12f), y(12f), 9f * s, paint)
                cv.drawLine(x(8f), y(12.5f), x(10.7f), y(15.2f), paint)
                cv.drawLine(x(10.7f), y(15.2f), x(16f), y(9.5f), paint)
            }
            LineIconKind.SLIDERS -> {
                cv.drawLine(x(4f), y(7f), x(14f), y(7f), paint)
                cv.drawLine(x(18f), y(7f), x(20f), y(7f), paint)
                cv.drawLine(x(4f), y(17f), x(6f), y(17f), paint)
                cv.drawLine(x(10f), y(17f), x(20f), y(17f), paint)
                cv.drawCircle(x(16f), y(7f), 2f * s, paint)
                cv.drawCircle(x(8f), y(17f), 2f * s, paint)
            }
            LineIconKind.SEND -> {
                cv.drawLine(x(12f), y(19f), x(12f), y(5f), paint)
                cv.drawLine(x(5.5f), y(11.5f), x(12f), y(5f), paint)
                cv.drawLine(x(12f), y(5f), x(18.5f), y(11.5f), paint)
            }
        }
    }
}

/** Flat solid rounded rectangle drawable (no gradients, no shadows). */
fun flatRect(
    context: Context,
    fill: Int,
    radiusDp: Int,
    stroke: Int = 0,
    strokeDp: Float = 1f,
    dashed: Boolean = false
): GradientDrawable = GradientDrawable().apply {
    setColor(fill)
    cornerRadius = dpF(context, radiusDp.toFloat())
    if (stroke != 0) {
        val sw = dpF(context, strokeDp).toInt().coerceAtLeast(1)
        if (dashed) setStroke(sw, stroke, dpF(context, 6f), dpF(context, 4f))
        else setStroke(sw, stroke)
    }
}

fun flatPill(context: Context, fill: Int, stroke: Int = 0): GradientDrawable =
    flatRect(context, fill, Palette.R_PILL, stroke)

fun flatOval(context: Context, fill: Int, stroke: Int = 0, strokeDp: Float = 1f): GradientDrawable =
    GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(fill)
        if (stroke != 0) setStroke(dpF(context, strokeDp).toInt().coerceAtLeast(1), stroke)
    }

internal fun flatTopSheet(context: Context, fill: Int, radiusDp: Int): GradientDrawable =
    GradientDrawable().apply {
        setColor(fill)
        val r = dpF(context, radiusDp.toFloat())
        cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
    }

fun pressBackground(normal: GradientDrawable, pressed: GradientDrawable): StateListDrawable =
    StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), pressed)
        addState(intArrayOf(), normal)
    }

fun markListRow(view: View): View = view.apply { tag = LIST_ROW_TAG }

fun hapticTap(host: Host?, enabled: Boolean = true) {
    if (enabled) {
        try { host?.haptic() } catch (_: Throwable) {}
    }
}

/**
 * Wraps a list of row views in a flat rounded card (.grp) with 1dp hairline dividers.
 */
fun grp(
    context: Context,
    p: ThemeColors,
    rows: List<View>,
    inAdv: Boolean = false
): LinearLayout = LinearLayout(context).apply {
    orientation = LinearLayout.VERTICAL
    val fill = if (inAdv) p.sf2 else p.sf
    val stroke = if (inAdv) 0 else p.ln
    background = flatRect(context, fill, Palette.R_CARD, stroke)
    val rad = dpF(context, Palette.R_CARD.toFloat())
    outlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(v: View, o: Outline) {
            o.setRoundRect(0, 0, v.width, v.height, rad)
        }
    }
    clipToOutline = true
    rows.forEachIndexed { idx, row ->
        if (idx > 0) {
            addView(
                View(context).apply { setBackgroundColor(p.ln) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(context, 1))
            )
        }
        addView(
            row,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
    }
}

/**
 * Section container matching section.sec in index.html.
 * Automatically wraps runs of list rows (li, tog, choice) into rounded .grp cards.
 */
fun sec(
    context: Context,
    p: ThemeColors,
    title: String?,
    vararg children: View?,
    isFirst: Boolean = false,
    inAdv: Boolean = false
): LinearLayout = LinearLayout(context).apply {
    orientation = LinearLayout.VERTICAL
    layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply {
        topMargin = dp(context, if (inAdv) 16 else if (isFirst) Palette.SEC_TOP_FIRST else Palette.SEC_TOP)
    }
    if (!title.isNullOrEmpty()) {
        addView(TextView(context).apply {
            text = title.uppercase(Locale.getDefault())
            setTextColor(p.mut)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(12f, p.fs))
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.08f
            setPadding(dp(context, Palette.SEC_HEAD_START), 0, 0, dp(context, Palette.SEC_HEAD_BOT))
        })
    }
    val run = ArrayList<View>()
    fun flush() {
        if (run.isNotEmpty()) {
            addView(grp(context, p, ArrayList(run), inAdv = inAdv))
            run.clear()
        }
    }
    for (child in children) {
        if (child == null) continue
        if (child.tag === LIST_ROW_TAG) {
            run.add(child)
        } else {
            flush()
            addView(child)
        }
    }
    flush()
}

/**
 * Standard list row matching li(label, o) in index.html.
 */
fun li(
    context: Context,
    p: ThemeColors,
    label: String,
    sub: String? = null,
    value: String? = null,
    danger: Boolean = false,
    chevron: Boolean = true,
    warn: Boolean = false,
    trailing: View? = null,
    leading: View? = null,
    strikeLabel: Boolean = false,
    onClick: (() -> Unit)? = null
): LinearLayout = LinearLayout(context).apply {
    tag = LIST_ROW_TAG
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
    minimumHeight = dp(context, Palette.ROW_H)
    setPadding(
        dp(context, Palette.ROW_PAD_H),
        dp(context, Palette.ROW_PAD_V),
        dp(context, Palette.ROW_PAD_H),
        dp(context, Palette.ROW_PAD_V)
    )
    if (onClick != null) {
        isClickable = true
        isFocusable = true
        background = pressBackground(
            flatRect(context, Color.TRANSPARENT, 0),
            flatRect(context, p.sf2, 0)
        )
        setOnClickListener { onClick() }
    }
    if (leading != null) {
        addView(leading)
    }
    val textCol = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val titleTv = TextView(context).apply {
            text = label
            setTextColor(
                when {
                    danger -> p.bad
                    strikeLabel -> p.mut
                    else -> p.ink
                }
            )
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(16f, p.fs))
            if (strikeLabel) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
        }
        addView(titleTv)
        if (!sub.isNullOrEmpty()) {
            addView(TextView(context).apply {
                text = sub
                setTextColor(p.mut)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(13f, p.fs))
                setLineSpacing(0f, 1.25f)
                setPadding(0, dp(context, 2), 0, 0)
            })
        }
    }
    addView(
        textCol,
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            if (leading != null) leftMargin = dp(context, Palette.ROW_GAP)
        }
    )
    if (!value.isNullOrEmpty()) {
        val valTv = TextView(context).apply {
            text = value
            setTextColor(if (warn) p.bad else p.mut)
            if (warn) typeface = Typeface.DEFAULT_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(15f, p.fs))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.END
            maxWidth = (context.resources.displayMetrics.widthPixels * 0.44f).toInt()
        }
        addView(
            valTv,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                leftMargin = dp(context, Palette.ROW_GAP)
            }
        )
    }
    if (trailing != null) {
        addView(
            trailing,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                leftMargin = dp(context, 8)
            }
        )
    }
    if (onClick != null && chevron) {
        val chev = LineIconView(context, LineIconKind.CHEVRON_RIGHT, tint = p.mut, strokeWidth24 = 2.0f)
        addView(
            chev,
            LinearLayout.LayoutParams(dp(context, 20), dp(context, 20)).apply {
                leftMargin = dp(context, 6)
            }
        )
    }
}

/** Flat pill switch matching .sw i in index.html (51x31dp track, 27dp thumb). */
private class TogglePillView(
    context: Context,
    private val p: ThemeColors,
    initial: Boolean
) : View(context) {
    var checked: Boolean = initial
        private set
    private var progress: Float = if (initial) 1f else 0f
    private var anim: ValueAnimator? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trackRect = RectF()

    fun setChecked(on: Boolean, animate: Boolean) {
        if (checked == on) return
        checked = on
        anim?.cancel()
        val target = if (on) 1f else 0f
        if (!animate || isReducedMotion(context)) {
            progress = target
            invalidate()
        } else {
            anim = ValueAnimator.ofFloat(progress, target).apply {
                duration = 180L
                addUpdateListener {
                    progress = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(dp(context, 51), dp(context, 31))
    }

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val r = h * 0.5f
        trackRect.set(0f, 0f, w, h)
        paint.style = Paint.Style.FILL
        paint.color = blendColor(p.off, p.ac, progress)
        cv.drawRoundRect(trackRect, r, r, paint)

        val inset = dpF(context, 2f)
        val thumbR = (h - inset * 2f) * 0.5f
        val minCx = inset + thumbR
        val maxCx = w - inset - thumbR
        val cx = minCx + (maxCx - minCx) * progress
        paint.color = blendColor(p.white, p.acInk, progress)
        cv.drawCircle(cx, h * 0.5f, thumbR, paint)
    }

    override fun onDetachedFromWindow() {
        anim?.cancel()
        super.onDetachedFromWindow()
    }
}

private fun blendColor(a: Int, b: Int, t: Float): Int {
    val k = t.coerceIn(0f, 1f)
    val aA = Color.alpha(a)
    val aR = Color.red(a)
    val aG = Color.green(a)
    val aB = Color.blue(a)
    return Color.argb(
        (aA + (Color.alpha(b) - aA) * k).toInt(),
        (aR + (Color.red(b) - aR) * k).toInt(),
        (aG + (Color.green(b) - aG) * k).toInt(),
        (aB + (Color.blue(b) - aB) * k).toInt()
    )
}

/**
 * Switch row matching tog(title, sub, on, fn) in index.html.
 */
fun tog(
    context: Context,
    p: ThemeColors,
    title: String,
    sub: String? = null,
    on: Boolean,
    host: Host? = null,
    hapticsEnabled: Boolean = true,
    onChange: (Boolean) -> Unit
): LinearLayout {
    var state = on
    val sw = TogglePillView(context, p, state)
    val row = li(
        context = context,
        p = p,
        label = title,
        sub = sub,
        chevron = false,
        trailing = sw,
        onClick = {
            state = !state
            sw.setChecked(state, animate = true)
            hapticTap(host, hapticsEnabled)
            onChange(state)
        }
    )
    row.contentDescription = "$title, ${if (state) "on" else "off"}"
    return row
}

/** Radio indicator matching .ch .rd in index.html (22dp circle). */
private class RadioDotView(
    context: Context,
    private val p: ThemeColors,
    private val checked: Boolean
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val sz = dp(context, 22)
        setMeasuredDimension(sz, sz)
    }

    override fun onDraw(cv: Canvas) {
        val cx = width * 0.5f
        val cy = height * 0.5f
        val stroke = dpF(context, 1.5f)
        val r = minOf(cx, cy) - stroke * 0.5f
        if (checked) {
            paint.style = Paint.Style.FILL
            paint.color = p.ac
            cv.drawCircle(cx, cy, r, paint)
            paint.color = p.acInk
            cv.drawCircle(cx, cy, r * 0.38f, paint)
        } else {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = stroke
            paint.color = p.mut
            cv.drawCircle(cx, cy, r, paint)
        }
    }
}

/**
 * Radio choice row matching choice(title, sub, checked, fn, value) in index.html.
 */
fun choice(
    context: Context,
    p: ThemeColors,
    title: String,
    sub: String? = null,
    checked: Boolean,
    value: String? = null,
    onClick: () -> Unit
): LinearLayout {
    val dot = RadioDotView(context, p, checked)
    return li(
        context = context,
        p = p,
        label = title,
        sub = sub,
        value = value,
        chevron = false,
        leading = dot,
        onClick = onClick
    ).apply {
        isSelected = checked
    }
}

/**
 * Equal-width segmented control matching seg(opts, cur, fn) in index.html.
 */
fun <T> seg(
    context: Context,
    p: ThemeColors,
    options: List<Pair<T, String>>,
    current: T,
    onChange: (T) -> Unit
): LinearLayout = LinearLayout(context).apply {
    orientation = LinearLayout.HORIZONTAL
    background = flatRect(context, p.sf2, Palette.R_SEG)
    val pad = dp(context, Palette.SEG_PAD)
    setPadding(pad, pad, pad, pad)
    layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply {
        topMargin = dp(context, Palette.SEG_TOP)
    }
    val gap = dp(context, Palette.SEG_GAP)
    options.forEachIndexed { idx, (value, label) ->
        val selected = value == current
        val b = TextView(context).apply {
            text = label
            gravity = Gravity.CENTER
            minimumHeight = dp(context, Palette.MIN_TOUCH)
            setPadding(dp(context, 4), dp(context, 6), dp(context, 4), dp(context, 6))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(14f, p.fs))
            setTextColor(if (selected) p.ink else p.mut)
            typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            background = if (selected) {
                flatRect(context, p.sf, Palette.R_SEG_ITEM)
            } else {
                pressBackground(
                    flatRect(context, Color.TRANSPARENT, Palette.R_SEG_ITEM),
                    flatRect(context, Palette.withAlpha(p.sf, 0.5f), Palette.R_SEG_ITEM)
                )
            }
            isClickable = true
            isFocusable = true
            isSelected = selected
            setOnClickListener { onChange(value) }
        }
        addView(
            b,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                if (idx > 0) leftMargin = gap
            }
        )
    }
}

/**
 * Button matching btn(label, kind, fn) in index.html.
 */
fun btn(
    context: Context,
    p: ThemeColors,
    label: String,
    kind: BtnKind = BtnKind.SEC,
    block: Boolean = false,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null
): TextView = TextView(context).apply {
    text = label
    gravity = Gravity.CENTER
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(15f, p.fs))
    typeface = Typeface.DEFAULT_BOLD
    val minH = if (kind == BtnKind.GHOST) Palette.MIN_TOUCH else Palette.BTN_H
    minimumHeight = dp(context, minH)
    if (kind == BtnKind.GHOST) {
        setPadding(dp(context, 6), dp(context, 8), dp(context, 6), dp(context, 8))
    } else {
        setPadding(
            dp(context, Palette.BTN_PAD_H),
            dp(context, Palette.BTN_PAD_V),
            dp(context, Palette.BTN_PAD_H),
            dp(context, Palette.BTN_PAD_V)
        )
    }
    when (kind) {
        BtnKind.PRI -> {
            setTextColor(p.acInk)
            background = pressBackground(
                flatRect(context, p.ac, Palette.R_BTN),
                flatRect(context, Palette.withAlpha(p.ac, 0.85f), Palette.R_BTN)
            )
        }
        BtnKind.SEC -> {
            setTextColor(p.ink)
            background = pressBackground(
                flatRect(context, p.sf, Palette.R_BTN, p.ln),
                flatRect(context, p.sf2, Palette.R_BTN, p.ln)
            )
        }
        BtnKind.GHOST -> {
            setTextColor(p.ink)
            background = pressBackground(
                flatRect(context, Color.TRANSPARENT, Palette.R_BTN),
                flatRect(context, p.sf2, Palette.R_BTN)
            )
        }
        BtnKind.DANGER -> {
            setTextColor(p.bad)
            background = pressBackground(
                flatRect(context, Color.TRANSPARENT, Palette.R_BTN, p.bad),
                flatRect(context, Palette.withAlpha(p.bad, 0.12f), Palette.R_BTN, p.bad)
            )
        }
    }
    layoutParams = LinearLayout.LayoutParams(
        if (block) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    )
    isEnabled = enabled
    alpha = if (enabled) 1f else 0.4f
    isClickable = true
    isFocusable = true
    if (onClick != null) setOnClickListener { if (isEnabled) onClick() }
}

/** Update button enabled state and visual opacity consistently with CSS .btn:disabled. */
fun setBtnEnabled(button: TextView, enabled: Boolean) {
    button.isEnabled = enabled
    button.alpha = if (enabled) 1f else 0.4f
}

/** Equal-width horizontal button row matching .btns in index.html. */
fun btns(context: Context, vararg buttons: View): LinearLayout = LinearLayout(context).apply {
    orientation = LinearLayout.HORIZONTAL
    layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply {
        topMargin = dp(context, Palette.BTNS_TOP)
    }
    val gap = dp(context, Palette.BTNS_GAP)
    buttons.forEachIndexed { idx, b ->
        addView(
            b,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                if (idx > 0) leftMargin = gap
            }
        )
    }
}

/**
 * Two-tap destructive confirmation button matching arm(label, fn) in index.html.
 * First tap arms it ("Tap again to confirm") for 3.5 seconds; second tap executes onConfirm.
 */
fun arm(
    context: Context,
    p: ThemeColors,
    label: String,
    onConfirm: () -> Unit
): TextView {
    val handler = Handler(Looper.getMainLooper())
    var armed = false
    var resetTask: Runnable? = null

    val b = btn(context, p, label, kind = BtnKind.DANGER, block = true)
    (b.layoutParams as LinearLayout.LayoutParams).topMargin = dp(context, 12)

    fun disarm() {
        armed = false
        resetTask?.let { handler.removeCallbacks(it) }
        resetTask = null
        b.text = label
        b.setTextColor(p.bad)
        b.background = pressBackground(
            flatRect(context, Color.TRANSPARENT, Palette.R_BTN, p.bad),
            flatRect(context, Palette.withAlpha(p.bad, 0.12f), Palette.R_BTN, p.bad)
        )
    }

    b.setOnClickListener {
        if (!armed) {
            armed = true
            b.text = "Tap again to confirm"
            b.setTextColor(p.white)
            b.background = flatRect(context, p.bad, Palette.R_BTN, p.bad)
            val task = Runnable { disarm() }
            resetTask = task
            handler.postDelayed(task, 3500L)
        } else {
            disarm()
            onConfirm()
        }
    }
    b.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) {}
        override fun onViewDetachedFromWindow(v: View) {
            resetTask?.let { handler.removeCallbacks(it) }
            resetTask = null
        }
    })
    return b
}

/** Small inline action text button matching .tbtn in index.html (44dp min touch target). */
fun tbtn(
    context: Context,
    p: ThemeColors,
    label: String,
    danger: Boolean = true,
    onClick: () -> Unit
): TextView = TextView(context).apply {
    text = label
    gravity = Gravity.CENTER
    minimumHeight = dp(context, Palette.MIN_TOUCH)
    minimumWidth = dp(context, Palette.MIN_TOUCH)
    setPadding(dp(context, 8), 0, dp(context, 8), 0)
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(14f, p.fs))
    typeface = Typeface.DEFAULT_BOLD
    setTextColor(if (danger) p.bad else p.ink)
    background = pressBackground(
        flatRect(context, Color.TRANSPARENT, Palette.R_SEG_ITEM),
        flatRect(context, p.sf2, Palette.R_SEG_ITEM)
    )
    isClickable = true
    isFocusable = true
    setOnClickListener { onClick() }
}

/** Task checkbox circle matching .ck in index.html (26dp visual circle inside 44dp touch target). */
fun checkCircle(
    context: Context,
    p: ThemeColors,
    checked: Boolean,
    contentDesc: String,
    onClick: () -> Unit
): FrameLayout {
    val dot = object : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(cv: Canvas) {
            val s = minOf(width, height) / 26f
            val cx = width * 0.5f
            val cy = height * 0.5f
            val stroke = 1.75f * s
            val r = minOf(cx, cy) - stroke * 0.5f
            if (checked) {
                paint.style = Paint.Style.FILL
                paint.color = p.ac
                cv.drawCircle(cx, cy, r, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2f * s
                paint.strokeCap = Paint.Cap.ROUND
                paint.strokeJoin = Paint.Join.ROUND
                paint.color = p.acInk
                cv.drawLine(8f * s, 13.5f * s, 11.5f * s, 17f * s, paint)
                cv.drawLine(11.5f * s, 17f * s, 18.5f * s, 9.5f * s, paint)
            } else {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = stroke
                paint.color = p.mut
                cv.drawCircle(cx, cy, r, paint)
            }
        }
    }
    return FrameLayout(context).apply {
        contentDescription = contentDesc
        isClickable = true
        isFocusable = true
        minimumWidth = dp(context, Palette.MIN_TOUCH)
        minimumHeight = dp(context, Palette.MIN_TOUCH)
        addView(dot, FrameLayout.LayoutParams(dp(context, 26), dp(context, 26), Gravity.CENTER))
        setOnClickListener { onClick() }
    }
}

/**
 * Input field matching inp(type, ph, val) and textarea.in in index.html.
 * For InputKind.TIME, tapping opens Android's TimePickerDialog and formats "HH:mm".
 */
fun inp(
    context: Context,
    p: ThemeColors,
    type: InputKind = InputKind.TEXT,
    placeholder: String = "",
    value: String = "",
    maxLength: Int = 0,
    capitalizeWords: Boolean = false,
    capitalizeSentences: Boolean = false,
    rows: Int = 3,
    onTimeChanged: ((String) -> Unit)? = null
): EditText = EditText(context).apply {
    hint = placeholder
    setText(value)
    setTextColor(p.ink)
    setHintTextColor(p.mut)
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(16f, p.fs))
    minimumHeight = dp(context, Palette.BTN_H)
    setPadding(
        dp(context, Palette.IN_PAD_H),
        dp(context, Palette.IN_PAD_V),
        dp(context, Palette.IN_PAD_H),
        dp(context, Palette.IN_PAD_V)
    )
    background = flatRect(context, p.sf, Palette.R_BTN, p.ln)
    setOnFocusChangeListener { _, hasFocus ->
        background = flatRect(
            context,
            p.sf,
            Palette.R_BTN,
            if (hasFocus) p.ac else p.ln,
            strokeDp = if (hasFocus) 1.5f else 1f
        )
    }
    if (maxLength > 0) {
        filters = arrayOf(InputFilter.LengthFilter(maxLength))
    }
    when (type) {
        InputKind.TEXT -> {
            val cap = when {
                capitalizeWords -> InputType.TYPE_TEXT_FLAG_CAP_WORDS
                capitalizeSentences -> InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                else -> InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            }
            inputType = InputType.TYPE_CLASS_TEXT or cap
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_DONE
        }
        InputKind.PASSWORD -> {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_DONE
        }
        InputKind.SEARCH -> {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
        }
        InputKind.MULTILINE -> {
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            minLines = rows
            gravity = Gravity.TOP or Gravity.START
        }
        InputKind.TIME -> {
            isFocusable = false
            isFocusableInTouchMode = false
            isCursorVisible = false
            isClickable = true
            inputType = InputType.TYPE_NULL
            setOnClickListener {
                val parts = text.toString().split(':')
                val curH = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: 10
                val curM = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 0
                TimePickerDialog(
                    context,
                    { _, h, m ->
                        val formatted = String.format(Locale.US, "%02d:%02d", h, m)
                        setText(formatted)
                        onTimeChanged?.invoke(formatted)
                    },
                    curH,
                    curM,
                    true
                ).show()
            }
        }
    }
    layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    )
}

/** Labeled field wrapper matching fld(label, input) in index.html. */
fun fld(
    context: Context,
    p: ThemeColors,
    label: String,
    input: View
): LinearLayout = LinearLayout(context).apply {
    orientation = LinearLayout.VERTICAL
    layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply {
        topMargin = dp(context, Palette.FLD_TOP)
    }
    addView(TextView(context).apply {
        text = label
        setTextColor(p.mut)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(13f, p.fs))
        setPadding(dp(context, 4), 0, 0, dp(context, Palette.FLD_LABEL_BOT))
    })
    addView(input)
}

/**
 * Expandable section matching details.adv in index.html.
 */
fun adv(
    context: Context,
    p: ThemeColors,
    title: String,
    initiallyOpen: Boolean = false,
    build: (LinearLayout) -> Unit
): LinearLayout = LinearLayout(context).apply {
    orientation = LinearLayout.VERTICAL
    background = flatRect(context, p.sf, Palette.R_CARD, p.ln)
    layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply {
        topMargin = dp(context, Palette.ADV_TOP)
    }

    var open = initiallyOpen
    val chev = LineIconView(context, LineIconKind.CHEVRON_RIGHT, tint = p.mut, strokeWidth24 = 2.0f).apply {
        rotation = if (open) 90f else 0f
    }
    val body = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(
            dp(context, Palette.ADV_PAD_H),
            0,
            dp(context, Palette.ADV_PAD_H),
            dp(context, Palette.ADV_BODY_BOT)
        )
        visibility = if (open) View.VISIBLE else View.GONE
    }
    build(body)

    val header = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(context, Palette.ROW_H)
        setPadding(dp(context, Palette.ADV_PAD_H), 0, dp(context, Palette.ADV_PAD_H), 0)
        isClickable = true
        isFocusable = true
        addView(
            TextView(context).apply {
                text = title
                setTextColor(p.ink)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(16f, p.fs))
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        addView(chev, LinearLayout.LayoutParams(dp(context, 20), dp(context, 20)))
        setOnClickListener {
            open = !open
            body.visibility = if (open) View.VISIBLE else View.GONE
            val targetRot = if (open) 90f else 0f
            if (isReducedMotion(context)) {
                chev.rotation = targetRot
            } else {
                chev.animate().rotation(targetRot).setDuration(150L).start()
            }
        }
    }
    addView(header)
    addView(body)
}

/** 14dp rotating spinner matching .spin in index.html. */
private class SpinView(context: Context, private val p: ThemeColors) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val rect = RectF()
    private var angle = 0f
    private var anim: ValueAnimator? = null

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val sz = dp(context, 14)
        setMeasuredDimension(sz, sz)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!isReducedMotion(context)) {
            anim?.cancel()
            anim = ValueAnimator.ofFloat(0f, 360f).apply {
                duration = 800L
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener {
                    angle = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }
    }

    override fun onDetachedFromWindow() {
        anim?.cancel()
        anim = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(cv: Canvas) {
        val sw = dpF(context, 2f)
        paint.strokeWidth = sw
        rect.set(sw, sw, width - sw, height - sw)
        paint.color = p.ln
        cv.drawArc(rect, 0f, 360f, false, paint)
        paint.color = p.ink
        cv.drawArc(rect, angle - 90f, 95f, false, paint)
    }
}

/**
 * Status / feedback message row matching msgBox(text, kind, busy) in index.html.
 */
fun msgBox(
    context: Context,
    p: ThemeColors,
    text: String,
    kind: MsgKind = MsgKind.NEUTRAL,
    busy: Boolean = false
): LinearLayout = LinearLayout(context).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
    layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply {
        topMargin = dp(context, Palette.MSG_TOP)
    }
    setPadding(dp(context, Palette.MSG_PAD_H), 0, dp(context, Palette.MSG_PAD_H), 0)
    if (busy) {
        addView(
            SpinView(context, p),
            LinearLayout.LayoutParams(dp(context, 14), dp(context, 14)).apply {
                rightMargin = dp(context, Palette.MSG_GAP)
            }
        )
    }
    addView(TextView(context).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(14f, p.fs))
        setLineSpacing(0f, 1.3f)
        setTextColor(
            when (kind) {
                MsgKind.OK -> p.ok
                MsgKind.BAD -> p.bad
                MsgKind.NEUTRAL -> p.ink
            }
        )
    })
}

/** Muted helper note matching note2(t) / .note in index.html. */
fun note2(context: Context, p: ThemeColors, text: String): TextView = TextView(context).apply {
    this.text = text
    setTextColor(p.mut)
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(13f, p.fs))
    setLineSpacing(0f, 1.35f)
    setPadding(dp(context, 4), 0, dp(context, 4), 0)
    layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply {
        topMargin = dp(context, Palette.NOTE_TOP)
    }
}

/** Muted lead paragraph matching .lead in index.html. */
fun lead(context: Context, p: ThemeColors, text: String): TextView = TextView(context).apply {
    this.text = text
    setTextColor(p.mut)
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(15f, p.fs))
    setLineSpacing(0f, 1.35f)
    layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply {
        topMargin = dp(context, Palette.LEAD_TOP)
    }
}

/** Small muted caption matching .cap in index.html. */
fun cap(context: Context, p: ThemeColors, text: String): TextView = TextView(context).apply {
    this.text = text
    setTextColor(p.mut)
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(13f, p.fs))
    setLineSpacing(0f, 1.3f)
    layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply {
        topMargin = dp(context, Palette.CAP_TOP)
    }
}

/** Dashed empty-state placeholder matching .empty in index.html. */
fun emptyBox(context: Context, p: ThemeColors, text: String): TextView = TextView(context).apply {
    this.text = text
    gravity = Gravity.CENTER
    setTextColor(p.mut)
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(15f, p.fs))
    setPadding(dp(context, 16), dp(context, 22), dp(context, 16), dp(context, 22))
    background = flatRect(context, p.sf, Palette.R_CARD, p.ln, dashed = true)
    layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    )
}

class ProgressBarViews(
    val root: FrameLayout,
    private val fill: View
) {
    private var pct: Int = 0
    fun setProgress(value: Int) {
        pct = value.coerceIn(0, 100)
        root.post {
            val w = (root.width * (pct / 100f)).toInt()
            val lp = fill.layoutParams
            if (lp.width != w) {
                lp.width = w
                fill.layoutParams = lp
            }
        }
    }
}

/** Progress bar matching bar(pct) / .bar in index.html. */
fun progressBar(context: Context, p: ThemeColors, pct: Int = 0): ProgressBarViews {
    val fill = View(context).apply {
        background = flatRect(context, p.ac, Palette.R_BAR)
    }
    val root = FrameLayout(context).apply {
        background = flatRect(context, p.sf2, Palette.R_BAR)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(context, 8)
        ).apply {
            topMargin = dp(context, 12)
            bottomMargin = dp(context, 6)
        }
        addView(fill, FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT))
    }
    return ProgressBarViews(root, fill).apply { setProgress(pct) }
}

/** Selectable pill chip matching .chip in index.html (min height 44dp). */
fun chip(
    context: Context,
    p: ThemeColors,
    label: String,
    selected: Boolean,
    onClick: () -> Unit
): TextView = TextView(context).apply {
    text = label
    gravity = Gravity.CENTER
    minimumHeight = dp(context, Palette.MIN_TOUCH)
    setPadding(dp(context, Palette.CHIP_PAD_H), dp(context, 8), dp(context, Palette.CHIP_PAD_H), dp(context, 8))
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(15f, p.fs))
    typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    setTextColor(if (selected) p.acInk else p.ink)
    background = if (selected) {
        flatPill(context, p.ac, p.ac)
    } else {
        pressBackground(
            flatPill(context, p.sf, p.ln),
            flatPill(context, p.sf2, p.ln)
        )
    }
    isClickable = true
    isFocusable = true
    isSelected = selected
    setOnClickListener { onClick() }
}

/** Wrapping flex-like row container matching .chips in index.html. */
class ChipFlowLayout(
    context: Context,
    private val hGapDp: Int = Palette.CHIP_GAP,
    private val vGapDp: Int = Palette.CHIP_GAP
) : ViewGroup(context) {
    init {
        layoutParams = LinearLayout.LayoutParams(
            LayoutParams.MATCH_PARENT,
            LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(context, 12)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val wMode = MeasureSpec.getMode(widthMeasureSpec)
        val maxW = if (wMode == MeasureSpec.UNSPECIFIED) Int.MAX_VALUE
        else (MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight).coerceAtLeast(0)
        val hGap = dp(context, hGapDp)
        val vGap = dp(context, vGapDp)

        var lineW = 0
        var lineH = 0
        var totalH = paddingTop + paddingBottom
        val childWSpec = MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST)
        val childHSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)

        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == GONE) continue
            child.measure(childWSpec, childHSpec)
            val cw = child.measuredWidth
            val ch = child.measuredHeight
            if (lineW > 0 && lineW + hGap + cw > maxW) {
                totalH += lineH + vGap
                lineW = cw
                lineH = ch
            } else {
                lineW = if (lineW == 0) cw else lineW + hGap + cw
                lineH = maxOf(lineH, ch)
            }
        }
        totalH += lineH
        setMeasuredDimension(
            MeasureSpec.getSize(widthMeasureSpec),
            resolveSize(totalH, heightMeasureSpec)
        )
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val maxW = (r - l - paddingLeft - paddingRight).coerceAtLeast(0)
        val hGap = dp(context, hGapDp)
        val vGap = dp(context, vGapDp)
        var x = paddingLeft
        var y = paddingTop
        var lineH = 0

        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == GONE) continue
            val cw = child.measuredWidth
            val ch = child.measuredHeight
            if (x > paddingLeft && x - paddingLeft + cw > maxW) {
                x = paddingLeft
                y += lineH + vGap
                lineH = 0
            }
            child.layout(x, y, x + cw, y + ch)
            x += cw + hGap
            lineH = maxOf(lineH, ch)
        }
    }
}

/** Pill toast view matching #toast in index.html. */
internal fun buildToastPill(context: Context, p: ThemeColors, msg: String): TextView =
    TextView(context).apply {
        text = msg
        gravity = Gravity.CENTER
        setTextColor(p.bg)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(14f, p.fs))
        background = flatPill(context, p.ink)
        setPadding(dp(context, 20), dp(context, 11), dp(context, 20), dp(context, 11))
    }

/** Standalone toast helper for callers without a Nav instance. */
fun showToast(context: Context, p: ThemeColors, overlay: FrameLayout?, msg: String) {
    if (msg.isEmpty()) return
    if (overlay == null) {
        android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
        return
    }
    val v = buildToastPill(context, p, msg)
    overlay.addView(
        v,
        FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ).apply { bottomMargin = dp(context, 92) }
    )
    Handler(Looper.getMainLooper()).postDelayed({
        (v.parent as? ViewGroup)?.removeView(v)
    }, 2200L)
}

data class PageScaffoldViews(
    val root: LinearLayout,
    val scrollView: ScrollView,
    val titleView: TextView
)

/**
 * Standard page scaffold matching #page (.ph header with back arrow + serif title, 1dp divider,
 * and centered scrolling body .pb).
 */
fun pageScaffold(
    context: Context,
    p: ThemeColors,
    title: String,
    onBack: () -> Unit,
    content: View
): PageScaffoldViews {
    val root = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(p.bg)
        isClickable = true
        isFocusable = true
    }
    val header = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(context, Palette.HEADER_H)
        setBackgroundColor(p.bg)
        setPadding(dp(context, 6), dp(context, 6), dp(context, 20), dp(context, 6))
    }
    val backBtn = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(context, Palette.MIN_TOUCH)
        setPadding(dp(context, 6), 0, dp(context, 14), 0)
        background = pressBackground(
            flatRect(context, Color.TRANSPARENT, 22),
            flatRect(context, p.sf2, 22)
        )
        contentDescription = "Back"
        isClickable = true
        isFocusable = true
        setOnClickListener { onBack() }
        addView(
            LineIconView(context, LineIconKind.BACK, tint = p.ink, strokeWidth24 = 2.0f),
            LinearLayout.LayoutParams(dp(context, 22), dp(context, 22))
        )
        addView(TextView(context).apply {
            text = "Back"
            setTextColor(p.ink)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(15f, p.fs))
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(context, 2), 0, 0, 0)
        })
    }
    val titleView = TextView(context).apply {
        text = title
        setTextColor(p.ink)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(20f, p.fs))
        typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        letterSpacing = -0.01f
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    header.addView(backBtn)
    header.addView(
        titleView,
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = dp(context, 6)
        }
    )
    root.addView(
        header,
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    )
    root.addView(
        View(context).apply { setBackgroundColor(p.ln) },
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(context, 1))
    )

    val maxW = dp(context, Palette.MAX_PAGE_W)
    val bodyWrap = FrameLayout(context).apply {
        val inner = FrameLayout(context).apply {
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
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
        addView(
            inner,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_HORIZONTAL
            )
        )
        post {
            if (width > maxW) {
                inner.layoutParams = (inner.layoutParams as FrameLayout.LayoutParams).apply {
                    width = maxW
                }
            }
        }
    }

    val scroll = ScrollView(context).apply {
        isFillViewport = true
        isVerticalScrollBarEnabled = false
        clipToPadding = false
        addView(
            bodyWrap,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
    }
    root.addView(
        scroll,
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
    )
    return PageScaffoldViews(root = root, scrollView = scroll, titleView = titleView)
}
