package app.ysella.chat

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build

/** Reminders and the daily check-in. rep = 0 once, otherwise repeat every `rep` days. */
object Alarms {
    private fun pi(c: Context, id: String, text: String, ts: Long, rep: Int): PendingIntent {
        val i = Intent(c, AlarmReceiver::class.java)
            .putExtra("id", id).putExtra("text", text).putExtra("ts", ts).putExtra("rep", rep)
        return PendingIntent.getBroadcast(c, id.hashCode(), i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    fun set(c: Context, id: String, ts: Long, text: String, persist: Boolean, rep: Int = 0) {
        val am = c.getSystemService(AlarmManager::class.java)
        val p = pi(c, id, text, ts, rep)
        if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms())
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ts, p)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ts, p)
        if (persist) c.getSharedPreferences("ysella_alarms", 0).edit().putString(id, "$ts|$rep|$text").apply()
    }

    fun cancel(c: Context, id: String) {
        c.getSystemService(AlarmManager::class.java).cancel(pi(c, id, "", 0, 0))
        c.getSharedPreferences("ysella_alarms", 0).edit().remove(id).apply()
    }

    fun cancelAll(c: Context) {
        val sp = c.getSharedPreferences("ysella_alarms", 0)
        for (id in sp.all.keys.toList()) cancel(c, id)
    }

    /** First repeat of [ts] that is later than [now]. */
    fun nextAfter(ts: Long, rep: Int, now: Long): Long {
        val c = java.util.Calendar.getInstance().apply { timeInMillis = ts }
        while (c.timeInMillis <= now) c.add(java.util.Calendar.DAY_OF_YEAR, rep)
        return c.timeInMillis
    }

    /** Stored as "ts|rep|text". Older versions stored "ts|text". */
    fun parse(v: String): Triple<Long, Int, String>? {
        val p = v.split("|", limit = 3)
        if (p.size == 3 && p[1].toIntOrNull() != null) return p[0].toLongOrNull()?.let { Triple(it, p[1].toInt(), p[2]) }
        val ts = v.substringBefore("|").toLongOrNull() ?: return null
        return Triple(ts, 0, v.substringAfter("|"))
    }
}
