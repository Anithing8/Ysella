package app.ysella.chat

import android.content.Context
import android.webkit.WebView
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.util.concurrent.Executors

/** Optional cloud brain: Groq (OpenAI-compatible API). Same request shape as Llm.ask and Gemini.ask. */
class Groq(c: Context, private val web: WebView) {
    private val ctx = c.applicationContext
    companion object {
        const val DEFAULT_MODEL = "llama-3.3-70b-versatile"
        const val FALLBACK = "llama-3.1-8b-instant"
    }
    private val prefs = c.getSharedPreferences("ysella", 0)
    private val ex = Executors.newCachedThreadPool()

    var key: String
        get() = Keys.get(ctx, "qkey")
        set(v) { Keys.set(ctx, "qkey", v) }
    var model: String
        get() = prefs.getString("qmodel", DEFAULT_MODEL) ?: DEFAULT_MODEL
        set(v) { prefs.edit().putString("qmodel", v.trim()).apply() }

    private fun js(code: String) { web.post { web.evaluateJavascript(code, null) } }
    private fun fail(q: String, msg: String) {
        js("window.onAiErr&&onAiErr($q,${JSONObject.quote(msg)})")
        js("onTok($q,'',true,true)")
    }

    private fun body(o: JSONObject, model: String, temp: Double): String {
        val msgs = JSONArray().put(JSONObject().put("role", "system").put("content", o.getString("system")))
        val turns = o.getJSONArray("turns")
        for (i in 0 until turns.length()) {
            val t = turns.getJSONObject(i)
            msgs.put(JSONObject().put("role", "user").put("content", t.getString("u")))
            msgs.put(JSONObject().put("role", "assistant").put("content", t.getString("a")))
        }
        msgs.put(JSONObject().put("role", "user").put("content", o.getString("user")))
        val reasoning = model.contains("gpt-oss")
        // The reply length setting decides the cap. Reasoning models spend part of it thinking, so they get extra room.
        val cap = (o.optInt("max", 140) * 3).coerceIn(200, 900) + if (reasoning) 700 else 0
        val b = JSONObject().put("model", model).put("messages", msgs).put("stream", true)
            .put("temperature", temp).put("max_tokens", cap)
        if (reasoning) b.put("reasoning_effort", "low")
        return b.toString()
    }

    private fun open(key: String): HttpURLConnection =
        (URL("https://api.groq.com/openai/v1/chat/completions").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true
            connectTimeout = 15000; readTimeout = 45000
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Authorization", "Bearer ${key.trim()}")
        }

    private fun errText(code: Int, raw: String, model: String): String {
        val m = try { JSONObject(raw).getJSONObject("error").getString("message") } catch (_: Throwable) { "" }
        return when {
            code == 401 -> "Groq rejected that key. Check it starts with gsk_"
            code == 403 -> "access denied by Groq. ${m.take(100)}"
            code == 404 -> "model \"$model\" was not found. Change it in AI settings"
            code == 429 -> "Groq rate limit reached for $model (429). ${m.take(120)}"
            code in 500..504 -> "Groq is overloaded right now ($code). I retried, try again in a moment"
            else -> (m.ifBlank { "HTTP $code" }).take(140)
        }
    }

    fun ask(id: String, json: String, attempt: Int = 0) {
        val q = JSONObject.quote(id)
        ex.execute {
            var conn: HttpURLConnection? = null
            var got = false
            try {
                val o = JSONObject(json)
                // A blank reply is retried once on the other model with a calmer temperature.
                val models = if (attempt == 0) listOf(model, FALLBACK).filter { it.isNotBlank() }.distinct()
                             else listOf(if (model == FALLBACK) DEFAULT_MODEL else FALLBACK)
                val temp = if (attempt == 0) 0.9 else 0.6
                val keys = Keys.chain(ctx, key, Keys.get(ctx, "qkey2"))
                var lastErr = "no Groq key saved"
                loop@ for ((mi, m) in models.withIndex()) {
                    val payload = body(o, m, temp).toByteArray()
                    for ((ki, k) in keys.withIndex()) {
                        var tries = 0
                        while (tries < 3) {
                            val c = open(k)
                            var code = 0
                            var raw = ""
                            var wait = 0L
                            try {
                                c.outputStream.use { it.write(payload) }
                                code = c.responseCode
                                if (code == 200) {
                                    conn = c
                                    if (ki > 0) js("window.onSwitch&&onSwitch('chat','backup key')")
                                    else if (mi > 0) js("window.onSwitch&&onSwitch('chat','backup model')")
                                    break@loop
                                }
                                wait = ((c.getHeaderField("retry-after")?.toDoubleOrNull() ?: 0.0) * 1000).toLong()
                                raw = try { (c.errorStream ?: c.inputStream).bufferedReader().readText() } catch (_: Throwable) { "" }
                            } finally { if (conn !== c) c.disconnect() }
                            lastErr = errText(code, raw, m)
                            when (code) {
                                500, 502, 503, 504 -> { tries++; if (tries < 3) Thread.sleep(if (tries == 1) 1200L else 2600L) }
                                429 -> { if (tries == 0 && keys.size == 1 && wait in 1L..8000L) { tries++; Thread.sleep(wait + 300L) } else tries = 3 }
                                401, 403 -> tries = 3     // this key is not accepted: try the next one
                                else -> break@loop
                            }
                        }
                    }
                }
                val live = conn ?: run { fail(q, lastErr); return@execute }
                val text = StringBuilder()
                var pin = 0; var pout = 0
                var blanks = 0       // whitespace-only chunks in a row
                var newlines = 0     // newlines at the end of the text so far
                live.inputStream.bufferedReader().use { r ->
                    while (true) {
                        val line = r.readLine() ?: break
                        if (!line.startsWith("data:")) continue
                        val p = line.substring(5).trim()
                        if (p.isEmpty()) continue
                        if (p == "[DONE]") break
                        val j = JSONObject(p)
                        val u = j.optJSONObject("usage") ?: j.optJSONObject("x_groq")?.optJSONObject("usage")
                        if (u != null) { pin = u.optInt("prompt_tokens", pin); pout = u.optInt("completion_tokens", pout) }
                        val d = j.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta")
                        val t = if (d == null || d.isNull("content")) "" else d.optString("content", "")
                        if (t.isEmpty()) continue
                        // Never open with blank space, and squeeze runs of newlines to one blank line.
                        val sb = StringBuilder()
                        for (ch in (if (text.isEmpty()) t.trimStart() else t)) {
                            if (ch == '\n') { if (newlines >= 2) continue; newlines++ }
                            else if (ch != '\r' && ch != ' ') newlines = 0
                            sb.append(ch)
                        }
                        val piece = sb.toString()
                        if (piece.isBlank()) { if (++blanks > 8) break; if (piece.isEmpty() || text.isEmpty()) continue } else blanks = 0
                        text.append(piece); got = got || piece.isNotBlank()
                        js("onTok($q,${JSONObject.quote(piece)},false,false)")
                        if (text.length > 2400) break
                    }
                }
                if (pin + pout > 0) Usage.add(ctx, "t", pin, pout)
                if (got) js("onTok($q,'',true,false)")
                else if (attempt == 0) ask(id, json, 1)
                else fail(q, "Groq sent a blank reply. Try again, or pick another model in Settings > Brain.")
            } catch (t: UnknownHostException) { fail(q, "no internet connection")
            } catch (t: SocketTimeoutException) { if (got) js("onTok($q,'',true,false)") else fail(q, "Groq took too long to answer")
            } catch (t: Throwable) { if (got) js("onTok($q,'',true,false)") else fail(q, t.message ?: "unknown error")
            } finally { conn?.disconnect() }
        }
    }

    /** One tiny request so the person knows the key and model work before they rely on it. */
    fun test(k: String, m: String) {
        ex.execute {
            var conn: HttpURLConnection? = null
            try {
                conn = open(k)
                val b = JSONObject().put("model", m).put("max_tokens", 5)
                    .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "Reply with the single word: ok"))).toString()
                conn.outputStream.use { it.write(b.toByteArray()) }
                if (conn.responseCode == 200) js("onGeminiTest(true,${JSONObject.quote("Connected. $m is working.")})")
                else {
                    val raw = try { (conn.errorStream ?: conn.inputStream).bufferedReader().readText() } catch (_: Throwable) { "" }
                    js("onGeminiTest(false,${JSONObject.quote(errText(conn.responseCode, raw, m))})")
                }
            } catch (t: UnknownHostException) { js("onGeminiTest(false,'No internet connection.')")
            } catch (t: Throwable) { js("onGeminiTest(false,${JSONObject.quote(t.message ?: "Could not connect")})")
            } finally { conn?.disconnect() }
        }
    }
}
