package app.ysella.chat

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

/** First native screen: what the voice assistant is allowed to do. Plain Android views, no WebView. */
class AbilitiesActivity : Activity() {
    private var dark = true
    private lateinit var contactsValue: TextView

    private val bg get() = if (dark) 0xFF111110.toInt() else 0xFFF6F4EF.toInt()
    private val card get() = if (dark) 0xFF1B1B19.toInt() else 0xFFFFFFFF.toInt()
    private val ink get() = if (dark) 0xFFEFEDE7.toInt() else 0xFF1C1B19.toInt()
    private val mut get() = if (dark) 0xFFA3A099.toInt() else 0xFF6B6860.toInt()
    private val line get() = if (dark) 0xFF2E2D2A.toInt() else 0xFFE4E0D6.toInt()
    private val offTrack get() = if (dark) 0xFF3B3A36.toInt() else 0xFFD3CFC4.toInt()

    private val items = listOf(
        Triple("clock", "Alarms and timers", "“Set an alarm for 7 am”, “timer for 10 minutes”"),
        Triple("calls", "Calls", "“Call mom”. Opens the dialer, you press call"),
        Triple("texts", "Texts", "“Text mom saying I'm late”. Opens the message, you press send"),
        Triple("apps", "Open apps", "“Open Spotify”"),
        Triple("device", "Phone controls", "Flashlight, volume, Wi-Fi and Bluetooth settings"),
        Triple("maps", "Maps", "“Navigate to the airport”, “coffee near me”"),
        Triple("web", "Web search", "“Search for pasta recipes”"),
        Triple("music", "Music", "“Play some jazz”, “next song”")
    )

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        dark = intent.getBooleanExtra("dark", true)
        window.setBackgroundDrawable(ColorDrawable(bg))
        window.statusBarColor = bg
        window.navigationBarColor = bg
        if (!dark) {
            var f = window.decorView.systemUiVisibility or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            if (Build.VERSION.SDK_INT >= 26) f = f or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            window.decorView.systemUiVisibility = f
        }
        setContentView(build())
    }

    override fun onResume() {
        super.onResume()
        refreshContacts()
    }

    override fun onRequestPermissionsResult(rc: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(rc, p, r)
        refreshContacts()
        if (rc == 3 && r.firstOrNull() != PackageManager.PERMISSION_GRANTED && !shouldShowRequestPermissionRationale(Manifest.permission.READ_CONTACTS)) openAppSettings()
    }

    private fun granted() = checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
    private fun refreshContacts() { if (::contactsValue.isInitialized) contactsValue.text = if (granted()) "Allowed" else "Off" }
    private fun openAppSettings() {
        try { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) } catch (_: Throwable) {}
    }

    private fun text(s: String, sp: Float, color: Int, bold: Boolean = false, serif: Boolean = false) = TextView(this).apply {
        text = s; textSize = sp; setTextColor(color)
        if (serif) typeface = Typeface.create(Typeface.SERIF, if (bold) Typeface.BOLD else Typeface.NORMAL)
        else if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun label(s: String) = text(s.uppercase(), 12f, mut, bold = true).apply {
        letterSpacing = 0.08f
        setPadding(dp(4), dp(22), 0, dp(8))
    }

    private fun group(vararg rows: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply { setColor(card); cornerRadius = dp(14).toFloat(); setStroke(dp(1), line) }
        rows.forEachIndexed { i, v ->
            if (i > 0) addView(View(context).apply { setBackgroundColor(line) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)))
            addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }

    private fun row(title: String, sub: String, trailing: View): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(14))
        val t = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(title, 16f, ink))
            addView(text(sub, 13f, mut).apply { setPadding(0, dp(2), 0, 0) })
        }
        addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(trailing)
    }

    private fun switchFor(key: String) = Switch(this).apply {
        val prefs = getSharedPreferences("ysella", 0)
        isChecked = prefs.getBoolean("ab_$key", true)
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        trackTintList = ColorStateList(states, intArrayOf(ink, offTrack))
        thumbTintList = ColorStateList(states, intArrayOf(bg, mut))
        setOnCheckedChangeListener { _, c -> prefs.edit().putBoolean("ab_$key", c).apply() }
    }

    private fun build(): View {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bg) }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            addView(text("‹  Back", 16f, ink).apply { setPadding(0, 0, dp(18), 0); setOnClickListener { finish() } })
            addView(text("Assistant abilities", 20f, ink, bold = true, serif = true))
        }
        root.addView(bar)
        root.addView(View(this).apply { setBackgroundColor(line) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)))

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), dp(32)) }
        col.addView(text("Say or type what you want and Ysella does it. Calls and texts only open the phone or messages screen, so nothing goes out without your tap.", 14f, mut).apply { setPadding(dp(4), dp(14), dp(4), 0) })

        col.addView(label("Abilities"))
        val rows = items.map { (k, t, s) ->
            val sw = switchFor(k)
            row(t, s, sw).apply { setOnClickListener { sw.toggle() } }
        }
        col.addView(group(*rows.toTypedArray()))

        col.addView(label("Contacts"))
        contactsValue = text("", 15f, mut)
        val cr = row("Contacts access", "Needed to call or text by name", contactsValue).apply {
            setOnClickListener { if (granted()) openAppSettings() else requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), 3) }
        }
        col.addView(group(cr))
        refreshContacts()

        col.addView(label("Always on"))
        col.addView(text("Time, date and battery, plus reminders, tasks and notes inside Ysella.", 14f, mut).apply { setPadding(dp(4), 0, dp(4), 0) })

        root.addView(ScrollView(this).apply { addView(col) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return root
    }
}
