package app.ysella.chat

import android.view.View

/** The voice sheet shown when Ysella is the default assistant. Same page, opened in assistant mode. */
class AssistActivity : MainActivity() {
    override fun entryUrl(): String = "file:///android_asset/index.html?assist=1"
    override fun isAssist(): Boolean = true

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations && web.visibility == View.VISIBLE) finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { finish() }
}
