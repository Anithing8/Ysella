package app.ysella.chat

import android.Manifest
import android.app.SearchManager
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.view.KeyEvent
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Things Ysella can do on the phone when she is asked out loud or in the chat.
 * run() returns the reply to show, or "" when the sentence is not a phone command (the chat then answers as usual).
 * Calls and texts only open the dialer or the message screen, so nothing is sent without a tap.
 * alts are the other ways the speech engine thought it heard the sentence. They rescue misheard names.
 */
class Actions(private val a: MainActivity) {
    private val ui = Handler(Looper.getMainLooper())
    private val off = "That one is turned off in Assistant abilities."
    private val notNames = setOf("me", "you", "it", "back", "later", "ysella", "this", "that", "them", "him", "her", "off", "out", "up", "in")

    private val callRx = rx("(?:call|phone|ring|dial)\\s+(.+)")
    private val textRx = rx("(?:text|sms|message)\\s+(.+?)(?:\\s+(?:saying|that says|and say|say)\\s+(.+))?")

    private class Pending(val verb: String, val body: String, val options: List<Contacts.Person>, val at: Long)
    private var pending: Pending? = null

    private fun on(k: String) = a.prefs.getBoolean("ab_$k", true)
    private fun rx(p: String) = Regex(p, RegexOption.IGNORE_CASE)
    private fun norm(s: String) = s.lowercase(Locale.getDefault()).filter { it.isLetterOrDigit() }
    private fun audio(): AudioManager = a.getSystemService(AudioManager::class.java)

    private fun tidy(raw: String): String = raw.trim()
        .replace(rx("[?!.,]+$"), "")
        .replace(rx("^(?:hey |ok |okay )?(?:ysella[, ]+)?(?:please |can you |could you |would you |will you )?"), "")
        .replace(rx(" please$"), "").trim()

    /** Starts something that does not take the screen away (alarm, timer) and says whether it worked. */
    private fun launchNow(i: Intent): Boolean {
        var ok = false
        val l = CountDownLatch(1)
        a.runOnUiThread {
            try { a.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); ok = true } catch (_: Throwable) {}
            l.countDown()
        }
        l.await(2, TimeUnit.SECONDS)
        return ok
    }

    /** Starts another app after Ysella has had a moment to say what she is doing. */
    private fun later(i: Intent) {
        ui.postDelayed({ try { a.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Throwable) {} }, 1400)
    }

    fun run(raw: String, alts: List<String> = emptyList()): String {
        val primary = tidy(raw)
        if (primary.isEmpty() || primary.length > 160) return ""
        val others = alts.map { tidy(it) }.filter { it.isNotEmpty() && it.length <= 160 && !it.equals(primary, true) }.distinct().take(4)
        pendingReply(primary, others)?.let { return it }
        return one(primary, others, true)
    }

    private fun one(o: String, others: List<String>, tryOthers: Boolean): String {
        // ---- answers that need no permission
        if (rx("(?:what(?:'s| is) )?(?:the )?(?:current )?time(?: is it)?(?: now)?|what time is it(?: now)?").matches(o))
            return "It's " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date()) + "."
        if (rx("(?:what(?:'s| is) )?(?:the |today's )?date(?: today)?|what day is (?:it|today)(?: today)?").matches(o))
            return "Today is " + SimpleDateFormat("EEEE, MMMM d", Locale.getDefault()).format(Date()) + "."
        if (rx("(?:what(?:'s| is) )?(?:my |the )?battery(?: level| percentage| percent)?|how much battery(?: do i have)?(?: left)?").matches(o)) {
            val bm = a.getSystemService(BatteryManager::class.java)
            val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            return "Battery is at $pct%" + if (bm.isCharging) ", charging." else "."
        }
        if (rx("what can you do(?: on my phone)?|what commands do you know|what are your abilities").matches(o)) return abilities()

        // ---- alarms and timers
        rx("(?:set|create|add|make)(?: an?)? alarm(?: for| at)?\\s+(.+)|wake me(?: up)?(?: at)?\\s+(.+)").matchEntire(o)?.let { r ->
            if (!on("clock")) return off
            val c = clock(r.groupValues[1].ifEmpty { r.groupValues[2] }) ?: return "What time should I set it for?"
            val i = Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, c.first)
                .putExtra(AlarmClock.EXTRA_MINUTES, c.second).putExtra(AlarmClock.EXTRA_MESSAGE, "Ysella")
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            return if (launchNow(i)) "Alarm set for " + nice(c.first, c.second) + "." else "I couldn't reach the clock app."
        }
        rx("(?:set|start|create)(?: an?)? timer(?: for)?\\s+(.+)|timer(?: for)?\\s+(.+)").matchEntire(o)?.let { r ->
            if (!on("clock")) return off
            val s = seconds(r.groupValues[1].ifEmpty { r.groupValues[2] })
            if (s <= 0) return "How long should the timer run?"
            val i = Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, s)
                .putExtra(AlarmClock.EXTRA_MESSAGE, "Ysella").putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            return if (launchNow(i)) "Timer started for " + spoken(s) + "." else "I couldn't reach the clock app."
        }

        // ---- phone controls
        rx("(?:turn |switch )?(on|off)(?: the)? (?:flashlight|torch|flash light|flash)|(?:turn |switch )?(?:the )?(?:flashlight|torch|flash light)(?: (on|off))?|toggle(?: the)? (?:flashlight|torch)").matchEntire(o)?.let { r ->
            if (!on("device")) return off
            val want = r.groupValues[1].ifEmpty { r.groupValues[2] }.lowercase(Locale.getDefault())
            return torch(when (want) { "on" -> true; "off" -> false; else -> !a.prefs.getBoolean("torch", false) })
        }
        rx("(?:turn )?(?:the )?volume (up|down)|turn (?:it |the volume )?(up|down)|(louder|quieter)").matchEntire(o)?.let { r ->
            if (!on("device")) return off
            val d = r.groupValues[1].ifEmpty { r.groupValues[2] }.ifEmpty { if (r.groupValues[3].equals("louder", true)) "up" else "down" }.lowercase(Locale.getDefault())
            audio().adjustStreamVolume(AudioManager.STREAM_MUSIC, if (d == "up") AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
            return if (d == "up") "Louder." else "Quieter."
        }
        rx("(?:set )?(?:the )?volume (?:to|at) (\\d{1,3})(?: ?%| percent)?").matchEntire(o)?.let { r ->
            if (!on("device")) return off
            val p = r.groupValues[1].toInt().coerceIn(0, 100)
            val am = audio()
            am.setStreamVolume(AudioManager.STREAM_MUSIC, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC) * p / 100, AudioManager.FLAG_SHOW_UI)
            return "Volume at $p%."
        }
        rx("(mute|unmute)(?: the)?(?: phone| sound| volume)?").matchEntire(o)?.let { r ->
            if (!on("device")) return off
            val m = r.groupValues[1].equals("mute", true)
            audio().adjustStreamVolume(AudioManager.STREAM_MUSIC, if (m) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI)
            return if (m) "Muted." else "Sound is back on."
        }
        rx("(?:open )?(wi-?fi|bluetooth|airplane|display|sound|battery|location|hotspot|accessibility|date)\\s+settings|(?:turn|switch)\\s+(?:on|off)\\s+(?:the\\s+)?(wi-?fi|bluetooth|airplane mode|hotspot|location)").matchEntire(o)?.let { r ->
            if (!on("device")) return off
            val k = norm(r.groupValues[1].ifEmpty { r.groupValues[2] })
            val act = when {
                k.startsWith("wifi") -> Settings.ACTION_WIFI_SETTINGS
                k.startsWith("bluetooth") -> Settings.ACTION_BLUETOOTH_SETTINGS
                k.startsWith("airplane") -> Settings.ACTION_AIRPLANE_MODE_SETTINGS
                k.startsWith("display") -> Settings.ACTION_DISPLAY_SETTINGS
                k.startsWith("sound") -> Settings.ACTION_SOUND_SETTINGS
                k.startsWith("battery") -> Settings.ACTION_BATTERY_SAVER_SETTINGS
                k.startsWith("location") -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
                k.startsWith("hotspot") -> Settings.ACTION_WIRELESS_SETTINGS
                k.startsWith("accessibility") -> Settings.ACTION_ACCESSIBILITY_SETTINGS
                else -> Settings.ACTION_DATE_SETTINGS
            }
            later(Intent(act))
            return if (r.groupValues[2].isNotEmpty()) "Android doesn't let apps switch that on or off directly, so I'm opening its settings."
                   else "Opening the settings."
        }

        // ---- music
        rx("(?:pause|resume)(?: the)?(?: music| song| playback| audio)?|(?:stop|play)(?: the)? (?:music|song|playback|audio)|(?:next|skip)(?: the| this)? (?:song|track)|skip(?: this)?|(?:previous|last) (?:song|track)|go back a song").matchEntire(o)?.let {
            if (!on("music")) return off
            val w = o.lowercase(Locale.getDefault())
            val key = when {
                w.contains("next") || w.startsWith("skip") -> KeyEvent.KEYCODE_MEDIA_NEXT
                w.contains("previous") || w.contains("last") || w.contains("go back") -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
                w.startsWith("stop") -> KeyEvent.KEYCODE_MEDIA_STOP
                w.startsWith("play") -> KeyEvent.KEYCODE_MEDIA_PLAY
                else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            }
            val am = audio()
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
            return "Done."
        }
        rx("play (.+?)(?: on (?:spotify|youtube music|youtube))?").matchEntire(o)?.let { r ->
            val q = r.groupValues[1].trim()
            if (rx("(?:a |some |the )?(?:game|games|with|along|pretend|around|dumb|nice)\\b.*").matches(q) || q.split(" ").size > 8) return@let
            if (!on("music")) return off
            val i = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
                .putExtra(SearchManager.QUERY, q).putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
            later(if (i.resolveActivity(a.packageManager) != null) i
                  else Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(q))))
            return "Playing $q."
        }

        // ---- calls and texts: they only open the dialer or the message screen
        callRx.matchEntire(o)?.let { r ->
            val who = r.groupValues[1].removePrefix("my ").trim()
            if (blocked(who)) return@let
            if (!on("calls")) return off
            return resolve("call", names(who, others, callRx), "")
        }
        textRx.matchEntire(o)?.let { r ->
            val who = r.groupValues[1].removePrefix("my ").trim()
            val body = r.groupValues[2].trim()
            if (o.startsWith("message", true) && body.isEmpty()) return@let
            if (blocked(who)) return@let
            if (!on("texts")) return off
            return resolve("text", names(who, others, textRx), body)
        }

        // ---- maps and web
        rx("(?:navigate|directions|take me|drive|route)(?: me)?(?: to)?\\s+(.+)|how do i get to (.+)|(?:find|show)(?: me)?\\s+(.+?)\\s+(?:near me|nearby|around here)").matchEntire(o)?.let { r ->
            if (!on("maps")) return off
            val go = r.groupValues[1].ifEmpty { r.groupValues[2] }
            if (go.isNotEmpty()) { later(Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + Uri.encode(go)))); return "Starting directions to $go." }
            val near = r.groupValues[3]
            later(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(near))))
            return "Looking for $near nearby."
        }
        rx("(?:search (?:the web|google|online)(?: for)?|web search(?: for)?|google search(?: for)?|google for)\\s+(.+)").matchEntire(o)?.let { r ->
            if (!on("web")) return off
            val q = r.groupValues[1].trim()
            later(Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, q))
            return "Searching for $q."
        }

        // ---- apps
        rx("(?:open|launch|start)\\s+(?:the\\s+)?(.+?)(?: app)?").matchEntire(o)?.let { r ->
            val name = r.groupValues[1].trim()
            if (name.split(" ").size > 3 || rx("(?:up|my |your |a |an |our ).*").matches(name) || norm(name).isEmpty()) return@let
            if (!on("apps")) return off
            val pm = a.packageManager
            val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            val tries = listOf(name) + others.mapNotNull { rx("(?:open|launch|start)\\s+(?:the\\s+)?(.+?)(?: app)?").matchEntire(it)?.groupValues?.get(1) }
            val key = norm(name)
            val hit = apps.firstOrNull { norm(it.loadLabel(pm).toString()) == key }
                ?: apps.firstOrNull { norm(it.loadLabel(pm).toString()).startsWith(key) }
                ?: apps.firstOrNull { norm(it.loadLabel(pm).toString()).contains(key) }
                ?: apps.maxByOrNull { app -> tries.maxOf { Contacts.similar(it, app.loadLabel(pm).toString()) } }
                    ?.takeIf { app -> tries.maxOf { Contacts.similar(it, app.loadLabel(pm).toString()) } >= 0.82 }
                ?: return "I can't find an app called $name."
            val li = pm.getLaunchIntentForPackage(hit.activityInfo.packageName) ?: return "I can't open ${hit.loadLabel(pm)}."
            later(li)
            return "Opening ${hit.loadLabel(pm)}."
        }

        // A name that was misheard in the main version may be right in another one.
        if (tryOthers) for (alt in others) {
            if (callRx.matches(alt) || textRx.matches(alt)) {
                val r = one(alt, emptyList(), false)
                if (r.isNotEmpty()) return r
            }
        }
        return ""
    }

    private fun blocked(who: String): Boolean {
        val w = who.split(" ").filter { it.isNotEmpty() }
        return w.isEmpty() || w.first().lowercase(Locale.getDefault()) in notNames || w.size > 3
    }

    /** The name as heard in the main version and in the other versions of the same sentence. */
    private fun names(who: String, others: List<String>, r: Regex): List<String> {
        val l = ArrayList<String>()
        l.add(who)
        for (alt in others) {
            val m = r.matchEntire(alt) ?: continue
            val w = m.groupValues[1].removePrefix("my ").trim()
            if (w.isNotEmpty() && !blocked(w) && w !in l) l.add(w)
        }
        return l
    }

    private fun resolve(verb: String, who: List<String>, body: String): String {
        val first = who.first()
        if (first.length >= 3 && first.all { it.isDigit() || it in " +-()" } && first.count { it.isDigit() } >= 3)
            return finish(verb, Contacts.Person(first, first.filter { it.isDigit() || it == '+' }), body)
        if (!Contacts.allowed(a)) {
            a.runOnUiThread { try { a.requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), 3) } catch (_: Throwable) {} }
            return "I need access to your contacts to find $first. Allow it, then ask me again."
        }
        val ms = Contacts.find(a, who)
        if (ms.isEmpty()) return "I couldn't find $first in your contacts."
        val close = ms.filter { ms[0].score - it.score < 0.03 }
        if (close.size > 1) {
            val opts = close.take(3).map { it.person }
            pending = Pending(verb, body, opts, System.currentTimeMillis())
            return "Which one: " + opts.joinToString(" or ") { it.name } + "?"
        }
        return finish(verb, ms[0].person, body)
    }

    private fun finish(verb: String, p: Contacts.Person, body: String): String {
        return if (verb == "call") {
            later(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(p.number))))
            "Opening the dialer for ${p.name}."
        } else {
            later(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(p.number))).putExtra("sms_body", body))
            "Opening a message to ${p.name}" + if (body.isNotEmpty()) " with your text ready. Tap send when it looks right." else "."
        }
    }

    /** The answer to "Which one?" for a name that matched more than one contact. */
    private fun pendingReply(o: String, alts: List<String>): String? {
        val p = pending ?: return null
        if (System.currentTimeMillis() - p.at > 45_000) { pending = null; return null }
        if (rx("cancel|never ?mind|forget it|stop|no").matches(o)) { pending = null; return "Okay." }
        val ord = mapOf("first" to 0, "1" to 0, "one" to 0, "second" to 1, "2" to 1, "two" to 1, "third" to 2, "3" to 2, "three" to 2)
        var idx = -1
        for (w in o.lowercase(Locale.getDefault()).split(' ')) ord[w]?.let { idx = it }
        if (idx !in p.options.indices) {
            val words = (listOf(o) + alts).flatMap { it.split(' ') }.filter { it.length > 1 }
            val counts = p.options.map { per ->
                val toks = per.name.split(' ').filter { it.length > 1 }
                words.count { w -> toks.any { t -> Contacts.similar(w, t) >= 0.8 } }
            }
            val top = counts.maxOrNull() ?: 0
            idx = if (top > 0 && counts.count { it == top } == 1) counts.indexOf(top) else -1
        }
        pending = null
        if (idx !in p.options.indices) return null
        return finish(p.verb, p.options[idx], p.body)
    }

    private fun abilities(): String {
        val l = mutableListOf<String>()
        if (on("clock")) l.add("set alarms and timers")
        if (on("calls")) l.add("start a call")
        if (on("texts")) l.add("write a text")
        if (on("apps")) l.add("open apps")
        if (on("device")) l.add("control the flashlight and volume")
        if (on("maps")) l.add("start directions")
        if (on("web")) l.add("search the web")
        if (on("music")) l.add("play music")
        val tail = "I can also look things up online, tell you the weather and the news, do quick maths and unit conversions, tell you the time, the date and your battery, and keep reminders and notes."
        return if (l.isEmpty()) tail else "I can " + l.dropLast(1).joinToString(", ") + (if (l.size > 1) " and " else "") + l.last() + ". " + tail
    }

    private fun torch(v: Boolean): String {
        return try {
            val cm = a.getSystemService(CameraManager::class.java)
            val id = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
            if (id == null) {
                "This phone has no flashlight."
            } else {
                cm.setTorchMode(id, v)
                a.prefs.edit().putBoolean("torch", v).apply()
                if (v) "Flashlight on." else "Flashlight off."
            }
        } catch (_: Throwable) {
            "I couldn't reach the flashlight."
        }
    }

    private fun nice(h: Int, m: Int): String {
        val c = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m) }
        return DateFormat.getTimeInstance(DateFormat.SHORT).format(c.time)
    }

    private fun spoken(sec: Int): String {
        val h = sec / 3600; val m = sec % 3600 / 60; val s = sec % 60
        val p = mutableListOf<String>()
        if (h > 0) p.add("$h hour" + if (h > 1) "s" else "")
        if (m > 0) p.add("$m minute" + if (m > 1) "s" else "")
        if (s > 0) p.add("$s second" + if (s > 1) "s" else "")
        return p.joinToString(" ")
    }

    private fun seconds(s: String): Int {
        val t = s.lowercase(Locale.getDefault()).replace("half an hour", "30 minutes")
            .replace(rx("\\ban? hour\\b"), "1 hour").replace(rx("\\ban? minute\\b"), "1 minute")
        var sec = 0.0
        Regex("(\\d+(?:\\.\\d+)?)\\s*(hours?|hrs?|h|minutes?|mins?|m|seconds?|secs?|s)\\b").findAll(t).forEach { m ->
            sec += m.groupValues[1].toDouble() * when (m.groupValues[2][0]) { 'h' -> 3600; 'm' -> 60; else -> 1 }
        }
        return sec.toInt()
    }

    /** Hour and minute for an alarm. With no am or pm, it picks whichever comes up next. */
    private fun clock(s: String): Pair<Int, Int>? {
        val w = s.lowercase(Locale.getDefault())
        if (w.contains("noon")) return 12 to 0
        if (w.contains("midnight")) return 0 to 0
        val m = Regex("(\\d{1,2})(?:[: ](\\d{2}))?\\s*(a\\.?m\\.?|p\\.?m\\.?)?").find(w) ?: return null
        var h = m.groupValues[1].toInt()
        val mi = m.groupValues[2].ifEmpty { "0" }.toInt()
        if (mi > 59) return null
        val ap = m.groupValues[3]
        if (ap.startsWith("p") && h < 12) h += 12
        if (ap.startsWith("a") && h == 12) h = 0
        if (h > 23) return null
        if (ap.isEmpty() && h in 1..12) {
            val now = Calendar.getInstance()
            fun at(hour: Int) = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, mi); set(Calendar.SECOND, 0) }
            h = if (at(h % 12).after(now)) h % 12 else if (at(h % 12 + 12).after(now)) h % 12 + 12 else h % 12
        }
        return h to mi
    }
}
