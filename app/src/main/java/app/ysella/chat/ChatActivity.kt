package app.ysella.chat

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import org.json.JSONArray
import org.json.JSONObject

/**
 * Stage 3: the chat screen drawn with Android views instead of the web page.
 * The page still runs underneath without being shown. It keeps doing the thinking (replies, memory, reminders,
 * web lookups) and shows the animated background. This screen only draws what it reports, and sends what you type.
 * Settings and tasks still open as the page's own screens on top.
 */
open class ChatActivity : MainActivity() {
    override fun entryUrl(): String = "file:///android_asset/index.html?native=1"

    protected lateinit var layer: LinearLayout
    protected lateinit var rootView: FrameLayout
    private lateinit var list: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var statusView: TextView
    protected lateinit var input: EditText
    private lateinit var sendBtn: FrameLayout
    private lateinit var sendIco: Ico
    private lateinit var header: LinearLayout
    private lateinit var composer: LinearLayout
    private val icons = ArrayList<Ico>()
    private var stickToEnd = true

    /** Scrolls to the newest message after the views have been laid out. */
    private fun scrollToEnd(smooth: Boolean) {
        scroll.post {
            scroll.post {
                val c = scroll.getChildAt(0)
                if (c != null) {
                    val y = maxOf(0, c.height - scroll.height)
                    if (smooth) scroll.smoothScrollTo(0, y) else scroll.scrollTo(0, y)
                }
            }
        }
    }

    private var bg = 0xFFF4EFE3.toInt()
    private var sf = 0xFFEBE5D6.toInt()
    private var ink = 0xFF1C1B19.toInt()
    private var mut = 0xFF6B6860.toInt()
    private var ln = 0xFFDDD6C4.toInt()
    private var ac = 0xFF1C1B19.toInt()
    private var acink = 0xFFFFFFFF.toInt()
    private var fs = 1f

    protected fun fullScreenHeight(): Int = resources.displayMetrics.heightPixels

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun sp(v: Float) = v * fs
    /** Reads the page's colours: #rgb, #rrggbb, #rrggbbaa-less hex, and rgb()/rgba(). */
    private fun col(s: String?, d: Int): Int {
        val t = s?.trim() ?: return d
        return try {
            if (t.length == 4 && t[0] == '#') Color.parseColor("#" + t[1] + t[1] + t[2] + t[2] + t[3] + t[3])
            else if (t.startsWith("rgb")) {
                val n = t.substringAfter('(').substringBefore(')').split(',', '/', ' ').filter { it.isNotBlank() }
                val a = if (n.size > 3) (n[3].trim().toFloat() * 255f).toInt().coerceIn(0, 255) else 255
                Color.argb(a, n[0].trim().toFloat().toInt(), n[1].trim().toFloat().toInt(), n[2].trim().toFloat().toInt())
            } else Color.parseColor(t)
        } catch (_: Throwable) { d }
    }
    private fun alpha(c: Int, a: Int) = ColorUtils.setAlphaComponent(c, a)

    /** Small line icons, drawn by hand so no image files are needed. */
    private class Ico(c: Context, val kind: Int) : View(c) {
        var tint = Color.BLACK
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        override fun onDraw(cv: Canvas) {
            val s = width / 24f
            p.color = tint; p.strokeWidth = 1.7f * s
            when (kind) {
                0 -> for (t in listOf(Triple(4f, 10f, 14f), Triple(8f, 6f, 18f), Triple(12f, 3f, 21f), Triple(16f, 7f, 17f), Triple(20f, 10f, 14f)))
                    cv.drawLine(t.first * s, t.second * s, t.first * s, t.third * s, p)
                1 -> {
                    cv.drawCircle(12f * s, 12f * s, 9f * s, p)
                    cv.drawLine(8f * s, 12.5f * s, 10.7f * s, 15.2f * s, p)
                    cv.drawLine(10.7f * s, 15.2f * s, 16f * s, 9.5f * s, p)
                }
                2 -> {
                    cv.drawLine(4f * s, 7f * s, 14f * s, 7f * s, p); cv.drawLine(18f * s, 7f * s, 20f * s, 7f * s, p)
                    cv.drawLine(4f * s, 17f * s, 6f * s, 17f * s, p); cv.drawLine(10f * s, 17f * s, 20f * s, 17f * s, p)
                    cv.drawCircle(16f * s, 7f * s, 2f * s, p); cv.drawCircle(8f * s, 17f * s, 2f * s, p)
                }
                else -> {
                    cv.drawLine(12f * s, 19f * s, 12f * s, 5f * s, p)
                    cv.drawLine(5.5f * s, 11.5f * s, 12f * s, 5f * s, p)
                    cv.drawLine(12f * s, 5f * s, 18.5f * s, 11.5f * s, p)
                }
            }
        }
    }

    private fun icoButton(kind: Int, label: String, onClick: () -> Unit): FrameLayout {
        val f = FrameLayout(this)
        val i = Ico(this, kind)
        icons.add(i)
        f.addView(i, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        f.contentDescription = label
        f.isClickable = true
        f.setOnClickListener { onClick() }
        return f
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        // the page stays alive under the native screen: it does the thinking and paints the animated background
        val root = FrameLayout(this)
        (web.parent as? ViewGroup)?.removeView(web)
        // Full-screen height, fixed. When the keyboard opens the window shrinks, but the picture behind the chat
        // must not be resized and redrawn on every frame of the keyboard animation (that was the stutter).
        root.addView(web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, fullScreenHeight()))
        layer = buildLayer()
        root.addView(layer, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.fitsSystemWindows = true
        rootView = root
        setContentView(root)
        applyColors()
        onRootReady(root)
    }

    private fun buildLayer(): LinearLayout {
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL

        // header
        header = LinearLayout(this)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.setPadding(dp(16), dp(10), dp(8), dp(10))
        val av = ImageView(this)
        try { av.setImageBitmap(BitmapFactory.decodeStream(assets.open("logo.png"))) } catch (_: Throwable) {}
        av.scaleType = ImageView.ScaleType.CENTER_CROP
        av.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) { o.setOval(0, 0, v.width, v.height) }
        }
        av.clipToOutline = true
        header.addView(av, LinearLayout.LayoutParams(dp(42), dp(42)).apply { rightMargin = dp(12) })
        val who = LinearLayout(this)
        who.orientation = LinearLayout.VERTICAL
        val name = TextView(this)
        name.text = "Ysella"
        name.typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
        name.tag = "ink"
        statusView = TextView(this)
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        statusView.maxLines = 1
        statusView.tag = "mut"
        who.addView(name); who.addView(statusView)
        header.addView(who, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(icoButton(0, "Voice chat") { openVoice() }, LinearLayout.LayoutParams(dp(44), dp(44)))
        header.addView(icoButton(1, "Tasks") { openTasks() }, LinearLayout.LayoutParams(dp(44), dp(44)))
        header.addView(icoButton(2, "Settings") { openSettings() }, LinearLayout.LayoutParams(dp(44), dp(44)))
        col.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // messages
        scroll = ScrollView(this)
        scroll.isVerticalScrollBarEnabled = false
        // keep the newest message visible when the keyboard opens or a reply grows
        scroll.setOnScrollChangeListener { _, _, y, _, _ ->
            val c = scroll.getChildAt(0)
            if (c != null) stickToEnd = c.height - (y + scroll.height) < dp(120)
        }
        scroll.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if ((bottom - top) < (oldBottom - oldTop) && stickToEnd) scrollToEnd(false)
        }
        list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        list.setPadding(dp(16), dp(4), dp(16), dp(8))
        scroll.addView(list, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        col.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // composer
        composer = LinearLayout(this)
        composer.orientation = LinearLayout.HORIZONTAL
        composer.gravity = Gravity.BOTTOM
        composer.setPadding(dp(12), dp(8), dp(12), dp(12))
        input = EditText(this)
        input.hint = "Message Ysella"
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        input.maxLines = 5
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        input.setPadding(dp(18), dp(12), dp(18), dp(12))
        input.minHeight = dp(50)
        input.filters = arrayOf(android.text.InputFilter.LengthFilter(600))
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { paintSend() }
            override fun afterTextChanged(s: Editable?) {}
        })
        composer.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        sendBtn = FrameLayout(this)
        sendIco = Ico(this, 3)
        sendBtn.addView(sendIco, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        sendBtn.contentDescription = "Send"
        sendBtn.isClickable = true
        sendBtn.setOnClickListener { doSend() }
        composer.addView(sendBtn, LinearLayout.LayoutParams(dp(50), dp(50)).apply { leftMargin = dp(8) })
        col.addView(composer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return col
    }

    protected open fun openVoice() { startActivity(Intent(this, AssistActivity::class.java)) }
    protected open fun openTasks() { js("document.getElementById('tk').click()") }
    protected open fun openSettings() { js("document.getElementById('mn').click()") }
    protected open fun onRootReady(root: FrameLayout) {}

    protected fun copyText(text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Ysella", text))
        Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
    }

    protected open fun onBubbleLong(row: Int, text: String) = copyText(text)

    protected open fun doSend() {
        val t = input.text.toString().trim()
        if (t.isEmpty()) return
        input.setText("")
        js("window.nativeSend&&nativeSend(${JSONObject.quote(t)})")
    }

    private fun paintSend() {
        val on = input.text.toString().isNotBlank()
        val d = GradientDrawable()
        d.shape = GradientDrawable.OVAL
        d.setColor(if (on) ac else alpha(sf, 0xE0))
        sendBtn.background = d
        sendIco.tint = if (on) acink else mut
        sendIco.invalidate()
    }

    private fun round(fill: Int, stroke: Int, r: Float): GradientDrawable {
        val d = GradientDrawable()
        d.setColor(fill)
        d.cornerRadius = r
        if (stroke != 0) d.setStroke(dp(1), stroke)
        return d
    }

    private fun applyColors() {
        window.setBackgroundDrawable(ColorDrawable(bg))
        header.setBackgroundColor(alpha(bg, 0xB8))
        val strip = GradientDrawable()
        strip.setColor(alpha(sf, 0xD0)); strip.cornerRadius = dp(26).toFloat(); strip.setStroke(dp(1), ln)
        input.background = strip
        input.setTextColor(ink); input.setHintTextColor(mut)
        for (i in icons) { i.tint = ink; i.invalidate() }
        recolor(header)
        paintSend()
        for (k in 0 until list.childCount) list.getChildAt(k).tag = null   // force a repaint of every row
        sigs.clear()
    }

    private fun recolor(v: View) {
        if (v is TextView && v.tag == "ink") v.setTextColor(ink)
        if (v is TextView && v.tag == "mut") v.setTextColor(mut)
        if (v is ViewGroup) for (i in 0 until v.childCount) recolor(v.getChildAt(i))
    }

    // ----- what the page reports -----

    open fun onPage(open: Boolean) { runOnUiThread { layer.visibility = if (open) View.GONE else View.VISIBLE } }

    fun onLog(json: String) {
        runOnUiThread { try { render(JSONObject(json)) } catch (_: Throwable) {} }
    }

    private val sigs = ArrayList<String>()   // what each row was last drawn from, so unchanged rows are left alone
    private var lastRowCount = 0

    protected fun render(o: JSONObject) {
        val p = o.optJSONObject("pal")
        if (p != null) {
            val nbg = col(p.optString("bg"), bg); val nsf = col(p.optString("sf"), sf); val nink = col(p.optString("ink"), ink)
            val nmut = col(p.optString("mut"), mut); val nln = col(p.optString("ln"), ln); val nac = col(p.optString("ac"), ac)
            val nacink = col(p.optString("acink"), acink); val nfs = p.optDouble("fs", 1.0).toFloat().coerceIn(0.8f, 1.5f)
            val changed = nbg != bg || nsf != sf || nink != ink || nmut != mut || nln != ln || nac != ac || nacink != acink || nfs != fs
            bg = nbg; sf = nsf; ink = nink; mut = nmut; ln = nln; ac = nac; acink = nacink; fs = nfs
            if (changed) { sigs.clear(); applyColors() }
        }
        val st = o.optString("st")
        if (statusView.text.toString() != st) statusView.text = st
        val rows = o.optJSONArray("rows") ?: JSONArray()
        val child = scroll.getChildAt(0)
        val nearEnd = child == null || child.bottom - (scroll.scrollY + scroll.height) < dp(160)
        for (i in 0 until rows.length()) {
            val r = rows.getJSONObject(i)
            val key = r.optString("k") + (if (r.optBoolean("me")) "-me" else "") + (if (r.optBoolean("cont")) "-c" else "")
            val sig = r.toString()
            var v: View? = if (i < list.childCount) list.getChildAt(i) else null
            if (v == null || v.tag != key) {
                val nv = make(r.optString("k"), r.optBoolean("me"), r.optBoolean("cont"))
                nv.tag = key
                if (v != null) { list.removeViewAt(i); if (i < sigs.size) sigs.removeAt(i) }
                list.addView(nv, i)
                v = nv
                if (i <= sigs.size) sigs.add(i, "") else while (sigs.size <= i) sigs.add("")
            }
            while (sigs.size <= i) sigs.add("")
            if (sigs[i] == sig) continue     // nothing changed in this row
            sigs[i] = sig
            bind(v, i, r)
        }
        while (list.childCount > rows.length()) list.removeViewAt(list.childCount - 1)
        while (sigs.size > rows.length()) sigs.removeAt(sigs.size - 1)
        val added = rows.length() > lastRowCount
        lastRowCount = rows.length()
        if (nearEnd || stickToEnd) scrollToEnd(added)   // glide for a new message, stay put while one is being typed
    }

    private fun bubbleMaxWidth(): Int = ((resources.displayMetrics.widthPixels - dp(32)) * 0.86f).toInt() - dp(30)

    private fun make(kind: String, me: Boolean, cont: Boolean): View {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        when (kind) {
            "msg" -> {
                box.gravity = if (me) Gravity.END else Gravity.START
                val bubble = LinearLayout(this)
                bubble.orientation = LinearLayout.VERTICAL
                val t = TextView(this)
                t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f * fs)
                t.setLineSpacing(0f, 1.12f)
                t.maxWidth = bubbleMaxWidth()
                val src = TextView(this)
                src.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                src.maxWidth = bubbleMaxWidth()
                bubble.addView(t); bubble.addView(src)
                // the bubble's shape and colours depend only on who sent it and whether it follows their last message
                val big = dp(20).toFloat(); val small = dp(6).toFloat()
                val bgd = GradientDrawable()
                bgd.setColor(if (me) ac else alpha(sf, 0xE0))
                if (!me) bgd.setStroke(dp(1), ln)
                bgd.cornerRadii = if (me) floatArrayOf(big, big, if (cont) small else big, if (cont) small else big, small, small, big, big)
                    else floatArrayOf(if (cont) small else big, if (cont) small else big, big, big, big, big, small, small)
                bubble.background = bgd
                bubble.setPadding(dp(15), dp(10), dp(15), dp(10))
                t.setTextColor(if (me) acink else ink)
                src.setTextColor(mut)
                bubble.setOnLongClickListener { onBubbleLong(list.indexOfChild(box), t.text.toString()); true }
                box.addView(bubble, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                lp.topMargin = if (cont) dp(3) else dp(14)
                box.layoutParams = lp
            }
            "ts" -> {
                box.gravity = Gravity.CENTER_HORIZONTAL
                val t = TextView(this)
                t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                box.addView(t)
                val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                lp.topMargin = dp(14)
                box.layoutParams = lp
            }
            else -> {   // card and empty state
                val t = TextView(this)
                t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                box.addView(t)
                val h = LinearLayout(this)
                h.orientation = LinearLayout.VERTICAL
                box.addView(h)
                val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                lp.topMargin = dp(14)
                box.layoutParams = lp
            }
        }
        return box
    }

    private fun bind(v: View, index: Int, r: JSONObject) {
        val box = v as LinearLayout
        when (r.optString("k")) {
            "msg" -> {
                val bubble = box.getChildAt(0) as LinearLayout
                val t = bubble.getChildAt(0) as TextView
                val src = bubble.getChildAt(1) as TextView
                val typing = r.optBoolean("typing")
                val text = if (typing && r.optString("t").isEmpty()) "…" else r.optString("t")
                if (t.text.toString() != text) t.text = text
                val s = r.optString("src")
                val wantVis = if (s.isEmpty()) View.GONE else View.VISIBLE
                if (src.visibility != wantVis) src.visibility = wantVis
                if (src.text.toString() != s) src.text = s
            }
            "ts" -> {
                val t = box.getChildAt(0) as TextView
                t.text = r.optString("t"); t.setTextColor(mut)
            }
            else -> {
                val empty = r.optString("k") == "empty"
                val t = box.getChildAt(0) as TextView
                val head = r.optString("t")
                val body = r.optString("p")
                t.text = if (empty) (head + "\n" + body) else head
                t.setTextColor(ink)
                t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f * fs)
                box.setPadding(dp(16), dp(14), dp(16), dp(14))
                box.background = round(alpha(sf, 0xE6), ln, dp(18).toFloat())
                val holder = box.getChildAt(1) as LinearLayout
                holder.removeAllViews()
                val labels = r.optJSONArray("b") ?: JSONArray()
                for (j in 0 until labels.length()) {
                    val btn = TextView(this)
                    btn.text = labels.optString(j)
                    btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f * fs)
                    btn.gravity = Gravity.CENTER
                    btn.setPadding(dp(14), dp(10), dp(14), dp(10))
                    val primary = j == 0
                    btn.setTextColor(if (primary) acink else ink)
                    btn.background = if (primary) round(ac, 0, dp(14).toFloat()) else round(Color.TRANSPARENT, ln, dp(14).toFloat())
                    btn.setOnClickListener { js("window.nativeTap&&nativeTap($index,$j)") }
                    holder.addView(btn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
                }
            }
        }
    }
}
