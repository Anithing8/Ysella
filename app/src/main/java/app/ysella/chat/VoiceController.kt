package app.ysella.chat

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.floor

/** Single prosody-shaped utterance chunk sent to Android TTS or Piper local TTS. */
data class ProsodyPart(
    val t: String,
    val r: Double,
    val p: Double,
    val pause: Int
)

/** Snapshot of voice/assistant configuration read by VoiceController. */
data class VoiceConfig(
    val assist: Boolean = true,
    val hasVoice: Boolean = true,
    val speakReplies: Boolean = false,
    val voiceEngine: String = "",
    val hasVoiceKey: Boolean = false,
    val localTtsStatus: String = "none",
    val nvoice: String = "Leda",
    val rate: Double = 1.0,
    val vpause: Long = 0L,
    val capHit: Boolean = false,
    val ptt: Boolean = false,
    val style: ResolvedStyle = curStyle(listOf("warm"))
)

/** Immutable UI state emitted by VoiceController to VoiceSheetView (or unit tests). */
data class VoiceUiState(
    val voiceOn: Boolean = false,
    val listening: Boolean = false,
    val speaking: Boolean = false,
    val busy: Boolean = false,
    val dictating: Boolean = false,
    val muted: Boolean = false,
    val ptt: Boolean = false,
    val pttHolding: Boolean = false,
    val popupOpen: Boolean = false,
    val statusText: String = "",
    val displayText: String = "",
    val dictationText: String = ""
)

/**
 * Pure-Kotlin command/UI sink for VoiceController so the state machine can be unit-tested
 * without Android framework dependencies.
 */
interface VoiceHost {
    fun listen() {}
    fun stopListen() {}
    fun finishListen() {}
    fun stopSpeak() {}
    fun speakNatural(text: String, direction: String, voiceName: String) {}
    fun speakLocal(prosodyJson: String, rate: Float) {}
    fun speakPhone(prosodyJson: String): Boolean = true
    fun send(text: String, alts: List<String>) {}
    fun close() {}
    fun compactIfNeeded() {}
    fun onVpauseUpdated(vpauseMs: Long) {}
    fun onNote(text: String) {}
    fun onStateChanged(state: VoiceUiState) {}
    fun scheduleTick(delayMs: Long) {}
}

private val PROSODY_SPLIT_RE = Regex("[^.!?…]+(?:\\.\\.\\.|[.!?…])*")
private val PROSODY_QUESTION_RE = Regex("\\?\\s*\\z")
private val PROSODY_ELLIPSIS_RE = Regex("\\.\\.\\.|…")
private val PROSODY_SOFT_RE = Regex(
    "\\b(sorry|sad|miss|hurt|hard|tired|lonely|worried)\\b",
    RegexOption.IGNORE_CASE
)
private val PROSODY_BRIGHT_RE = Regex(
    "\\b(haha|hehe|lol|love|great|awesome|yay|congrats)\\b",
    RegexOption.IGNORE_CASE
)
private val PROSODY_CAPS_RE = Regex("\\A[A-Z\\s!?']{6,}\\z")

private val EMO_EXCITED_RE = Regex("!{2,}|[A-Z]{4,}")
private val EMO_LAUGH_RE = Regex("\\b(haha|hehe|lol)\\b", RegexOption.IGNORE_CASE)

private val CLEAN_MARKUP_RE = Regex("[*_`#~]")
private val CLEAN_WS_RE = Regex("\\s+")

private val STOP_RE = Regex(
    "\\A(?:ok(?:ay)? )?(?:stop|cancel|never ?mind|that'?s all|that is all|goodbye|good ?bye|bye(?: bye)?|close|exit|quit|be quiet|shut up)(?: now)?\\z",
    RegexOption.IGNORE_CASE
)
private val STOP_TRAIL_PUNCT_RE = Regex("[.!?,]+\\z")
private val STATUS_PREFIX_RE = Regex("\\A(?:Listening|Thinking|Looking)")

private val SPEECH_WHY: Map<String, String> = mapOf(
    "1" to "The speech service timed out.",
    "2" to "I could not reach the speech service. Check your connection, or turn off Best accuracy in Settings > Voice assistant.",
    "3" to "The microphone is not available right now.",
    "4" to "The speech service had a problem.",
    "9" to "Microphone permission is missing.",
    "10" to "The speech service is busy. Try again in a moment.",
    "11" to "The speech service disconnected.",
    "12" to "That language is not supported for speech.",
    "13" to "That language pack is not installed. Install it in your phone’s speech settings."
)

private fun round2(v: Double): Double = floor(v * 100.0 + 0.5) / 100.0

private fun isSpeechPictographic(cp: Int): Boolean = when (cp) {
    0x00A9, 0x00AE,
    0x203C, 0x2049,
    0x2122, 0x2139,
    in 0x2194..0x2199, in 0x21A9..0x21AA,
    in 0x231A..0x231B, 0x2328, 0x2388, 0x23CF, in 0x23E9..0x23F3, in 0x23F8..0x23FA,
    0x24C2,
    in 0x25AA..0x25AB, 0x25B6, 0x25C0, in 0x25FB..0x25FE,
    in 0x2600..0x2605, in 0x2607..0x2612, in 0x2614..0x2685, in 0x2690..0x2705,
    in 0x2708..0x2712, 0x2714, 0x2716, 0x271D, 0x2721, 0x2728,
    in 0x2733..0x2734, 0x2744, 0x2747, 0x274C, 0x274E, in 0x2753..0x2755,
    0x2757, in 0x2763..0x2767, in 0x2795..0x2797, 0x27A1, 0x27B0, 0x27BF,
    in 0x2934..0x2935,
    in 0x2B05..0x2B07, in 0x2B1B..0x2B1C, 0x2B50, 0x2B55,
    0x3030, 0x303D, 0x3297, 0x3299,
    in 0x1F000..0x1F0FF,
    in 0x1F10D..0x1F10F, 0x1F12F, in 0x1F16C..0x1F171, in 0x1F17E..0x1F17F,
    0x1F18E, in 0x1F191..0x1F19A, in 0x1F1AD..0x1F1E5,
    in 0x1F201..0x1F20F, 0x1F21A, 0x1F22F, in 0x1F232..0x1F23A, in 0x1F23C..0x1F23F,
    in 0x1F249..0x1F2FF,
    in 0x1F300..0x1F3FA,
    in 0x1F400..0x1F5FF,
    in 0x1F600..0x1F64F,
    in 0x1F680..0x1F6FF,
    in 0x1F774..0x1F77F, in 0x1F7D5..0x1F7FF,
    in 0x1F80C..0x1F80F, in 0x1F848..0x1F84F, in 0x1F85A..0x1F85F,
    in 0x1F888..0x1F88F, in 0x1F8AE..0x1F8FF,
    in 0x1F900..0x1F9FF,
    in 0x1FA00..0x1FAFF,
    in 0x1FC00..0x1FFFD -> true
    else -> false
}

/** Strips emoji and Markdown punctuation before TTS, matching cleanSpeech(t) in index.html. */
fun cleanSpeech(text: String?): String {
    val src = text ?: return ""
    val sb = StringBuilder(src.length)
    var i = 0
    val len = src.length
    while (i < len) {
        val cp = src.codePointAt(i)
        val cpLen = Character.charCount(cp)
        if (isSpeechPictographic(cp)) {
            i += cpLen
            if (i < len && src[i] == '\uFE0F') i++
        } else {
            sb.append(src, i, i + cpLen)
            i += cpLen
        }
    }
    return sb.toString()
        .replace(CLEAN_MARKUP_RE, "")
        .replace(CLEAN_WS_RE, " ")
        .trim()
}

/** Splits text into sentence chunks with speed, pitch, and pause, matching prosody(t, st) in index.html. */
fun prosody(text: String, style: ResolvedStyle): List<ProsodyPart> {
    val matches = PROSODY_SPLIT_RE.findAll(text).map { it.value }.toList()
    val rawParts = if (matches.isNotEmpty()) matches else listOf(text)
    val out = ArrayList<ProsodyPart>(rawParts.size)
    for (raw in rawParts) {
        val x = raw.trim()
        if (x.isEmpty()) continue
        var r = style.vr
        var p = style.vp
        var pause = 170
        if ('!' in x) {
            r *= 1.07
            p *= 1.1
            pause = 130
        }
        if (PROSODY_QUESTION_RE.containsMatchIn(x)) {
            p *= 1.07
            pause = 210
        }
        if (PROSODY_ELLIPSIS_RE.containsMatchIn(x)) {
            r *= 0.88
            p *= 0.96
            pause = 380
        }
        if (PROSODY_SOFT_RE.containsMatchIn(x)) {
            r *= 0.88
            p *= 0.93
            pause = 300
        }
        if (PROSODY_BRIGHT_RE.containsMatchIn(x)) {
            r *= 1.05
            p *= 1.08
        }
        if (PROSODY_CAPS_RE.matches(x)) {
            r *= 1.1
            p *= 1.08
        }
        out.add(ProsodyPart(t = x, r = round2(r), p = round2(p), pause = pause))
    }
    return out
}

/** Pure-Kotlin JSON serializer for ProsodyPart lists (no Android/org.json dependency). */
fun prosodyToJson(parts: List<ProsodyPart>): String {
    val sb = StringBuilder(parts.size * 48 + 2)
    sb.append('[')
    parts.forEachIndexed { idx, part ->
        if (idx > 0) sb.append(',')
        sb.append("{\"t\":\"")
        appendJsonEscaped(sb, part.t)
        sb.append("\",\"r\":").append(formatCleanNum(part.r))
        sb.append(",\"p\":").append(formatCleanNum(part.p))
        sb.append(",\"pause\":").append(part.pause)
        sb.append('}')
    }
    sb.append(']')
    return sb.toString()
}

private fun appendJsonEscaped(sb: StringBuilder, s: String) {
    for (ch in s) {
        when (ch) {
            '"' -> sb.append("\\\"")
            '\\' -> sb.append("\\\\")
            '\b' -> sb.append("\\b")
            '\u000C' -> sb.append("\\f")
            '\n' -> sb.append("\\n")
            '\r' -> sb.append("\\r")
            '\t' -> sb.append("\\t")
            else -> if (ch.code < 0x20) {
                sb.append(String.format(Locale.US, "\\u%04x", ch.code))
            } else {
                sb.append(ch)
            }
        }
    }
}

private fun formatCleanNum(v: Double): String {
    val s = String.format(Locale.US, "%.2f", v)
    return if ('.' in s) s.trimEnd('0').trimEnd('.') else s
}

/** Natural voice delivery cue matching emoDirection(t, st) in index.html. */
fun emoDirection(text: String, style: ResolvedStyle): String {
    val bits = ArrayList<String>(6)
    bits.add(style.vd)
    if (EMO_EXCITED_RE.containsMatchIn(text)) bits.add("with extra excitement")
    else if ('!' in text) bits.add("with energy")
    if (PROSODY_QUESTION_RE.containsMatchIn(text)) bits.add("with curiosity")
    if (PROSODY_ELLIPSIS_RE.containsMatchIn(text)) bits.add("with gentle pauses")
    if (PROSODY_SOFT_RE.containsMatchIn(text)) bits.add("with soft sympathy")
    if (EMO_LAUGH_RE.containsMatchIn(text)) bits.add("with a little laugh")
    return bits.take(3).joinToString(", ")
}

/** Returns true if [text] matches any of the voice stop words ("stop", "cancel", "goodbye", etc.). */
fun isVoiceStopWord(text: String): Boolean {
    val cleaned = text.trim().replace(STOP_TRAIL_PUNCT_RE, "")
    return STOP_RE.matches(cleaned)
}

/**
 * Pure-Kotlin state machine for voice chat and the voice assistant sheet.
 * Ports startAssist, vstate, micStart, stopVoice, endVoice, speakReply, onSpeech, onSpeechErr,
 * stop words, quiet-round auto-close (4 in assist, 3 in chat), 20-second microphone watchdog,
 * speaking watchdog, push-to-talk, and mute hold.
 *
 * All timing is driven via [onTick] with caller-supplied millisecond timestamps for deterministic unit tests.
 */
class VoiceController(
    private val host: VoiceHost,
    private var config: VoiceConfig = VoiceConfig(),
    private val zoneId: ZoneId = ZoneId.systemDefault(),
    private val locale: Locale = Locale.getDefault()
) {
    companion object {
        const val ASSIST_AUTOSTART_DELAY_MS: Long = 450L
        const val SPEAK_DONE_RESUME_DELAY_MS: Long = 450L
        const val SEND_DONE_RESUME_DELAY_MS: Long = 250L
        const val POPUP_CLOSE_RESUME_DELAY_MS: Long = 250L
        const val PTT_HINT_DELAY_MS: Long = 60L
        const val SILENCE_RETRY_DELAY_MS: Long = 300L
        const val ERROR_5_RETRY_DELAY_MS: Long = 500L
        const val ERROR_8_RETRY_DELAY_MS: Long = 700L
        const val ERROR_OTHER_RETRY_DELAY_MS: Long = 900L
        const val WATCHDOG_INTERVAL_MS: Long = 1500L
        const val MIC_WATCHDOG_MS: Long = 20_000L
        const val IDLE_RESTART_MS: Long = 3000L
        const val SPEAK_WATCHDOG_MIN_MS: Long = 25_000L
        const val SPEAK_WATCHDOG_PER_CHAR_MS: Long = 150L
        const val COMPACT_DELAY_MS: Long = 1500L
        const val NATURAL_429_PAUSE_MS: Long = 15L * 60_000L
        const val ERROR_THROTTLE_MS: Long = 60_000L
        const val SWITCH_DEDUPE_MS: Long = 600_000L
        const val MUTE_HOLD_BASE_MS: Long = 1500L
        const val MUTE_HOLD_PER_CHAR_MS: Long = 40L
        const val MUTE_HOLD_MAX_MS: Long = 7000L
        const val QUIET_LIMIT_ASSIST: Int = 4
        const val QUIET_LIMIT_CHAT: Int = 3
    }

    private var voiceOn = false
    private var speaking = false
    private var listening = false
    private var busy = false
    private var dictating = false
    private var muted = false
    private var popupOpen = false
    private var pttGo = false
    private var pttHolding = false
    private var muteHoldActive = false

    private var vRetry = 0
    private var silent = 0
    private var lastSpoken = ""
    private var lastReply = ""
    private var statusText = ""
    private var displayText = ""
    private var dictationText = ""

    private var lastVoiceActMs = 0L
    private var spkStartMs = 0L
    private var lastNaturalFailMs = 0L
    private var lastLocalFailMs = 0L
    private var lastSwitchKey = ""
    private var lastSwitchMs = 0L

    // Scheduled timer deadlines (0L = none)
    private var autoStartAt = 0L
    private var resumeMicAt = 0L
    private var muteHoldUntil = 0L
    private var pttHintAt = 0L
    private var compactAt = 0L

    val state: VoiceUiState
        get() = VoiceUiState(
            voiceOn = voiceOn,
            listening = listening,
            speaking = speaking,
            busy = busy,
            dictating = dictating,
            muted = muted,
            ptt = config.ptt,
            pttHolding = pttHolding,
            popupOpen = popupOpen,
            statusText = statusText,
            displayText = displayText,
            dictationText = dictationText
        )

    fun updateConfig(newConfig: VoiceConfig) {
        val prevPtt = config.ptt
        config = newConfig
        if (prevPtt != newConfig.ptt) {
            pttHolding = false
            emitState()
        }
    }

    /** Called when the assistant sheet opens. Schedules the 450ms auto-start if voice is available. */
    fun startAssist(nowMs: Long) {
        lastVoiceActMs = nowMs
        if (!config.hasVoice) {
            displayText = "Voice input is not available here."
            emitState()
            return
        }
        autoStartAt = nowMs + ASSIST_AUTOSTART_DELAY_MS
        host.scheduleTick(ASSIST_AUTOSTART_DELAY_MS)
        emitState()
    }

    /** Toggles voice chat (equivalent to tapping #vc). */
    fun toggleVoiceChat(nowMs: Long) {
        if (voiceOn) {
            stopVoice("Voice chat ended", nowMs)
            return
        }
        if (dictating) stopDictation()
        voiceOn = true
        vRetry = 0
        silent = 0
        vstate("Listening…")
        micStart(nowMs)
    }

    /** Tap on the assistant sheet mic button (ignored in PTT mode). */
    fun onAssistMicTap(nowMs: Long) {
        if (config.ptt) return
        if (voiceOn && speaking) {
            micStart(nowMs)
            return
        }
        if (voiceOn) {
            stopVoice(null, nowMs)
            lastReply = ""
            displayText = "Tap the mic to talk"
            emitState()
        } else {
            toggleVoiceChat(nowMs)
        }
    }

    /** Press down on the mic in push-to-talk mode. */
    fun onPttDown(nowMs: Long) {
        if (!config.ptt || popupOpen) return
        if (!voiceOn) {
            voiceOn = true
            vRetry = 0
            silent = 0
            vstate("Listening…")
        }
        if (speaking) {
            host.stopSpeak()
            speaking = false
            spkStartMs = 0L
        }
        pttHolding = true
        pttHintAt = 0L
        pttGo = true
        micStart(nowMs)
        pttGo = false
        emitState()
    }

    /** Release or cancel press on the mic in push-to-talk mode. */
    fun onPttUp() {
        if (!config.ptt || !pttHolding) return
        pttHolding = false
        host.finishListen()
        emitState()
    }

    /** Toggle dictation in standard chat composer (when voiceOn is false). */
    fun toggleDictation(nowMs: Long) {
        if (voiceOn) return
        if (dictating) stopDictation() else micStart(nowMs)
    }

    fun stopDictation() {
        dictating = false
        host.stopListen()
        emitState()
    }

    /** Toggle spoken-reply mute button (#as-spk). */
    fun toggleMute() {
        muted = !muted
        if (muted) {
            host.stopSpeak()
            speaking = false
            spkStartMs = 0L
        }
        emitState()
    }

    fun onPopupOpened() {
        if (!popupOpen) {
            popupOpen = true
            resumeMicAt = 0L
            muteHoldUntil = 0L
            muteHoldActive = false
            pttHintAt = 0L
            host.stopSpeak()
            host.stopListen()
            listening = false
            speaking = false
            spkStartMs = 0L
            emitState()
        }
    }

    fun onPopupClosed(nowMs: Long) {
        if (!popupOpen) return
        popupOpen = false
        if (voiceOn && !config.ptt) {
            scheduleResumeMic(nowMs, POPUP_CLOSE_RESUME_DELAY_MS)
        } else if (voiceOn) {
            displayText = "Hold the mic to talk"
        }
        emitState()
    }

    fun onMicPermissionGranted(nowMs: Long) {
        if (config.assist) {
            if (!voiceOn) toggleVoiceChat(nowMs)
        } else {
            host.listen()
        }
    }

    fun onHidden(nowMs: Long) {
        stopVoice(null, nowMs)
    }

    fun onListenState(st: String, nowMs: Long) {
        listening = (st == "ready" || st == "speech")
        lastVoiceActMs = nowMs
        emitState()
    }

    fun onLookingUp() {
        if (voiceOn) vstate("Looking it up…")
    }

    /** Speech recognizer partial or final callback, matching window.onSpeech(t, fin, alts). */
    fun onSpeech(rawText: String, isFinal: Boolean, alts: List<String> = emptyList(), nowMs: Long) {
        val t = rawText.trim()
        if (voiceOn) {
            if (!isFinal) {
                lastVoiceActMs = nowMs
                val partial = if (t.isNotEmpty()) "“${t.takeLast(60)}”" else "Listening…"
                statusText = partial
                if (config.assist) {
                    lastReply = ""
                    displayText = partial
                }
                emitState()
                return
            }
            listening = false
            pttHolding = false
            if (t.isEmpty()) {
                onSpeechError("7", nowMs)
                return
            }
            vRetry = 0
            silent = 0
            if (isVoiceStopWord(t)) {
                endVoice(nowMs)
                return
            }
            busy = true
            vstate("Thinking…")
            host.send(t, alts)
            emitState()
        } else {
            dictationText = t
            if (isFinal) {
                dictating = false
            }
            emitState()
        }
    }

    /** Speech recognizer error callback, matching window.onSpeechErr and assist PTT override. */
    fun onSpeechError(code: String, nowMs: Long) {
        listening = false
        dictating = false
        if (config.assist && config.ptt && voiceOn && (code == "7" || code == "6" || code == "5")) {
            pttHolding = false
            displayText = "Didn’t catch that. Hold the mic and try again."
            emitState()
            return
        }
        if (code == "permission") {
            stopVoice(null, nowMs)
            emitNote("Allow microphone access, then tap the mic again.")
            return
        }
        if (code == "unavailable") {
            stopVoice(null, nowMs)
            emitNote("Voice input is not available on this phone.")
            return
        }
        if (!voiceOn) {
            if (code != "7" && code != "6" && code != "5") {
                emitNote("I could not hear you. Check your connection or install an offline language pack.")
            } else {
                emitState()
            }
            return
        }
        if (code == "7" || code == "6") {
            val limit = if (config.assist) QUIET_LIMIT_ASSIST else QUIET_LIMIT_CHAT
            if (++silent <= limit) {
                scheduleResumeMic(nowMs, SILENCE_RETRY_DELAY_MS)
                emitState()
                return
            }
            silent = 0
            if (config.assist) {
                endVoice(nowMs)
                return
            }
            stopVoice("Voice chat paused. Tap the wave icon to continue.", nowMs)
            return
        }
        if (code == "5" || code == "8") {
            if (vRetry < 5) {
                vRetry++
                scheduleResumeMic(nowMs, if (code == "8") ERROR_8_RETRY_DELAY_MS else ERROR_5_RETRY_DELAY_MS)
                emitState()
                return
            }
        } else if (vRetry < 2) {
            vRetry++
            scheduleResumeMic(nowMs, ERROR_OTHER_RETRY_DELAY_MS)
            emitState()
            return
        }
        val why = SPEECH_WHY[code]?.let { "$it " } ?: ""
        stopVoice("${why}Voice chat paused. Tap the mic to continue.", nowMs)
    }

    /**
     * Called when an assistant reply is ready to display and optionally speak.
     * Replaces the MutationObserver + send().finally() resume logic from index.html.
     */
    fun onReplyReady(text: String, nowMs: Long) {
        busy = false
        lastVoiceActMs = nowMs
        if (text.isNotEmpty()) {
            lastReply = text
            if (config.assist) displayText = text
        }
        val spoke = speakReply(text, nowMs)
        if (voiceOn && !spoke) {
            scheduleResumeMic(nowMs, SEND_DONE_RESUME_DELAY_MS)
        }
        emitState()
    }

    /** Called when a card/error text is shown in assist mode instead of a spoken reply. */
    fun onReplyError(message: String, nowMs: Long) {
        busy = false
        lastVoiceActMs = nowMs
        lastReply = ""
        if (config.assist) displayText = message
        if (voiceOn && !speaking) {
            scheduleResumeMic(nowMs, SEND_DONE_RESUME_DELAY_MS)
        }
        emitState()
    }

    /** Speaks [text] using natural / local / phone engine per config; returns true if speech started. */
    fun speakReply(text: String, nowMs: Long): Boolean {
        if (muted && config.assist) return false
        if (!config.hasVoice || !(voiceOn || config.speakReplies)) return false
        val cleaned = cleanSpeech(text)
        if (cleaned.isEmpty()) return false
        lastSpoken = cleaned
        val kind = effectiveVoiceKind()
        return try {
            when (kind) {
                "natural" -> {
                    if (nowMs < config.vpause || config.capHit) return false
                    speaking = true
                    spkStartMs = nowMs
                    if (voiceOn) vstate("Speaking…")
                    host.speakNatural(cleaned, emoDirection(cleaned, config.style), config.nvoice.ifEmpty { "Leda" })
                    true
                }
                "local" -> {
                    speaking = true
                    spkStartMs = nowMs
                    if (voiceOn) vstate("Speaking…")
                    host.speakLocal(prosodyToJson(prosody(cleaned, config.style)), config.rate.toFloat())
                    true
                }
                else -> {
                    speaking = true
                    spkStartMs = nowMs
                    if (voiceOn) vstate("Speaking…")
                    val ok = host.speakPhone(prosodyToJson(prosody(cleaned, config.style)))
                    if (!ok) {
                        speaking = false
                        spkStartMs = 0L
                    }
                    ok
                }
            }
        } catch (_: Throwable) {
            speaking = false
            spkStartMs = 0L
            false
        }
    }

    fun onSpeakDone(nowMs: Long) {
        speaking = false
        spkStartMs = 0L
        lastVoiceActMs = nowMs
        if (voiceOn) {
            scheduleResumeMic(nowMs, SPEAK_DONE_RESUME_DELAY_MS)
        }
        emitState()
    }

    fun onNaturalFail(message: String, nowMs: Long) {
        speaking = false
        spkStartMs = 0L
        if ("429" in message) {
            val until = nowMs + NATURAL_429_PAUSE_MS
            config = config.copy(vpause = until)
            host.onVpauseUpdated(until)
            val timeStr = Instant.ofEpochMilli(until)
                .atZone(zoneId)
                .format(DateTimeFormatter.ofPattern("h:mm a", locale))
            emitNote("Natural voice hit its limit (429). Voice is off until $timeStr. Chat keeps working, and you can turn voice back on in Menu > Voice.")
        } else if (nowMs - lastNaturalFailMs > ERROR_THROTTLE_MS) {
            lastNaturalFailMs = nowMs
            val msg = if (Regex("50\\d").containsMatchIn(message)) {
                "Gemini voice is busy, so I skipped speaking that one."
            } else {
                "Natural voice is unavailable (${message.take(50)})."
            }
            emitNote(msg)
        }
        onSpeakDone(nowMs)
    }

    fun onLocalFail(message: String, nowMs: Long) {
        speaking = false
        spkStartMs = 0L
        if (nowMs - lastLocalFailMs > ERROR_THROTTLE_MS) {
            lastLocalFailMs = nowMs
            emitNote("Your voice could not speak that (${message.take(60)}).")
        }
        onSpeakDone(nowMs)
    }

    fun onKeySwitch(what: String, how: String, nowMs: Long) {
        val key = what + how
        if (key == lastSwitchKey && nowMs - lastSwitchMs < SWITCH_DEDUPE_MS) return
        lastSwitchKey = key
        lastSwitchMs = nowMs
        val target = if (what == "voice") "voice" else "chat"
        emitNote("The $target hit its limit, so I switched to the $how.")
    }

    fun micStart(nowMs: Long) {
        if (popupOpen) return
        if (config.assist && config.ptt && !pttGo) {
            pttHintAt = nowMs + PTT_HINT_DELAY_MS
            host.scheduleTick(PTT_HINT_DELAY_MS)
            return
        }
        if (config.assist && muted && lastReply.isNotEmpty() && !muteHoldActive) {
            muteHoldActive = true
            val wait = minOf(MUTE_HOLD_MAX_MS, MUTE_HOLD_BASE_MS + lastReply.length * MUTE_HOLD_PER_CHAR_MS)
            muteHoldUntil = nowMs + wait
            host.scheduleTick(wait)
            return
        }
        startMicNow(nowMs)
    }

    private fun startMicNow(nowMs: Long) {
        if (!config.hasVoice) return
        host.stopSpeak()
        speaking = false
        spkStartMs = 0L
        lastVoiceActMs = nowMs
        if (voiceOn) {
            vstate("Listening…")
        } else {
            dictating = true
        }
        host.listen()
        emitState()
    }

    fun stopVoice(message: String? = null, nowMs: Long = 0L) {
        val was = voiceOn
        voiceOn = false
        speaking = false
        listening = false
        vRetry = 0
        dictating = false
        pttHolding = false
        muteHoldActive = false
        autoStartAt = 0L
        resumeMicAt = 0L
        muteHoldUntil = 0L
        pttHintAt = 0L
        spkStartMs = 0L
        host.stopSpeak()
        host.stopListen()
        vstate("")
        if (!message.isNullOrEmpty() && was) {
            emitNote(message)
        }
        if (was && !config.assist) {
            compactAt = nowMs + COMPACT_DELAY_MS
            host.scheduleTick(COMPACT_DELAY_MS)
        }
        emitState()
    }

    fun endVoice(nowMs: Long = 0L) {
        stopVoice(null, nowMs)
        if (config.assist) {
            host.close()
        }
    }

    fun showNote(text: String) {
        emitNote(text)
    }

    /**
     * Advances all scheduled delays and runs the 1500ms safety-net watchdogs:
     * - Speaking stuck timeout: max(25s, lastSpoken.length * 150ms)
     * - 20-second microphone watchdog: stops stalled listening after 20s
     * - 3-second idle mic restart when voiceOn && !busy && !speaking && !listening
     */
    fun onTick(nowMs: Long) {
        if (autoStartAt > 0L && nowMs >= autoStartAt) {
            autoStartAt = 0L
            if (!voiceOn) toggleVoiceChat(nowMs)
        }

        if (compactAt > 0L && nowMs >= compactAt) {
            compactAt = 0L
            host.compactIfNeeded()
        }

        if (pttHintAt > 0L && nowMs >= pttHintAt) {
            pttHintAt = 0L
            if (config.ptt && voiceOn && !listening && !busy && !speaking && !pttGo && !pttHolding) {
                displayText = "Hold the mic to talk"
                emitState()
            }
        }

        if (muteHoldUntil > 0L && nowMs >= muteHoldUntil) {
            muteHoldUntil = 0L
            muteHoldActive = false
            if (voiceOn && !busy && !speaking && !popupOpen) {
                startMicNow(nowMs)
            }
        }

        if (resumeMicAt > 0L && nowMs >= resumeMicAt) {
            resumeMicAt = 0L
            if (voiceOn && !busy && !speaking && !listening) {
                micStart(nowMs)
            }
        }

        if (!voiceOn) return

        // Speaking timeout safety net
        if (speaking) {
            if (spkStartMs == 0L) {
                spkStartMs = nowMs
            } else {
                val maxSpeak = maxOf(SPEAK_WATCHDOG_MIN_MS, lastSpoken.length * SPEAK_WATCHDOG_PER_CHAR_MS)
                if (nowMs - spkStartMs > maxSpeak) {
                    speaking = false
                    spkStartMs = 0L
                    emitState()
                }
            }
        } else {
            spkStartMs = 0L
        }

        // 20-second microphone watchdog
        if (listening && nowMs - lastVoiceActMs > MIC_WATCHDOG_MS) {
            listening = false
            host.stopListen()
            emitState()
        }

        // 3-second idle restart safety net
        if (!busy && !speaking && !listening && nowMs - lastVoiceActMs > IDLE_RESTART_MS) {
            micStart(nowMs)
        }
    }

    private fun effectiveVoiceKind(): String {
        val e = config.voiceEngine.ifEmpty { if (config.hasVoiceKey) "natural" else "phone" }
        if (e == "local" && config.localTtsStatus == "ready") return "local"
        if (e == "natural" && config.hasVoiceKey) return "natural"
        return "phone"
    }

    private fun scheduleResumeMic(nowMs: Long, delayMs: Long) {
        resumeMicAt = nowMs + delayMs
        host.scheduleTick(delayMs)
    }

    private fun vstate(text: String) {
        if (text.isNotEmpty()) {
            statusText = text
            if (config.assist && (STATUS_PREFIX_RE.containsMatchIn(text) || text.startsWith("“"))) {
                lastReply = ""
                displayText = text
            }
        } else if (!voiceOn) {
            statusText = ""
        }
    }

    private fun emitNote(text: String) {
        lastReply = ""
        if (config.assist) {
            displayText = text
        }
        host.onNote(text)
        emitState()
    }

    private fun emitState() {
        host.onStateChanged(state)
    }
}
