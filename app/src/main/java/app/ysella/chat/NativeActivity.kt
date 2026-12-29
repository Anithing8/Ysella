package app.ysella.chat

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import org.json.JSONArray
import org.json.JSONObject
import java.util.TimeZone

/**
 * Stage 4 (alpha): the whole app drawn by Android. The saved data, the brain, the settings and the
 * first-run screens are native. The page is not loaded at all. Only the voice sheet still uses it.
 */
class NativeActivity : ChatActivity() {
    override fun entryUrl(): String = "about:blank"

    private lateinit var store: NativeStore
    private lateinit var host: NativeHost
    private lateinit var brain: NativeBrain
    private lateinit var nav: Nav
    private lateinit var pages: FrameLayout
    private lateinit var cardHost: FrameLayout
    private var bgView: BackgroundView? = null
    private var unsub: (() -> Unit)? = null
    private var cardKey = ""
    private val ticker = Handler(Looper.getMainLooper())
    private val dueTick = object : Runnable {
        override fun run() {
            Thread { try { brain.checkDueNow() } catch (_: Throwable) {} }.start()
            ticker.postDelayed(this, 10_000)
        }
    }

    override fun onRootReady(root: FrameLayout) {
        web.visibility = View.GONE
        store = NativeStore(applicationContext)
        host = NativeHost(this, store)
        brain = NativeBrain(store, host) { refresh() }
        JsBus.sink = { call -> brain.handleCall(call) || host.dispatch(call) }

        // animated background behind the chat
        val bg = BackgroundView(this)
        root.addView(bg, 1, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, fullScreenHeight()))
        bgView = bg

        // a spot above the message box for the empty state, the "set up a brain" card and error cards
        cardHost = FrameLayout(this)
        val composerIndex = layer.childCount - 1
        layer.addView(cardHost, composerIndex, android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // every settings screen opens here, on top of the chat
        pages = FrameLayout(this)
        pages.visibility = View.GONE
        root.addView(pages, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        nav = Nav(this, pages, pages, { Palette.resolve(this, store.state) }) { hasPages ->
            pages.visibility = if (hasPages) View.VISIBLE else View.GONE
            layer.visibility = if (hasPages) View.GONE else View.VISIBLE
            bgKey = ""
            if (hasPages) bgView?.stop() else applyBackground()
        }

        unsub = store.addListener { refresh() }
        addMicButton()
        brain.syncMessages()
        if (!splashShown) {
            splashShown = true
            val splash = SplashView(this)
            root.addView(splash, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            splash.start()
        }
        ticker.postDelayed({ bgReady = true; applyBackground() }, 500)   // draw the chat first, then the picture behind it
        refresh()

        val s = store.state
        if (!s.onboarded && s.chat.isEmpty() && s.name.isEmpty()) {
            nav.pushFull {
                onboard(this, store, host) { welcome ->
                    nav.pop()
                    if (!welcome.isNullOrBlank()) brain.say(welcome)
                }.view
            }
        }
    }

    companion object { private var splashShown = false; private const val DICTATE = 41 }

    private var rowToChat = HashMap<Int, ChatMessage>()

    /** Speech to text with the phone's own dialog; the words land in the message box. */
    private fun addMicButton() {
        val bar = input.parent as android.widget.LinearLayout
        val d = resources.displayMetrics.density
        val mic = android.widget.TextView(this)
        mic.text = "🎤"
        mic.textSize = 20f
        mic.gravity = android.view.Gravity.CENTER
        mic.contentDescription = "Speak a message"
        mic.setOnClickListener {
            val i = android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            try { startActivityForResult(i, DICTATE) }
            catch (_: Throwable) { android.widget.Toast.makeText(this, "No speech input on this phone", android.widget.Toast.LENGTH_SHORT).show() }
        }
        bar.addView(mic, bar.indexOfChild(input) + 1, android.widget.LinearLayout.LayoutParams((44 * d).toInt(), (50 * d).toInt()))
    }

    override fun onActivityResult(req: Int, res: Int, d: android.content.Intent?) {
        super.onActivityResult(req, res, d)
        if (req != DICTATE || res != RESULT_OK) return
        val said = d?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: return
        input.setText((input.text.toString().trim() + " " + said).trim())
        input.setSelection(input.text.length)
    }

    override fun onBubbleLong(row: Int, text: String) {
        val m = rowToChat[row]
        val items = if (m == null) arrayOf("Copy", "Read aloud") else arrayOf("Copy", "Read aloud", "Delete")
        android.app.AlertDialog.Builder(this).setItems(items) { _, which ->
            when (which) {
                0 -> copyText(text)
                1 -> brain.readAloud(text)
                2 -> { store.update { it.copy(chat = it.chat.filterNot { c -> c === m || c == m }) }; refresh() }
            }
        }.show()
    }

    // ----- header buttons -----
    override fun openVoice() { startActivity(android.content.Intent(this, AssistActivity::class.java)) }
    override fun openTasks() { nav.push("Tasks") { pgTasks(this, store, host, nav) } }
    override fun openSettings() { nav.push("Settings") { pgSettings(this, store, host, nav) { refresh() } } }

    override fun doSend() {
        val t = input.text.toString().trim()
        if (t.isEmpty()) return
        input.setText("")
        brain.send(t)
    }

    override fun onPage(open: Boolean) {}

    // ----- drawing -----
    private fun hex(c: Int) = String.format("#%06X", c and 0xFFFFFF)

    private var refreshQueued = false

    /** Many things ask for a redraw at once (every word of a reply, every saved change); this draws once per frame. */
    private fun refresh() {
        if (refreshQueued) return
        refreshQueued = true
        ticker.post { refreshQueued = false; drawNow() }
    }

    private fun drawNow() {
        val st = store.state
        val p = Palette.resolve(this, st)
        val pal = JSONObject()
            .put("bg", hex(p.bg)).put("sf", hex(p.sf)).put("ink", hex(p.ink)).put("mut", hex(p.mut))
            .put("ln", hex(p.ln)).put("ac", hex(p.ac)).put("acink", hex(p.acInk)).put("fs", p.fs.toDouble())

        val rows = JSONArray()
        var lastDay = ""
        var prev: ChatMessage? = null
        rowToChat.clear()
        val now = System.currentTimeMillis()
        for ((i, m) in st.chat.withIndex()) {
            val (nd, label) = sepLabelFor(m.ts, lastDay, now)
            lastDay = nd
            if (label != null) { rows.put(JSONObject().put("k", "ts").put("t", label)); prev = null }
            val me = m.who == "me"
            val cont = prev != null && prev.who == m.who && m.ts - prev.ts < 120000
            val src = if (!me && i == st.chat.lastIndex && !brain.busy) (brain.sources ?: "") else ""
            rowToChat[rows.length()] = m
            rows.put(JSONObject().put("k", "msg").put("me", me).put("cont", cont).put("typing", false).put("t", m.text).put("src", src))
            prev = m
        }
        val live = brain.streaming
        if (brain.busy && live != null) {
            val cont = prev != null && prev.who != "me"
            rows.put(JSONObject().put("k", "msg").put("me", false).put("cont", cont).put("typing", live.isEmpty()).put("t", live).put("src", ""))
        }
        render(JSONObject().put("rows", rows).put("st", brain.status).put("pal", pal))
        applyBackground()
        updateCards(st, p)
    }

    private var bgKey = ""
    private var bgReady = false

    private fun applyBackground() {
        val bg = bgView ?: return
        if (!bgReady) return
        val st = store.state
        val p = Palette.resolve(this, st)
        val scene = st.bg ?: "petals"
        val show = scene.isNotEmpty() && st.bgChat != false && nav.isEmpty
        val stop = st.unknown.optBoolean("bgSaverStop", false)
        val key = "$scene|$show|${p.dark}|${st.bgCalm ?: 1}|$stop"
        if (key == bgKey) return          // nothing about the background changed, leave the animation alone
        bgKey = key
        if (!show) { bg.stop(); bg.visibility = View.GONE; return }
        bg.visibility = View.VISIBLE
        bg.setScene(scene)
        bg.setDark(p.dark, true)
        bg.setCalm(st.bgCalm ?: 1)
        bg.setStopOnPowerSave(stop)
        bg.start()
    }

    private fun updateCards(st: AppState, p: ThemeColors) {
        val key = when {
            brain.needBrainFor != null -> "nb:" + brain.needBrainFor
            brain.error != null -> "er:" + brain.error
            st.chat.isEmpty() && st.onboarded && !brain.busy -> "empty:" + st.name
            else -> ""
        }
        if (key == cardKey) return
        cardKey = key
        cardHost.removeAllViews()
        val v: View? = when {
            brain.needBrainFor != null -> needBrain(this, store, host, nav, pendingText = brain.needBrainFor, onReadyToAnswer = { text -> brain.send(text) })
            brain.error != null -> errorCard(this, store, host, nav, brain.error, onRetry = { brain.retry() }, onDismiss = { brain.clearError() })
            key.startsWith("empty:") -> renderEmpty(this, p, st.name, onPrefill = { input.setText(it); input.setSelection(input.text.length) }, onSend = { brain.send(it) })
            else -> null
        }
        if (v != null) cardHost.addView(v)
        cardHost.visibility = if (v != null) View.VISIBLE else View.GONE
    }

    // ----- lifecycle -----
    override fun onRequestPermissionsResult(rc: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(rc, p, r)
        if (rc == 6 && ::nav.isInitialized && !nav.isEmpty) nav.refresh()   // show the new location switch state
    }

    override fun onResume() {
        super.onResume()
        if (::store.isInitialized) { store.reload(); bgKey = ""; applyBackground(); brain.syncMessages() }
        ticker.removeCallbacks(dueTick)
        ticker.postDelayed(dueTick, 3000)
    }

    override fun onPause() {
        ticker.removeCallbacks(dueTick)
        bgView?.stop()
        super.onPause()
    }

    override fun onDestroy() {
        unsub?.invoke()
        JsBus.sink = null
        super.onDestroy()
    }

    override fun onBackPressed() {
        if (::nav.isInitialized && !nav.isEmpty) nav.pop() else super.onBackPressed()
    }
}
