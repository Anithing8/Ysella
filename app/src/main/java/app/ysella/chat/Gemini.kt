package app.ysella.chat

import android.content.Context
import android.webkit.WebView
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException
import java.util.concurrent.Executors

/** Optional cloud brain. Same request shape as Llm.ask (system, turns, user), streamed back through onTok. */
class Gemini(c: Context, private val web: WebView) {
    private val ctx = c.applicationContext
    companion object { const val DEFAULT_MODEL = "gemini-3.1-flash-lite" }

    private val prefs = c.getSharedPreferences("ysella", 0)
    private val ex = Executors.newCachedThreadPool()

    var key: String
        get() = Keys.get(ctx, "gkey")
        set(v) { Keys.set(ctx, "gkey", v) }
    var model: String
        get() = prefs.getString("gmodel", DEFAULT_MODEL) ?: DEFAULT_MODEL
        set(v) { prefs.edit().putString("gmodel", v.trim()).apply() }

    /** Used when the main model is overloaded (503) or out of quota (429). It has its own quota bucket. */
    var fallback: String
        get() = prefs.getString("gfallback", "gemini-2.5-flash-lite") ?: ""
        set(v) { prefs.edit().putString("gfallback", v.trim()).apply() }

    fun hint(): String = key.let { if (it.isEmpty()) "" else "••••" + it.takeLast(4) }

    private fun js(code: String) { web.post { web.evaluateJavascript(code, null) } }
    private fun fail(q: String, msg: String) {
        js("window.onAiErr&&onAiErr($q,${JSONObject.quote(msg)})")
        js("onTok($q,'',true,true)")
    }

    private fun part(t: String) = JSONArray().put(JSONObject().put("text", t))

    private fun body(o: JSONObject): String {
        val contents = JSONArray()
        val turns = o.getJSONArray("turns")
        for (i in 0 until turns.length()) {
            val q = turns.getJSONObject(i)
            contents.put(JSONObject().put("role", "user").put("parts", part(q.getString("u"))))
            contents.put(JSONObject().put("role", "model").put("parts", part(q.getString("a"))))
        }
        contents.put(JSONObject().put("role", "user").put("parts", part(o.getString("user"))))
        return JSONObject()
            .put("systemInstruction", JSONObject().put("parts", part(o.getString("system"))))
            .put("contents", contents)
            .put("generationConfig", JSONObject().put("temperature", 0.9).put("topP", 0.95).put("maxOutputTokens", (o.optInt("max", 140) * 3).coerceIn(200, 900) + 400))
            .toString()
    }

    private fun open(model: String, key: String, stream: Boolean): HttpURLConnection {
        val m = URLEncoder.encode(model.trim().removePrefix("models/"), "UTF-8")
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$m:" +
            if (stream) "streamGenerateContent?alt=sse" else "generateContent"
        return (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true
            connectTimeout = 15000; readTimeout = 45000
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("x-goog-api-key", key.trim())
        }
    }

    private fun errText(code: Int, raw: String, model: String): String {
        val m = try { JSONObject(raw).getJSONObject("error").getString("message") } catch (_: Throwable) { "" }
        return when {
            code == 400 && m.contains("API key", true) -> "that API key is not valid"
            code == 401 || code == 403 -> "key rejected. Check it is a Gemini API key with access enabled"
            code == 404 -> "model \"$model\" was not found. Change it in AI settings"
            code == 429 -> "rate limit or daily quota reached for $model (429). Per-minute limits clear within a minute, daily quota resets at midnight Pacific time"
            code == 500 || code == 503 || code == 504 -> "Gemini is overloaded right now ($code). I retried, try again in a moment"
            else -> (m.ifBlank { "HTTP $code" }).take(140)
        }
    }

    private fun errMsg(conn: HttpURLConnection, model: String): String {
        val code = conn.responseCode
        val raw = try { (conn.errorStream ?: conn.inputStream).bufferedReader().readText() } catch (_: Throwable) { "" }
        return errText(code, raw, model)
    }

    private fun retryDelayMs(raw: String): Long {
        val m = Regex("\"retryDelay\"\\s*:\\s*\"([0-9.]+)s\"").find(raw) ?: return 0L
        return ((m.groupValues[1].toDoubleOrNull() ?: 0.0) * 1000).toLong()
    }

    private fun textOf(j: JSONObject): String {
        val parts = j.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
            ?: return ""
        val sb = StringBuilder()
        for (i in 0 until parts.length()) {
            val p = parts.getJSONObject(i)
            if (!p.optBoolean("thought", false)) sb.append(p.optString("text", ""))
        }
        return sb.toString()
    }

    fun ask(id: String, json: String) {
        val q = JSONObject.quote(id)
        ex.execute {
            var conn: HttpURLConnection? = null
            var got = false
            try {
                val mdl = model
                val payload = body(JSONObject(json)).toByteArray()
                val models = listOf(mdl, fallback).filter { it.isNotBlank() }.distinct()
                val keys = Keys.chain(ctx, key, Keys.get(ctx, "gkey2"))
                var lastErr = "no Gemini key saved"
                loop@ for ((mi, m) in models.withIndex()) {
                    for ((ki, k) in keys.withIndex()) {
                        var attempt = 0
                        while (attempt < 3) {
                            val c = open(m, k, true)
                            var code = 0
                            var raw = ""
                            try {
                                c.outputStream.use { it.write(payload) }
                                code = c.responseCode
                                if (code == 200) {
                                    conn = c
                                    if (ki > 0) js("window.onSwitch&&onSwitch('chat','backup key')")
                                    else if (mi > 0) js("window.onSwitch&&onSwitch('chat','backup model')")
                                    break@loop
                                }
                                raw = try { (c.errorStream ?: c.inputStream).bufferedReader().readText() } catch (_: Throwable) { "" }
                            } finally { if (conn !== c) c.disconnect() }
                            lastErr = errText(code, raw, m)
                            when (code) {
                                500, 503, 504 -> { attempt++; if (attempt < 3) Thread.sleep(if (attempt == 1) 1200L else 2600L) }
                                429 -> { val d = retryDelayMs(raw); if (attempt == 0 && keys.size == 1 && d in 1L..8000L) { attempt++; Thread.sleep(d + 300L) } else attempt = 3 }
                                401, 403 -> attempt = 3     // this key is not accepted: try the next one
                                400 -> if (raw.contains("API key", true)) attempt = 3 else break@loop
                                else -> break@loop
                            }
                        }
                    }
                }
                val live = conn ?: run { fail(q, lastErr); return@execute }
                val text = StringBuilder()
                var why = ""
                var pin = 0; var pout = 0
                live.inputStream.bufferedReader().use { r ->
                    while (true) {
                        val line = r.readLine() ?: break
                        if (!line.startsWith("data:")) continue
                        val payload = line.substring(5).trim()
                        if (payload.isEmpty() || payload == "[DONE]") continue
                        val j = JSONObject(payload)
                        val pf = j.optJSONObject("promptFeedback")?.optString("blockReason", "") ?: ""
                        if (pf.isNotEmpty()) why = pf
                        j.optJSONObject("usageMetadata")?.let {
                            pin = it.optInt("promptTokenCount", pin)
                            pout = it.optInt("candidatesTokenCount", 0) + it.optInt("thoughtsTokenCount", 0)
                        }
                        val t = textOf(j)
                        if (t.isEmpty()) continue
                        text.append(t); got = true
                        js("onTok($q,${JSONObject.quote(t)},false,false)")
                        if (text.length > 900) break
                    }
                }
                if (pin + pout > 0) Usage.add(ctx, "t", pin, pout)
                if (got) js("onTok($q,'',true,false)")
                else fail(q, if (why.isNotEmpty()) "Gemini blocked that message ($why)" else "Gemini sent an empty reply")
            } catch (t: UnknownHostException) { fail(q, "no internet connection")
            } catch (t: SocketTimeoutException) { if (got) js("onTok($q,'',true,false)") else fail(q, "Gemini took too long to answer")
            } catch (t: Throwable) { if (got) js("onTok($q,'',true,false)") else fail(q, t.message ?: "unknown error")
            } finally { conn?.disconnect() }
        }
    }

    /** One tiny request so the person knows the key and model work before they rely on it. */
    fun test(k: String, m: String) {
        ex.execute {
            var conn: HttpURLConnection? = null
            try {
                conn = open(m, k, false)
                val b = JSONObject().put("contents", JSONArray().put(JSONObject().put("parts", part("Reply with the single word: ok")))).toString()
                conn.outputStream.use { it.write(b.toByteArray()) }
                if (conn.responseCode == 200) js("onGeminiTest(true,${JSONObject.quote("Connected. $m is working.")})")
                else js("onGeminiTest(false,${JSONObject.quote(errMsg(conn, m))})")
            } catch (t: UnknownHostException) { js("onGeminiTest(false,'No internet connection.')")
            } catch (t: Throwable) { js("onGeminiTest(false,${JSONObject.quote(t.message ?: "Could not connect")})")
            } finally { conn?.disconnect() }
        }
    }
}
