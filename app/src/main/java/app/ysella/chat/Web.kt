package app.ysella.chat

import android.Manifest
import android.location.Geocoder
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

    private class Here(val lat: Double, val lon: Double, val name: String)

    /** Where the phone is, with a readable name such as "Gorakhpur, Uttar Pradesh, India". */
    private fun here(a: MainActivity): Here? {
        val l = Geo.current(a) ?: return null
        var name: String? = null
        val raw = get("https://api.bigdatacloud.net/data/reverse-geocode-client?latitude=${l.latitude}&longitude=${l.longitude}&localityLanguage=en")
        if (raw != null) {
            try {
                val o = JSONObject(raw)
                val city = o.optString("city").ifEmpty { o.optString("locality") }
                val parts = listOf(city, o.optString("principalSubdivision"), o.optString("countryName")).filter { it.isNotBlank() }.distinct()
                if (parts.isNotEmpty()) name = parts.joinToString(", ")
            } catch (_: Throwable) {}
        }
        if (name == null) {
            try {
                @Suppress("DEPRECATION")
                val ad = Geocoder(a, Locale.getDefault()).getFromLocation(l.latitude, l.longitude, 1)?.firstOrNull()
                if (ad != null) {
                    val parts = listOf(ad.locality ?: ad.subAdminArea ?: "", ad.adminArea ?: "", ad.countryName ?: "").filter { it.isNotBlank() }.distinct()
                    if (parts.isNotEmpty()) name = parts.joinToString(", ")
                }
            } catch (_: Throwable) {}
        }
        return Here(l.latitude, l.longitude, name ?: "your current location")
    }

    private fun haversine(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371000.0
        val p1 = Math.toRadians(lat1); val p2 = Math.toRadians(lat2)
        val dp = p2 - p1; val dl = Math.toRadians(lon2 - lon1)
        val x = Math.sin(dp / 2) * Math.sin(dp / 2) + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2)
        return 2 * r * Math.atan2(Math.sqrt(x), Math.sqrt(1 - x))
    }

    private val placeFilters = mapOf(
        "cafe" to listOf("amenity=cafe"),
        "restaurant" to listOf("amenity=restaurant", "amenity=fast_food"),
        "pharmacy" to listOf("amenity=pharmacy"),
        "atm" to listOf("amenity=atm"),
        "bank" to listOf("amenity=bank"),
        "hospital" to listOf("amenity=hospital", "amenity=clinic"),
        "fuel" to listOf("amenity=fuel"),
        "supermarket" to listOf("shop=supermarket", "shop=convenience"),
        "park" to listOf("leisure=park"),
        "hotel" to listOf("tourism=hotel", "tourism=guest_house"),
        "gym" to listOf("leisure=fitness_centre"),
        "mall" to listOf("shop=mall"),
        "bakery" to listOf("shop=bakery"),
        "bus" to listOf("highway=bus_stop"),
        "police" to listOf("amenity=police"),
        "worship" to listOf("amenity=place_of_worship"),
        "cinema" to listOf("amenity=cinema"),
        "toilets" to listOf("amenity=toilets"),
        "icecream" to listOf("amenity=ice_cream", "shop=ice_cream")
    )
    private val placeLabels = mapOf(
        "cafe" to "cafes", "restaurant" to "restaurants", "pharmacy" to "pharmacies", "atm" to "ATMs", "bank" to "banks",
        "hospital" to "hospitals and clinics", "fuel" to "petrol stations", "supermarket" to "supermarkets and grocery shops",
        "park" to "parks", "hotel" to "hotels", "gym" to "gyms", "mall" to "malls", "bakery" to "bakeries", "bus" to "bus stops",
        "police" to "police stations", "worship" to "places of worship", "cinema" to "cinemas", "toilets" to "public toilets",
        "icecream" to "ice cream places"
    )

    /** Names and distances of places around the phone, from OpenStreetMap. */
    private fun places(a: MainActivity, cat: String): String? {
        val l = Geo.current(a) ?: return null
        val filters = placeFilters[cat] ?: return null
        val label = placeLabels[cat] ?: cat
        for (radius in listOf(1500, 4000)) {
            val sel = filters.joinToString("") { f ->
                val k = f.substringBefore('='); val v = f.substringAfter('=')
                "nwr(around:$radius,${l.latitude},${l.longitude})[$k=$v];"
            }
            val q = "[out:json][timeout:10];($sel);out center 60;"
            val raw = get("https://overpass-api.de/api/interpreter?data=${enc(q)}")
                ?: get("https://overpass.kumi.systems/api/interpreter?data=${enc(q)}") ?: continue
            val els = try { JSONObject(raw).optJSONArray("elements") } catch (_: Throwable) { null } ?: continue
            val found = ArrayList<Pair<String, Double>>()
            val seen = HashSet<String>()
            for (i in 0 until els.length()) {
                val e = els.optJSONObject(i) ?: continue
                val name = e.optJSONObject("tags")?.optString("name").orEmpty().trim()
                if (name.isEmpty() || !seen.add(name.lowercase(Locale.ROOT))) continue
                val lat = if (e.has("lat")) e.optDouble("lat") else e.optJSONObject("center")?.optDouble("lat") ?: continue
                val lon = if (e.has("lon")) e.optDouble("lon") else e.optJSONObject("center")?.optDouble("lon") ?: continue
                found.add(name to haversine(l.latitude, l.longitude, lat, lon))
            }
            found.sortBy { it.second }
            if (found.size >= 3 || radius == 4000) {
                if (found.isEmpty()) return "No $label found within 4 km of them."
                return "Nearby $label, closest first: " + found.take(6).joinToString("; ") { (n, d) ->
                    n + " (" + (if (d < 1000) "${(Math.round(d / 10.0) * 10)} m" else String.format(Locale.US, "%.1f km", d / 1000.0)) + ")"
                } + "."
            }
        }
        return null
    }

    private fun weather(a: MainActivity, place: String): String? {
        val lat: Double; val lon: Double; val name: String
        if (place == "here") {
            val h = here(a) ?: return null
            lat = h.lat; lon = h.lon; name = h.name
        } else {
            val r = geocode(place) ?: return null
            lat = r.optDouble("latitude"); lon = r.optDouble("longitude")
            name = r.optString("name") + if (r.optString("country").isNotEmpty()) ", " + r.optString("country") else ""
        }
        val fahrenheit = Locale.getDefault().country in setOf("US", "LR", "BS", "BZ", "KY", "PW")
        val u = if (fahrenheit) "fahrenheit" else "celsius"
        val deg = if (fahrenheit) "°F" else "°C"
        val w = get("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
            "&current=temperature_2m,apparent_temperature,weather_code,wind_speed_10m" +
            "&daily=temperature_2m_max,temperature_2m_min,precipitation_probability_max&forecast_days=2&timezone=auto&temperature_unit=$u") ?: return null
        val o = JSONObject(w)
        val cur = o.optJSONObject("current") ?: return null
        val day = o.optJSONObject("daily")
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
            val out = JSONObject()
            val needsLocation = "here" in want || "places" in want || ("weather" in want && query == "here")
            if (needsLocation) {
                if (!Geo.allowed(a)) {
                    // ask now; the reply tells the person to allow it and ask again
                    a.runOnUiThread { try { a.requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 6) } catch (_: Throwable) {} }
                    out.put("loc", "need")
                    a.js("window.onWeb&&onWeb(${JSONObject.quote(id)},${JSONObject.quote(out.toString())})")
                    return@execute
                }
                if (Geo.current(a) == null) {
                    out.put("loc", "off")
                    a.js("window.onWeb&&onWeb(${JSONObject.quote(id)},${JSONObject.quote(out.toString())})")
                    return@execute
                }
            }
            if ("here" in want) jobs.add("here" to pool.submit(Callable<Any?> { here(a)?.name }))
            if ("places" in want) jobs.add("places" to pool.submit(Callable<Any?> { places(a, query) }))
            if ("facts" in want) {
                jobs.add("stat" to pool.submit(Callable<Any?> { stat(query) }))
                jobs.add("wiki" to pool.submit(Callable<Any?> { wiki(statRe.find(query.trim())?.groupValues?.get(2) ?: query, lang) }))
                jobs.add("ddg" to pool.submit(Callable<Any?> { ddg(query) }))
            }
            if ("news" in want) jobs.add("news" to pool.submit(Callable<Any?> { news(query, lang, region) }))
            if ("weather" in want) jobs.add("weather" to pool.submit(Callable<Any?> { weather(a, query) }))
            val end = System.currentTimeMillis() + (if ("places" in want) 16000 else 7000)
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
