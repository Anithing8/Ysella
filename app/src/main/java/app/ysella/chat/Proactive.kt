package app.ysella.chat

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import kotlin.random.Random

/**
 * Messages Ysella sends on her own. The app writes a small bank of messages with the AI while it is open;
 * when an alarm fires, one is taken from the bank and posted as a notification, and it is queued in the inbox
 * so the conversation shows it the next time the app opens.
 * freq: 0 off, 1 about daily, 2 a few a day, 3 often.
 */
object Proactive {
    private fun sp(c: Context) = c.getSharedPreferences("ysella_pro", 0)

    fun freq(c: Context) = sp(c).getInt("freq", 0)
    fun startHour(c: Context) = sp(c).getInt("sh", 10)
    fun endHour(c: Context) = sp(c).getInt("eh", 21)

    fun configure(c: Context, freq: Int, sh: Int, eh: Int) {
        sp(c).edit().putInt("freq", freq.coerceIn(0, 3)).putInt("sh", sh.coerceIn(0, 23)).putInt("eh", eh.coerceIn(1, 24)).apply()
        schedule(c)
    }

    fun schedule(c: Context) {
        val f = freq(c)
        if (f == 0) { Alarms.cancel(c, "proactive"); return }
        Alarms.set(c, "proactive", nextTime(System.currentTimeMillis(), f, startHour(c), endHour(c)), "p", true, 0)
    }

    /** At app start: keep the alarm registered (updates and reboots can drop it) without moving a time that is still ahead. */
    fun ensure(c: Context) {
        if (freq(c) == 0) { Alarms.cancel(c, "proactive"); return }
        val stored = c.getSharedPreferences("ysella_alarms", 0).getString("proactive", null)?.let { Alarms.parse(it) }
        if (stored != null && stored.first > System.currentTimeMillis()) Alarms.set(c, "proactive", stored.first, "p", true, 0)
        else schedule(c)
    }

    fun nextTime(now: Long, f: Int, sh: Int, eh: Int): Long {
        val (lo, hi) = when (f) { 1 -> 20.0 to 32.0; 2 -> 5.0 to 9.0; else -> 2.0 to 4.0 }
        val t = now + ((lo + Random.nextDouble() * (hi - lo)) * 3_600_000).toLong()
        return intoWindow(t, sh, eh)
    }

    /** Moves a time into the daily window (for example 10:00 to 21:00). */
    fun intoWindow(t: Long, sh: Int, eh: Int): Long {
        val cal = Calendar.getInstance().apply { timeInMillis = t }
        if (sh < eh) {
            val h = cal.get(Calendar.HOUR_OF_DAY)
            if (h < sh) { cal.set(Calendar.HOUR_OF_DAY, sh); cal.set(Calendar.MINUTE, Random.nextInt(0, 45)) }
            else if (h >= eh) { cal.add(Calendar.DAY_OF_YEAR, 1); cal.set(Calendar.HOUR_OF_DAY, sh); cal.set(Calendar.MINUTE, Random.nextInt(0, 45)) }
        }
        cal.set(Calendar.SECOND, 0)
        return cal.timeInMillis
    }

    // ----- bank of ready-made messages -----
    fun setBank(c: Context, json: String) {
        val arr = try { JSONArray(json) } catch (_: Throwable) { JSONArray() }
        val clean = JSONArray()
        for (i in 0 until minOf(arr.length(), 12)) {
            val s = arr.optString(i, "").trim()
            if (s.length in 4..400) clean.put(s)
        }
        sp(c).edit().putString("bank", clean.toString()).apply()
    }

    fun bankSize(c: Context): Int = try { JSONArray(sp(c).getString("bank", "[]")).length() } catch (_: Throwable) { 0 }

    fun pop(c: Context): String? {
        val arr = try { JSONArray(sp(c).getString("bank", "[]")) } catch (_: Throwable) { return null }
        if (arr.length() == 0) return null
        val first = arr.getString(0)
        val rest = JSONArray()
        for (i in 1 until arr.length()) rest.put(arr.get(i))
        sp(c).edit().putString("bank", rest.toString()).apply()
        return first
    }

    // ----- inbox: what was sent while the app was closed -----
    fun addInbox(c: Context, text: String) {
        val arr = try { JSONArray(sp(c).getString("inbox", "[]")) } catch (_: Throwable) { JSONArray() }
        arr.put(JSONObject().put("t", text).put("ts", System.currentTimeMillis()))
        val keep = JSONArray()
        for (i in maxOf(0, arr.length() - 20) until arr.length()) keep.put(arr.get(i))
        sp(c).edit().putString("inbox", keep.toString()).apply()
    }

    fun takeInbox(c: Context): String {
        val s = sp(c).getString("inbox", "[]") ?: "[]"
        sp(c).edit().putString("inbox", "[]").apply()
        return s
    }

    /** Called by the alarm. Posts one message if there is one ready, then books the next. */
    fun fire(c: Context) {
        val m = pop(c)
        if (m != null) {
            addInbox(c, m)
            Notifier.show(c, ("pro" + System.currentTimeMillis()).hashCode(), m, Notifier.MESSAGES)
        }
        schedule(c)
    }

    /** For the "send a test" button: posts a message now without changing the schedule. */
    fun test(c: Context): Boolean {
        val m = pop(c) ?: return false
        addInbox(c, m)
        Notifier.show(c, ("test" + System.currentTimeMillis()).hashCode(), m, Notifier.MESSAGES)
        return true
    }

    fun reset(c: Context) { sp(c).edit().clear().apply() }
}
