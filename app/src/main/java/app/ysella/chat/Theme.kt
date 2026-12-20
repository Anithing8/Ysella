package app.ysella.chat

import android.content.Context
import android.content.res.Configuration
import android.provider.Settings
import androidx.core.graphics.ColorUtils

/**
 * Resolved color and typography tokens for a single theme + accent + font-scale combination.
 * Matches the CSS custom properties in index.html (:root, dark theme, clay/forest/ochre accents).
 */
data class ThemeColors(
    val dark: Boolean,
    val bg: Int,
    val sf: Int,
    val sf2: Int,
    val ink: Int,
    val mut: Int,
    val ln: Int,
    val ok: Int,
    val bad: Int,
    val off: Int,
    val ac: Int,
    val acInk: Int,
    val ring: Int,
    val white: Int,
    val scrim: Int,
    val popScrim: Int,
    val bgHex: String,
    val fs: Float
)

/**
 * Central color palette, spacing/radius metrics, and theme resolver.
 * This is the single shared palette object; screens may read Palette fields directly
 * or use an immutable ThemeColors returned by Palette.resolve(...).
 */
object Palette {
    // Light theme base tokens (:root)
    const val LIGHT_BG: Int = 0xFFF6F4EF.toInt()
    const val LIGHT_SF: Int = 0xFFFFFFFF.toInt()
    const val LIGHT_SF2: Int = 0xFFEEEBE4.toInt()
    const val LIGHT_INK: Int = 0xFF1C1B19.toInt()
    const val LIGHT_MUT: Int = 0xFF6B6860.toInt()
    const val LIGHT_LN: Int = 0xFFE4E0D6.toInt()
    const val LIGHT_OK: Int = 0xFF2F7D5B.toInt()
    const val LIGHT_BAD: Int = 0xFFB93A32.toInt()
    const val LIGHT_OFF: Int = 0xFFD3CFC4.toInt()
    const val LIGHT_RING: Int = 0x241C1B19 // rgba(28, 27, 25, 0.14)

    // Dark theme base tokens (:root[data-theme="dark"])
    const val DARK_BG: Int = 0xFF111110.toInt()
    const val DARK_SF: Int = 0xFF1B1B19.toInt()
    const val DARK_SF2: Int = 0xFF262623.toInt()
    const val DARK_INK: Int = 0xFFEFEDE7.toInt()
    const val DARK_MUT: Int = 0xFFA3A099.toInt()
    const val DARK_LN: Int = 0xFF2E2D2A.toInt()
    const val DARK_OK: Int = 0xFF5FBF9A.toInt()
    const val DARK_BAD: Int = 0xFFE0645C.toInt()
    const val DARK_OFF: Int = 0xFF3B3A36.toInt()
    const val DARK_RING: Int = 0x33EFEDE7 // rgba(239, 237, 231, 0.20)

    // Accent tokens (:root and [data-accent=...])
    const val AC_DEFAULT_L: Int = 0xFF1C1B19.toInt()
    const val AC_DEFAULT_D: Int = 0xFFECEBE6.toInt()
    const val AC_CLAY_L: Int = 0xFFA8432A.toInt()
    const val AC_CLAY_D: Int = 0xFFE07F5F.toInt()
    const val AC_FOREST_L: Int = 0xFF2F6F57.toInt()
    const val AC_FOREST_D: Int = 0xFF5FBF9A.toInt()
    const val AC_OCHRE_L: Int = 0xFF946200.toInt()
    const val AC_OCHRE_D: Int = 0xFFE6B04A.toInt()
    const val AC_COLORED_RING: Int = 0x38786E5A // rgba(120, 110, 90, 0.22)

    const val AC_INK_LIGHT: Int = 0xFFFFFFFF.toInt()
    const val AC_INK_DARK: Int = 0xFF111110.toInt()

    // Fixed surface/overlay tokens (splash, swatches, scrims)
    const val WHITE: Int = 0xFFFFFFFF.toInt()
    const val SCRIM: Int = 0x77000000 // #0007
    const val POP_SCRIM: Int = 0x73000000 // rgba(0, 0, 0, 0.45)
    const val SPLASH_BG: Int = 0xFF111110.toInt()
    const val SPLASH_INK: Int = 0xFFEFEDE7.toInt()

    // Swatch preview fills from pgLook
    const val SWATCH_GRAPHITE: Int = 0xFF1A1A18.toInt()
    const val SWATCH_CLAY: Int = 0xFFA8432A.toInt()
    const val SWATCH_FOREST: Int = 0xFF2F6F57.toInt()
    const val SWATCH_OCHRE: Int = 0xFF946200.toInt()

    // Radii (dp) matching CSS rules (.grp, .sec>.li, .btn, .seg, .in, .adv, .box, .chip, .bar, .toast)
    const val R_CARD: Int = 18       // .grp, .box, .adv, .empty
    const val R_ROW: Int = 16        // .sec > .li, .wst, #vbar
    const val R_BTN: Int = 14        // .btn, .in
    const val R_SEG: Int = 13        // .seg
    const val R_SEG_ITEM: Int = 10   // .seg button, .tbtn
    const val R_BG_CHIP: Int = 12    // .bgc
    const val R_BAR: Int = 4         // .bar
    const val R_SHEET: Int = 24      // #act
    const val R_ASSIST: Int = 28     // .as-sheet, .psheet
    const val R_PILL: Int = 999      // .chip, #toast, .ts.note

    // Touch targets, heights & spacings (dp) matching CSS
    const val MIN_TOUCH: Int = 44    // minimum touch target everywhere
    const val HEADER_H: Int = 58     // .ph min-height
    const val ROW_H: Int = 56        // .li, details.adv > summary min-height
    const val BTN_H: Int = 50        // .btn, .in min-height
    const val MAX_PAGE_W: Int = 680  // #app, .pb max-width

    const val PAGE_PAD_H: Int = 16   // .pb horizontal padding
    const val PAGE_PAD_TOP: Int = 8  // .pb top padding
    const val PAGE_PAD_BOT: Int = 40 // .pb bottom padding

    const val SEC_TOP: Int = 28      // section.sec margin-top
    const val SEC_TOP_FIRST: Int = 16 // section.sec:first-child margin-top
    const val SEC_HEAD_BOT: Int = 8  // .sec > h3 margin-bottom
    const val SEC_HEAD_START: Int = 4

    const val ROW_PAD_H: Int = 16    // .li horizontal padding
    const val ROW_PAD_V: Int = 10    // .li vertical padding
    const val ROW_GAP: Int = 12      // .li gap

    const val BTN_PAD_H: Int = 18    // .btn horizontal padding
    const val BTN_PAD_V: Int = 12    // .btn vertical padding
    const val BTNS_GAP: Int = 8      // .btns gap
    const val BTNS_TOP: Int = 14     // .btns margin-top

    const val SEG_PAD: Int = 3       // .seg padding
    const val SEG_GAP: Int = 2       // .seg gap
    const val SEG_TOP: Int = 10      // .seg margin-top

    const val IN_PAD_H: Int = 15     // .in horizontal padding
    const val IN_PAD_V: Int = 12     // .in vertical padding
    const val FLD_TOP: Int = 14      // .fld margin-top
    const val FLD_LABEL_BOT: Int = 6 // .fld > span margin-bottom

    const val MSG_TOP: Int = 10      // .msg margin-top
    const val MSG_PAD_H: Int = 4     // .msg horizontal margin
    const val MSG_GAP: Int = 8       // .msg gap

    const val ADV_TOP: Int = 12      // details.adv margin-top
    const val ADV_PAD_H: Int = 16    // details.adv horizontal padding
    const val ADV_BODY_BOT: Int = 16 // details.adv > .in-adv bottom padding

    const val NOTE_TOP: Int = 10     // .note margin-top
    const val CAP_TOP: Int = 16      // .cap margin-top
    const val LEAD_TOP: Int = 16     // .lead margin-top
    const val CHIP_GAP: Int = 8      // .chips gap
    const val CHIP_PAD_H: Int = 17   // .chip horizontal padding

    // Active resolved palette (updated via apply(...))
    @Volatile var dark: Boolean = false; private set
    @Volatile var bg: Int = LIGHT_BG; private set
    @Volatile var sf: Int = LIGHT_SF; private set
    @Volatile var sf2: Int = LIGHT_SF2; private set
    @Volatile var ink: Int = LIGHT_INK; private set
    @Volatile var mut: Int = LIGHT_MUT; private set
    @Volatile var ln: Int = LIGHT_LN; private set
    @Volatile var ok: Int = LIGHT_OK; private set
    @Volatile var bad: Int = LIGHT_BAD; private set
    @Volatile var off: Int = LIGHT_OFF; private set
    @Volatile var ac: Int = AC_DEFAULT_L; private set
    @Volatile var acInk: Int = AC_INK_LIGHT; private set
    @Volatile var ring: Int = LIGHT_RING; private set
    @Volatile var bgHex: String = "#f6f4ef"; private set
    @Volatile var fs: Float = 1f; private set

    fun isSystemDark(context: Context): Boolean {
        val mode = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return mode == Configuration.UI_MODE_NIGHT_YES
    }

    fun isDarkTheme(theme: String, systemDark: Boolean): Boolean = when (theme) {
        "dark" -> true
        "light" -> false
        else -> systemDark
    }

    /**
     * Pure resolver: computes ThemeColors from state.theme ("", "light", "dark"),
     * system night mode, state.accent ("", "clay", "forest", "ochre"), and font scale (state.fs).
     */
    fun resolve(
        theme: String,
        systemDark: Boolean,
        accent: String,
        fontScale: Double = 1.0
    ): ThemeColors {
        val isDark = isDarkTheme(theme, systemDark)
        val clampedFs = fontScale.toFloat().let { if (it <= 0f || it.isNaN()) 1f else it.coerceIn(0.8f, 1.5f) }
        val coloredAccent = accent == "clay" || accent == "forest" || accent == "ochre"
        val resolvedAc = when (accent) {
            "clay" -> if (isDark) AC_CLAY_D else AC_CLAY_L
            "forest" -> if (isDark) AC_FOREST_D else AC_FOREST_L
            "ochre" -> if (isDark) AC_OCHRE_D else AC_OCHRE_L
            else -> if (isDark) AC_DEFAULT_D else AC_DEFAULT_L
        }
        val resolvedAcInk = if (isDark) AC_INK_DARK else AC_INK_LIGHT
        val resolvedRing = when {
            coloredAccent -> AC_COLORED_RING
            isDark -> DARK_RING
            else -> LIGHT_RING
        }
        return ThemeColors(
            dark = isDark,
            bg = if (isDark) DARK_BG else LIGHT_BG,
            sf = if (isDark) DARK_SF else LIGHT_SF,
            sf2 = if (isDark) DARK_SF2 else LIGHT_SF2,
            ink = if (isDark) DARK_INK else LIGHT_INK,
            mut = if (isDark) DARK_MUT else LIGHT_MUT,
            ln = if (isDark) DARK_LN else LIGHT_LN,
            ok = if (isDark) DARK_OK else LIGHT_OK,
            bad = if (isDark) DARK_BAD else LIGHT_BAD,
            off = if (isDark) DARK_OFF else LIGHT_OFF,
            ac = resolvedAc,
            acInk = resolvedAcInk,
            ring = resolvedRing,
            white = WHITE,
            scrim = SCRIM,
            popScrim = POP_SCRIM,
            bgHex = if (isDark) "#111110" else "#f6f4ef",
            fs = clampedFs
        )
    }

    fun resolve(context: Context, state: AppState): ThemeColors =
        resolve(state.theme, isSystemDark(context), state.accent, state.fs)

    /** Resolves and applies the palette to this singleton object, returning the immutable snapshot. */
    fun apply(
        theme: String,
        systemDark: Boolean,
        accent: String,
        fontScale: Double = 1.0
    ): ThemeColors {
        val c = resolve(theme, systemDark, accent, fontScale)
        dark = c.dark
        bg = c.bg
        sf = c.sf
        sf2 = c.sf2
        ink = c.ink
        mut = c.mut
        ln = c.ln
        ok = c.ok
        bad = c.bad
        off = c.off
        ac = c.ac
        acInk = c.acInk
        ring = c.ring
        bgHex = c.bgHex
        fs = c.fs
        return c
    }

    fun apply(context: Context, state: AppState): ThemeColors =
        apply(state.theme, isSystemDark(context), state.accent, state.fs)

    fun current(): ThemeColors = ThemeColors(
        dark = dark,
        bg = bg,
        sf = sf,
        sf2 = sf2,
        ink = ink,
        mut = mut,
        ln = ln,
        ok = ok,
        bad = bad,
        off = off,
        ac = ac,
        acInk = acInk,
        ring = ring,
        white = WHITE,
        scrim = SCRIM,
        popScrim = POP_SCRIM,
        bgHex = bgHex,
        fs = fs
    )

    fun withAlpha(color: Int, alpha01: Float): Int =
        ColorUtils.setAlphaComponent(color, (alpha01.coerceIn(0f, 1f) * 255f).toInt())
}

fun dp(context: Context, value: Int): Int {
    if (value == 0) return 0
    val px = (value * context.resources.displayMetrics.density).toInt()
    return if (value > 0) px.coerceAtLeast(1) else px.coerceAtMost(-1)
}

fun dpF(context: Context, value: Float): Float =
    value * context.resources.displayMetrics.density

fun sp(baseSp: Float, fs: Float = Palette.fs): Float = baseSp * fs

fun isReducedMotion(context: Context): Boolean = try {
    Settings.Global.getFloat(
        context.contentResolver,
        Settings.Global.ANIMATOR_DURATION_SCALE,
        1f
    ) == 0f
} catch (_: Throwable) {
    false
}
