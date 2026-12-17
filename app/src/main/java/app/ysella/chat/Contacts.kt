package app.ysella.chat

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import java.util.Locale

/**
 * The phone's contacts, matched by sound as well as by spelling. Speech engines often mishear names
 * (an accent can turn "Anmol" into "an mall" or "animal"), so names are compared by how they sound.
 */
object Contacts {
    class Person(val name: String, val number: String)
    class Match(val person: Person, val score: Double)

    @Volatile private var cache: List<Person> = emptyList()
    @Volatile private var stamp = 0L

    fun allowed(c: Context): Boolean =
        c.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    fun all(c: Context): List<Person> {
        if (!allowed(c)) return emptyList()
        if (cache.isNotEmpty() && System.currentTimeMillis() - stamp < 60_000) return cache
        val out = ArrayList<Person>()
        try {
            c.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
                null, null, null
            )?.use {
                while (it.moveToNext()) {
                    val n = it.getString(0) ?: continue
                    val p = it.getString(1) ?: continue
                    out.add(Person(n, p))
                }
            }
        } catch (_: Throwable) {}
        cache = out
        stamp = System.currentTimeMillis()
        return out
    }

    /** Names handed to the speech engine as hints, so it prefers them over look-alike words. */
    fun names(c: Context): List<String> {
        val set = LinkedHashSet<String>()
        for (p in all(c)) {
            set.add(p.name)
            val first = p.name.split(' ').firstOrNull() ?: ""
            if (first.length > 2) set.add(first)
        }
        return set.take(60)
    }

    /** Two sound keys for a word: one keeps the vowels (merged), one keeps only the consonants. */
    fun sound(s: String): Pair<String, String> {
        var t = s.lowercase(Locale.ROOT).filter { it.isLetter() }
        if (t.isEmpty()) return "" to ""
        t = t.replace("ph", "f").replace("kh", "k").replace("gh", "g").replace("th", "t")
            .replace("dh", "d").replace("bh", "b").replace("sh", "s").replace("ch", "c")
            .replace("ck", "k").replace("qu", "kw").replace("x", "ks").replace("q", "k")
            .replace("c", "k").replace("w", "v").replace("z", "s").replace("y", "i")
        t = t.replace(Regex("(.)\\1+"), "\$1")
        val full = t.replace(Regex("[aeiou]"), "a")
        val skeleton = t.filter { it !in "aeiouh" }
        return full to skeleton
    }

    private fun lev(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
            }
            val t = prev; prev = cur; cur = t
        }
        return prev[b.length]
    }

    fun sim(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        return 1.0 - lev(a, b).toDouble() / maxOf(a.length, b.length)
    }

    /** How alike two names sound, from 0 to 1. */
    fun similar(x: String, y: String): Double {
        val a = x.lowercase(Locale.ROOT).trim()
        val b = y.lowercase(Locale.ROOT).trim()
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a == b) return 1.0
        val (fa, sa) = sound(a)
        val (fb, sb) = sound(b)
        val skeleton = if (minOf(sa.length, sb.length) < 3) 0.0 else sim(sa, sb) * 0.97
        var s = maxOf(skeleton, sim(fa, fb))
        if (a.length >= 3 && b.startsWith(a)) s = maxOf(s, 0.92)
        return s
    }

    /** Contacts that sound like any of the spoken versions, best first. */
    fun find(c: Context, spoken: List<String>): List<Match> {
        val out = HashMap<String, Match>()
        for (p in all(c)) {
            var best = 0.0
            for (q in spoken) {
                val qq = q.trim()
                if (qq.length < 2) continue
                var s = similar(qq, p.name)
                for (tok in p.name.split(' ', '-', '.').filter { it.length > 1 }) s = maxOf(s, similar(qq, tok) * 0.98)
                if (s > best) best = s
            }
            if (best >= 0.74) {
                val old = out[p.name]
                if (old == null || best > old.score) out[p.name] = Match(p, best)
            }
        }
        return out.values.sortedByDescending { it.score }
    }
}
