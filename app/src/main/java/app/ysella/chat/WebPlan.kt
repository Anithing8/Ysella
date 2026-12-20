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

fun webPlan(raw: String, settings: WebSettings = WebSettings()): WebPlanResult? {
    if (!settings.webEnabled || !settings.lookupAvailable) return null
    val s = raw.trim().replace(TRAILING_PUNCT_RE, "")
    if (s.length < 4 || s.length > 140) return null

    if (WX_RE.containsMatchIn(s)) {
        val m = WX_PLACE_RE.find(s)
        val place = m?.groupValues?.get(1)?.trim() ?: settings.city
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
