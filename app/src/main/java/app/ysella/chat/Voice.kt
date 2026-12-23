package app.ysella.chat

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.webkit.WebView
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Speech to text (SpeechRecognizer) and text to speech (TextToSpeech). Results go back to the page as JS calls. */
class Voice(private val a: MainActivity, private val web: WebView) {
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var rate = 1f
    private var rec: SpeechRecognizer? = null

    private fun js(code: String) { JsBus.send(web, code) }
    private fun done() = js("window.onSpeakDone&&onSpeakDone()")

    init {
        tts = TextToSpeech(a) { st ->
            ttsReady = st == TextToSpeech.SUCCESS
            if (ttsReady) {
                try { tts?.language = Locale.getDefault() } catch (_: Throwable) {}
                applyVoice()
                tts?.setSpeechRate(rate)
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {}
                    override fun onDone(id: String?) { if (id == "ysella" || id == "ysella_last") done() }
                    @Deprecated("Deprecated in Java")
                    override fun onError(id: String?) { if (id == "ysella" || id == "ysella_last") done() }
                })
            }
        }
    }

    private fun attrs() {
        try { tts?.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioOut.usage()).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()) } catch (_: Throwable) {}
    }

    fun speak(text: String) {
        val t = tts
        if (!ttsReady || t == null) { done(); return }
        attrs()
        t.setSpeechRate(rate)
        if (t.speak(text.take(1500), TextToSpeech.QUEUE_FLUSH, null, "ysella") != TextToSpeech.SUCCESS) done()
    }

    private fun applyVoice() {
        val t = tts ?: return
        val want = a.prefs.getString("ttsvoice", "") ?: ""
        try {
            val v = if (want.isNotEmpty()) (try { t.voices } catch (_: Throwable) { null })?.firstOrNull { it.name == want } else bestVoices().firstOrNull()
            if (v != null) t.voice = v
        } catch (_: Throwable) {}
    }

    /** Installed voices for the phone language, offline ones first, then by quality. */
    private fun bestVoices(): List<android.speech.tts.Voice> {
        val lang = Locale.getDefault().language
        return ((try { tts?.voices } catch (_: Throwable) { null }) ?: emptySet()).filter { it.locale.language == lang && !it.features.contains("notInstalled") }
            .sortedWith(compareBy<android.speech.tts.Voice> { it.isNetworkConnectionRequired }.thenByDescending { it.quality })
    }

    fun voices(): String {
        val arr = org.json.JSONArray()
        try {
            bestVoices().take(12).forEach {
                arr.put(JSONObject().put("name", it.name).put("q", it.quality).put("net", it.isNetworkConnectionRequired))
            }
        } catch (_: Throwable) {}
        return arr.toString()
    }

    fun setVoice(name: String) { a.prefs.edit().putString("ttsvoice", name).apply(); applyVoice() }

    /** Speaks sentences one after another, each with its own speed and pitch so the delivery has emotion. */
    fun speakSeq(json: String) {
        val t = tts
        if (!ttsReady || t == null) { done(); return }
        try {
            val arr = org.json.JSONArray(json)
            if (arr.length() == 0) { done(); return }
            t.stop()
            attrs()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                t.setSpeechRate((o.optDouble("r", 1.0).toFloat() * rate).coerceIn(0.5f, 2f))
                t.setPitch(o.optDouble("p", 1.0).toFloat().coerceIn(0.6f, 1.6f))
                val last = i == arr.length() - 1
                t.speak(o.getString("t"), if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, if (last) "ysella_last" else "ysella_$i")
                val pause = o.optInt("pause", 0)
                if (pause > 0 && !last) t.playSilentUtterance(pause.toLong(), TextToSpeech.QUEUE_ADD, "ysella_p$i")
            }
            t.setPitch(1f)
        } catch (_: Throwable) { done() }
    }

    fun stopSpeak() { try { tts?.stop() } catch (_: Throwable) {} }

    fun setRate(r: Float) { rate = r.coerceIn(0.5f, 2f); try { tts?.setSpeechRate(rate) } catch (_: Throwable) {} }

    private fun first(b: Bundle?): String =
        b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: ""

    fun setLang(tag: String) { a.prefs.edit().putString("speech_lang", tag.trim()).apply() }
    fun setOnline(on: Boolean) { a.prefs.edit().putBoolean("speech_online", on).apply() }

    @Volatile private var bias: List<String> = emptyList()
    @Volatile private var biasStamp = 0L

    /** Contact and app names, handed to the speech engine as hints so it prefers them over look-alike words. */
    private fun refreshBias() {
        if (System.currentTimeMillis() - biasStamp < 300_000) return
        biasStamp = System.currentTimeMillis()
        Thread {
            try {
                val l = LinkedHashSet<String>()
                l.addAll(Contacts.names(a))
                val pm = a.packageManager
                pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                    .map { it.loadLabel(pm).toString() }.filter { it.length in 3..20 }.take(30).forEach { l.add(it) }
                bias = l.take(90)
            } catch (_: Throwable) {}
        }.start()
    }

    fun listen() {
        a.runOnUiThread {
            if (!SpeechRecognizer.isRecognitionAvailable(a)) { js("window.onSpeechErr&&onSpeechErr('unavailable')"); return@runOnUiThread }
            if (a.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                a.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 2)   // result arrives in MainActivity
                return@runOnUiThread
            }
            refreshBias()
            try { rec?.destroy() } catch (_: Throwable) {}
            val r = SpeechRecognizer.createSpeechRecognizer(a)
            rec = r
            r.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(p: Bundle?) { js("window.onListenState&&onListenState('ready')") }
                override fun onBeginningOfSpeech() { js("window.onListenState&&onListenState('speech')") }
                override fun onRmsChanged(v: Float) {}
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onError(e: Int) { js("window.onListenState&&onListenState('end');window.onSpeechErr&&onSpeechErr('$e')") }
                override fun onResults(b: Bundle?) {
                    val all = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: arrayListOf()
                    val alts = JSONArray(all.drop(1).take(4))
                    js("window.onListenState&&onListenState('end');window.onSpeech&&onSpeech(${JSONObject.quote(all.firstOrNull() ?: "")},true,$alts)")
                }
                override fun onPartialResults(b: Bundle?) {
                    val t = first(b)
                    if (t.isNotEmpty()) js("window.onSpeech&&onSpeech(${JSONObject.quote(t)},false)")
                }
                override fun onEvent(t: Int, p: Bundle?) {}
            })
            val tag = (a.prefs.getString("speech_lang", "") ?: "").ifEmpty { Locale.getDefault().toLanguageTag() }
            val online = a.prefs.getBoolean("speech_online", true)
            val ptt = a.isAssist() && a.prefs.getBoolean("ptt", false)   // push to talk: the finger decides when you are done, not a pause
            val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, !online)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag)
                .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, a.packageName)
                .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, if (ptt) 15000L else 1500L)
                .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, if (ptt) 12000L else 1200L)
            if (Build.VERSION.SDK_INT >= 33 && bias.isNotEmpty())
                i.putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, ArrayList(bias))
            r.startListening(i)
        }
    }

    /** Push to talk released: ask the recogniser to finish and hand back what it heard. */
    fun finishListen() { a.runOnUiThread { try { rec?.stopListening() } catch (_: Throwable) {} } }

    private var trainRec: SpeechRecognizer? = null

    /** Wake word training: listens once and sends every way the engine heard the word back to the page. */
    fun trainWake() {
        a.runOnUiThread {
            if (a.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                js("window.onWakeTrain&&onWakeTrain(null,'permission')"); return@runOnUiThread
            }
            try { trainRec?.destroy() } catch (_: Throwable) {}
            val r = try {
                // the same engine the wake word uses, so the training matches what it will really hear
                if (Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isOnDeviceRecognitionAvailable(a)) SpeechRecognizer.createOnDeviceSpeechRecognizer(a)
                else SpeechRecognizer.createSpeechRecognizer(a)
            } catch (_: Throwable) { js("window.onWakeTrain&&onWakeTrain(null,'unavailable')"); return@runOnUiThread }
            trainRec = r
            r.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(p: Bundle?) { js("window.onWakeTrain&&onWakeTrain(null,'ready')") }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(v: Float) {}
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onError(e: Int) { js("window.onWakeTrain&&onWakeTrain(null,'err$e')") }
                override fun onResults(b: Bundle?) {
                    val all = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: arrayListOf()
                    js("window.onWakeTrain&&onWakeTrain(${JSONArray(all)},'done')")
                }
                override fun onPartialResults(b: Bundle?) {}
                override fun onEvent(t: Int, p: Bundle?) {}
            })
            val tag = (a.prefs.getString("speech_lang", "") ?: "").ifEmpty { Locale.getDefault().toLanguageTag() }
            r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 8)
                .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag)
                .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, a.packageName))
        }
    }

    fun stopListen() { a.runOnUiThread { try { rec?.cancel() } catch (_: Throwable) {} } }
    fun stopAll() { stopSpeak(); stopListen() }

    fun release() {
        try { tts?.stop(); tts?.shutdown() } catch (_: Throwable) {}
        a.runOnUiThread { try { rec?.destroy() } catch (_: Throwable) {}; try { trainRec?.destroy() } catch (_: Throwable) {} }
    }
}
