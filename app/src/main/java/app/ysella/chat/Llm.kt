package app.ysella.chat

import android.content.Context
import android.webkit.WebView
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.google.mediapipe.tasks.genai.llminference.LlmInferenceSession
import com.google.mediapipe.tasks.genai.llminference.ProgressListener
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** On-device LLM. One request at a time; every request is a fresh, size-bounded prompt (no growing KV cache). */
class Llm(private val c: Context, private val web: WebView) {
    var status = "none"; private set
    private var engine: LlmInference? = null
    private val ex = Executors.newSingleThreadExecutor()
    val file: File get() = File(c.filesDir, "model.task")
    private val prefs = c.getSharedPreferences("ysella", 0)

    private fun js(code: String) { JsBus.send(web, code) }
    fun report(s: String) { status = s; js("window.onLlmStatus&&onLlmStatus(${JSONObject.quote(s)})") }

    fun load() {
        if (!file.exists()) { report("none"); return }
        if (CrashGuard.safeMode(c) || CrashGuard.blocked(c, "brain", file)) { report("error: this model closed the app last time, so it is switched off. Pick a different model."); return }
        report("loading")
        ex.execute {
            try {
                engine?.close(); engine = null
                CrashGuard.begin(c, "brain", file)
                fun make(b: LlmInference.Backend) = LlmInference.createFromOptions(
                    c, LlmInference.LlmInferenceOptions.builder()
                        .setModelPath(file.absolutePath).setMaxTokens(if (prefs.getString("tpl", "chatml") == "gemma") 2048 else 1280)
                        .setPreferredBackend(b).build())
                // Qwen models are CPU-only; Gemma can use the GPU and falls back to the CPU
                engine = if (prefs.getString("tpl", "chatml") != "gemma") make(LlmInference.Backend.CPU)
                else try { make(LlmInference.Backend.GPU) } catch (e: Exception) { make(LlmInference.Backend.CPU) }
                CrashGuard.end(c, "brain", file, true)
                report("ready")
            } catch (t: Throwable) { CrashGuard.end(c, "brain", file); report("error: ${t.message}") }
        }
    }

    /** Frees the model's memory (used while Gemini is the active brain). */
    fun unload() {
        ex.execute { try { engine?.close() } catch (_: Throwable) {}; engine = null; report("idle") }
    }

    private fun format(o: JSONObject): String {
        val sys = o.getString("system"); val user = o.getString("user"); val t = o.getJSONArray("turns")
        val sb = StringBuilder()
        if (prefs.getString("tpl", "chatml") == "gemma") {
            var first = true
            fun u(x: String) { sb.append("<start_of_turn>user\n").append(if (first) "$sys\n\n$x" else x).append("<end_of_turn>\n"); first = false }
            for (i in 0 until t.length()) {
                val q = t.getJSONObject(i); u(q.getString("u"))
                sb.append("<start_of_turn>model\n").append(q.getString("a")).append("<end_of_turn>\n")
            }
            u(user); sb.append("<start_of_turn>model\n")
        } else {
            sb.append("<|im_start|>system\n").append(sys).append("<|im_end|>\n")
            for (i in 0 until t.length()) {
                val q = t.getJSONObject(i)
                sb.append("<|im_start|>user\n").append(q.getString("u")).append("<|im_end|>\n")
                sb.append("<|im_start|>assistant\n").append(q.getString("a")).append("<|im_end|>\n")
            }
            sb.append("<|im_start|>user\n").append(user).append("<|im_end|>\n<|im_start|>assistant\n")
        }
        return sb.toString()
    }

    private fun isEmo(cp: Int) =
        cp in 0x1F000..0x1FAFF || cp in 0x2600..0x27BF || cp in 0x2B00..0x2BFF ||
            cp == 0xFE0F || cp == 0x200D || cp == 0x20E3

    /** True when the tail of the text is nothing but emoji (the classic small-model runaway loop). */
    private fun emojiRun(t: CharSequence): Boolean {
        var n = 0; var i = t.length
        while (i > 0 && n < 14) {
            val cp = Character.codePointBefore(t, i); i -= Character.charCount(cp)
            if (Character.isWhitespace(cp)) continue
            if (!isEmo(cp)) return false
            n++
        }
        return n >= 14
    }

    fun ask(id: String, json: String) {
        val q = JSONObject.quote(id)
        ex.execute {
            val e = engine
            if (e == null) { js("onTok($q,'',true,true)"); return@execute }
            var sess: LlmInferenceSession? = null
            try {
                val o = JSONObject(json)
                val prompt = format(o)
                val maxChunks = o.optInt("max", 160)   // hard cap on reply length (about 1 chunk = 1 token)
                val s = LlmInferenceSession.createFromOptions(
                    e, LlmInferenceSession.LlmInferenceSessionOptions.builder()
                        .setTopK(64).setTopP(0.95f).setTemperature(0.8f).build())
                sess = s
                val done = CountDownLatch(1)    // released on finish OR when we stop it ourselves
                val ended = CountDownLatch(1)   // released only when the engine really finishes
                val stopped = AtomicBoolean(false)
                val text = StringBuilder()
                var chunks = 0
                s.addQueryChunk(prompt)
                s.generateResponseAsync(ProgressListener<String> { part, fin ->
                    if (!stopped.get()) {
                        val p = part ?: ""
                        text.append(p); chunks++
                        if (!fin && (chunks > maxChunks || text.length > 900 || emojiRun(text))) {
                            // Runaway output: end the reply here and stop the model.
                            stopped.set(true)
                            js("onTok($q,'',true,false)")
                            try { s.cancelGenerateResponseAsync() } catch (_: Throwable) {}
                            done.countDown()
                        } else {
                            js("onTok($q,${JSONObject.quote(p)},$fin,false)")
                        }
                    }
                    if (fin) { done.countDown(); ended.countDown() }
                })
                if (!done.await(90, TimeUnit.SECONDS) && !stopped.getAndSet(true)) {
                    js("onTok($q,'',true,true)")
                    try { s.cancelGenerateResponseAsync() } catch (_: Throwable) {}
                }
                if (stopped.get()) ended.await(3, TimeUnit.SECONDS)   // let the engine settle before closing
            } catch (t: Throwable) { js("onTok($q,'',true,true)") }
            finally { try { sess?.close() } catch (_: Throwable) {} }
        }
    }
}
