package app.ysella.chat

import android.content.Context

/** API key slots. The page only ever sees a masked hint, never the key itself. */
object Keys {
    val SLOTS = setOf("gkey", "gkey2", "vkey", "vkey2", "qkey", "qkey2")
    private fun sp(c: Context) = c.getSharedPreferences("ysella", 0)

    fun get(c: Context, slot: String): String {
        val raw = sp(c).getString(slot, "")?.trim() ?: ""
        if (raw.isEmpty()) return ""
        if (!Vault.isEncrypted(raw)) {   // older versions kept keys in plain text: protect them now
            try { sp(c).edit().putString(slot, Vault.encrypt(raw)).apply() } catch (_: Throwable) {}
            return raw
        }
        return Vault.decrypt(raw)
    }

    fun set(c: Context, slot: String, v: String) {
        if (slot !in SLOTS) return
        val t = v.trim()
        val stored = if (t.isEmpty()) "" else try { Vault.encrypt(t) } catch (_: Throwable) { t }
        sp(c).edit().putString(slot, stored).apply()
    }
    fun hint(c: Context, slot: String): String = get(c, slot).let { if (it.isEmpty()) "" else "••••" + it.takeLast(4) }

    fun failover(c: Context): Boolean = sp(c).getBoolean("failover", true)
    fun setFailover(c: Context, on: Boolean) { sp(c).edit().putBoolean("failover", on).apply() }

    /** Keys to try in order: the main one, then the backup when auto-switch is on. */
    fun chain(c: Context, main: String, backup: String): List<String> =
        listOf(main, if (failover(c)) backup else "").filter { it.isNotBlank() }

    /** Natural voice uses its own Gemini key when one is saved, otherwise the Gemini chat key. */
    fun voiceMain(c: Context): String = get(c, "vkey").ifBlank { get(c, "gkey") }

    /** Plain-text copy of every saved key, for the backup file only. Empty slots are left out. */
    fun exportAll(c: Context): org.json.JSONObject {
        val o = org.json.JSONObject()
        for (slot in SLOTS) { val k = get(c, slot); if (k.isNotEmpty()) o.put(slot, k) }
        return o
    }

    /** Puts keys from a backup file back into protected storage. */
    fun importAll(c: Context, o: org.json.JSONObject?) {
        if (o == null) return
        for (slot in SLOTS) { val k = o.optString(slot, ""); if (k.isNotBlank()) set(c, slot, k) }
    }
}
