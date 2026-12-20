package app.ysella.chat

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build

/** One place that builds every notification Ysella posts. */
object Notifier {
    const val REMINDERS = "ysella"
    const val CHECKIN = "ysella_checkin"
    const val MESSAGES = "ysella_msgs"

    fun enabled(c: Context): Boolean =
        c.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() != false

    fun show(c: Context, id: Int, body: String, channel: String) {
        val nm = c.getSystemService(NotificationManager::class.java) ?: return
        if (!nm.areNotificationsEnabled()) return
        val b = if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(REMINDERS, "Reminders", NotificationManager.IMPORTANCE_HIGH))
            nm.createNotificationChannel(NotificationChannel(CHECKIN, "Daily check-in", NotificationManager.IMPORTANCE_DEFAULT))
            nm.createNotificationChannel(NotificationChannel(MESSAGES, "Messages from Ysella", NotificationManager.IMPORTANCE_DEFAULT))
            Notification.Builder(c, channel)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(c).setPriority(if (channel == REMINDERS) Notification.PRIORITY_HIGH else Notification.PRIORITY_DEFAULT)
        }
        val open = PendingIntent.getActivity(c, 0, Intent(c, LaunchActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        nm.notify(id, b.setSmallIcon(R.drawable.ic_stat).setContentTitle("Ysella").setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body)).setContentIntent(open).setAutoCancel(true).build())
    }
}
