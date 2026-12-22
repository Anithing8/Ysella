package app.ysella.chat

data class WebSettings(
    val webEnabled: Boolean = true,
    val lookupAvailable: Boolean = true,
    val city: String = ""
)

data class WebPlanResult(
    val q: String,
    val kinds: String,
    val updatedCity: String? = null
)

private val FACT_RE = Regex(
    """\A(?:tell me (?:about|more about)|explain|(?:what|who)(?:'s| is| are| was| were)|when (?:is|was|did|does|will)|where (?:is|was|are)|how (?:many|much|old|tall|far|long|big|fast|deep|high)|why (?:is|are|does|do|did)|define|meaning of|history of|capital of|population of|search(?: for)?|look up|google|find out(?: about)?)\b\s*(.*)\z""",
    RegexOption.IGNORE_CASE
)
private val NEWS_RE = Regex(
    """\b(news|headlines|latest (?:on|about)|what(?:'s| is) happening|what happened|updates? (?:on|about))\b""",
    RegexOption.IGNORE_CASE
)
private val WX_RE = Regex(
    """\b(weather|forecast|temperature|raining|umbrella|snowing|how (?:hot|cold|warm))\b""",
    RegexOption.IGNORE_CASE
)
private val ME_RE = Regex(
    """\b(i|i'm|im|my|me|mine|you|your|yours|yourself|we|our|us)\b""",
    RegexOption.IGNORE_CASE
)

private val TRAILING_PUNCT_RE = Regex("""[?!.]+\z""")
private val WX_PLACE_RE = Regex(
    """\b(?:in|at|for|of)\s+([A-Za-z][A-Za-z .'\-]{1,40}?)(?:\s+(?:today|tomorrow|tonight|now|right now|this (?:week|weekend)|next week))?\z""",
    RegexOption.IGNORE_CASE
)
private val NEWS_STRIP_RE = Regex(
    """\b(?:what(?:'s| is)|what|tell me|give me|any|the|latest|top|today'?s?|news|headlines|about|on|updates?|happening|happened|in|of)\b""",
    RegexOption.IGNORE_CASE
)
private val WS_RE = Regex("""\s+""")
private val LEAD_ART_RE = Regex("""\A(?:the|a|an)\s+""", RegexOption.IGNORE_CASE)
private val TRAIL_TIME_RE = Regex("""\s+(?:right now|now|today|currently)\z""", RegexOption.IGNORE_CASE)
private val VAGUE_Q_RE = Regex(
    """\A(?:up|that|this|it|there|new|going on|happening|good|wrong)\z""",
    RegexOption.IGNORE_CASE
)
private val HOW_RE = Regex("""\Ahow\b""", RegexOption.IGNORE_CASE)
private val STAT_RE = Regex(
    """\A(?:what(?:'s| is)(?: the)? )?((?:population|area|capital) of .+)\z""",
    RegexOption.IGNORE_CASE
)
private val LEAD_THE_RE = Regex("""\A(?:the)\s+""", RegexOption.IGNORE_CASE)
private val LIVE_RE = Regex(
    """\b(latest|current|currently|today|now|recent|score|won|winner|price|results?)\b""",
    RegexOption.IGNORE_CASE
)

private val HERE_RE = Regex("""\b(?:where am i|where are we(?: right now)?|my (?:current )?location|what (?:city|town|place|area|country) am i in|which (?:city|town) am i in)\b""", RegexOption.IGNORE_CASE)
private val NEAR_RE = Regex("""\b(?:near me|nearby|near here|around here|around me|close to me|close by|closest|nearest|near my location)\b""", RegexOption.IGNORE_CASE)
private val PLACE_CATS: List<Pair<String, Regex>> = listOf(
    "cafe" to Regex("""\b(?:cafes?|café|cafés|coffee(?: shops?)?)(?![A-Za-z])""", RegexOption.IGNORE_CASE),
    "restaurant" to Regex("""\b(?:restaurants?|food|places? to eat|dinner|lunch|breakfast)(?![A-Za-z])""", RegexOption.IGNORE_CASE),
    "pharmacy" to Regex("""\b(?:pharmacy|pharmacies|chemists?|medical (?:store|shop)s?|drug ?stores?)(?![A-Za-z])""", RegexOption.IGNORE_CASE),
    "atm" to Regex("""\b(?:atms?|cash machines?)(?![A-Za-z])""", RegexOption.IGNORE_CASE),
    "bank" to Regex("""\b(?:banks?)(?![A-Za-z])""", RegexOption.IGNORE_CASE),
    "hospital" to Regex("""\b(?:hospitals?|clinics?|doctors?)(?![A-Za-z])""", RegexOption.IGNORE_CASE),
    "fuel" to Regex("""\b(?:petrol(?: pumps?| stations?)?|gas stations?|fuel(?: stations?)?)(?![A-Za-z])""", RegexOption.IGNORE_CASE),
    "supermarket" to Regex("""\b(?:supermarkets?|grocery(?: stores?| shops?)?|groceries|kirana)(?![A-Za-z])""", RegexOption.IGNORE_CASE),
    "park" to Regex("""\b(?:parks?|gardens?)(?![A-Za-z])""", RegexOption.IGNORE_CASE),
    "hotel" to Regex("""\b(?:hotels?|places? to stay)(?![A-Za-z])""", RegexOption.IGNORE_CASE),
    "gym" to Regex("""\b(?:gyms?)(?![A-Za-z])""", RegexOption.IGNORE_CASE),
    "mall" to Regex("""\b(?:malls?)(?![A-Za-z])""", RegexOption.IGNORE_CASE),
    "bakery" to Regex("""\b(?:bakery|bakeries)(?![A-Za-z])""", RegexOption.IGNORE_CASE),
    "bus" to Regex("""\b(?:bus (?:stops?|stands?|stations?))(?![A-Za-z])""", RegexOption.IGNORE_CASE),
    "police" to Regex("""\b(?:police(?: stations?)?)(?![A-Za-z])""", RegexOption.IGNORE_CASE),
    "worship" to Regex("""\b(?:temples?|mosques?|church(?:es)?|gurudwaras?)(?![A-Za-z])""", RegexOption.IGNORE_CASE),
    "cinema" to Regex("""\b(?:cinemas?|movie theat(?:re|er)s?)(?![A-Za-z])""", RegexOption.IGNORE_CASE),
    "toilets" to Regex("""\b(?:toilets?|restrooms?|washrooms?)(?![A-Za-z])""", RegexOption.IGNORE_CASE),
    "icecream" to Regex("""\b(?:ice ?cream(?: shops?| parlou?rs?)?)(?![A-Za-z])""", RegexOption.IGNORE_CASE)
)

fun webPlan(raw: String, settings: WebSettings = WebSettings()): WebPlanResult? {
    if (!settings.webEnabled || !settings.lookupAvailable) return null
    val s = raw.trim().replace(TRAILING_PUNCT_RE, "")
    if (s.length < 4 || s.length > 140) return null

    // "here" as the city means the phone's location may be used
    if (HERE_RE.containsMatchIn(s)) return WebPlanResult(q = "here", kinds = "here")
    if (NEAR_RE.containsMatchIn(s)) {
        for ((cat, re) in PLACE_CATS) if (re.containsMatchIn(s)) return WebPlanResult(q = cat, kinds = "places")
    }

    if (WX_RE.containsMatchIn(s)) {
        val m = WX_PLACE_RE.find(s)
        val place = m?.groupValues?.get(1)?.trim() ?: settings.city
        if (settings.city == "here" && (m == null || ME_RE.containsMatchIn(place) || NEAR_RE.containsMatchIn(s))) return WebPlanResult(q = "here", kinds = "weather")
        if (place.isEmpty() || ME_RE.containsMatchIn(place)) return null
        return WebPlanResult(q = place, kinds = "weather", updatedCity = place)
    }

    if (NEWS_RE.containsMatchIn(s)) {
        var q = s.replace(NEWS_STRIP_RE, " ").replace(WS_RE, " ").trim()
        if (ME_RE.containsMatchIn(q)) q = ""
        return WebPlanResult(q = q, kinds = "news")
    }

    val m = FACT_RE.find(s) ?: return null
    var q = m.groupValues[1]
        .replace(LEAD_ART_RE, "")
        .replace(TRAIL_TIME_RE, "")
        .trim()
    if (q.length < 3 || ME_RE.containsMatchIn(q) || VAGUE_Q_RE.containsMatchIn(q)) return null
    if (HOW_RE.containsMatchIn(s)) q = s
    val stat = STAT_RE.find(s)
    if (stat != null) q = stat.groupValues[1].replace(LEAD_THE_RE, "")
    val live = LIVE_RE.containsMatchIn(s)
    return WebPlanResult(q = q, kinds = if (live) "facts,news" else "facts")
}
