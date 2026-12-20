package app.ysella.chat

import android.content.Context
import android.graphics.Typeface
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale

private val ONBOARD_STYLE_KEYS = listOf(
    "warm", "funny", "calm", "upbeat", "shy", "tough", "wise", "snappy"
)

private val ONBOARD_BRAIN_OPTIONS = listOf(
    Triple("model", "Built-in model", "Recommended. Downloads once (547 MB), then works offline."),
    Triple("gemini", "Gemini", "Smarter. Needs your own free key."),
    Triple("groq", "Groq", "Very fast. Needs your own free key."),
    Triple("later", "Later", "Ysella will ask again when you send your first message.")
)

/**
 * Builds the exact post-onboarding welcome line when chat is empty, matching onboard() in index.html.
 */
fun onboardingGreeting(state: AppState, host: Host): String? {
    if (state.chat.isNotEmpty()) return null
    val cfg = parseAiConfig(try { host.getAi() } catch (_: Throwable) { null })
    val ls = try { host.llmStatus() } catch (_: Throwable) { "none" }
    val aiOn = cfg.aiOn(ls)
    val dling = parseDownloadStatus(try { host.downloadStatus() } catch (_: Throwable) { null }).active
    val namePart = if (state.name.isNotEmpty()) ", ${state.name}" else ""
    val tail = when {
        aiOn -> " What’s on your mind?"
        dling -> " My model is downloading. Settings > Brain shows the progress."
        else -> " Send me a message and I will help you set up a model."
    }
    return "Hello$namePart. I’m Ysella.$tail"
}

/**
 * Controller handle returned by onboard() so the host Activity can route Back presses
 * (step 3 -> 2 -> 1 -> 0; returns false on step 0, matching window.onBack in index.html).
 */
class OnboardingSession internal constructor(
    val view: View,
    private val handleBack: () -> Boolean
) {
    fun onBack(): Boolean = handleBack()
}

/**
 * First-run 4-step onboarding flow matching onboard() in index.html.
 * Returns an [OnboardingSession] exposing the View (suitable for Nav.pushFull or a ScrollView)
 * and onBack() step navigation.
 */
fun onboard(
    context: Context,
    store: Store,
    host: Host,
    onFinish: (welcomeMessage: String?) -> Unit
): OnboardingSession {
    val root = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, dp(context, 20), 0, 0)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
    }

    var step = 0
    var brainChoice = ""

    fun finish() {
        store.update { it.copy(onboarded = true) }
        syncCheckin(store.state, host)
        val greeting = onboardingGreeting(store.state, host)
        store.update { it.copy(last = System.currentTimeMillis()) }
        onFinish(greeting)
    }

    fun stepLabel(p: ThemeColors, n: Int): TextView = TextView(context).apply {
        text = "Step $n of 4".uppercase(Locale.getDefault())
        setTextColor(p.mut)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(12f, p.fs))
        typeface = Typeface.DEFAULT_BOLD
        letterSpacing = 0.09f
    }

    fun heading(p: ThemeColors, text: String): TextView = TextView(context).apply {
        this.text = text
        setTextColor(p.ink)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(30f, p.fs))
        typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        letterSpacing = -0.02f
        setLineSpacing(0f, 1.15f)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(context, 6)
            bottomMargin = dp(context, 8)
        }
    }

    fun obLead(p: ThemeColors, text: String): TextView = lead(context, p, text).apply {
        (layoutParams as LinearLayout.LayoutParams).apply {
            topMargin = 0
            bottomMargin = dp(context, 8)
        }
    }

    fun fillSpacer(): View = View(context).apply {
        minimumHeight = dp(context, 20)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            0,
            1f
        )
    }

    fun nextButton(p: ThemeColors, label: String, disabled: Boolean = false, onClick: () -> Unit): TextView =
        btn(context, p, label, BtnKind.PRI, block = true, enabled = !disabled, onClick = onClick).apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(context, 4)
        }

    lateinit var render: () -> Unit
    render = {
        root.removeAllViews()
        val s = store.state
        val p = Palette.resolve(context, s)

        when (step) {
            0 -> {
                root.addView(stepLabel(p, 1))
                root.addView(TextView(context).apply {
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
                })
                root.addView(obLead(p, "A private companion for conversation and reminders."))

                val nameInput = inp(
                    context, p,
                    type = InputKind.TEXT,
                    placeholder = "Your name",
                    value = s.name,
                    maxLength = 24,
                    capitalizeWords = true
                )
                val contBtn = nextButton(
                    p,
                    label = "Continue",
                    disabled = nameInput.text.toString().trim().isEmpty()
                ) {
                    val trimmed = nameInput.text.toString().trim().take(24)
                    store.update { it.copy(name = trimmed) }
                    step = 1
                    render()
                }
                nameInput.addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(cs: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun onTextChanged(cs: CharSequence?, a: Int, b: Int, c: Int) {
                        setBtnEnabled(contBtn, cs?.toString()?.trim()?.isNotEmpty() == true)
                    }
                    override fun afterTextChanged(e: Editable?) {}
                })

                val skipBtn = btn(context, p, "Skip", BtnKind.GHOST, block = true) {
                    step = 0
                    finish()
                }.apply {
                    (layoutParams as LinearLayout.LayoutParams).topMargin = dp(context, 4)
                }

                root.addView(fld(context, p, "What should she call you?", nameInput))
                root.addView(fillSpacer())
                root.addView(contBtn)
                root.addView(skipBtn)
            }

            1 -> {
                root.addView(stepLabel(p, 2))
                root.addView(heading(p, "Her personality"))
                root.addView(obLead(p, "Choose up to three. You can change this later."))

                val initialKeys = (s.styles ?: listOf("warm")).filter { it in STYLES }
                val sel = LinkedHashSet(if (initialKeys.isNotEmpty()) initialKeys else listOf("warm"))
                val flow = ChipFlowLayout(context)
                for (k in ONBOARD_STYLE_KEYS) {
                    val st = STYLES[k] ?: continue
                    val on = k in sel
                    flow.addView(
                        chip(context, p, st.n, on) {
                            if (on) {
                                if (sel.size > 1) sel.remove(k)
                            } else if (sel.size < 3) {
                                sel.add(k)
                            }
                            store.update { it.copy(styles = sel.toList()) }
                            render()
                        }
                    )
                }

                root.addView(flow)
                root.addView(fillSpacer())
                root.addView(nextButton(p, "Continue") {
                    step = 2
                    render()
                })
            }

            2 -> {
                root.addView(stepLabel(p, 3))
                root.addView(heading(p, "Her brain"))
                root.addView(obLead(p, "Ysella replies through a model. Pick one now or later in Settings."))

                val cur = brainChoice.ifEmpty { "model" }
                val rows = ONBOARD_BRAIN_OPTIONS.map { (k, name, desc) ->
                    choice(context, p, name, desc, cur == k) {
                        brainChoice = k
                        render()
                    }
                }
                val card = grp(context, p, rows).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply {
                        topMargin = dp(context, 10)
                    }
                }
                root.addView(card)

                var keyInput: EditText? = null
                if (cur == "gemini" || cur == "groq") {
                    val ki = inp(
                        context, p,
                        type = InputKind.PASSWORD,
                        placeholder = if (cur == "groq") "Starts with gsk_" else "Starts with AIza"
                    )
                    keyInput = ki
                    root.addView(fld(context, p, "API key", ki))
                    root.addView(
                        btn(context, p, "Get a free key", BtnKind.GHOST) {
                            val url = if (cur == "groq") {
                                "https://console.groq.com/keys"
                            } else {
                                "https://aistudio.google.com/apikey"
                            }
                            try { host.openUrl(url) } catch (_: Throwable) {}
                        }.apply {
                            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(context, 4)
                        }
                    )
                }

                val errSlot = FrameLayout(context).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                }
                root.addView(errSlot)
                root.addView(fillSpacer())
                root.addView(nextButton(p, "Continue") {
                    val cfg = parseAiConfig(try { host.getAi() } catch (_: Throwable) { null })
                    try {
                        val kv = keyInput?.text?.toString()?.trim().orEmpty()
                        if (cur == "gemini" && kv.isNotEmpty()) {
                            host.useGemini(kv, cfg.model)
                        } else if (cur == "groq" && kv.isNotEmpty()) {
                            host.useGroq(kv, cfg.qmodel)
                        } else if (cur == "model") {
                            val ok = startModelDownload(host, MODELS[0]) { e ->
                                errSlot.removeAllViews()
                                errSlot.addView(msgBox(context, p, e, MsgKind.BAD))
                            }
                            if (!ok) return@nextButton
                        }
                    } catch (_: Throwable) {}
                    step = 3
                    render()
                })
            }

            else -> {
                root.addView(stepLabel(p, 4))
                root.addView(heading(p, "Messages from Ysella"))
                root.addView(
                    obLead(p, "Ysella can text you first, as a notification. You can change this any time.")
                )

                val fromH = if (s.proFrom > 0) s.proFrom else 10
                val toH = if (s.proTo > 0) s.proTo else 21
                root.addView(
                    seg(
                        context, p,
                        options = listOf(0 to "Off", 1 to "Rarely", 2 to "Regular"),
                        current = s.proFreq
                    ) { v ->
                        store.update { it.copy(proFreq = v) }
                        try { host.setProactive(v, fromH, toH) } catch (_: Throwable) {}
                        render()
                    }
                )
                root.addView(fillSpacer())
                root.addView(nextButton(p, "Start") { finish() })
            }
        }
    }

    render()
    return OnboardingSession(
        view = root,
        handleBack = {
            if (step > 0) {
                step--
                render()
                true
            } else {
                false
            }
        }
    )
}
