package app.ysella.chat

import android.util.Xml
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Short facts, headlines and weather, so answers can come from real sources instead of a guess.
 * Wikipedia and DuckDuckGo give facts, Google News gives headlines, Open-Meteo gives weather. None of them needs a key.
 */
object Web {
    private val pool = Executors.newCachedThreadPool()
    private const val UA = "Ysella/1.0 (Android assistant)"

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    private fun get(url: String): String? {
        var c: HttpURLConnection? = null
        return try {
            c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 5000
            c.readTimeout = 5000
            c.setRequestProperty("User-Agent", UA)
            c.setRequestProperty("Accept", "application/json, application/xml;q=0.9, */*;q=0.5")
            if (c.responseCode !in 200..299) null
            else c.inputStream.use {
                val b = it.readBytes()
                String(b, 0, minOf(b.size, 400_000), Charsets.UTF_8)
            }
        } catch (_: Throwable) { null } finally { c?.disconnect() }
    }

    private fun wiki(q: String, lang: String): JSONObject? {
        val l = if (lang.length == 2) lang else "en"
        val raw = get("https://$l.wikipedia.org/w/api.php?action=query&generator=search&gsrsearch=${enc(q)}&gsrlimit=1" +
            "&prop=extracts%7Cinfo&inprop=url&exintro=1&explaintext=1&exchars=900&redirects=1&format=json&formatversion=2") ?: return null
        val pages = JSONObject(raw).optJSONObject("query")?.optJSONArray("pages") ?: return null
        if (pages.length() == 0) return null
        val p = pages.getJSONObject(0)
        val text = p.optString("extract").trim()
        if (text.isEmpty()) return null
        return JSONObject().put("title", p.optString("title")).put("text", text).put("url", p.optString("fullurl"))
    }

    private val statRe = Regex("^(population|area|capital) of (.+)$", RegexOption.IGNORE_CASE)

    private fun wdLabel(id: String): String? {
        val raw = get("https://www.wikidata.org/w/api.php?action=wbgetentities&ids=$id&props=labels&languages=en&format=json") ?: return null
        return JSONObject(raw).optJSONObject("entities")?.optJSONObject(id)?.optJSONObject("labels")?.optJSONObject("en")?.optString("value")
    }

    /** Exact figures (population, area, capital) straight from Wikidata, so a number is never left to a guess. */
    private fun stat(q: String): JSONObject? {
        val m = statRe.find(q.trim().removeSuffix("?")) ?: return null
        val kind = m.groupValues[1].lowercase(Locale.ROOT)
        val subject = m.groupValues[2].trim().removePrefix("the ").trim()
        if (subject.length < 2) return null
        val s = get("https://www.wikidata.org/w/api.php?action=wbsearchentities&search=${enc(subject)}&language=en&limit=1&format=json") ?: return null
        val hit = JSONObject(s).optJSONArray("search")?.optJSONObject(0) ?: return null
        val id = hit.optString("id"); if (id.isEmpty()) return null
        val label = hit.optString("label").ifEmpty { subject }
        val prop = when (kind) { "population" -> "P1082"; "area" -> "P2046"; else -> "P36" }
        val c = get("https://www.wikidata.org/w/api.php?action=wbgetclaims&entity=$id&property=$prop&format=json") ?: return null
        val arr = JSONObject(c).optJSONObject("claims")?.optJSONArray(prop) ?: return null
        if (arr.length() == 0) return null
        // prefer the claim marked preferred, otherwise the one with the latest date
        var best: JSONObject? = null; var bestKey = ""
        for (i in 0 until arr.length()) {
            val cl = arr.getJSONObject(i)
            val rank = cl.optString("rank")
            if (rank == "deprecated") continue
            val t = cl.optJSONObject("qualifiers")?.optJSONArray("P585")?.optJSONObject(0)
                ?.optJSONObject("datavalue")?.optJSONObject("value")?.optString("time") ?: ""
            val key = (if (rank == "preferred") "1" else "0") + t
            if (best == null || key > bestKey) { best = cl; bestKey = key }
        }
        val dv = best?.optJSONObject("mainsnak")?.optJSONObject("datavalue")?.optJSONObject("value") ?: return null
        val year = Regex("\\d{4}").find(bestKey.drop(1))?.value
        val text = when (kind) {
            "population" -> {
                val n = dv.optString("amount").removePrefix("+").toDoubleOrNull() ?: return null
                "Population of $label: " + String.format(Locale.US, "%,d", n.toLong()) + if (year != null) " (as of $year)." else "."
            }
            "area" -> {
                val n = dv.optString("amount").removePrefix("+").toDoubleOrNull() ?: return null
                "Area of $label: " + String.format(Locale.US, "%,d", n.toLong()) + " square kilometres."
            }
            else -> {
                val cap = dv.optString("id").takeIf { it.isNotEmpty() }?.let { wdLabel(it) } ?: return null
                "Capital of $label: $cap."
            }
        }
        return JSONObject().put("text", text).put("src", "Wikidata")
    }

    private fun ddg(q: String): JSONObject? {
        val raw = get("https://api.duckduckgo.com/?q=${enc(q)}&format=json&no_html=1&skip_disambig=1&t=ysella") ?: return null
        val o = JSONObject(raw)
        val ans = o.optString("Answer").trim()
        val text = if (ans.isNotEmpty()) ans else o.optString("AbstractText").trim()
        if (text.isEmpty()) return null
        return JSONObject().put("text", text.take(700)).put("src", o.optString("AbstractSource").ifEmpty { "DuckDuckGo" })
    }

    private fun news(q: String, lang: String, region: String): JSONArray? {
        val l = if (lang.length == 2) lang else "en"
        val r = if (region.length == 2) region else "US"
        val base = if (q.isBlank()) "https://news.google.com/rss?" else "https://news.google.com/rss/search?q=${enc(q)}&"
        val raw = get(base + "hl=$l-$r&gl=$r&ceid=$r:$l") ?: return null
        val p = Xml.newPullParser()
        p.setInput(StringReader(raw))
        val out = JSONArray()
        var inItem = false
        var tag = ""
        var title = ""
        var src = ""
        var date = ""
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT && out.length() < 5) {
            if (ev == XmlPullParser.START_TAG) {
                tag = p.name
                if (tag == "item") { inItem = true; title = ""; src = ""; date = "" }
            } else if (ev == XmlPullParser.TEXT) {
                if (inItem) {
                    if (tag == "title") title += p.text
                    else if (tag == "source") src += p.text
                    else if (tag == "pubDate") date += p.text
                }
            } else if (ev == XmlPullParser.END_TAG) {
                if (p.name == "item") {
                    inItem = false
                    var t = title.trim()
                    val s = src.trim()
                    if (s.isNotEmpty() && t.endsWith(" - $s")) t = t.removeSuffix(" - $s")
                    if (t.isNotEmpty()) out.put(JSONObject().put("t", t).put("s", s).put("d", date.trim()))
                }
                tag = ""
            }
            ev = p.next()
        }
        return if (out.length() > 0) out else null
    }

    private val codes = mapOf(
        0 to "clear", 1 to "mostly clear", 2 to "partly cloudy", 3 to "overcast", 45 to "foggy", 48 to "foggy",
        51 to "light drizzle", 53 to "drizzle", 55 to "heavy drizzle", 61 to "light rain", 63 to "rain", 65 to "heavy rain",
        71 to "light snow", 73 to "snow", 75 to "heavy snow", 80 to "rain showers", 81 to "rain showers", 82 to "heavy showers",
        95 to "a thunderstorm", 96 to "a thunderstorm with hail", 99 to "a thunderstorm with hail"
    )

    /** Finds a place. "gorakhpur india" has no match as written, so it also tries "gorakhpur", and the part before a comma. */
    private fun geocode(place: String): JSONObject? {
        val cleaned = place.trim().trim(',', '.', '?', '!')
        val tries = LinkedHashSet<String>()
        if (cleaned.isNotEmpty()) tries.add(cleaned)
        cleaned.substringBefore(',').trim().takeIf { it.isNotEmpty() }?.let { tries.add(it) }
        val words = cleaned.replace(",", " ").split(Regex("\\s+")).filter { it.isNotEmpty() }
        var n = words.size - 1
        while (n >= 1 && tries.size < 5) { tries.add(words.take(n).joinToString(" ")); n-- }
        for (q in tries) {
            val g = get("https://geocoding-api.open-meteo.com/v1/search?name=${enc(q)}&count=1&language=en&format=json") ?: continue
            val r = JSONObject(g).optJSONArray("results")?.optJSONObject(0)
            if (r != null) return r
        }
        return null
    }

    private fun weather(place: String): String? {
        val r = geocode(place) ?: return null
        val fahrenheit = Locale.getDefault().country in setOf("US", "LR", "BS", "BZ", "KY", "PW")
        val u = if (fahrenheit) "fahrenheit" else "celsius"
        val deg = if (fahrenheit) "°F" else "°C"
        val w = get("https://api.open-meteo.com/v1/forecast?latitude=${r.optDouble("latitude")}&longitude=${r.optDouble("longitude")}" +
            "&current=temperature_2m,apparent_temperature,weather_code,wind_speed_10m" +
            "&daily=temperature_2m_max,temperature_2m_min,precipitation_probability_max&forecast_days=2&timezone=auto&temperature_unit=$u") ?: return null
        val o = JSONObject(w)
        val cur = o.optJSONObject("current") ?: return null
        val day = o.optJSONObject("daily")
        val name = r.optString("name") + if (r.optString("country").isNotEmpty()) ", " + r.optString("country") else ""
        val sb = StringBuilder()
        sb.append(name).append(": ").append(Math.round(cur.optDouble("temperature_2m"))).append(deg)
        sb.append(", feels like ").append(Math.round(cur.optDouble("apparent_temperature"))).append(deg)
        sb.append(", ").append(codes[cur.optInt("weather_code")] ?: "mixed conditions")
        sb.append(", wind ").append(Math.round(cur.optDouble("wind_speed_10m"))).append(" km/h.")
        if (day != null) {
            val hi = day.optJSONArray("temperature_2m_max"); val lo = day.optJSONArray("temperature_2m_min")
            val rain = day.optJSONArray("precipitation_probability_max")
            if (hi != null && lo != null && hi.length() > 0 && lo.length() > 0)
                sb.append(" Today high ").append(Math.round(hi.optDouble(0))).append(deg).append(", low ").append(Math.round(lo.optDouble(0))).append(deg)
            if (rain != null && rain.length() > 0) sb.append(", rain chance ").append(rain.optInt(0)).append("%")
            if (hi != null && lo != null && hi.length() > 1 && lo.length() > 1)
                sb.append(". Tomorrow high ").append(Math.round(hi.optDouble(1))).append(deg).append(", low ").append(Math.round(lo.optDouble(1))).append(deg)
                    .append(if (rain != null && rain.length() > 1) ", rain chance " + rain.optInt(1) + "%." else ".")
            else sb.append(".")
        }
        return sb.toString()
    }

    /** kinds is a comma list of: facts, news, weather. The answer goes back to the page as one JSON object. */
    fun lookup(a: MainActivity, id: String, query: String, kinds: String) {
        val want = kinds.split(',').map { it.trim() }.toSet()
        val lang = Locale.getDefault().language
        val region = Locale.getDefault().country
        pool.execute {
            val jobs = ArrayList<Pair<String, java.util.concurrent.Future<Any?>>>()
            if ("facts" in want) {
                jobs.add("stat" to pool.submit(Callable<Any?> { stat(query) }))
                jobs.add("wiki" to pool.submit(Callable<Any?> { wiki(statRe.find(query.trim())?.groupValues?.get(2) ?: query, lang) }))
                jobs.add("ddg" to pool.submit(Callable<Any?> { ddg(query) }))
            }
            if ("news" in want) jobs.add("news" to pool.submit(Callable<Any?> { news(query, lang, region) }))
            if ("weather" in want) jobs.add("weather" to pool.submit(Callable<Any?> { weather(query) }))
            val out = JSONObject()
            val end = System.currentTimeMillis() + 7000
            for ((k, f) in jobs) {
                try {
                    val v = f.get(maxOf(200L, end - System.currentTimeMillis()), TimeUnit.MILLISECONDS)
                    if (v != null) out.put(k, v)
                } catch (_: Throwable) { f.cancel(true) }
            }
            a.js("window.onWeb&&onWeb(${JSONObject.quote(id)},${JSONObject.quote(out.toString())})")
        }
    }
}
