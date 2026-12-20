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

        /** The offline recogniser (Android 13+, with the offline speech pack installed). Audio never leaves the phone. */
        fun onDevice(c: Context): Boolean =
            Build.VERSION.SDK_INT >= 33 && try { SpeechRecognizer.isOnDeviceRecognitionAvailable(c) } catch (_: Throwable) { false }

        /** Works with the offline recogniser, or else with the phone's normal speech service. */
        fun supported(c: Context): Boolean =
            onDevice(c) || try { SpeechRecognizer.isRecognitionAvailable(c) } catch (_: Throwable) { false }

        /** What the service is doing and what it last heard, so the settings page can show why it is quiet. */
        fun log(c: Context, state: String, heard: String? = null) {
            val p = c.getSharedPreferences("ysella", 0)
            val e = p.edit().putString("wake_state", state).putLong("wake_state_at", System.currentTimeMillis())
            if (heard != null && heard.isNotBlank()) {
                val arr = try { org.json.JSONArray(p.getString("wake_heard", "[]")) } catch (_: Throwable) { org.json.JSONArray() }
                val out = org.json.JSONArray().put(heard.take(80))
                for (i in 0 until minOf(arr.length(), 5)) out.put(arr.optString(i))
                e.putString("wake_heard", out.toString())
            }
            e.apply()
        }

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
        val open = PendingIntent.getActivity(this, 2, Intent(this, LaunchActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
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
        log(this, "Starting")
        handler.removeCallbacks(watchdog); handler.postDelayed(watchdog, 10_000)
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
        if (!wanted) {
            stopRec()
            log(this, when { held -> "Paused: Ysella is open"; triggered -> "Paused: opening the voice sheet"; else -> "Paused: screen is off or locked" })
            return
        }
        if (rec == null) listen()
    }

    private var beat = 0L
    private val watchdog = object : Runnable {
        override fun run() {
            // some speech engines go quiet without any error. If nothing has happened for a while, start fresh.
            if (rec != null && System.currentTimeMillis() - beat > 25_000) { log(this@WakeService, "Restarted: speech engine stopped answering"); again(200) }
            handler.postDelayed(this, 10_000)
        }
    }

    private fun stopRec() {
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed(watchdog, 10_000)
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
            val offline = onDevice(this)
            val r = if (offline) SpeechRecognizer.createOnDeviceSpeechRecognizer(this) else SpeechRecognizer.createSpeechRecognizer(this)
            rec = r
            beat = System.currentTimeMillis()
            r.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(p: Bundle?) {
                    failures = 0; beat = System.currentTimeMillis()
                    log(this@WakeService, if (offline) "Listening (on this phone)" else "Listening (phone speech service)")
                }
                override fun onBeginningOfSpeech() { beat = System.currentTimeMillis() }
                override fun onRmsChanged(v: Float) { beat = System.currentTimeMillis() }
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() { beat = System.currentTimeMillis() }
                override fun onError(e: Int) {
                    beat = System.currentTimeMillis()
                    // 6 and 7 only mean nobody spoke, which is normal. Anything else backs off so the battery is not wasted.
                    if (e == 6 || e == 7) { again(300); return }
                    log(this@WakeService, "Speech engine error " + e + (if (e == 9) " (microphone permission)" else if (e == 2 || e == 1) " (network)" else if (e == 5) " (client)" else ""))
                    if (e == 8) { again(700); return }   // engine busy for a moment
                    failures++
                    // never switch the wake word off on its own: slow down and keep trying
                    again(if (failures > 8) 30_000L else minOf(10_000L, 800L * failures))
                }
                override fun onResults(b: Bundle?) { beat = System.currentTimeMillis(); if (!matchWake(b, true)) again(250) }
                override fun onPartialResults(b: Bundle?) { beat = System.currentTimeMillis(); matchWake(b, false) }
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

    private fun matchWake(b: Bundle?, isFinal: Boolean): Boolean {
        val all = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: return false
        if (all.isEmpty()) return false
        val v = variants(this)
        if (all.none { heard(it, word, v) }) {
            if (isFinal) log(this, "Heard, but not her name", all[0])
            return false
        }
        log(this, "Heard her name", all[0])
        trigger()
        return true
    }

    private fun trigger() {
        triggered = true
        stopRec()
        val i = Intent(this, AssistActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("wake", true)
        try { startActivity(i) } catch (_: Throwable) { log(this, "Heard her name, but Android blocked opening the sheet. Allow “Display over other apps”") }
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
        handler.removeCallbacksAndMessages(null)
        log(this, "Off")
        instance = null
        super.onDestroy()
    }
}
