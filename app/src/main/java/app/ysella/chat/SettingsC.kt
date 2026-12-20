package app.ysella.chat

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.TimeZone

internal fun copyText(context: Context, host: Host, nav: Nav, text: String) {
    try {
        host.copy(text)
    } catch (_: Throwable) {
        try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Ysella", text))
        } catch (_: Throwable) {}
    }
    nav.toast("Copied")
}

private fun pageCol(context: Context): LinearLayout = LinearLayout(context).apply {
    orientation = LinearLayout.VERTICAL
    layoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    )
}

private fun fmtLocal(ts: Long): String =
    fmt(ts, TimeZone.getDefault(), Locale.getDefault())

private fun formatClockTime(tsMs: Long): String =
    Instant.ofEpochMilli(tsMs)
        .atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault()))

private fun bindAutoSave(
    edit: EditText,
    initialValue: String,
    maxLen: Int,
    onCommit: (value: String, showToast: Boolean) -> Unit
) {
    var lastSaved = initialValue
    fun commit(showToast: Boolean) {
        val next = edit.text.toString().trim().take(maxLen)
        if (next != lastSaved) {
            lastSaved = next
            onCommit(next, showToast)
        }
    }
    val origFocus = edit.onFocusChangeListener
    edit.setOnFocusChangeListener { v, hasFocus ->
        origFocus?.onFocusChange(v, hasFocus)
        if (!hasFocus) commit(showToast = true)
    }
    edit.setOnEditorActionListener { _, actionId, _ ->
        if (actionId == EditorInfo.IME_ACTION_DONE) {
            commit(showToast = true)
            false
        } else {
            false
        }
    }
    edit.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) {}
        override fun onViewDetachedFromWindow(v: View) {
            commit(showToast = false)
        }
    })
}

/**
 * Profile settings screen matching pgProfile(b) in index.html.
 */
fun pgProfile(
    context: Context,
    store: Store,
    host: Host,
    nav: Nav
): View {
    val s = store.state
    val p = Palette.resolve(context, s)

    val nm = inp(
        context, p,
        type = InputKind.TEXT,
        placeholder = "Your name",
        value = s.name,
        maxLength = 24,
        capitalizeWords = true
    )
    bindAutoSave(nm, s.name, 24) { v, toastNow ->
        store.update { it.copy(name = v) }
        if (toastNow) nav.toast("Saved")
    }

    val ab = inp(
        context, p,
        type = InputKind.MULTILINE,
        placeholder = "Work, hobbies, anything Ysella should know",
        value = s.about,
        maxLength = 300,
        rows = 3
    )
    bindAutoSave(ab, s.about, 300) { v, toastNow ->
        store.update { it.copy(about = v) }
        if (toastNow) nav.toast("Saved")
    }

    val lg = inp(
        context, p,
        type = InputKind.TEXT,
        placeholder = "Same as I write",
        value = s.lang,
        maxLength = 30,
        capitalizeWords = true
    )
    bindAutoSave(lg, s.lang, 30) { v, toastNow ->
        store.update { it.copy(lang = v) }
        if (toastNow) nav.toast("Saved")
    }

    val curLen = s.len.ifEmpty { "normal" }

    return pageCol(context).apply {
        addView(
            sec(
                context, p, "About you",
                fld(context, p, "Name", nm),
                fld(context, p, "About you", ab),
                isFirst = true
            )
        )

        addView(
            sec(
                context, p, "Replies",
                cap(context, p, "Length"),
                seg(
                    context, p,
                    options = listOf("short" to "Short", "normal" to "Normal", "long" to "Long"),
                    current = curLen
                ) { v ->
                    store.update { it.copy(len = v) }
                    nav.refresh()
                },
                cap(context, p, "Emoji"),
                seg(
                    context, p,
                    options = listOf(0 to "Never", 1 to "Sometimes", 2 to "Often"),
                    current = s.emoji
                ) { v ->
                    store.update { it.copy(emoji = v) }
                    nav.refresh()
                },
                fld(context, p, "Language", lg)
            )
        )

        addView(
            sec(
                context, p, "Typing",
                tog(
                    context, p,
                    title = "Enter sends",
                    sub = "Off: Enter starts a new line",
                    on = s.enterSends,
                    host = host,
                    hapticsEnabled = s.haptics
                ) { v ->
                    store.update { it.copy(enterSends = v) }
                }
            )
        )

        addView(
            sec(
                context, p, "Chat",
                li(
                    context, p, "Share conversation",
                    chevron = false,
                    onClick = {
                        val cur = store.state
                        val whoMe = cur.name.ifEmpty { "Me" }
                        val text = cur.chat.joinToString("\n\n") { c ->
                            "${if (c.who == "me") whoMe else "Ysella"}: ${c.text}"
                        }
                        if (text.isEmpty()) {
                            nav.toast("Nothing to share yet")
                            return@li
                        }
                        try {
                            host.shareText(text)
                        } catch (_: Throwable) {
                            copyText(context, host, nav, text)
                        }
                    }
                )
            )
        )
    }
}

/**
 * Personality presets, blends of up to three, 18+ confirmation, and custom styles
 * matching pgStyles(b) in index.html.
 */
fun pgStyles(
    context: Context,
    store: Store,
    host: Host,
    nav: Nav
): View {
    val s = store.state
    val p = Palette.resolve(context, s)
    val all = allStyles(s.custom)
    val sel = LinkedHashSet(effectiveStyleKeys(s).filter { it in all })
    if (sel.isEmpty()) sel.add("warm")

    val msgSlot = FrameLayout(context).apply {
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    fun showErr(text: String) {
        msgSlot.removeAllViews()
        msgSlot.addView(msgBox(context, p, text, MsgKind.BAD))
    }

    fun applySelection(adultUnlocked: Boolean = s.adult, customList: List<CustomStyle> = s.custom) {
        val nextStyles = sel.toList()
        store.update {
            it.copy(
                styles = nextStyles,
                raw = emptyList(),
                adult = adultUnlocked,
                custom = customList
            )
        }
        nav.toast(curStyle(nextStyles, customList).n)
        nav.refresh()
    }

    val chipFlow = ChipFlowLayout(context)
    for ((k, st) in all) {
        val on = k in sel
        var confirmArmed = false
        val baseLabel = st.n + if (st.adult) " (18+)" else ""
        lateinit var chipView: TextView
        chipView = chip(context, p, baseLabel, on) {
            if (on) {
                if (sel.size == 1) {
                    showErr("Keep at least one.")
                    return@chip
                }
                sel.remove(k)
                applySelection()
                return@chip
            }
            if (sel.size >= 3) {
                showErr("Three at most. Remove one first.")
                return@chip
            }
            var adultNow = s.adult
            if (st.adult && !adultNow) {
                if (!confirmArmed) {
                    confirmArmed = true
                    chipView.text = "Tap again to confirm you are 18 or older"
                    return@chip
                }
                adultNow = true
            }
            sel.add(k)
            applySelection(adultUnlocked = adultNow)
        }
        chipFlow.addView(chipView)
    }

    val customChildren = ArrayList<View>()
    for (custom in s.custom) {
        customChildren.add(
            li(
                context, p,
                label = custom.n,
                sub = custom.d,
                chevron = false,
                trailing = tbtn(context, p, "Delete", danger = true) {
                    val nextCustom = s.custom.filter { it.k != custom.k }
                    sel.remove(custom.k)
                    if (sel.isEmpty()) sel.add("warm")
                    applySelection(customList = nextCustom)
                }
            )
        )
    }
    customChildren.add(
        adv(context, p, "Create a personality") { box ->
            val nm = inp(context, p, InputKind.TEXT, placeholder = "Name", maxLength = 24)
            val ds = inp(context, p, InputKind.TEXT, placeholder = "How does she act?", maxLength = 160)
            val addBtn = btn(context, p, "Add", BtnKind.PRI, block = true) {
                val n = nm.text.toString().trim().take(24)
                val d = ds.text.toString().trim().take(160)
                if (n.isEmpty() || d.length < 8) {
                    nav.toast("Add a name and a description of 8+ characters")
                    return@btn
                }
                if (s.custom.size >= 8) {
                    nav.toast("Up to 8. Delete one first.")
                    return@btn
                }
                val k = "c${System.currentTimeMillis()}"
                val nextCustom = s.custom + CustomStyle(k = k, n = n, d = d)
                if (sel.size < 3) sel.add(k)
                applySelection(customList = nextCustom)
            }.apply {
                (layoutParams as LinearLayout.LayoutParams).topMargin = dp(context, 14)
            }
            box.addView(fld(context, p, "Name", nm))
            box.addView(fld(context, p, "Description", ds))
            box.addView(addBtn)
        }
    )

    return pageCol(context).apply {
        addView(lead(context, p, "Choose up to three. Ysella blends them into one voice."))
        addView(chipFlow)
        addView(msgSlot)
        addView(sec(context, p, "Your own", *customChildren.toTypedArray()))
    }
}

private fun forgetRow(
    context: Context,
    p: ThemeColors,
    text: String,
    onForget: () -> Unit
): LinearLayout = li(
    context, p,
    label = text,
    chevron = false,
    trailing = tbtn(context, p, "Forget", danger = true, onClick = onForget)
)

/**
 * Memory management screen (facts, likes/dislikes, recent notes, conversation summary,
 * and clear actions) matching pgMemory(b) in index.html.
 */
fun pgMemory(
    context: Context,
    store: Store,
    host: Host,
    nav: Nav
): View {
    val s = store.state
    val p = Palette.resolve(context, s)
    val col = pageCol(context)

    col.addView(
        sec(
            context, p, "",
            tog(
                context, p,
                title = "Learn from our chats",
                sub = "Names, likes and plans you mention",
                on = !s.nolearn,
                host = host,
                hapticsEnabled = s.haptics
            ) { v ->
                store.update { it.copy(nolearn = !v) }
            },
            isFirst = true
        )
    )

    val factChildren = ArrayList<View>()
    if (s.facts.isEmpty()) {
        factChildren.add(
            emptyBox(context, p, "Nothing yet. Say “remember that…” or tell Ysella what you like.")
        )
    } else {
        s.facts.forEachIndexed { idx, fact ->
            factChildren.add(
                forgetRow(context, p, fact) {
                    store.update { cur ->
                        cur.copy(facts = cur.facts.filterIndexed { i, _ -> i != idx })
                    }
                    nav.refresh()
                }
            )
        }
    }
    val addInput = inp(context, p, InputKind.TEXT, placeholder = "Add something", maxLength = 80)
    val addBtn = btn(context, p, "Add", BtnKind.SEC, block = true) {
        val v = addInput.text.toString().trim()
        if (v.isEmpty()) return@btn
        store.update { cur ->
            val next = if (v in cur.facts) cur.facts else (cur.facts + v).takeLast(40)
            cur.copy(facts = next)
        }
        nav.refresh()
    }.apply {
        (layoutParams as LinearLayout.LayoutParams).topMargin = dp(context, 10)
    }
    factChildren.add(fld(context, p, "Add", addInput))
    factChildren.add(addBtn)
    col.addView(sec(context, p, "Remembered", *factChildren.toTypedArray()))

    if (s.notes.isNotEmpty()) {
        val noteRows = s.notes.mapIndexed { idx, n ->
            forgetRow(context, p, n.text) {
                store.update { cur ->
                    cur.copy(notes = cur.notes.filterIndexed { i, _ -> i != idx })
                }
                nav.refresh()
            }
        }
        col.addView(sec(context, p, "Recent, forgotten after 2 days", *noteRows.toTypedArray()))
    }

    if (s.summary.isNotEmpty()) {
        col.addView(
            sec(
                context, p, "Conversation notes",
                note2(context, p, s.summary),
                btn(context, p, "Clear notes", BtnKind.GHOST) {
                    store.update { it.copy(summary = "", raw = emptyList()) }
                    nav.refresh()
                }
            )
        )
    }

    col.addView(
        sec(
            context, p, "",
            arm(context, p, "Forget everything") {
                store.update {
                    it.copy(
                        facts = emptyList(),
                        notes = emptyList(),
                        summary = "",
                        raw = emptyList()
                    )
                }
                nav.toast("Memory cleared")
                nav.refresh()
            }
        )
    )

    return col
}

/**
 * Tasks & reminders screen (add, repeat, mark done/undone, snooze, delete, completed section)
 * matching pgTasks(b) in index.html.
 */
fun pgTasks(
    context: Context,
    store: Store,
    host: Host,
    nav: Nav
): View {
    val s = store.state
    val p = Palette.resolve(context, s)
    val now = System.currentTimeMillis()
    val tz = TimeZone.getDefault()
    val locale = Locale.getDefault()
    var rep = 0

    val taskInput = inp(
        context, p,
        type = InputKind.TEXT,
        placeholder = "Call mom at 6pm",
        maxLength = 120,
        capitalizeSentences = true
    )

    val segSlot = FrameLayout(context).apply {
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    fun drawSeg() {
        segSlot.removeAllViews()
        segSlot.addView(
            seg(
                context, p,
                options = listOf(0 to "Once", 1 to "Daily", 7 to "Weekly"),
                current = rep
            ) { v ->
                rep = v
                drawSeg()
            }
        )
    }
    drawSeg()

    fun addNewTask() {
        val raw = taskInput.text.toString().trim()
        if (raw.isEmpty()) return
        val parsed = parseTask(
            raw = raw,
            nowMs = System.currentTimeMillis(),
            tz = tz,
            settings = TaskSettings(
                repeatOverride = if (rep != 0) rep else null,
                locale = locale
            )
        )
        val task = parsed.task
        store.update { it.copy(tasks = it.tasks + task) }
        if (task.due != 0L) {
            try {
                if (task.rep != 0) host.scheduleRep(task.id.toString(), task.due, task.text, task.rep)
                else host.schedule(task.id.toString(), task.due, task.text)
            } catch (_: Throwable) {}
        }
        nav.toast("Added")
        nav.refresh()
    }

    taskInput.setOnEditorActionListener { _, actionId, event ->
        if (actionId == EditorInfo.IME_ACTION_DONE ||
            (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
        ) {
            addNewTask()
            true
        } else {
            false
        }
    }

    val addBtn = btn(context, p, "Add", BtnKind.PRI, block = true) { addNewTask() }.apply {
        (layoutParams as LinearLayout.LayoutParams).topMargin = dp(context, 14)
    }

    val col = pageCol(context)
    col.addView(
        sec(
            context, p, "New reminder",
            fld(context, p, "What and when", taskInput),
            segSlot,
            addBtn,
            note2(context, p, "Try “drink water in 10 minutes” or “gym tomorrow at 7am”."),
            isFirst = true
        )
    )

    val openTasks = s.tasks
        .filter { !it.done }
        .sortedBy { if (it.due != 0L) it.due else 9_000_000_000_000_000L }
    val doneTasks = s.tasks.filter { it.done }

    val openChildren = ArrayList<View>()
    if (openTasks.isEmpty()) {
        openChildren.add(emptyBox(context, p, "Nothing pending."))
    } else {
        for (t in openTasks) {
            val isLate = t.due != 0L && t.due < now
            val repTag = when (t.rep) {
                1 -> " · daily"
                7 -> " · weekly"
                else -> ""
            }
            val subText = dueLabel(t, tz, locale) + repTag

            val actionsRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                if (isLate) {
                    addView(
                        tbtn(context, p, "Snooze", danger = false) {
                            val snoozeDue = System.currentTimeMillis() + 3_600_000L
                            if (t.rep > 0) {
                                try { host.schedule("${t.id}s", snoozeDue, t.text) } catch (_: Throwable) {}
                            } else {
                                store.update { cur ->
                                    cur.copy(
                                        tasks = cur.tasks.map { item ->
                                            if (item.id == t.id) item.copy(due = snoozeDue, fired = false) else item
                                        }
                                    )
                                }
                                try { host.scheduleRep(t.id.toString(), snoozeDue, t.text, 0) } catch (_: Throwable) {}
                            }
                            nav.toast("Snoozed for 1 hour")
                            nav.refresh()
                        }
                    )
                }
                addView(
                    tbtn(context, p, "Delete", danger = true) {
                        store.update { cur -> cur.copy(tasks = cur.tasks.filter { it.id != t.id }) }
                        try { host.cancel(t.id.toString()) } catch (_: Throwable) {}
                        nav.refresh()
                    }
                )
            }

            val ck = checkCircle(context, p, checked = false, contentDesc = "Mark done") {
                hapticTap(host, store.state.haptics)
                if (t.rep > 0) {
                    val advanced = advance(t, System.currentTimeMillis(), tz)
                    store.update { cur ->
                        cur.copy(tasks = cur.tasks.map { item -> if (item.id == t.id) advanced else item })
                    }
                    try {
                        host.scheduleRep(advanced.id.toString(), advanced.due, advanced.text, advanced.rep)
                    } catch (_: Throwable) {}
                    nav.toast("Next: ${fmt(advanced.due, tz, locale)}")
                } else {
                    store.update { cur ->
                        cur.copy(tasks = cur.tasks.map { item -> if (item.id == t.id) item.copy(done = true) else item })
                    }
                    try { host.cancel(t.id.toString()) } catch (_: Throwable) {}
                }
                nav.refresh()
            }

            val row = li(
                context, p,
                label = t.text,
                sub = subText,
                chevron = false,
                leading = ck,
                trailing = actionsRow
            )
            if (isLate) {
                val textCol = row.getChildAt(1) as? LinearLayout
                val subTv = textCol?.getChildAt(1) as? TextView
                subTv?.setTextColor(p.bad)
            }
            openChildren.add(row)
        }
    }
    col.addView(sec(context, p, "To do", *openChildren.toTypedArray()))

    if (doneTasks.isNotEmpty()) {
        col.addView(
            sec(
                context, p, "",
                adv(context, p, "Completed (${doneTasks.size})") { box ->
                    doneTasks.forEachIndexed { idx, t ->
                        if (idx > 0) {
                            box.addView(
                                View(context).apply { setBackgroundColor(p.ln) },
                                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(context, 1))
                            )
                        }
                        val ck = checkCircle(context, p, checked = true, contentDesc = "Mark not done") {
                            store.update { cur ->
                                cur.copy(
                                    tasks = cur.tasks.map { item ->
                                        if (item.id == t.id) item.copy(done = false) else item
                                    }
                                )
                            }
                            if (t.due > System.currentTimeMillis()) {
                                try { host.scheduleRep(t.id.toString(), t.due, t.text, t.rep) } catch (_: Throwable) {}
                            }
                            nav.refresh()
                        }
                        val row = li(
                            context, p,
                            label = t.text,
                            chevron = false,
                            leading = ck,
                            strikeLabel = true
                        ).apply {
                            setPadding(0, dp(context, Palette.ROW_PAD_V), 0, dp(context, Palette.ROW_PAD_V))
                        }
                        box.addView(row)
                    }
                    box.addView(
                        btn(context, p, "Clear completed", BtnKind.GHOST) {
                            store.update { cur -> cur.copy(tasks = cur.tasks.filter { !it.done }) }
                            nav.refresh()
                        }
                    )
                }
            )
        )
    }

    return col
}

/**
 * Scratchpad notes screen matching pgPad(b) in index.html.
 */
fun pgPad(
    context: Context,
    store: Store,
    host: Host,
    nav: Nav
): View {
    val p = Palette.resolve(context, store.state)
    val ta = inp(
        context, p,
        type = InputKind.MULTILINE,
        placeholder = "Write a note",
        maxLength = 500,
        rows = 3
    )
    val out = pageCol(context)

    fun drawNotes() {
        out.removeAllViews()
        val pad = store.state.pad
        if (pad.isEmpty()) {
            out.addView(cap(context, p, "No notes yet."))
            return
        }
        val rows = ArrayList<View>(pad.size)
        for (origIdx in pad.indices.reversed()) {
            val n = pad[origIdx]
            val actions = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(tbtn(context, p, "Copy", danger = false) { copyText(context, host, nav, n.text) })
                addView(
                    tbtn(context, p, "Delete", danger = true) {
                        store.update { cur ->
                            cur.copy(pad = cur.pad.filterIndexed { i, _ -> i != origIdx })
                        }
                        drawNotes()
                    }
                )
            }
            rows.add(
                li(
                    context, p,
                    label = n.text,
                    sub = fmtLocal(n.ts),
                    chevron = false,
                    trailing = actions
                )
            )
        }
        out.addView(sec(context, p, "Notes", *rows.toTypedArray()))
    }

    val saveBtn = btn(context, p, "Save note", BtnKind.PRI, block = true) {
        val text = ta.text.toString().trim()
        if (text.isEmpty()) return@btn
        store.update { cur ->
            val next = (cur.pad + PadNote(text.take(500), System.currentTimeMillis())).takeLast(100)
            cur.copy(pad = next)
        }
        ta.setText("")
        drawNotes()
        nav.toast("Saved")
    }.apply {
        (layoutParams as LinearLayout.LayoutParams).topMargin = dp(context, 12)
    }

    drawNotes()
    return pageCol(context).apply {
        addView(fld(context, p, "New note", ta))
        addView(saveBtn)
        addView(out)
    }
}

/**
 * Chat search screen matching pgSearch(b) in index.html.
 */
fun pgSearch(
    context: Context,
    store: Store,
    host: Host,
    nav: Nav
): View {
    val p = Palette.resolve(context, store.state)
    val q = inp(context, p, InputKind.SEARCH, placeholder = "Search this conversation")
    val out = pageCol(context)

    fun runSearch() {
        out.removeAllViews()
        val query = q.text.toString().trim().lowercase(Locale.getDefault())
        if (query.isEmpty()) {
            out.addView(cap(context, p, "Searches your last 80 messages."))
            return
        }
        val hits = store.state.chat
            .filter { it.text.lowercase(Locale.getDefault()).contains(query) }
            .takeLast(30)
            .asReversed()
        if (hits.isEmpty()) {
            out.addView(cap(context, p, "Nothing found."))
            return
        }
        val rows = hits.map { m ->
            val label = if (m.text.length > 140) m.text.take(140) + "…" else m.text
            val sub = "${if (m.who == "me") "You" else "Ysella"} · ${fmtLocal(m.ts)}"
            li(context, p, label = label, sub = sub, chevron = false)
        }
        out.addView(sec(context, p, "Matches", *rows.toTypedArray()))
    }

    q.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { runSearch() }
        override fun afterTextChanged(s: Editable?) {}
    })

    runSearch()
    return pageCol(context).apply {
        addView(fld(context, p, "Search", q))
        addView(out)
    }
}

/**
 * Voice assistant history list matching pgHistory(b) in index.html.
 */
fun pgHistory(
    context: Context,
    store: Store,
    host: Host,
    nav: Nav
): View {
    val s = store.state
    val p = Palette.resolve(context, s)
    val col = pageCol(context)

    col.addView(
        sec(
            context, p, "",
            tog(
                context, p,
                title = "Save voice assistant history",
                sub = "Kept on this phone only, and included in your backup.",
                on = s.vhistOn != false,
                host = host,
                hapticsEnabled = s.haptics
            ) { v ->
                store.update { it.copy(vhistOn = v) }
            },
            isFirst = true
        )
    )

    if (s.vhist.isEmpty()) {
        col.addView(
            note2(context, p, "Nothing here yet. Conversations you have in the voice sheet will show up here.")
        )
        return col
    }

    val rows = s.vhist.asReversed().map { h ->
        val first = (h.turns.firstOrNull { it.who == "me" } ?: h.turns.firstOrNull())?.text ?: "Conversation"
        val label = if (first.length > 70) first.take(70) + "…" else first
        val sub = "${fmtLocal(h.ts)} · ${h.turns.size} messages"
        li(context, p, label = label, sub = sub) {
            nav.push("Conversation") { pgConvo(context, store, host, nav, h) }
        }
    }
    col.addView(sec(context, p, "Conversations", *rows.toTypedArray()))
    col.addView(
        arm(context, p, "Clear voice history") {
            store.update { it.copy(vhist = emptyList()) }
            nav.refresh()
        }
    )
    return col
}

/**
 * Single voice assistant conversation view with copy and delete matching pgConvo(b, h) in index.html.
 */
fun pgConvo(
    context: Context,
    store: Store,
    host: Host,
    nav: Nav,
    session: VoiceHistorySession
): View {
    val p = Palette.resolve(context, store.state)

    val turnViews = session.turns.map { t ->
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 2), dp(context, 10), dp(context, 2), 0)
            addView(TextView(context).apply {
                text = (if (t.who == "me") "You" else "Ysella").uppercase(Locale.getDefault())
                setTextColor(p.mut)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(11f, p.fs))
                typeface = Typeface.DEFAULT_BOLD
                letterSpacing = 0.08f
                setPadding(0, 0, 0, dp(context, 2))
            })
            addView(TextView(context).apply {
                text = t.text
                setTextColor(p.ink)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(16f, p.fs))
                setLineSpacing(0f, 1.35f)
                setPadding(0, 0, 0, dp(context, 10))
            })
            addView(
                View(context).apply { setBackgroundColor(p.ln) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(context, 1))
            )
        }
    }

    val copyBtn = btn(context, p, "Copy", BtnKind.SEC, block = true) {
        val transcript = session.turns.joinToString("\n") { t ->
            "${if (t.who == "me") "You: " else "Ysella: "}${t.text}"
        }
        copyText(context, host, nav, transcript)
    }.apply {
        (layoutParams as LinearLayout.LayoutParams).topMargin = dp(context, 14)
    }

    val delBtn = arm(context, p, "Delete this conversation") {
        store.update { cur ->
            val idx = cur.vhist.indexOfFirst { it === session }.takeIf { it >= 0 }
                ?: cur.vhist.indexOfFirst { it.ts == session.ts && it.turns == session.turns }
            if (idx >= 0) cur.copy(vhist = cur.vhist.filterIndexed { i, _ -> i != idx }) else cur
        }
        nav.pop()
        nav.refresh()
    }

    return pageCol(context).apply {
        addView(sec(context, p, "", *turnViews.toTypedArray(), isFirst = true))
        addView(copyBtn)
        addView(delBtn)
    }
}

/**
 * Focus timer screen matching pgFocus(b) in index.html.
 */
fun pgFocus(
    context: Context,
    store: Store,
    host: Host,
    nav: Nav
): View {
    val root = pageCol(context)
    var minutes = 25

    fun draw() {
        root.removeAllViews()
        val s = store.state
        val p = Palette.resolve(context, s)
        val focusEnd = s.focusEnd ?: 0L

        if (focusEnd > System.currentTimeMillis()) {
            val stopBtn = btn(context, p, "Stop", BtnKind.SEC, block = true) {
                store.update { it.copy(focusEnd = 0L) }
                try { host.cancel("focus") } catch (_: Throwable) {}
                draw()
            }.apply {
                (layoutParams as LinearLayout.LayoutParams).topMargin = dp(context, 14)
            }
            root.addView(
                sec(
                    context, p, "Running",
                    li(context, p, "Ends at", value = formatClockTime(focusEnd), chevron = false),
                    stopBtn,
                    isFirst = true
                )
            )
            return
        }

        val startBtn = btn(context, p, "Start", BtnKind.PRI, block = true) {
            val endMs = System.currentTimeMillis() + minutes * 60_000L
            store.update { it.copy(focusEnd = endMs) }
            try {
                host.schedule("focus", endMs, "Focus session finished. Take a short break.")
            } catch (_: Throwable) {}
            draw()
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(context, 14)
        }

        root.addView(
            sec(
                context, p, "Focus timer",
                cap(context, p, "Ysella sends one notification when the time is up."),
                seg(
                    context, p,
                    options = listOf(15 to "15 min", 25 to "25 min", 45 to "45 min", 60 to "60 min"),
                    current = minutes
                ) { v ->
                    minutes = v
                    draw()
                },
                startBtn,
                isFirst = true
            )
        )
    }

    draw()
    return root
}
