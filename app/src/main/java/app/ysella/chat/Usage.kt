package app.ysella.chat

import android.content.Context
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Daily Gemini token counters (real numbers from the API's usageMetadata). kind "t" = chat text, "v" = voice audio. */
object Usage {
    private fun sp(c: Context) = c.getSharedPreferences("ysella_usage", 0)
    private fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    @Synchronized fun add(c: Context, kind: String, tin: Int, tout: Int) {
        val s = sp(c); val d = today()
        val fresh = s.getString("day", "") != d
        val e = s.edit()
        if (fresh) { e.clear(); e.putString("day", d) }
        fun g(k: String) = if (fresh) 0 else s.getInt(k, 0)
        e.putInt("${kind}_in", g("${kind}_in") + tin)
            .putInt("${kind}_out", g("${kind}_out") + tout)
            .putInt("${kind}_req", g("${kind}_req") + 1).apply()
    }

    fun json(c: Context): String {
        val s = sp(c); val fresh = s.getString("day", "") != today()
        fun g(k: String) = if (fresh) 0 else s.getInt(k, 0)
        return JSONObject().put("tin", g("t_in")).put("tout", g("t_out")).put("treq", g("t_req"))
            .put("vin", g("v_in")).put("vout", g("v_out")).put("vreq", g("v_req")).toString()
    }
}
