package app.ysella.chat

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The saved data for the fully native app. It lives in the same place the web page mirrors its data to
 * (ysella_state / s), so the two always see one set of data. Every change is written straight away.
 */
class NativeStore(ctx: Context) : Store {
    private val prefs = ctx.getSharedPreferences("ysella_state", 0)
    private val main = ctx.getSharedPreferences("ysella", 0)
    private val ui = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    @Volatile private var cur: AppState = load()

    private fun load(): AppState = normalize(fromJson(prefs.getString("s", null)), System.currentTimeMillis())

    override val state: AppState get() = cur

    override fun update(block: (AppState) -> AppState) {
        synchronized(this) {
            cur = block(cur)
            prefs.edit().putString("s", toJson(cur)).apply()
            main.edit().putBoolean("native_dirty", true).apply()
        }
        notifyChanged()
    }

    /** Reads the data again, for when the web page (the voice sheet) changed it while this screen was away. */
    fun reload() {
        synchronized(this) { cur = load() }
        notifyChanged()
    }

    override fun addListener(l: () -> Unit): () -> Unit {
        listeners.add(l)
        return { listeners.remove(l) }
    }

    private fun notifyChanged() {
        ui.post { for (l in listeners) { try { l() } catch (_: Throwable) {} } }
    }
}
