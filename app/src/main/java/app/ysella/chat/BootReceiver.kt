package app.ysella.chat

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action != Intent.ACTION_BOOT_COMPLETED) return
        val sp = c.getSharedPreferences("ysella_alarms", 0)
        val now = System.currentTimeMillis()
        for ((id, v) in sp.all) {
            if (id == "proactive") continue
            val (ts, rep, text) = Alarms.parse((v as? String) ?: continue) ?: continue
            when {
                ts > now -> Alarms.set(c, id, ts, text, false, rep)
                rep > 0 -> Alarms.set(c, id, Alarms.nextAfter(ts, rep, now), text, true, rep)
                else -> sp.edit().remove(id).apply()
            }
        }
        Proactive.schedule(c)
    }
}
