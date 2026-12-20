package app.ysella.chat

import android.webkit.WebView
import org.json.JSONArray
import org.json.JSONObject

/** One call the Kotlin side would have made into the web page, e.g. onTok("id","hi",false,false). */
class JsCall(val name: String, val args: List<Any?>) {
    fun str(i: Int): String = (args.getOrNull(i) as? String) ?: ""
    fun bool(i: Int): Boolean = (args.getOrNull(i) as? Boolean) ?: false
    fun arr(i: Int): JSONArray? = args.getOrNull(i) as? JSONArray
}

/**
 * Every message the engines, speech and downloads send to the page goes through here.
 * The classic app has no sink, so nothing changes. The fully native app installs a sink,
 * receives the same calls as plain Kotlin values and the (empty) page never sees them.
 */
object JsBus {
    @Volatile var sink: ((JsCall) -> Boolean)? = null

    fun send(web: WebView, code: String) {
        val s = sink
        if (s != null) {
            val call = try { parse(code) } catch (_: Throwable) { null }
            if (call != null && s(call)) return
        }
        web.post { web.evaluateJavascript(code, null) }
    }

    /** Reads "window.fn&&fn(args)" or "fn(args)" where args are strings, numbers, true/false/null, arrays or objects. */
    fun parse(code: String): JsCall? {
        var t = code.trim()
        if (t.startsWith("window.")) {
            val amp = t.indexOf("&&")
            if (amp < 0) return null
            t = t.substring(amp + 2).trim()
        }
        val open = t.indexOf('(')
        if (open <= 0 || !t.endsWith(")")) return null
        val name = t.substring(0, open)
        if (!name.all { it.isLetterOrDigit() || it == '_' }) return null
        val body = t.substring(open + 1, t.length - 1)
        val args = ArrayList<Any?>()
        var i = 0
        while (i < body.length) {
            while (i < body.length && (body[i] == ' ' || body[i] == ',')) i++
            if (i >= body.length) break
            val c = body[i]
            when {
                c == '"' -> {
                    var j = i + 1
                    while (j < body.length && body[j] != '"') { if (body[j] == '\\') j++; j++ }
                    if (j >= body.length) return null
                    args.add(JSONArray("[" + body.substring(i, j + 1) + "]").getString(0))
                    i = j + 1
                }
                c == '\'' -> {
                    var j = i + 1
                    while (j < body.length && body[j] != '\'') { if (body[j] == '\\') j++; j++ }
                    if (j >= body.length) return null
                    args.add(body.substring(i + 1, j).replace("\\'", "'"))
                    i = j + 1
                }
                c == '[' || c == '{' -> {
                    var depth = 0
                    var j = i
                    var inStr = false
                    while (j < body.length) {
                        val ch = body[j]
                        if (inStr) { if (ch == '\\') j++ else if (ch == '"') inStr = false }
                        else if (ch == '"') inStr = true
                        else if (ch == '[' || ch == '{') depth++
                        else if (ch == ']' || ch == '}') { depth--; if (depth == 0) break }
                        j++
                    }
                    if (j >= body.length) return null
                    val lit = body.substring(i, j + 1)
                    args.add(if (c == '[') JSONArray(lit) else JSONObject(lit))
                    i = j + 1
                }
                else -> {
                    var j = i
                    while (j < body.length && body[j] != ',') j++
                    val tok = body.substring(i, j).trim()
                    args.add(when (tok) {
                        "true" -> true
                        "false" -> false
                        "null", "undefined" -> null
                        else -> tok.toLongOrNull() ?: tok.toDoubleOrNull() ?: tok
                    })
                    i = j
                }
            }
        }
        return JsCall(name, args)
    }
}
