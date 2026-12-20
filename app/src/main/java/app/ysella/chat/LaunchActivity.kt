package app.ysella.chat

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/** Invisible front door: opens the native chat screen or the classic web chat, depending on the setting. */
class LaunchActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val p = getSharedPreferences("ysella", 0)
        val next = when {
            p.getBoolean("native_full", false) -> NativeActivity::class.java
            p.getBoolean("native_chat", false) -> ChatActivity::class.java
            else -> MainActivity::class.java
        }
        startActivity(Intent(this, next))
        finish()
    }
}
