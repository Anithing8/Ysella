package app.ysella.chat

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Base64
import android.webkit.WebView
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** Natural, expressive speech from Gemini's TTS model. Needs internet and the saved Gemini key. */
class GeminiTts(private val a: MainActivity, private val web: WebView) {
    companion object { const val MODEL = "gemini-3.1-flash-tts-preview" }
    private val ex = Executors.newSingleThreadExecutor()
    @Volatile private var gen = 0
    @Volatile private var track: AudioTrack? = null

    private fun js(code: String) { web.post { web.evaluateJavascript(code, null) } }

    fun stop() {
        gen++
        try { track?.pause(); track?.flush(); track?.release() } catch (_: Throwable) {}
        track = null
    }

    fun speak(text: String, direction: String, voice: String) {
        stop()
        val my = gen
        ex.execute {
            try {
                val pcm = try { fetch(text, direction, voice) } catch (e: Throwable) {
                    if ((e.message ?: "").contains("HTTP 50")) { Thread.sleep(800); fetch(text, direction, voice) } else throw e
                }
                if (my != gen) return@execute
                play(pcm, my)
                if (my == gen) js("window.onSpeakDone&&onSpeakDone()")
            } catch (t: Throwable) {
                if (my == gen) js("window.onNaturalFail&&onNaturalFail(${JSONObject.quote(t.message ?: "error")})")
            }
        }
    }

    private fun fetch(text: String, direction: String, voice: String): ByteArray {
        val keys = Keys.chain(a, Keys.voiceMain(a), Keys.get(a, "vkey2"))
        if (keys.isEmpty()) throw IllegalStateException("no voice key")
        var last: Throwable = IllegalStateException("no audio")
        for ((i, k) in keys.withIndex()) {
            try {
                val pcm = fetchWith(k, text, direction, voice)
                if (i > 0) js("window.onSwitch&&onSwitch('voice','backup key')")
                return pcm
            } catch (t: Throwable) {
                last = t
                val msg = t.message ?: ""
                if (!(msg.contains("HTTP 429") || msg.contains("HTTP 40") || msg.contains("HTTP 50"))) throw t
            }
        }
        throw last
    }

    private fun fetchWith(key: String, text: String, direction: String, voice: String): ByteArray {
        val prompt = (if (direction.isNotBlank()) "Say $direction: " else "") + text
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
            .put("generationConfig", JSONObject()
                .put("responseModalities", JSONArray().put("AUDIO"))
                .put("speechConfig", JSONObject().put("voiceConfig", JSONObject()
                    .put("prebuiltVoiceConfig", JSONObject().put("voiceName", voice.ifBlank { "Leda" })))))
            .toString()
        val conn = URL("https://generativelanguage.googleapis.com/v1beta/models/$MODEL:generateContent")
            .openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"; conn.doOutput = true
            conn.connectTimeout = 10000; conn.readTimeout = 30000
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("x-goog-api-key", key)
            conn.outputStream.use { it.write(body.toByteArray()) }
            if (conn.responseCode != 200) throw IllegalStateException("voice service HTTP ${conn.responseCode}")
            val j = JSONObject(conn.inputStream.bufferedReader().readText())
            j.optJSONObject("usageMetadata")?.let { Usage.add(a, "v", it.optInt("promptTokenCount"), it.optInt("candidatesTokenCount")) }
            val parts = j.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
                ?: throw IllegalStateException("empty audio")
            for (i in 0 until parts.length()) {
                val p = parts.getJSONObject(i)
                val d = p.optJSONObject("inlineData") ?: p.optJSONObject("inline_data")
                val b64 = d?.optString("data", "") ?: ""
                if (b64.isNotEmpty()) return Base64.decode(b64, Base64.DEFAULT)
            }
            throw IllegalStateException("no audio returned")
        } finally { conn.disconnect() }
    }

    /** Gemini TTS returns raw 16-bit mono PCM at 24 kHz. */
    private fun play(pcm: ByteArray, my: Int) {
        val sr = 24000
        val min = AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(sr).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(maxOf(min, 8192)).setTransferMode(AudioTrack.MODE_STREAM).build()
        track = t
        t.play()
        var off = 0
        while (off < pcm.size && my == gen) {
            val n = t.write(pcm, off, minOf(4096, pcm.size - off))
            if (n <= 0) break
            off += n
        }
        val frames = pcm.size / 2
        var guard = 0
        while (my == gen && t.playbackHeadPosition < frames && guard < 4000) { Thread.sleep(25); guard++ }
        if (my == gen) { try { t.stop(); t.release() } catch (_: Throwable) {}; track = null }
    }
}
