package app.ysella.chat

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/** Downloads the built-in model with the system DownloadManager: it resumes after network loss and shows its own progress. */
class Downloader(private val a: MainActivity) {
    private val dm: DownloadManager get() = a.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
    private val ex = Executors.newSingleThreadExecutor()
    @Volatile private var finishing = false

    private fun tmp() = File(a.getExternalFilesDir(null) ?: a.filesDir, "model-download.task")

    /** Returns "ok" or a short reason the download could not start. */
    fun start(url: String, name: String, file: String, size: Long): String {
        if (!url.startsWith("https://")) return "Invalid link"
        val free = minOf(a.filesDir.usableSpace, (a.getExternalFilesDir(null) ?: a.filesDir).usableSpace)
        if (size > 0 && free < size * 2 + 150_000_000L) {
            return "Not enough free storage. Free up about " + String.format("%.1f", (size * 2 + 150_000_000L) / 1e9) + " GB and try again."
        }
        cancel()
        tmp().delete()
        val r = DownloadManager.Request(Uri.parse(url))
            .setTitle("Ysella model").setDescription(name)
            .setDestinationUri(Uri.fromFile(tmp()))
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
            .setAllowedOverMetered(true).setAllowedOverRoaming(true)
        return try {
            val id = dm.enqueue(r)
            a.prefs.edit().putLong("dl_id", id).putString("dl_name", file).apply()
            "ok"
        } catch (t: Throwable) { t.message ?: "Could not start the download" }
    }

    fun cancel() {
        val id = a.prefs.getLong("dl_id", -1L)
        if (id >= 0) try { dm.remove(id) } catch (_: Throwable) {}
        a.prefs.edit().remove("dl_id").apply()
        tmp().delete()
    }

    private fun why(reason: Int): String = when (reason) {
        DownloadManager.ERROR_INSUFFICIENT_SPACE -> "Not enough free storage"
        DownloadManager.ERROR_DEVICE_NOT_FOUND -> "Storage is not available"
        DownloadManager.ERROR_HTTP_DATA_ERROR, DownloadManager.ERROR_UNKNOWN -> "The connection dropped"
        DownloadManager.ERROR_CANNOT_RESUME -> "The download could not resume"
        DownloadManager.ERROR_TOO_MANY_REDIRECTS, DownloadManager.ERROR_UNHANDLED_HTTP_CODE -> "The server sent an unexpected reply"
        401, 403 -> "The server refused the download (login required)"
        404 -> "The file was not found"
        else -> if (reason >= 400) "The server returned error $reason" else "The download failed"
    }

    private fun pausedWhy(reason: Int): String = when (reason) {
        DownloadManager.PAUSED_WAITING_FOR_NETWORK -> "Waiting for a network"
        DownloadManager.PAUSED_QUEUED_FOR_WIFI -> "Waiting for Wi-Fi"
        DownloadManager.PAUSED_WAITING_TO_RETRY -> "Retrying"
        else -> "Paused"
    }

    /** {"state":"none|running|paused|installing|error","pct":0-100,"got":bytes,"total":bytes,"msg":text} */
    fun status(): String {
        val id = a.prefs.getLong("dl_id", -1L)
        val o = JSONObject().put("state", "none")
        if (id < 0) return o.toString()
        try {
            dm.query(DownloadManager.Query().setFilterById(id)).use { c ->
                if (c == null || !c.moveToFirst()) { a.prefs.edit().remove("dl_id").apply(); return o.toString() }
                val st = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                val reason = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                val got = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                val total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                o.put("got", got).put("total", total).put("pct", if (total > 0) (got * 100 / total).toInt() else 0)
                when (st) {
                    DownloadManager.STATUS_SUCCESSFUL -> { o.put("state", "installing"); finish(id) }
                    DownloadManager.STATUS_FAILED -> o.put("state", "error").put("msg", why(reason))
                    DownloadManager.STATUS_PAUSED -> o.put("state", "paused").put("msg", pausedWhy(reason))
                    else -> o.put("state", "running")
                }
            }
        } catch (t: Throwable) { o.put("state", "error").put("msg", t.message ?: "Could not read the download") }
        return o.toString()
    }

    /** Moves the finished file into the app's private storage and loads it. Runs once. */
    private fun finish(id: Long) {
        if (finishing) return
        finishing = true
        ex.execute {
            try {
                a.llm.report("copying 0%")
                val src = tmp(); val dst = a.llm.file
                dst.delete()
                if (!src.renameTo(dst)) { src.inputStream().use { i -> dst.outputStream().use { o -> i.copyTo(o) } }; src.delete() }
                val name = a.prefs.getString("dl_name", "") ?: ""
                a.prefs.edit().putString("tpl", if (name.lowercase().contains("gemma")) "gemma" else "chatml")
                    .putString("engine", "local").remove("dl_id").apply()
                try { dm.remove(id) } catch (_: Throwable) {}
                a.llm.load()
            } catch (t: Throwable) {
                a.prefs.edit().remove("dl_id").apply()
                a.llm.report("error: ${t.message}")
            } finally { finishing = false }
        }
    }
}
