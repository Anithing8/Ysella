package app.ysella.chat

import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sqrt

enum class MathUnitsKind { MATH, UNITS }

data class MathUnitsResult(
    val reply: String,
    val kind: MathUnitsKind
)

private data class UnitDef(val dim: Char, val factor: Double)

private val MATH_WS_RE = Regex("""\s+""")
private val NUM_RE = Regex("""\d+(?:\.\d+)?""")

private val CALC_PREFIX_RE = Regex("""\A(?:what(?:'s| is)|calculate|compute|how much is|work out)\s+(.+)\z""")
private val CALC_TRAIL_PUNCT_RE = Regex("""[?!.]+\z""")
private val CALC_LEAD_THE_RE = Regex("""\Athe\s+""")
private val HAS_DIGIT_RE = Regex("""\d""")
private val PCT_OF_RE = Regex("""\A(\d+(?:\.\d+)?)\s*(?:%|percent)\s*of\s*(\d+(?:\.\d+)?)\z""")
private val MUL_X_RE = Regex("""(\d)\s*[x×]\s*(?=[\d(])""")
private val WORD_PLUS_RE = Regex("""\bplus\b""")
private val WORD_MINUS_RE = Regex("""\bminus\b""")
private val WORD_MUL_RE = Regex("""\b(?:multiplied by|times)\b""")
private val WORD_DIV_RE = Regex("""\b(?:divided by|over)\b""")
private val WORD_POW_RE = Regex("""\bto the power of\b""")
private val WORD_SQ_RE = Regex("""\bsquared\b""")
private val WORD_CUBE_RE = Regex("""\bcubed\b""")
private val WORD_SQRT_RE = Regex("""\bsquare root of\s*(\d+(?:\.\d+)?)""")
private val CALC_VALID_RE = Regex("""\A[\d\s+\-*/^().,%]*(?:sqrt\([\d\s+\-*/^().,%]*\))?[\d\s+\-*/^().,%]*\z""")
private val CALC_OP_RE = Regex("""[+\-*/^%]|sqrt""")

private val UNIT_CLEAN_RE = Regex("""[°.\s]""")
private val UNIT_DEG_RE = Regex("""\Adegrees?""")
private val UNIT_PLURAL_RE = Regex("""s\z""")
private val CONV_DIRECT_RE = Regex(
    """\A(?:convert\s+)?(-?\d+(?:\.\d+)?)\s*([a-z°.]+(?:\s+(?:degrees?\s+)?[a-z]+)?)\s+(?:to|in|into)\s+([a-z°.]+(?:\s+[a-z]+)?)[?!.]*\z"""
)
private val CONV_HOW_MANY_RE = Regex(
    """\Ahow many\s+([a-z]+)\s+(?:are |is )?in\s+(?:an? |one )?(-?\d+(?:\.\d+)?)?\s*([a-z]+)[?!.]*\z"""
)

private val UNITS: Map<String, UnitDef> = mapOf(
    "m" to UnitDef('l', 1.0),
    "meter" to UnitDef('l', 1.0),
    "metre" to UnitDef('l', 1.0),
    "km" to UnitDef('l', 1000.0),
    "kilometer" to UnitDef('l', 1000.0),
    "kilometre" to UnitDef('l', 1000.0),
    "cm" to UnitDef('l', 0.01),
    "centimeter" to UnitDef('l', 0.01),
    "centimetre" to UnitDef('l', 0.01),
    "mm" to UnitDef('l', 0.001),
    "millimeter" to UnitDef('l', 0.001),
    "mile" to UnitDef('l', 1609.344),
    "mi" to UnitDef('l', 1609.344),
    "yard" to UnitDef('l', 0.9144),
    "yd" to UnitDef('l', 0.9144),
    "foot" to UnitDef('l', 0.3048),
    "feet" to UnitDef('l', 0.3048),
    "ft" to UnitDef('l', 0.3048),
    "inch" to UnitDef('l', 0.0254),
    "inche" to UnitDef('l', 0.0254),
    "in" to UnitDef('l', 0.0254),
    "g" to UnitDef('m', 1.0),
    "gram" to UnitDef('m', 1.0),
    "kg" to UnitDef('m', 1000.0),
    "kilogram" to UnitDef('m', 1000.0),
    "kilo" to UnitDef('m', 1000.0),
    "lb" to UnitDef('m', 453.59237),
    "pound" to UnitDef('m', 453.59237),
    "oz" to UnitDef('m', 28.349523),
    "ounce" to UnitDef('m', 28.349523),
    "l" to UnitDef('v', 1.0),
    "liter" to UnitDef('v', 1.0),
    "litre" to UnitDef('v', 1.0),
    "ml" to UnitDef('v', 0.001),
    "milliliter" to UnitDef('v', 0.001),
    "gallon" to UnitDef('v', 3.785411784),
    "gal" to UnitDef('v', 3.785411784),
    "cup" to UnitDef('v', 0.2365882365)
)

private val TEMPS: Map<String, Char> = mapOf(
    "c" to 'c',
    "celsiu" to 'c',
    "centigrade" to 'c',
    "f" to 'f',
    "fahrenheit" to 'f',
    "k" to 'k',
    "kelvin" to 'k'
)

private val TEMP_LABELS: Map<Char, String> = mapOf(
    'c' to "Celsius",
    'f' to "Fahrenheit",
    'k' to "kelvin"
)

fun evalMathOrUnits(raw: String): MathUnitsResult? {
    val l = raw.lowercase(Locale.ROOT).trim()
    calc(l)?.let { return MathUnitsResult(it, MathUnitsKind.MATH) }
    convertUnits(l)?.let { return MathUnitsResult(it, MathUnitsKind.UNITS) }
    return null
}

fun parseMath(src: String): Double =
    MathParser(src.replace(",", "").replace(MATH_WS_RE, "")).parse()

fun fmtNum(v: Double, d: Int = 6): String? {
    val k = 10.0.pow(d)
    val r = jsRound(v * k) / k
    if (!r.isFinite()) return null
    val formatted = String.format(Locale.US, "%,.${d}f", r)
    return if ('.' in formatted) formatted.trimEnd('0').trimEnd('.') else formatted
}

fun calc(l: String): String? {
    val m0 = CALC_PREFIX_RE.find(l) ?: return null
    var s = m0.groupValues[1]
        .replace(CALC_TRAIL_PUNCT_RE, "")
        .replace(CALC_LEAD_THE_RE, "")
        .trim()
    if (!HAS_DIGIT_RE.containsMatchIn(s)) return null

    val pc = PCT_OF_RE.find(s)
    if (pc != null) {
        val r = fmtNum(pc.groupValues[1].toDouble() * pc.groupValues[2].toDouble() / 100.0)
        return r?.let { "It’s $it." }
    }

    s = s.replace(MUL_X_RE, "\$1*")
        .replace("÷", "/")
        .replace(WORD_PLUS_RE, "+")
        .replace(WORD_MINUS_RE, "-")
        .replace(WORD_MUL_RE, "*")
        .replace(WORD_DIV_RE, "/")
        .replace(WORD_POW_RE, "^")
        .replace(WORD_SQ_RE, "^2")
        .replace(WORD_CUBE_RE, "^3")
        .replace(WORD_SQRT_RE, "sqrt(\$1)")

    if (!CALC_VALID_RE.matches(s) || !CALC_OP_RE.containsMatchIn(s)) return null
    return try {
        fmtNum(parseMath(s))?.let { "It’s $it." }
    } catch (_: IllegalArgumentException) {
        null
    }
}

fun convertUnits(l: String): String? {
    val v: Double
    val fromRaw: String
    val toRaw: String

    val direct = CONV_DIRECT_RE.find(l)
    if (direct != null) {
        v = direct.groupValues[1].toDouble()
        fromRaw = direct.groupValues[2]
        toRaw = direct.groupValues[3]
    } else {
        val howMany = CONV_HOW_MANY_RE.find(l) ?: return null
        toRaw = howMany.groupValues[1]
        val numStr = howMany.groupValues[2]
        v = if (numStr.isNotEmpty()) numStr.toDouble() else 1.0
        fromRaw = howMany.groupValues[3]
    }

    val from = unitKey(fromRaw)
    val to = unitKey(toRaw)
    val tf = TEMPS[from]
    val tt = TEMPS[to]
    if (tf != null && tt != null) {
        val c = when (tf) {
            'c' -> v
            'f' -> (v - 32.0) * 5.0 / 9.0
            else -> v - 273.15
        }
        val r = when (tt) {
            'c' -> c
            'f' -> c * 9.0 / 5.0 + 32.0
            else -> c + 273.15
        }
        val out = fmtNum(r, 2) ?: return null
        return "${fmtNum(v, 2)} degrees ${TEMP_LABELS[tf]} is about $out degrees ${TEMP_LABELS[tt]}."
    }

    val a = UNITS[from] ?: return null
    val b = UNITS[to] ?: return null
    if (a.dim != b.dim) return null
    val out = fmtNum(v * a.factor / b.factor, 3) ?: return null
    return "${fmtNum(v, 3)} ${fromRaw.trim()} is about $out ${toRaw.trim()}."
}

private fun unitKey(w: String): String =
    w.lowercase(Locale.ROOT)
        .replace(UNIT_CLEAN_RE, "")
        .replace(UNIT_DEG_RE, "")
        .replace(UNIT_PLURAL_RE, "")

// Matches JS Math.round (half toward +Infinity, preserves -0.0 and >2^52 doubles).
private fun jsRound(x: Double): Double {
    if (!x.isFinite() || x == 0.0 || abs(x) >= 4503599627370496.0) return x
    if (x >= -0.5 && x < 0.0) return -0.0
    return java.lang.Math.round(x).toDouble()
}

private class MathParser(private val s: String) {
    private var i = 0

    fun parse(): Double {
        val v = add()
        if (i != s.length) throw IllegalArgumentException("Unexpected trailing input")
        return v
    }

    private fun ch(): Char? = if (i < s.length) s[i] else null

    private fun num(): Double {
        if (s.startsWith("sqrt(", i)) {
            i += 5
            val v = add()
            if (ch() != ')') throw IllegalArgumentException("Missing ')'")
            i++
            return sqrt(v)
        }
        if (ch() == '(') {
            i++
            val v = add()
            if (ch() != ')') throw IllegalArgumentException("Missing ')'")
            i++
            return v
        }
        if (ch() == '-') {
            i++
            // Unary minus binds looser than '^' so -2^2 evaluates as -(2^2).
            return -pow()
        }
        val m = NUM_RE.find(s, i)?.takeIf { it.range.first == i }
            ?: throw IllegalArgumentException("Expected number")
        i += m.value.length
        var v = m.value.toDouble()
        if (ch() == '%') {
            i++
            v /= 100.0
        }
        return v
    }

    private fun pow(): Double {
        var v = num()
        if (ch() == '^') {
            i++
            v = v.pow(pow())
        }
        return v
    }

    private fun mul(): Double {
        var v = pow()
        while (ch() == '*' || ch() == '/') {
            val o = s[i++]
            val r = pow()
            v = if (o == '*') v * r else v / r
        }
        return v
    }

    private fun add(): Double {
        var v = mul()
        while (ch() == '+' || ch() == '-') {
            val o = s[i++]
            val r = mul()
            v = if (o == '+') v + r else v - r
        }
        return v
    }
}
