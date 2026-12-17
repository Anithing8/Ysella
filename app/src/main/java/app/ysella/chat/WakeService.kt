package app.ysella.chat

import android.Manifest
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import java.util.Locale

/**
 * Listens for her name ("Ysella") while the phone is on and unlocked, then opens the voice sheet.
 * It only uses the speech recogniser that runs on the phone itself (Android 13 or newer), so what you say never leaves it.
 * It does not listen while the screen is off or locked, which also saves battery.
 */
class WakeService : Service() {
    companion object {
        private const val CHANNEL = "ysella_wake"
        private const val ALERT = "ysella_wake_alert"
        const val ALERT_ID = 4701
        private const val ONGOING_ID = 4700

        @Volatile private var instance: WakeService? = null
        /** True while an app screen (the chat or the voice sheet) is in front, because it uses the microphone itself. */
        @Volatile private var held = false
        @Volatile private var triggered = false

        fun supported(c: Context): Boolean =
            Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isOnDeviceRecognitionAvailable(c)

        fun start(c: Context) {
            if (!supported(c)) return
            if (c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
            try { c.startForegroundService(Intent(c, WakeService::class.java)) } catch (_: Throwable) {}
        }

        fun stop(c: Context) { try { c.stopService(Intent(c, WakeService::class.java)) } catch (_: Throwable) {} }

        fun hold(on: Boolean) { held = on; instance?.poke() }
        fun release() { triggered = false; held = false; instance?.poke() }

        /** Letters only, lower case, no spaces. */
        fun norm(s: String): String = s.lowercase(Locale.ROOT).filter { it in 'a'..'z' }

        /**
         * Does this heard text contain the wake word? Compared by sound, so "Isela" or "is Ella" still count.
         * Spellings the speech engine produced while you trained the word (variants) count as exact matches.
         */
        fun heard(text: String, word: String, variants: Set<String> = emptySet()): Boolean {
            val words = text.lowercase(Locale.ROOT).split(Regex("[^a-z]+")).filter { it.isNotEmpty() }
            val cands = ArrayList<String>()
            for (i in words.indices) {
                cands.add(words[i])
                if (i + 1 < words.size) cands.add(words[i] + words[i + 1])
                if (i + 2 < words.size) cands.add(words[i] + words[i + 1] + words[i + 2])
            }
            if (variants.isNotEmpty() && cands.any { it in variants }) return true
            val key = Contacts.sound(word).first
            if (key.length < 3) return false
            return cands.any { it.length >= 4 && Contacts.sim(Contacts.sound(it).first, key) >= 0.85 }
        }

        fun variants(c: Context): Set<String> = try {
            val arr = org.json.JSONArray(c.getSharedPreferences("ysella", 0).getString("wake_variants", "[]") ?: "[]")
            (0 until arr.length()).map { norm(arr.optString(it)) }.filter { it.length >= 4 }.toSet()
        } catch (_: Throwable) { emptySet() }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var rec: SpeechRecognizer? = null
    private var failures = 0
    private var word = "ysella"

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { poke() }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Wake word", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(ALERT, "Wake word alert", NotificationManager.IMPORTANCE_HIGH))
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT)
        }
        ContextCompat.registerReceiver(this, screen, f, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private fun ongoing(): Notification {
        val stop = PendingIntent.getService(this, 1, Intent(this, WakeService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Listening for “" + word.replaceFirstChar { it.uppercase() } + "”")
            .setContentText("Say her name to start. Audio stays on this phone.")
            .setContentIntent(open).setOngoing(true)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_stat), "Turn off", stop).build()).build()
    }

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        if (i?.action == "stop") {
            getSharedPreferences("ysella", 0).edit().putBoolean("wake", false).apply()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        word = (getSharedPreferences("ysella", 0).getString("wake_word", "ysella") ?: "ysella").ifEmpty { "ysella" }
        try {
            startForeground(ONGOING_ID, ongoing(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } catch (_: Throwable) { stopSelf(); return START_NOT_STICKY }
        poke()
        return START_NOT_STICKY
    }

    private fun interactive(): Boolean {
        val pm = getSystemService(PowerManager::class.java)
        val km = getSystemService(KeyguardManager::class.java)
        return pm.isInteractive && !km.isKeyguardLocked
    }

    fun poke() { handler.post { evaluate() } }

    private fun evaluate() {
        val wanted = !held && !triggered && interactive()
        if (!wanted) { stopRec(); return }
        if (rec == null) listen()
    }

    private fun stopRec() {
        handler.removeCallbacksAndMessages(null)
        try { rec?.cancel() } catch (_: Throwable) {}
        try { rec?.destroy() } catch (_: Throwable) {}
        rec = null
    }

    private fun again(delay: Long) {
        try { rec?.destroy() } catch (_: Throwable) {}
        rec = null
        handler.postDelayed({ evaluate() }, delay)
    }

    private fun listen() {
        try {
            val r = SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
            rec = r
            r.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(p: Bundle?) { failures = 0 }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(v: Float) {}
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onError(e: Int) {
                    // 6 and 7 only mean nobody spoke, which is normal. Anything else backs off so the battery is not wasted.
                    if (e == 6 || e == 7) { again(300); return }
                    if (e == 8) { again(700); return }   // engine busy for a moment
                    failures++
                    // never switch the wake word off on its own: slow down and keep trying
                    again(if (failures > 8) 30_000L else minOf(10_000L, 800L * failures))
                }
                override fun onResults(b: Bundle?) { if (!matchWake(b)) again(250) }
                override fun onPartialResults(b: Bundle?) { matchWake(b) }
                override fun onEvent(t: Int, p: Bundle?) {}
            })
            val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE,
                    (getSharedPreferences("ysella", 0).getString("speech_lang", "") ?: "").ifEmpty { Locale.getDefault().toLanguageTag() })
            r.startListening(i)
        } catch (_: Throwable) {
            failures++
            again(if (failures > 8) 30_000L else minOf(10_000L, 800L * failures))
        }
    }

    private fun matchWake(b: Bundle?): Boolean {
        val all = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: return false
        val v = variants(this)
        if (all.none { heard(it, word, v) }) return false
        trigger()
        return true
    }

    private fun trigger() {
        triggered = true
        stopRec()
        val i = Intent(this, AssistActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("wake", true)
        try { startActivity(i) } catch (_: Throwable) {}
        // Android may block opening a screen from the background. A tap on this notification opens the same screen.
        val pi = PendingIntent.getActivity(this, 3, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        getSystemService(NotificationManager::class.java).notify(ALERT_ID,
            Notification.Builder(this, ALERT).setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("Ysella heard you").setContentText("Tap to talk")
                .setContentIntent(pi).setFullScreenIntent(pi, true).setAutoCancel(true).setTimeoutAfter(20_000).build())
        // never stay deaf: if the sheet never opened, listening resumes
        handler.postDelayed({ triggered = false; evaluate() }, 90_000)
    }

    override fun onDestroy() {
        try { unregisterReceiver(screen) } catch (_: Throwable) {}
        stopRec()
        instance = null
        super.onDestroy()
    }
}
