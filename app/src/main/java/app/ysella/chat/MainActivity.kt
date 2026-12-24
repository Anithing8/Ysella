package app.ysella.chat

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.view.HapticFeedbackConstants
import android.view.WindowManager
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

open class MainActivity : Activity() {
    open fun entryUrl(): String = "file:///android_asset/index.html"
    open fun isAssist(): Boolean = false

    lateinit var web: WebView
    lateinit var llm: Llm
    lateinit var gem: Gemini
    lateinit var groq: Groq
    lateinit var voice: Voice
    lateinit var natural: GeminiTts
    lateinit var local: LocalTts
    lateinit var dl: Downloader
    private val dlDone = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { dl.status() }
    }
    private var pendingBackup: String? = null
    private var lastPause = 0L
    private var skipLock = false
    val prefs by lazy { getSharedPreferences("ysella", 0) }
    val actions by lazy { Actions(this) }

    fun engine(): String = prefs.getString("engine", "local") ?: "local"
    fun geminiActive(): Boolean = engine() == "gemini" && gem.key.isNotBlank()
    fun groqActive(): Boolean = engine() == "groq" && groq.key.isNotBlank()
    fun cloudActive(): Boolean = geminiActive() || groqActive()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (Build.VERSION.SDK_INT >= 33 && !isAssist()) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        web = WebView(this)
        web.setBackgroundColor(Color.TRANSPARENT)   // the dark window shows through, never a white flash
        setContentView(web)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        llm = Llm(this, web)
        gem = Gemini(this, web)
        groq = Groq(this, web)
        voice = Voice(this, web)
        natural = GeminiTts(this, web)
        local = LocalTts(this, web)
        dl = Downloader(this)
        androidx.core.content.ContextCompat.registerReceiver(this, dlDone,
            android.content.IntentFilter(android.app.DownloadManager.ACTION_DOWNLOAD_COMPLETE),
            androidx.core.content.ContextCompat.RECEIVER_EXPORTED)
        web.addJavascriptInterface(Bridge(this), "Android")
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(v: WebView?, u: String?) {
                local.init()
                if (prefs.getLong("dl_id", -1L) >= 0) dl.status()
                if (cloudActive()) llm.unload() else llm.load()
            }
        }
        applySecure(prefs.getBoolean("secure", false))
        if (prefs.getBoolean("lock", false)) lock()
        // after an update, forget cached pictures and scripts so the old avatar never shows again
        try {
            val updated = packageManager.getPackageInfo(packageName, 0).lastUpdateTime
            if (prefs.getLong("web_cache_for", 0L) != updated) { web.clearCache(true); prefs.edit().putLong("web_cache_for", updated).apply() }
        } catch (_: Throwable) {}
        web.loadUrl(entryUrl())
        android.os.Handler(mainLooper).postDelayed({ CrashGuard.healthy(this) }, 10_000)
        if (!isAssist() && prefs.getBoolean("wake", false)) WakeService.start(this)
    }

    fun js(code: String) { JsBus.send(web, code) }

    fun applySecure(on: Boolean) {
        if (on) window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    fun deviceSecure(): Boolean = getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

    /** Hides the chat until the phone's own screen lock (PIN, pattern, fingerprint) is passed. */
    fun lock() {
        val km = getSystemService(KeyguardManager::class.java) ?: return
        if (!km.isDeviceSecure) return
        val i = km.createConfirmDeviceCredentialIntent("Ysella", "Unlock to continue") ?: return
        web.visibility = View.INVISIBLE
        startActivityForResult(i, 11)
    }

    override fun startActivityForResult(intent: Intent, requestCode: Int) {
        if (requestCode != 11) skipLock = true
        super.startActivityForResult(intent, requestCode)
    }

    override fun onResume() {
        super.onResume()
        WakeService.hold(true)
        // bring the wake word back if Android stopped it while the app was away
        if (!isAssist() && prefs.getBoolean("wake", false)) WakeService.start(this)
        js("window.onShown&&onShown()")
        if (skipLock) { skipLock = false; return }
        if (prefs.getBoolean("lock", false) && lastPause > 0 && web.visibility == View.VISIBLE &&
            System.currentTimeMillis() - lastPause > 30_000) lock()
    }

    override fun onPause() {
        CrashGuard.healthy(this)   // leaving normally means it did not crash
        lastPause = System.currentTimeMillis()
        // The voice sheet keeps talking and listening while a permission dialog or the system briefly covers it.
        if (!isAssist()) {
            voice.stopAll()
            natural.stop()
            local.stop()
            WakeService.hold(false)
            js("window.onHidden&&onHidden()")
        }
        super.onPause()
    }

    override fun onRequestPermissionsResult(rc: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(rc, p, r)
        if (rc == 5) { js("window.onBtPerm&&onBtPerm()"); return }
        if (rc == 6) { js("window.onLocationPerm&&onLocationPerm(${Geo.allowed(this)})"); return }
        if (rc == 4) {
            if (r.isNotEmpty() && r[0] == PackageManager.PERMISSION_GRANTED) js("window.onWakeMic&&onWakeMic()")
            return
        }
        if (rc == 2) {
            if (r.isNotEmpty() && r[0] == PackageManager.PERMISSION_GRANTED) js("window.onMicGranted&&onMicGranted()")
            else js("window.onSpeechErr&&onSpeechErr('permission')")
        }
    }

    fun exportBackup(json: String) {
        // The backup also carries the API keys and brain choice, so a restore on a new phone works straight away.
        pendingBackup = try {
            val o = JSONObject(json)
            o.put("keys", Keys.exportAll(this))
            o.put("cfg", JSONObject().put("engine", engine()).put("gmodel", gem.model).put("qmodel", groq.model).put("failover", Keys.failover(this)))
            o.toString()
        } catch (_: Throwable) { json }
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/json").putExtra(Intent.EXTRA_TITLE, "ysella-backup.json"), 8)
    }

    fun pickVoice() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), 10)
    }

    fun pickBackup() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 9)
    }

    /** Erase user data. full = also the AI model, the Gemini key and every setting. */
    fun wipe(full: Boolean) {
        Alarms.cancelAll(this)
        getSharedPreferences("ysella_state", 0).edit().clear().apply()
        Proactive.reset(this)
        dl.cancel()
        if (full) { llm.unload(); llm.file.delete(); local.remove(); prefs.edit().clear().apply() }
    }

    override fun onDestroy() {
        try { unregisterReceiver(dlDone) } catch (_: Throwable) {}
        local.stop()
        natural.stop()
        voice.release()
        llm.unload()
        web.destroy()
        super.onDestroy()
    }

    fun pick() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 7)
    }

    /** Colours the system bars to match the app theme. */
    fun bars(status: String, nav: String, lightBg: Boolean) {
        runOnUiThread {
            try {
                val s = Color.parseColor(status); val n = Color.parseColor(nav)
                window.statusBarColor = s; window.navigationBarColor = n
                web.setBackgroundColor(n)
                if (Build.VERSION.SDK_INT >= 23) {
                    var f = window.decorView.systemUiVisibility
                    f = if (lightBg) f or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR else f and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
                    if (Build.VERSION.SDK_INT >= 26)
                        f = if (lightBg) f or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else f and View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
                    window.decorView.systemUiVisibility = f
                }
            } catch (_: Throwable) {}
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, d: Intent?) {
        super.onActivityResult(req, res, d)
        if (req == 11) { if (res == RESULT_OK) web.visibility = View.VISIBLE else finish(); return }
        if (req == 10) {
            if (res == RESULT_OK && d != null) {
                val l = ArrayList<Uri>()
                d.clipData?.let { for (i in 0 until it.itemCount) l.add(it.getItemAt(i).uri) }
                if (l.isEmpty()) d.data?.let { l.add(it) }
                local.importFiles(l)
            }
            return
        }
        val uri = d?.data
        if (res != RESULT_OK || uri == null) return
        when (req) {
            7 -> importModel(uri)
            8 -> {
                try {
                    contentResolver.openOutputStream(uri, "wt")?.use { it.write((pendingBackup ?: "").toByteArray()) }
                    js("window.onBackupDone&&onBackupDone(true)")
                } catch (t: Throwable) { js("window.onBackupDone&&onBackupDone(false)") }
                pendingBackup = null
            }
            9 -> {
                try {
                    val txt = contentResolver.openInputStream(uri)!!.use { it.readBytes().toString(Charsets.UTF_8) }
                    if (txt.length > 5_000_000) throw IllegalStateException("too big")
                    var page = txt
                    try {
                        val o = JSONObject(txt)
                        if (o.has("keys")) {
                            Keys.importAll(this, o.optJSONObject("keys"))
                            o.optJSONObject("cfg")?.let { c ->
                                if (c.optString("gmodel").isNotBlank()) gem.model = c.optString("gmodel")
                                if (c.optString("qmodel").isNotBlank()) groq.model = c.optString("qmodel")
                                if (c.has("failover")) Keys.setFailover(this, c.optBoolean("failover", true))
                                val e = c.optString("engine")
                                if (e == "gemini" && gem.key.isNotBlank() || e == "groq" && groq.key.isNotBlank())
                                    prefs.edit().putString("engine", e).apply()
                            }
                            o.remove("keys"); o.remove("cfg")   // secrets never travel into the page
                            page = o.toString()
                        }
                    } catch (_: Throwable) {}
                    js("window.onImport&&onImport(${JSONObject.quote(page)})")
                } catch (t: Throwable) { js("window.onImport&&onImport('')") }
            }
        }
    }

    private fun importModel(uri: Uri) {
        Thread {
            val tmp = File(filesDir, "model.task.tmp")
            try {
                var name = "model"; var size = 0L
                contentResolver.query(uri, null, null, null, null)?.use {
                    if (it.moveToFirst()) {
                        val ni = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val si = it.getColumnIndex(OpenableColumns.SIZE)
                        if (ni >= 0 && !it.isNull(ni)) name = it.getString(ni)
                        if (si >= 0 && !it.isNull(si)) size = it.getLong(si)
                    }
                }
                llm.unload()
                var copied = 0L; var last = -1
                val inp = contentResolver.openInputStream(uri) ?: throw IllegalStateException("Cannot open selected file")
                inp.use { stream ->
                    FileOutputStream(tmp).use { out ->
                        val buf = ByteArray(1 shl 20)
                        while (true) {
                            val n = stream.read(buf); if (n < 0) break
                            out.write(buf, 0, n); copied += n
                            val pct = if (size > 0) (copied * 100 / size).toInt() else 0
                            if (pct / 5 != last) { last = pct / 5; llm.report("copying $pct%") }
                        }
                    }
                }
                if (llm.file.exists()) llm.file.delete()
                if (!tmp.renameTo(llm.file)) throw IllegalStateException("Failed to save model file")
                prefs.edit()
                    .putString("tpl", if (Regex("gemma|3n|e2b|e4b").containsMatchIn(name.lowercase())) "gemma" else "chatml")
                    .putString("engine", "local").apply()
                llm.load()
            } catch (t: Throwable) { tmp.delete(); llm.report("error: ${t.message}") }
        }.start()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        web.evaluateJavascript("(window.onBack&&onBack())||false") { r -> if (r != "true") finish() }
    }
}

class Bridge(private val a: MainActivity) {
    @JavascriptInterface fun schedule(id: String, ts: Long, text: String) = Alarms.set(a, id, ts, text, true)
    @JavascriptInterface fun cancel(id: String) = Alarms.cancel(a, id)
    @JavascriptInterface fun scheduleRep(id: String, ts: Long, text: String, rep: Int) = Alarms.set(a, id, ts, text, true, rep)
    @JavascriptInterface fun copy(t: String) {
        a.runOnUiThread { (a.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Ysella", t)) }
    }
    @JavascriptInterface fun haptic() { a.runOnUiThread { a.web.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) } }
    @JavascriptInterface fun setSecure(on: Boolean) { a.prefs.edit().putBoolean("secure", on).apply(); a.runOnUiThread { a.applySecure(on) } }
    @JavascriptInterface fun setLock(on: Boolean): String {
        if (on && !a.deviceSecure()) return "no-lock"
        a.prefs.edit().putBoolean("lock", on).apply(); return "ok"
    }
    @JavascriptInterface fun security(): String = JSONObject().put("lock", a.prefs.getBoolean("lock", false))
        .put("secure", a.prefs.getBoolean("secure", false)).put("deviceSecure", a.deviceSecure()).toString()
    @JavascriptInterface fun openSettings(kind: String) {
        a.runOnUiThread {
            try {
                when {
                    kind == "assist" -> try {
                        a.startActivity(Intent("android.settings.VOICE_INPUT_SETTINGS"))
                    } catch (_: Throwable) {
                        a.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
                    }
                    kind == "alarm" && Build.VERSION.SDK_INT >= 31 ->
                        a.startActivity(Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).setData(android.net.Uri.parse("package:" + a.packageName)))
                    else -> a.startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, a.packageName))
                }
            } catch (_: Throwable) {}
        }
    }
    @JavascriptInterface fun runAction(text: String): String = try { a.actions.run(text) } catch (_: Throwable) { "" }
    @JavascriptInterface fun runActionAlts(text: String, alts: String): String = try {
        val arr = org.json.JSONArray(alts)
        a.actions.run(text, (0 until arr.length()).map { arr.optString(it) })
    } catch (_: Throwable) { "" }
    @JavascriptInterface fun webLookup(id: String, query: String, kinds: String) { Web.lookup(a, id, query.take(200), kinds) }
    @JavascriptInterface fun setSpeechLang(tag: String) { a.voice.setLang(tag) }
    @JavascriptInterface fun setSpeechOnline(on: Boolean) { a.voice.setOnline(on) }
    @JavascriptInterface fun speechPrefs(): String = JSONObject()
        .put("lang", a.prefs.getString("speech_lang", "") ?: "").put("online", a.prefs.getBoolean("speech_online", true))
        .put("phone", java.util.Locale.getDefault().toLanguageTag()).toString()
    @JavascriptInterface fun wakeStatus(): String = JSONObject()
        .put("supported", WakeService.supported(a))
        .put("ondevice", WakeService.onDevice(a))
        .put("battery", try { a.getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(a.packageName) } catch (_: Throwable) { true })
        .put("state", a.prefs.getString("wake_state", "") ?: "")
        .put("stateAt", a.prefs.getLong("wake_state_at", 0L))
        .put("heard", try { org.json.JSONArray(a.prefs.getString("wake_heard", "[]")) } catch (_: Throwable) { org.json.JSONArray() })
        .put("mic", a.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
        .put("overlay", android.provider.Settings.canDrawOverlays(a))
        .put("on", a.prefs.getBoolean("wake", false))
        .put("word", a.prefs.getString("wake_word", "ysella") ?: "ysella").toString()
    @JavascriptInterface fun setWake(on: Boolean, word: String): String {
        if (!on) { a.prefs.edit().putBoolean("wake", false).apply(); WakeService.stop(a); return "off" }
        if (!WakeService.supported(a)) return "nosupport"
        if (a.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            a.runOnUiThread { a.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 4) }
            return "nomic"
        }
        a.prefs.edit().putBoolean("wake", true).putString("wake_word", word.trim().lowercase().ifEmpty { "ysella" }.take(30)).apply()
        WakeService.start(a)
        return "ok"
    }
    @JavascriptInterface fun openBatterySettings() {
        a.runOnUiThread {
            try { a.startActivity(Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch (_: Throwable) {
                try { a.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + a.packageName))) } catch (_: Throwable) {}
            }
        }
    }
    @JavascriptInterface fun clearWakeHeard() { a.prefs.edit().remove("wake_heard").apply() }
    @JavascriptInterface fun openOverlaySettings() {
        a.runOnUiThread {
            try {
                a.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + a.packageName)))
            } catch (_: Throwable) {}
        }
    }
    @JavascriptInterface fun openAbilities(dark: Boolean) {
        a.runOnUiThread { a.startActivity(Intent(a, AbilitiesActivity::class.java).putExtra("dark", dark)) }
    }
    @JavascriptInterface fun appVersion(): String = try { a.packageManager.getPackageInfo(a.packageName, 0).versionName ?: "" } catch (_: Throwable) { "" }
    // --- native chat screen (stage 3) ---
    @JavascriptInterface fun nLog(json: String) { (a as? ChatActivity)?.onLog(json) }
    @JavascriptInterface fun nPage(open: Boolean) { (a as? ChatActivity)?.onPage(open) }
    @JavascriptInterface fun nativeFull(): Boolean = a.prefs.getBoolean("native_full", false)
    @JavascriptInterface fun setNativeFull(on: Boolean) { a.prefs.edit().putBoolean("native_full", on).apply() }
    /** True once after the native app changed the saved data, so the page loads that data instead of its own copy. */
    @JavascriptInterface fun takeNativeDirty(): Boolean {
        val d = a.prefs.getBoolean("native_dirty", false)
        if (d) a.prefs.edit().putBoolean("native_dirty", false).apply()
        return d
    }
    @JavascriptInterface fun nativeChat(): Boolean = a.prefs.getBoolean("native_chat", false)
    @JavascriptInterface fun setNativeChat(on: Boolean) { a.prefs.edit().putBoolean("native_chat", on).apply() }
    @JavascriptInterface fun relaunch() {
        a.runOnUiThread {
            a.startActivity(Intent(a, LaunchActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            a.finish()
        }
    }
    @JavascriptInterface fun safeMode(): Boolean = CrashGuard.safeMode(a)
    @JavascriptInterface fun powerSave(): Boolean = try { a.getSystemService(android.os.PowerManager::class.java)?.isPowerSaveMode == true } catch (_: Throwable) { false }
    // --- voice sheet: audio output, push to talk, wake word training ---
    @JavascriptInterface fun locationAllowed(): Boolean = Geo.allowed(a)
    @JavascriptInterface fun requestLocation() {
        a.runOnUiThread {
            a.requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 6)
        }
    }
    @JavascriptInterface fun openAppSettings() {
        a.runOnUiThread { try { a.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + a.packageName))) } catch (_: Throwable) {} }
    }
    @JavascriptInterface fun audioOutputs(): String = try { AudioOut.list(a) } catch (_: Throwable) { "{\"items\":[{\"id\":-1,\"name\":\"Speaker\",\"bt\":false}],\"cur\":-1}" }
    @JavascriptInterface fun setAudioOutput(id: Int): Boolean = AudioOut.set(a, id)
    @JavascriptInterface fun askBluetooth() {
        if (Build.VERSION.SDK_INT >= 31 && a.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)
            a.runOnUiThread { a.requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 5) }
    }
    @JavascriptInterface fun hasBluetoothPerm(): Boolean = Build.VERSION.SDK_INT < 31 || a.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    @JavascriptInterface fun setPtt(on: Boolean) { a.prefs.edit().putBoolean("ptt", on).apply() }
    @JavascriptInterface fun pttOn(): Boolean = a.prefs.getBoolean("ptt", false)
    @JavascriptInterface fun finishListen() = a.voice.finishListen()
    @JavascriptInterface fun trainWake() = a.voice.trainWake()
    @JavascriptInterface fun setWakeVariants(json: String) {
        try {
            val arr = org.json.JSONArray(json); val out = org.json.JSONArray()
            for (i in 0 until minOf(arr.length(), 16)) { val v = WakeService.norm(arr.optString(i)); if (v.length in 4..20) out.put(v) }
            a.prefs.edit().putString("wake_variants", out.toString()).apply()
        } catch (_: Throwable) {}
    }
    @JavascriptInterface fun wakeVariants(): String = a.prefs.getString("wake_variants", "[]") ?: "[]"
    @JavascriptInterface fun closeAssist() { a.runOnUiThread { a.finish() } }
    @JavascriptInterface fun openApp() {
        a.runOnUiThread {
            a.startActivity(Intent(a, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            a.finish()
        }
    }
    @JavascriptInterface fun llmStatus(): String = a.llm.status
    @JavascriptInterface fun pickModel() { a.runOnUiThread { a.pick() } }

    @JavascriptInterface fun ask(id: String, json: String) {
        when {
            a.geminiActive() -> a.gem.ask(id, json)
            a.groqActive() -> a.groq.ask(id, json)
            else -> a.llm.ask(id, json)
        }
    }

    /** Settings snapshot for the AI screen. The API key itself never goes back to the page, only a masked hint. */
    @JavascriptInterface fun getAi(): String = JSONObject()
        .put("engine", a.engine()).put("hasKey", a.gem.key.isNotBlank()).put("hint", a.gem.hint())
        .put("model", a.gem.model).put("hasModel", a.llm.file.exists())
        .put("hasGroq", a.groq.key.isNotBlank()).put("qhint", Keys.hint(a, "qkey")).put("qmodel", a.groq.model)
        .put("g2", Keys.hint(a, "gkey2")).put("q2", Keys.hint(a, "qkey2"))
        .put("hasVoiceKey", Keys.voiceMain(a).isNotBlank()).put("v", Keys.hint(a, "vkey")).put("v2", Keys.hint(a, "vkey2"))
        .put("failover", Keys.failover(a)).toString()

    @JavascriptInterface fun setKey(slot: String, v: String): String { Keys.set(a, slot, v); return "ok" }
    @JavascriptInterface fun clearKey(slot: String) { Keys.set(a, slot, "") }
    @JavascriptInterface fun setFailover(on: Boolean) { Keys.setFailover(a, on) }

    @JavascriptInterface fun useGroq(key: String, model: String): String {
        if (key.isNotBlank()) a.groq.key = key
        if (model.isNotBlank()) a.groq.model = model
        if (a.groq.key.isBlank()) return "no-key"
        a.prefs.edit().putString("engine", "groq").apply()
        a.llm.unload()
        return "ok"
    }

    @JavascriptInterface fun forgetGroq() {
        a.groq.key = ""
        if (a.engine() == "groq") { a.prefs.edit().putString("engine", "local").apply(); a.llm.load() }
    }

    @JavascriptInterface fun testGroq(key: String, model: String) =
        a.groq.test(key.ifBlank { a.groq.key }, model.ifBlank { a.groq.model })

    @JavascriptInterface fun useLocal() { a.prefs.edit().putString("engine", "local").apply(); a.llm.load() }

    @JavascriptInterface fun useGemini(key: String, model: String): String {
        if (key.isNotBlank()) a.gem.key = key
        if (model.isNotBlank()) a.gem.model = model
        if (a.gem.key.isBlank()) return "no-key"
        a.prefs.edit().putString("engine", "gemini").apply()
        a.llm.unload()
        return "ok"
    }

    @JavascriptInterface fun forgetKey() {
        a.gem.key = ""
        if (a.engine() == "gemini") { a.prefs.edit().putString("engine", "local").apply(); a.llm.load() }
    }

    @JavascriptInterface fun testGemini(key: String, model: String) =
        a.gem.test(key.ifBlank { a.gem.key }, model.ifBlank { a.gem.model })

    @JavascriptInterface fun openUrl(u: String) {
        if (u.startsWith("https://")) a.runOnUiThread { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u))) }
    }

    @JavascriptInterface fun bars(status: String, nav: String, lightBg: Boolean) = a.bars(status, nav, lightBg)

    // --- voice ---
    @JavascriptInterface fun speak(t: String) = a.voice.speak(t)
    @JavascriptInterface fun stopSpeak() { a.voice.stopSpeak(); a.natural.stop(); a.local.stop() }
    @JavascriptInterface fun localStatus(): String = a.local.status

    // --- built-in model download ---
    @JavascriptInterface fun downloadModel(url: String, name: String, file: String, size: Long): String = a.dl.start(url, name, file, size)
    @JavascriptInterface fun downloadStatus(): String = a.dl.status()
    @JavascriptInterface fun cancelDownload() = a.dl.cancel()
    @JavascriptInterface fun removeModel() { a.llm.unload(); a.llm.file.delete(); if (a.engine() == "local") a.prefs.edit().putString("engine", "local").apply(); a.llm.report("none") }

    // --- messages Ysella sends on her own ---
    @JavascriptInterface fun ensureProactive() = Proactive.ensure(a)
    @JavascriptInterface fun setProactive(freq: Int, sh: Int, eh: Int) = Proactive.configure(a, freq, sh, eh)
    @JavascriptInterface fun proactiveInfo(): String = JSONObject().put("freq", Proactive.freq(a)).put("sh", Proactive.startHour(a))
        .put("eh", Proactive.endHour(a)).put("bank", Proactive.bankSize(a)).put("notif", Notifier.enabled(a)).toString()
    @JavascriptInterface fun setBank(json: String) = Proactive.setBank(a, json)
    @JavascriptInterface fun takeInbox(): String = Proactive.takeInbox(a)
    @JavascriptInterface fun testProactive(): String = if (Proactive.test(a)) "ok" else "empty"
    @JavascriptInterface fun shareText(t: String) {
        a.runOnUiThread {
            try { a.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, t), "Share chat")) } catch (_: Throwable) {}
        }
    }
    @JavascriptInterface fun pickVoiceFiles() { a.runOnUiThread { a.pickVoice() } }
    @JavascriptInterface fun removeLocalVoice() = a.local.remove()
    @JavascriptInterface fun speakLocal(json: String, rate: Float) = a.local.speak(json, rate)
    @JavascriptInterface fun speakSeq(json: String) = a.voice.speakSeq(json)
    @JavascriptInterface fun speakNatural(text: String, direction: String, voice: String) = a.natural.speak(text, direction, voice)
    @JavascriptInterface fun voices(): String = a.voice.voices()
    @JavascriptInterface fun setVoice(name: String) = a.voice.setVoice(name)
    @JavascriptInterface fun getUsage(): String = Usage.json(a)
    @JavascriptInterface fun listen() = a.voice.listen()
    @JavascriptInterface fun stopListen() = a.voice.stopListen()
    @JavascriptInterface fun setRate(r: Float) = a.voice.setRate(r)
    @JavascriptInterface fun openTtsSettings() {
        a.runOnUiThread {
            try { a.startActivity(Intent("com.android.settings.TTS_SETTINGS")) }
            catch (_: Throwable) { try { a.startActivity(Intent(android.provider.Settings.ACTION_SETTINGS)) } catch (_: Throwable) {} }
        }
    }

    // --- data: native copy of the app state (survives WebView storage loss), backup, erase ---
    @JavascriptInterface fun saveState(s: String) { a.getSharedPreferences("ysella_state", 0).edit().putString("s", s).apply() }
    @JavascriptInterface fun loadState(): String = a.getSharedPreferences("ysella_state", 0).getString("s", "") ?: ""
    @JavascriptInterface fun exportBackup(json: String) { a.runOnUiThread { a.exportBackup(json) } }
    @JavascriptInterface fun pickBackup() { a.runOnUiThread { a.pickBackup() } }
    @JavascriptInterface fun wipe(full: Boolean) = a.wipe(full)
}
