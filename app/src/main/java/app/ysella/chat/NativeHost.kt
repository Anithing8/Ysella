package app.ysella.chat

import android.content.Context
import android.net.ConnectivityManager
import android.os.Handler
import android.os.Looper
import android.speech.SpeechRecognizer
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Connects the native screens to the phone. Almost every call goes to the same code the web page used
 * (the Bridge), so the engines, alarms, keys and speech behave exactly as before.
 */
class NativeHost(private val a: MainActivity, private val store: NativeStore) : Host {
    private val b = Bridge(a)
    private val ui = Handler(Looper.getMainLooper())
    private val prefs = a.getSharedPreferences("ysella", 0)

    // ----- data -----
    override fun loadState(): String? = toJson(store.state)
    override fun saveState(json: String) { store.update { fromJson(json) } }

    // ----- app mode -----
    override fun nativeChat(): Boolean = prefs.getBoolean("native_full", false)
    override fun setNativeChat(on: Boolean) {
        prefs.edit().putBoolean("native_full", on).apply()
        if (!on) prefs.edit().putBoolean("native_chat", false).apply()
    }
    override fun nLog(json: String) {}
    override fun nPage(open: Boolean) {}

    // ----- small facts -----
    override fun hasVoiceSupport(): Boolean = try { SpeechRecognizer.isRecognitionAvailable(a) } catch (_: Throwable) { true }
    override fun isOnline(): Boolean = try {
        val cm = a.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        cm.activeNetwork != null
    } catch (_: Throwable) { true }
    override fun onChatCleared() {}

    // ----- calls that come back later (these used to reach the page as JavaScript) -----
    private val cloudTest = CopyOnWriteArrayList<(Boolean, String) -> Unit>()
    private val wakeTrain = CopyOnWriteArrayList<(List<String>?, String) -> Unit>()
    private val wakeMic = CopyOnWriteArrayList<() -> Unit>()
    private val backupDone = CopyOnWriteArrayList<(Boolean) -> Unit>()
    private val importBackup = CopyOnWriteArrayList<(String) -> Unit>()
    private val llmStatus = CopyOnWriteArrayList<(String) -> Unit>()
    private val localTts = CopyOnWriteArrayList<(String) -> Unit>()

    override fun addCloudTestListener(l: (ok: Boolean, message: String) -> Unit): () -> Unit { cloudTest.add(l); return { cloudTest.remove(l) } }
    override fun addWakeTrainListener(l: (results: List<String>?, status: String) -> Unit): () -> Unit { wakeTrain.add(l); return { wakeTrain.remove(l) } }
    override fun addWakeMicListener(l: () -> Unit): () -> Unit { wakeMic.add(l); return { wakeMic.remove(l) } }
    override fun addBackupDoneListener(l: (ok: Boolean) -> Unit): () -> Unit { backupDone.add(l); return { backupDone.remove(l) } }
    override fun addImportBackupListener(l: (json: String) -> Unit): () -> Unit { importBackup.add(l); return { importBackup.remove(l) } }
    override fun addLlmStatusListener(l: (status: String) -> Unit): () -> Unit { llmStatus.add(l); return { llmStatus.remove(l) } }
    override fun addLocalTtsListener(l: (status: String) -> Unit): () -> Unit { localTts.add(l); return { localTts.remove(l) } }

    /** Receives the calls the engines used to make into the page. Returns true when this class handled one. */
    fun dispatch(c: JsCall): Boolean {
        when (c.name) {
            "onGeminiTest" -> { val ok = c.bool(0); val m = c.str(1); ui.post { cloudTest.forEach { it(ok, m) } } }
            "onWakeTrain" -> {
                val arr = c.arr(0)
                val list = if (arr == null) null else (0 until arr.length()).map { arr.optString(it) }
                val st = c.str(1)
                ui.post { wakeTrain.forEach { it(list, st) } }
            }
            "onWakeMic" -> ui.post { wakeMic.forEach { it() } }
            "onBackupDone" -> { val ok = c.bool(0); ui.post { backupDone.forEach { it(ok) } } }
            "onImport" -> { val j = c.str(0); ui.post { importBackup.forEach { it(j) } } }
            "onLlmStatus" -> { val s = c.str(0); ui.post { llmStatus.forEach { it(s) } } }
            "onLocalTts" -> { val s = c.str(0); ui.post { localTts.forEach { it(s) } } }
            else -> return false
        }
        return true
    }

    // ----- everything else goes straight to the phone code -----
    override fun locationAllowed(): Boolean = b.locationAllowed()
    override fun requestLocation() { b.requestLocation() }
    override fun openAppSettings() { b.openAppSettings() }
    override fun appVersion(): String = b.appVersion()
    override fun bars(statusBg: String, navBg: String, lightIcons: Boolean) { b.bars(statusBg, navBg, lightIcons) }
    override fun haptic() { b.haptic() }
    override fun copy(text: String) { b.copy(text) }
    override fun shareText(text: String) { b.shareText(text) }
    override fun openUrl(url: String) { b.openUrl(url) }
    override fun openSettings(section: String) { b.openSettings(section) }
    override fun openAbilities(dark: Boolean) { b.openAbilities(dark) }
    override fun openApp() { b.openApp() }
    override fun relaunch() { b.relaunch() }
    override fun powerSave(): Boolean = b.powerSave()
    override fun schedule(id: String, dueMs: Long, text: String) { b.schedule(id, dueMs, text) }
    override fun scheduleRep(id: String, dueMs: Long, text: String, repDays: Int) { b.scheduleRep(id, dueMs, text, repDays) }
    override fun cancel(id: String) { b.cancel(id) }
    override fun runAction(text: String): String? = b.runAction(text)
    override fun runActionAlts(text: String, altsJson: String): String? = b.runActionAlts(text, altsJson)
    override fun webLookup(id: String, query: String, kinds: String) { b.webLookup(id, query, kinds) }
    override fun getAi(): String = b.getAi()
    override fun llmStatus(): String = b.llmStatus()
    override fun ask(id: String, payloadJson: String) { b.ask(id, payloadJson) }
    override fun downloadStatus(): String = b.downloadStatus()
    override fun downloadModel(url: String, name: String, file: String, sizeBytes: Long): String = b.downloadModel(url, name, file, sizeBytes)
    override fun cancelDownload() { b.cancelDownload() }
    override fun useLocal() { b.useLocal() }
    override fun removeModel() { b.removeModel() }
    override fun pickModel() { b.pickModel() }
    override fun useGemini(key: String, model: String): String = b.useGemini(key, model)
    override fun testGemini(key: String, model: String) { b.testGemini(key, model) }
    override fun forgetKey() { b.forgetKey() }
    override fun useGroq(key: String, model: String): String = b.useGroq(key, model)
    override fun testGroq(key: String, model: String) { b.testGroq(key, model) }
    override fun forgetGroq() { b.forgetGroq() }
    override fun setKey(slot: String, value: String) { b.setKey(slot, value) }
    override fun clearKey(slot: String) { b.clearKey(slot) }
    override fun setFailover(on: Boolean) { b.setFailover(on) }
    override fun getUsage(): String = b.getUsage()
    override fun voices(): String = b.voices()
    override fun setVoice(name: String) { b.setVoice(name) }
    override fun setRate(rate: Float) { b.setRate(rate) }
    override fun speakSeq(seqJson: String) { b.speakSeq(seqJson) }
    override fun speakNatural(text: String, direction: String, voiceName: String) { b.speakNatural(text, direction, voiceName) }
    override fun speakLocal(seqJson: String, rate: Float) { b.speakLocal(seqJson, rate) }
    override fun stopSpeak() { b.stopSpeak() }
    override fun localStatus(): String = b.localStatus()
    override fun pickVoiceFiles() { b.pickVoiceFiles() }
    override fun removeLocalVoice() { b.removeLocalVoice() }
    override fun openTtsSettings() { b.openTtsSettings() }
    override fun listen() { b.listen() }
    override fun stopListen() { b.stopListen() }
    override fun finishListen() { b.finishListen() }
    override fun speechPrefs(): String = b.speechPrefs()
    override fun setSpeechLang(tag: String) { b.setSpeechLang(tag) }
    override fun setSpeechOnline(on: Boolean) { b.setSpeechOnline(on) }
    override fun setPtt(on: Boolean) { b.setPtt(on) }
    override fun closeAssist() { b.closeAssist() }
    override fun wakeStatus(): String = b.wakeStatus()
    override fun setWake(on: Boolean, word: String): String = b.setWake(on, word)
    override fun wakeVariants(): String = b.wakeVariants()
    override fun setWakeVariants(variantsJson: String) { b.setWakeVariants(variantsJson) }
    override fun trainWake() { b.trainWake() }
    override fun clearWakeHeard() { b.clearWakeHeard() }
    override fun openOverlaySettings() { b.openOverlaySettings() }
    override fun openBatterySettings() { b.openBatterySettings() }
    override fun audioOutputs(): String = b.audioOutputs()
    override fun setAudioOutput(id: Int): Boolean = b.setAudioOutput(id)
    override fun hasBluetoothPerm(): Boolean = b.hasBluetoothPerm()
    override fun askBluetooth() { b.askBluetooth() }
    override fun proactiveInfo(): String = b.proactiveInfo()
    override fun setProactive(freq: Int, fromHour: Int, toHour: Int) { b.setProactive(freq, fromHour, toHour) }
    override fun ensureProactive() { b.ensureProactive() }
    override fun testProactive(): String = b.testProactive()
    override fun setBank(itemsJson: String) { b.setBank(itemsJson) }
    override fun takeInbox(): String = b.takeInbox()
    override fun security(): String = b.security()
    override fun setLock(on: Boolean): String = b.setLock(on)
    override fun setSecure(on: Boolean) { b.setSecure(on) }
    override fun exportBackup(json: String) { b.exportBackup(json) }
    override fun pickBackup() { b.pickBackup() }
    override fun wipe(full: Boolean) { b.wipe(full) }
}
