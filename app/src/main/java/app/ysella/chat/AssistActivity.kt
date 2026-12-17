package app.ysella.chat

import android.view.View

/** The voice sheet shown when Ysella is the default assistant. Same page, opened in assistant mode. */
class AssistActivity : MainActivity() {
    override fun entryUrl(): String = "file:///android_asset/index.html?assist=1"
    override fun isAssist(): Boolean = true

    override fun onCreate(b: android.os.Bundle?) {
        super.onCreate(b)
        getSystemService(android.app.NotificationManager::class.java)?.cancel(WakeService.ALERT_ID)
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            voice.stopAll(); natural.stop(); local.stop()
            js("window.onHidden&&onHidden()")
            if (web.visibility == View.VISIBLE) finish()
        }
    }

    override fun onDestroy() {
        AudioOut.reset(this)
        WakeService.release()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { finish() }
}
