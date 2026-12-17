package app.ysella.chat

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val id = i.getStringExtra("id") ?: return
        val text = i.getStringExtra("text") ?: ""
        val rep = i.getIntExtra("rep", 0)
        val planned = i.getLongExtra("ts", 0L)

        when {
            id == "proactive" -> { Proactive.fire(c); return }   // books its own next time
            id.startsWith("checkin") -> {
                val body = Proactive.pop(c) ?: text            // an AI-written message when one is ready
                if (body.isNotBlank()) {
                    Proactive.addInbox(c, body)
                    Notifier.show(c, id.hashCode(), body, Notifier.CHECKIN)
                }
            }
            id == "focus" -> Notifier.show(c, id.hashCode(), text, Notifier.REMINDERS)
            else -> {
                val body = listOf(
                    "It’s time: $text.",
                    "Reminder: $text.",
                    "Don’t forget: $text."
                ).random()
                Notifier.show(c, id.hashCode(), body, Notifier.REMINDERS)
            }
        }
        if (rep > 0) {
            val now = System.currentTimeMillis()
            Alarms.set(c, id, Alarms.nextAfter(if (planned > 0) planned else now, rep, now), text, true, rep)
        } else c.getSharedPreferences("ysella_alarms", 0).edit().remove(id).apply()
    }
}
