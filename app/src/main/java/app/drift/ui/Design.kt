package app.drift.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.drift.R

/*
 * The design system. Everything visual comes from here, so the interface stays exactly as designed.
 *
 * Geometry is expressed in design units (u): the display is 360 u wide, whatever Android's density
 * setting is (the A306 ships with an override of 340 dpi, which would otherwise shrink the layout).
 * The mockup at docs/mockup/drift.html uses the same numbers 1:1.
 */

/** dp per design unit, provided once at the root from the real screen width. */
val LocalK = staticCompositionLocalOf { 1f }

val Number.u: Dp
    @Composable @ReadOnlyComposable
    get() = (toFloat() * LocalK.current).dp

/** Text size in design units, immune to the system font-scale setting. */
val Number.us: TextUnit
    @Composable @ReadOnlyComposable
    get() = (toFloat() * LocalK.current / LocalDensity.current.fontScale).sp

object Geo {
    const val DISPLAY_W = 360f
    const val WIN_X = 10f
    const val WIN_Y = 10f
    const val WIN_W = 340f
    const val WIN_H = 255f            // 4:3
    const val STATUS_H = 22f
    const val ROW_H = 29f             // minimum row height; rows stretch to fill the screen exactly
    const val WHEEL_D = 290f
    const val CENTER_D = 116f
    const val WHEEL_AREA_TOP = WIN_Y + WIN_H + 10f
}

/**
 * Every duration in the interface, in one place, so the whole thing moves at one pace: a page and a
 * menu and a mini player all take about a third of a second, small things half that, and only the
 * rubber band and the wall's slow turns are allowed to be leisurely.
 */
object Motion {
    const val SLIDE_MS = 240          // menu push / pop
    const val FLASH_MS = 140L         // wheel label press feedback
    const val TOAST_MS = 1900L
    const val LETTER_MS = 700L        // fast-scroll index letter lingers this long after the last step
    const val HOLD_MS = 550L
    const val SLEEP_EXTRA_MS = 650L

    /** A page coming over the top, and the one under it going back. */
    const val PAGE_IN = 340
    const val PAGE_OUT = 300
    /** Menus, the letter grid, the name prompt. */
    const val SHEET = 200
    /** The mini player arriving or leaving. */
    const val MINI = 280
    /** The headings row settling after a swipe, and a list sliding in behind it. */
    const val TAB = 360
    const val SWAP = 280
    /** Anything that only fades. */
    const val FADE = 180
    /** The rubber band's long drift back. */
    const val RUBBER = 1250
    /** One cell of the art wall turning over. */
    const val WALL_TURN = 2800
}

private fun hex(v: Long) = Color(0xFF000000 or v)

@Immutable
data class Skin(
    val key: String,
    val name: String,
    val bodyTop: Color, val bodyBottom: Color,
    val screen: Color,
    val fg: Color, val dim: Color, val line: Color, val track: Color,
    val barTop: Color, val barBottom: Color,
    val frame: Color,
    val ringInner: Color, val ringOuter: Color, val ringStop: Float, val ringLine: Color,
    val label: Color,
    val centerTop: Color, val centerBottom: Color, val centerLine: Color,
) {
    // Built once per skin. A brush whose colours are equal is a plain fill (cheaper to draw).
    val body: Brush = if (bodyTop == bodyBottom) SolidColor(bodyTop) else Brush.verticalGradient(listOf(bodyTop, bodyBottom))
    val bar: Brush = if (barTop == barBottom) SolidColor(barTop) else Brush.verticalGradient(listOf(barTop, barBottom))
    val center: Brush = if (centerTop == centerBottom) SolidColor(centerTop) else Brush.verticalGradient(listOf(centerTop, centerBottom))

    /** Wheel label colour while pressed. Belongs to the wheel, so a custom screen colour never affects it. */
    val wheelLit: Color = if (ringInner.luminance() < 0.5f) hex(0xF4F4F4) else hex(0x111214)

    /** True when the screen is light (dark text). */
    val lightScreen: Boolean get() = screen.luminance() > 0.5f

    /** This skin with its screen replaced by [p]; the body and wheel stay as they are. */
    fun withScreen(p: ScreenPalette?): Skin = if (p == null) this else copy(
        screen = p.screen, fg = p.fg, dim = p.dim, line = p.line, track = p.track,
        barTop = p.barTop, barBottom = p.barBottom, frame = p.frame,
    )
}

/** Colours of the screen window only: background, text, dividers, status bar. */
@Immutable
data class ScreenPalette(
    val key: String, val name: String,
    val screen: Color, val fg: Color, val dim: Color, val line: Color, val track: Color,
    val barTop: Color, val barBottom: Color, val frame: Color,
)

object Screens {
    /** "Match Theme" is represented by key "theme" and no palette. */
    const val MATCH = "theme"
    val all = listOf(
        ScreenPalette("black", "Black", hex(0x000000), hex(0xF4F4F4), hex(0x8A8A8A), hex(0x1B1B1B), hex(0x2A2A2A), hex(0x000000), hex(0x000000), hex(0x181818)),
        ScreenPalette("graphite", "Graphite", hex(0x0E0F12), hex(0xECEEF1), hex(0x8D939C), hex(0x23262B), hex(0x30343B), hex(0x1F2226), hex(0x15171A), hex(0x33373E)),
        ScreenPalette("midnight", "Midnight", hex(0x050913), hex(0xE7ECF5), hex(0x7F8BA3), hex(0x121B2D), hex(0x1F2B45), hex(0x0E1729), hex(0x080E1B), hex(0x1F2C47)),
        ScreenPalette("white", "White", hex(0xFFFFFF), hex(0x111214), hex(0x6B7078), hex(0xE6E8EB), hex(0xD6D9DD), hex(0xFFFFFF), hex(0xE4E6E9), hex(0x9BA0A7)),
        ScreenPalette("silver", "Silver", hex(0xF7F8F9), hex(0x111214), hex(0x6B7078), hex(0xE2E4E7), hex(0xD6D9DD), hex(0xFFFFFF), hex(0xE1E3E6), hex(0x9BA0A7)),
        ScreenPalette("paper", "Paper", hex(0xF4F1EA), hex(0x1A1814), hex(0x77706A), hex(0xE6E1D6), hex(0xD9D3C6), hex(0xFBF9F4), hex(0xE9E4D9), hex(0xA39D90)),
    )
    fun byKey(k: String) = all.firstOrNull { it.key == k }
}

/** Text Size setting: scale of everything inside the screen window. */
object Zoom {
    val levels = listOf(100, 110, 120, 130, 140)
    const val DEFAULT = 120

    /** Menu rows that fit at [zoom] (fraction), and the row height (u) that fills the screen exactly. */
    fun rows(zoom: Float): Int = ((contentUnits(zoom)) / Geo.ROW_H).toInt().coerceAtLeast(4)
    fun rowHeight(zoom: Float): Float = contentUnits(zoom) / rows(zoom)
    private fun contentUnits(zoom: Float) = Geo.WIN_H / zoom - Geo.STATUS_H - 1f
}

object Skins {
    val Amoled = Skin(
        "amoled", "AMOLED Black",
        hex(0x000000), hex(0x000000), hex(0x000000),
        hex(0xF4F4F4), hex(0x8A8A8A), hex(0x1B1B1B), hex(0x2A2A2A),
        hex(0x000000), hex(0x000000), hex(0x181818),   // status bar pure black; frame just visible
        hex(0x0E0E0E), hex(0x090909), 0.55f, hex(0x262626),
        hex(0x9C9C9C),
        hex(0x000000), hex(0x000000), hex(0x2A2A2A),
    )
    val Graphite = Skin(
        "graphite", "Graphite",
        hex(0x24272C), hex(0x1A1C20), hex(0x0E0F12),
        hex(0xECEEF1), hex(0x8D939C), hex(0x23262B), hex(0x30343B),
        hex(0x1F2226), hex(0x15171A), hex(0x33373E),
        hex(0x30343A), hex(0x282B31), 0.5f, hex(0x3D4148),
        hex(0xB8BDC5),
        hex(0x25282D), hex(0x1C1E22), hex(0x3D4148),
    )
    val Silver = Skin(
        "silver", "Silver",
        hex(0xECEEF0), hex(0xCFD2D6), hex(0xF7F8F9),
        hex(0x111214), hex(0x6B7078), hex(0xE2E4E7), hex(0xD6D9DD),
        hex(0xFFFFFF), hex(0xE1E3E6), hex(0x9BA0A7),
        hex(0xFFFFFF), hex(0xF1F2F4), 0.55f, hex(0xC6CAD0),
        hex(0x959BA3),
        hex(0xE4E6E9), hex(0xCFD2D6), hex(0xBFC3C9),
    )
    val Midnight = Skin(
        "midnight", "Midnight",
        hex(0x101A2E), hex(0x0A1120), hex(0x050913),
        hex(0xE7ECF5), hex(0x7F8BA3), hex(0x121B2D), hex(0x1F2B45),
        hex(0x0E1729), hex(0x080E1B), hex(0x1F2C47),
        hex(0x18243D), hex(0x131E34), 0.5f, hex(0x26355A),
        hex(0x9FB0CF),
        hex(0x111C31), hex(0x0B1324), hex(0x26355A),
    )
    val all = listOf(Amoled, Graphite, Silver, Midnight)
    fun byKey(k: String) = all.firstOrNull { it.key == k } ?: Amoled
}

@Immutable
data class Accent(val key: String, val name: String, val color: Color, val ink: Color) {
    val hi: Color = lerp(color, Color.White, 0.32f)
    val bar: Brush = Brush.verticalGradient(listOf(hi, color))
}

object Accents {
    /** Drift's accents (the mockup's swatches): five pastels with dark text on them, then three deep ones. */
    val solid = listOf(
        Accent("amber", "amber", hex(0xFFB547), hex(0x1B1204)),
        Accent("sky", "sky", hex(0x7CC4FF), hex(0x06131F)),
        Accent("coral", "coral", hex(0xFF7A8A), hex(0x22070B)),
        Accent("mint", "mint", hex(0x7FE0B5), hex(0x04170F)),
        Accent("lilac", "lilac", hex(0xC9A6FF), hex(0x140A24)),
        Accent("blush", "blush", hex(0xFD5C63), Color.White),
        Accent("violet", "violet", hex(0x7A3DF0), Color.White),
        Accent("red", "red", hex(0xE5252B), Color.White),
    )
    val pastels = solid.take(5)

    /** Not a colour of its own: with this set, every accented thing picks its own pastel. */
    const val MULTI = "multi"
    private val multi = Accent(MULTI, "multi", pastels[0].color, pastels[0].ink)

    val all = solid + multi
    fun byKey(k: String) = all.firstOrNull { it.key == k } ?: all[0]
}

/**
 * The accent to paint with here. One colour for everything, except in "multi", where each thing
 * that asks keeps a pastel of its own for as long as it is on screen.
 */
@Composable
fun accent(): Accent {
    val a = LocalAccent.current
    return if (a.key == Accents.MULTI) remember { Accents.pastels.random() } else a
}

/** Drift's screen colours (the mockup's `.screen` variables): pitch black, one text white, one grey. */
object D {
    val bg = Color.Black
    val txt = hex(0xEEF0F5)
    val mute = hex(0x8C8C8C)
    val soft = hex(0xC3C9D6)        // text over a darkened picture
    val ink2 = hex(0x141414)
    val ink3 = hex(0x232323)
    val off = hex(0x4A4A4A)         // headings not selected
}

val LocalSkin = staticCompositionLocalOf { Skins.Amoled }
val LocalAccent = staticCompositionLocalOf { Accents.all[0] }

private fun inter(w: Int) = Font(
    R.font.inter,
    weight = FontWeight(w),
    variationSettings = FontVariation.Settings(FontVariation.weight(w)),
)

/** Inter (variable, SIL OFL): all text, from 400 for rows to 900 for the giant page titles. */
val Inter = FontFamily(inter(300), inter(400), inter(500), inter(600), inter(700), inter(800), inter(900))
val OpenSans = Inter

/** Questrial (SIL OFL): the lowercase display words (home menu, page titles, letter headings). One weight. */
val Questrial = FontFamily(Font(R.font.questrial, FontWeight.Normal))

/** Older views (Now Playing, EQ, Cover View until their touch versions land) use the same face. */
val Figtree = Inter

// ------------------------------------------------------------------------------------ touch palette

/**
 * Screen colours of the touch interface, one set per theme. Same values as the mockup
 * (docs/mockup/drift.html, `.screen[data-skin=…]`).
 */
@Immutable
data class Palette(
    val bg: Color, val fg: Color, val dim: Color, val dim2: Color,
    val line: Color, val fill: Color, val fill2: Color, val bar: Color,
)

object Palettes {
    private fun p(bg: Long, fg: Long, dim: Long, dim2: Long, line: Long, fill: Long, fill2: Long, bar: Color) =
        Palette(hex(bg), hex(fg), hex(dim), hex(dim2), hex(line), hex(fill), hex(fill2), bar)

    private val amoled = p(0x000000, 0xF5F5F7, 0x8E8E93, 0x636366, 0x1C1C1E, 0x1C1C1E, 0x2C2C2E, Color(0xF5000000))
    private val graphite = p(0x101114, 0xECEEF1, 0x8D939C, 0x5D636C, 0x22252A, 0x1D2024, 0x2B2F35, Color(0xF5101114))
    private val silver = p(0xF2F2F7, 0x111214, 0x6B7078, 0x9AA0A8, 0xD8DADF, 0xFFFFFF, 0xE5E5EA, Color(0xF5F2F2F7))
    private val midnight = p(0x050913, 0xE7ECF5, 0x7F8BA3, 0x56617A, 0x141D30, 0x0E1628, 0x1A2540, Color(0xF5050913))

    fun byKey(k: String): Palette = when (k) { "graphite" -> graphite; "silver" -> silver; "midnight" -> midnight; else -> amoled }
}

val LocalPal = staticCompositionLocalOf { Palettes.byKey("amoled") }

// ------------------------------------------------------------------------------------ Drift tones

/** Drift's two themes (the mockup's `.screen` and `.screen[data-t="light"]`). */
@Immutable
data class Tone(
    val key: String, val name: String,
    val bg: Color, val fg: Color, val dim: Color, val dim2: Color,
    val fill: Color, val bar: Color, val scrim: Color,
) {
    val dark: Boolean get() = key == "dark"
}

object Tones {
    val Dark = Tone("dark", "dark", Color.Black, Color.White, hex(0x9A9A9A), hex(0x4D4D4D), hex(0x202020), hex(0x1F1F1F), Color(0xE0000000))
    val Light = Tone("light", "light", Color.White, Color.Black, hex(0x6B6B6B), hex(0xC4C4C4), hex(0xE6E6E6), hex(0xDEDEDE), Color(0xEBFFFFFF))
    fun byKey(k: String) = if (k == "light") Light else Dark
}

val LocalTone = staticCompositionLocalOf { Tones.Dark }
