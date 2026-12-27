package app.ysella.chat

import android.content.Context
import java.io.File

/**
 * A broken voice or model file can crash the app from inside a native library, where no try/catch can reach.
 * So a note is written to disk before each risky step and removed after it. If the note is still there at the
 * next start, that file is not loaded again, and the app opens normally.
 */
object CrashGuard {
    private fun p(c: Context) = c.getSharedPreferences("ysella_guard", 0)
    private fun sig(f: File) = "${f.length()}-${f.lastModified()}"

    fun begin(c: Context, key: String, f: File) {
        val s = sig(f)
        val n = if (p(c).getString("s_$key", "") == s) p(c).getInt("f_$key", 0) else 0
        p(c).edit().putString("s_$key", s).putInt("f_$key", n + 1).commit()
    }

    /** The step finished. [proven] means the file has really worked, so one interrupted run is forgiven later. */
    fun end(c: Context, key: String, f: File, proven: Boolean = false) {
        val e = p(c).edit().putInt("f_$key", 0)
        if (proven) e.putString("g_$key", sig(f))
        e.commit()
    }

    /** True when this very file took the app down before. A newly picked file is never blocked. */
    fun blocked(c: Context, key: String, f: File): Boolean {
        val s = sig(f)
        if (p(c).getString("s_$key", "") != s) return false
        val fails = p(c).getInt("f_$key", 0)
        // a big model takes a while to load, so closing the app once during that is not held against it
        val limit = if (p(c).getString("g_$key", "") == s) 3 else if (key == "brain") 2 else 1
        return fails >= limit
    }

    // ----- last safety net: the app closing twice in a row right after opening -----

    /** Called as the app opens. Returns true when this start should be a safe one. */
    fun starting(c: Context): Boolean {
        val n = p(c).getInt("boot", 0)
        val safe = n >= 2
        p(c).edit().putInt("boot", n + 1).putBoolean("safe", safe).commit()
        return safe
    }

    fun healthy(c: Context) { p(c).edit().putInt("boot", 0).apply() }

    fun safeMode(c: Context): Boolean = p(c).getBoolean("safe", false)
}
