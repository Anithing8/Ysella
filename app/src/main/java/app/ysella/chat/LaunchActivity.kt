package app.ysella.chat

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/** Invisible front door: opens the native chat screen or the classic web chat, depending on the setting. */
class LaunchActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val p = getSharedPreferences("ysella", 0)
        if (CrashGuard.starting(this)) {
            // closed twice in a row right after opening: come up plain, so the app can always be opened
            p.edit().putBoolean("native_full", false).putBoolean("native_chat", false).putBoolean("wake", false).commit()
            android.widget.Toast.makeText(this, "Ysella closed unexpectedly, so it opened in safe mode.", android.widget.Toast.LENGTH_LONG).show()
        }
        val next = when {
            p.getBoolean("native_full", false) -> NativeActivity::class.java
            p.getBoolean("native_chat", false) -> ChatActivity::class.java
            else -> MainActivity::class.java
        }
        startActivity(Intent(this, next))
        finish()
    }
}
