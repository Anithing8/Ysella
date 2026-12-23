package app.ysella.chat

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.WebView
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors

/**
 * "My voice": runs a Piper voice (.onnx + .json) fully offline through sherpa-onnx.
 * A raw Piper export has no metadata, so import writes the few fields sherpa-onnx needs onto the end of the model file
 * and builds tokens.txt from the .json. espeak-ng-data (bundled in assets) turns text into phonemes.
 */
class LocalTts(private val a: MainActivity, private val web: WebView) {
    private val ex = Executors.newSingleThreadExecutor()
    private val dir: File get() = File(a.filesDir, "piper")
    @Volatile var status = "none"; private set
    private var tts: OfflineTts? = null
    @Volatile private var gen = 0
    @Volatile private var track: AudioTrack? = null

    private fun js(code: String) { JsBus.send(web, code) }
    fun report(s: String) { status = s; js("window.onLocalTts&&onLocalTts(${JSONObject.quote(s)})") }

    fun init() {
        val model = File(dir, "model.onnx")
        if (!model.exists() || !File(dir, "tokens.txt").exists()) { report("none"); return }
        if (CrashGuard.safeMode(a) || CrashGuard.blocked(a, "voice", model))
            report("error: this voice closed the app last time, so it is switched off. Add a different voice.")
        else load()
    }

    // ---------- import ----------
    private fun nameOf(u: Uri): String {
        var n = ""
        a.contentResolver.query(u, null, null, null, null)?.use {
            if (it.moveToFirst()) n = it.getString(it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)) ?: ""
        }
        return n
    }

    private fun sizeOf(u: Uri): Long {
        var s = 0L
        a.contentResolver.query(u, null, null, null, null)?.use {
            if (it.moveToFirst()) s = it.getLong(it.getColumnIndexOrThrow(OpenableColumns.SIZE))
        }
        return s
    }

    private fun varint(n0: Int): ByteArray {
        var n = n0
        val o = ByteArrayOutputStream()
        while (true) {
            val b = n and 0x7f
            n = n ushr 7
            if (n != 0) o.write(b or 0x80) else { o.write(b); return o.toByteArray() }
        }
    }

    /** One ONNX ModelProto.metadata_props entry (field 14). Appending these bytes to a model file is valid protobuf. */
    private fun entry(k: String, v: String): ByteArray {
        val kb = k.toByteArray(); val vb = v.toByteArray()
        val inner = ByteArrayOutputStream()
        inner.write(0x0A); inner.write(varint(kb.size)); inner.write(kb)
        inner.write(0x12); inner.write(varint(vb.size)); inner.write(vb)
        val ib = inner.toByteArray()
        val out = ByteArrayOutputStream()
        out.write(0x72); out.write(varint(ib.size)); out.write(ib)
        return out.toByteArray()
    }

    private fun hasMeta(f: File): Boolean {
        val tail = ByteArray(minOf(f.length(), 8192L).toInt())
        java.io.RandomAccessFile(f, "r").use { it.seek(f.length() - tail.size); it.readFully(tail) }
        return String(tail, Charsets.ISO_8859_1).contains("n_speakers")
    }

    fun importFiles(uris: List<Uri>) {
        ex.execute {
            try {
                var onnx: Uri? = null; var cfg: Uri? = null
                for (u in uris) {
                    val n = nameOf(u).lowercase()
                    if (n.endsWith(".onnx")) onnx = u else if (n.endsWith(".json")) cfg = u
                }
                if (onnx == null || cfg == null) {
                    report("error: select both files together: the .onnx voice and its .json settings"); return@execute
                }
                report("copying 0%")
                val c = JSONObject(a.contentResolver.openInputStream(cfg)!!.use { it.readBytes().toString(Charsets.UTF_8) })
                val ids = c.getJSONObject("phoneme_id_map")
                val sb = StringBuilder()
                val keys = ids.keys()
                while (keys.hasNext()) { val k = keys.next(); sb.append(k).append(' ').append(ids.getJSONArray(k).getInt(0)).append('\n') }
                val lang = c.optJSONObject("language")
                val meta = linkedMapOf(
                    "model_type" to "vits", "comment" to "piper",
                    "language" to (lang?.optString("name_english", "")?.ifBlank { lang.optString("code", "en") } ?: "en"),
                    "voice" to (c.optJSONObject("espeak")?.optString("voice", "en") ?: "en"),
                    "has_espeak" to "1",
                    "n_speakers" to c.optInt("num_speakers", 1).toString(),
                    "sample_rate" to (c.optJSONObject("audio")?.optInt("sample_rate", 22050) ?: 22050).toString()
                )
                dir.mkdirs()
                val tmp = File(dir, "model.tmp")
                val total = sizeOf(onnx)
                var copied = 0L; var last = -1
                a.contentResolver.openInputStream(onnx)!!.use { inp ->
                    FileOutputStream(tmp).use { out ->
                        val buf = ByteArray(1 shl 20)
                        while (true) {
                            val n = inp.read(buf); if (n < 0) break
                            out.write(buf, 0, n); copied += n
                            val pct = if (total > 0) (copied * 100 / total).toInt() else 0
                            if (pct / 5 != last) { last = pct / 5; report("copying $pct%") }
                        }
                    }
                }
                if (!hasMeta(tmp)) FileOutputStream(tmp, true).use { o -> meta.forEach { (k, v) -> o.write(entry(k, v)) } }
                File(dir, "tokens.txt").writeText(sb.toString())
                val model = File(dir, "model.onnx")
                model.delete()
                if (!tmp.renameTo(model)) throw IllegalStateException("could not save the voice file")
                a.prefs.edit().putInt("piper_rate", (meta["sample_rate"] ?: "22050").toInt()).apply()
                load()
            } catch (t: Throwable) {
                File(dir, "model.tmp").delete()
                report("error: ${t.message}")
            }
        }
    }

    // ---------- load ----------
    private fun copyAsset(path: String, dest: File) {
        val list = a.assets.list(path) ?: emptyArray()
        if (list.isEmpty()) {
            try {
                dest.parentFile?.mkdirs()
                a.assets.open(path).use { i -> FileOutputStream(dest).use { o -> i.copyTo(o) } }
            } catch (_: Throwable) { dest.mkdirs() }
        } else {
            dest.mkdirs()
            for (n in list) copyAsset("$path/$n", File(dest, n))
        }
    }

    private fun ensureEspeak(): File {
        val out = File(a.filesDir, "espeak-ng-data")
        val ok = File(a.filesDir, "espeak-ng-data.ok")
        if (!ok.exists()) {
            out.deleteRecursively()
            copyAsset("espeak-ng-data", out)
            ok.writeText("1")
        }
        return out
    }

    private fun load() {
        report("loading")
        ex.execute {
            try {
                tts?.release(); tts = null
                val data = ensureEspeak()
                val cfg = OfflineTtsConfig(
                    model = OfflineTtsModelConfig(
                        vits = OfflineTtsVitsModelConfig(
                            model = File(dir, "model.onnx").absolutePath,
                            tokens = File(dir, "tokens.txt").absolutePath,
                            dataDir = data.absolutePath
                        ),
                        numThreads = 2, debug = false, provider = "cpu"
                    )
                )
                val model = File(dir, "model.onnx")
                if (model.length() < 500_000 || File(dir, "tokens.txt").length() < 50) throw IllegalStateException("this does not look like a Piper voice")
                CrashGuard.begin(a, "voice", model)
                tts = OfflineTts(config = cfg)
                CrashGuard.end(a, "voice", model)
                report("ready")
            } catch (t: Throwable) { CrashGuard.end(a, "voice", File(dir, "model.onnx")); report("error: ${t.message}") }
        }
    }

    fun remove() {
        stop()
        ex.execute {
            try { tts?.release() } catch (_: Throwable) {}
            tts = null
            dir.deleteRecursively()
            report("none")
        }
    }

    // ---------- speak ----------
    fun stop() {
        gen++
        try { track?.pause(); track?.flush(); track?.release() } catch (_: Throwable) {}
        track = null
    }

    private fun newTrack(sr: Int): AudioTrack {
        val min = AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        return AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioOut.usage()).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(sr).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(maxOf(min, sr * 2)).setTransferMode(AudioTrack.MODE_STREAM).build()
    }

    /** json = [{"t":"sentence","r":1.05,"pause":180}, ...] as built by the page; rate = the person's speed setting. */
    fun speak(json: String, rate: Float) {
        stop()
        val my = gen
        ex.execute {
            val t = tts
            if (t == null) { js("window.onSpeakDone&&onSpeakDone()"); return@execute }
            var at: AudioTrack? = null
            try {
                val arr = JSONArray(json)
                var frames = 0L
                for (i in 0 until arr.length()) {
                    if (my != gen) break
                    val o = arr.getJSONObject(i)
                    val speed = (o.optDouble("r", 1.0).toFloat() * rate).coerceIn(0.5f, 2f)
                    val model = File(dir, "model.onnx")
                    CrashGuard.begin(a, "voice", model)   // some bad files load but crash when they first speak
                    val audio = t.generate(text = o.getString("t"), sid = 0, speed = speed)
                    CrashGuard.end(a, "voice", model, true)
                    if (my != gen) break
                    if (at == null) { at = newTrack(audio.sampleRate); track = at; at.play() }
                    var off = 0
                    val s = audio.samples
                    while (off < s.size && my == gen) {
                        val n = at.write(s, off, minOf(4096, s.size - off), AudioTrack.WRITE_BLOCKING)
                        if (n <= 0) break
                        off += n
                    }
                    frames += s.size
                    val pause = o.optInt("pause", 0)
                    if (pause > 0 && i < arr.length() - 1 && my == gen) {
                        val z = FloatArray(audio.sampleRate * pause / 1000)
                        at.write(z, 0, z.size, AudioTrack.WRITE_BLOCKING)
                        frames += z.size
                    }
                }
                var guard = 0
                while (at != null && my == gen && at.playbackHeadPosition < frames && guard < 6000) { Thread.sleep(25); guard++ }
            } catch (e: Throwable) {
                if (my == gen) js("window.onLocalFail&&onLocalFail(${JSONObject.quote(e.message ?: "error")})")
            } finally {
                if (my == gen) { try { at?.stop(); at?.release() } catch (_: Throwable) {}; track = null }
                if (my == gen) js("window.onSpeakDone&&onSpeakDone()")
            }
        }
    }
}
