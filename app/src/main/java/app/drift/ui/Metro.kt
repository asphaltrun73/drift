package app.drift.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.TextUnitType
import androidx.compose.ui.unit.em

/*
 * Drift's building blocks: type, icons and the turnstile. Sizes are the mockup's
 * (docs/mockup/drift.html) in design units; letter-spacing is given in units too, like the CSS.
 */

/** The mockup's main curve: fast start, long gentle landing. */
val Swing = CubicBezierEasing(0.1f, 0.9f, 0.2f, 1f)
/** Turnstile out: slow start, then away. */
val SwingOut = CubicBezierEasing(0.6f, 0f, 0.9f, 0.4f)

/**
 * Open Sans at [size] u. [track] is letter-spacing in u (CSS px), [lh] the line height as a
 * multiple of the size (null: the font's own).
 */
@Composable
fun mt(size: Float, color: Color, weight: Int = 400, track: Float = 0f, lh: Float? = null, align: TextAlign = TextAlign.Unspecified): TextStyle {
    val k = LocalK.current
    val fs = LocalDensity.current.fontScale
    return TextStyle(
        color = color, fontFamily = OpenSans, fontWeight = FontWeight(weight),
        fontSize = TextUnit(size * k / fs, TextUnitType.Sp),
        letterSpacing = (track / size).em,
        lineHeight = if (lh != null) TextUnit(size * lh * k / fs, TextUnitType.Sp) else TextUnit.Unspecified,
        lineHeightStyle = if (lh != null) LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None) else null,
        textAlign = align,
    )
}

/** Questrial at [size] u (the display face; lowercase words). [track] in u, [lh] as a multiple. */
@Composable
fun dq(size: Float, color: Color, track: Float = 0f, lh: Float? = null, align: TextAlign = TextAlign.Unspecified): TextStyle =
    mt(size, color, 400, track, lh, align).copy(fontFamily = Questrial, fontWeight = FontWeight.Normal)

// ------------------------------------------------------------------------------------ icons

/** One path of an icon: SVG path data, filled or stroked at [stroke] (viewBox units). */
class IconPart(d: String, val stroke: Float = 0f) {
    val path: Path = PathParser().parsePathString(d).toPath()
}

/** An icon drawn from the mockup's SVG paths, scaled from its viewBox [vw]×[vh]. */
class Glyphs(val vw: Float, val vh: Float, vararg val parts: IconPart) {
    /**
     * What the glyph actually covers, in viewBox units with the stroke included. Icons are centred
     * on this rather than on the viewBox, so a glyph whose art sits off-centre in its box (the
     * skips, shuffle, repeat) still lands in the middle of the circle it is drawn in.
     */
    val box: androidx.compose.ui.geometry.Rect by lazy {
        var r: androidx.compose.ui.geometry.Rect? = null
        for (p in parts) {
            val b = p.path.getBounds().inflate(p.stroke / 2f)
            r = r?.let {
                androidx.compose.ui.geometry.Rect(
                    minOf(it.left, b.left), minOf(it.top, b.top), maxOf(it.right, b.right), maxOf(it.bottom, b.bottom),
                )
            } ?: b
        }
        r ?: androidx.compose.ui.geometry.Rect(0f, 0f, vw, vh)
    }
}

object Ico {
    val Play = Glyphs(22f, 24f, IconPart("M4 2l16 10L4 22z"))
    val Pause = Glyphs(22f, 24f, IconPart("M4 2h5v20H4zM13 2h5v20h-5z"))
    val Prev = Glyphs(22f, 16f, IconPart("M10 1L2 8l8 7zM20 1l-8 7 8 7z"))
    val Next = Glyphs(22f, 16f, IconPart("M2 1l8 7-8 7zM12 1l8 7-8 7z"))
    val Note = Glyphs(14f, 16f, IconPart("M5 12.5V2l8-1.5v10", 1.8f), IconPart("M0.8 12.8a2.4 2.4 0 1 0 4.8 0a2.4 2.4 0 1 0 -4.8 0z"), IconPart("M8.6 11a2.4 2.4 0 1 0 4.8 0a2.4 2.4 0 1 0 -4.8 0z"))
    val Shuffle = Glyphs(18f, 14f, IconPart("M1 3h3.5l7 8H16M1 11h3.5l2-2.3M11.5 3H16M13.5 1l2.5 2-2.5 2M13.5 9l2.5 2-2.5 2", 1.6f))
    val Repeat = Glyphs(18f, 14f, IconPart("M3 6V4h11M12 1.5L14.5 4 12 6.5M15 8v2H4M6 7.5L3.5 10 6 12.5", 1.6f))
    val Heart = Glyphs(18f, 16f, IconPart("M9 14.5S1.5 10 1.5 5.2A3.7 3.7 0 0 1 9 3.4a3.7 3.7 0 0 1 7.5 1.8C16.5 10 9 14.5 9 14.5z", 1.6f))
    val HeartFull = Glyphs(18f, 16f, IconPart("M9 14.5S1.5 10 1.5 5.2A3.7 3.7 0 0 1 9 3.4a3.7 3.7 0 0 1 7.5 1.8C16.5 10 9 14.5 9 14.5z"), IconPart("M9 14.5S1.5 10 1.5 5.2A3.7 3.7 0 0 1 9 3.4a3.7 3.7 0 0 1 7.5 1.8C16.5 10 9 14.5 9 14.5z", 1.6f))
    val Search = Glyphs(15f, 15f, IconPart("M1.4 6a4.6 4.6 0 1 0 9.2 0a4.6 4.6 0 1 0 -9.2 0z", 1.8f), IconPart("M9.5 9.5L14 14", 1.8f))
    val List = Glyphs(18f, 14f, IconPart("M1 2h11M1 7h11M1 12h7M14 9v4.5M14 9l3 1.5", 1.6f))
    val Eq = Glyphs(18f, 14f, IconPart("M3 1v12M9 1v12M15 1v12", 1.4f), IconPart("M1 9h4M7 4h4M13 7h4", 2.6f))
    /** The handle you drag a queue row by. */
    val Grip = Glyphs(18f, 12f, IconPart("M1 2h16M1 6h16M1 10h16", 1.6f))
    /**
     * A sportbike from the side: two wheels, the tail up at the back, the nose down over the forks.
     * Drawn in the same thin stroke as the shuffle and repeat marks it sits beside.
     */
    val Bike = Glyphs(20f, 13f,
        IconPart("M0.9 9.3a2.7 2.7 0 1 0 5.4 0a2.7 2.7 0 1 0 -5.4 0z", 1.5f),
        IconPart("M13.7 9.3a2.7 2.7 0 1 0 5.4 0a2.7 2.7 0 1 0 -5.4 0z", 1.5f),
        IconPart("M3.6 9.3L6.4 5.2L11 4.4L13.8 5.8L16.4 9.3", 1.8f),
        IconPart("M6.4 5.2L4.3 3.6M13.8 5.8L16.2 3.5", 1.8f),
    )
    val Album = Glyphs(16f, 16f, IconPart("M1.5 1.5h13v13h-13z", 1.6f), IconPart("M5.5 8a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0 -5 0z", 1.6f))
}

/** Draws [g] at its viewBox size × [scale] u, in [color], centred on the ink rather than the box. */
@Composable
fun Icon(g: Glyphs, color: Color, scale: Float = 1f, modifier: Modifier = Modifier, centreInk: Boolean = true) {
    Canvas(modifier.size((g.vw * scale).u, (g.vh * scale).u)) {
        val s = size.width / g.vw
        val dx = if (centreInk) g.vw / 2f - g.box.center.x else 0f
        val dy = if (centreInk) g.vh / 2f - g.box.center.y else 0f
        scale(s, s, pivot = androidx.compose.ui.geometry.Offset.Zero) {
            translate(dx, dy) {
            for (p in g.parts) {
                if (p.stroke > 0f) drawPath(p.path, color, style = Stroke(p.stroke, cap = StrokeCap.Butt, join = StrokeJoin.Miter))
                else drawPath(p.path, color, style = Fill)
            }
            }
        }
    }
}

// ------------------------------------------------------------------------------------ turnstile

/** What a page is doing in a turnstile transition. */
enum class TurnRole { Still, Out, In }

/** One page's part in the transition, read only while drawing (no recomposition per frame). */
@Stable
class PageTurn {
    var role by mutableStateOf(TurnRole.Still)
}

/** The running transition: one clock for the whole screen (only one transition runs at a time). */
object Turn {
    /** Milliseconds since the current phase started. */
    val clock = mutableFloatStateOf(0f)
    /** Forward (push) or back (pop): the hinge swings the other way going back. */
    var forward = true

    const val OUT_MS = 170f
    const val OUT_STEP = 10f
    const val IN_MS = 340f
    const val IN_STEP = 24f
    /** Rows after this many start together. */
    const val MAX_I = 13
    const val OUT_TOTAL = OUT_MS + OUT_STEP * MAX_I
    const val IN_TOTAL = IN_MS + IN_STEP * MAX_I
    /** Spacing of the stagger steps down the screen, in u. */
    const val STEP_U = 42f
}

val LocalPageTurn = staticCompositionLocalOf { PageTurn() }

/**
 * Swings this element in or out on a hinge 30 u left of it, one after another down the screen:
 * the delay comes from where the element sits, so lists, headings and tiles all take part.
 */
fun Modifier.turn(): Modifier = this   // Drift moves whole pages (card stack), not rows; see Pages.

@Suppress("unused")
private fun Modifier.turnstile(): Modifier = composed {
    val pt = LocalPageTurn.current
    val uPx = with(LocalDensity.current) { 1.u.toPx() }
    val y = remember { FloatArray(1) }
    this
        .onPlaced { y[0] = it.positionInRoot().y }
        .graphicsLayer {
            val role = pt.role
            if (role == TurnRole.Still) return@graphicsLayer
            val t = Turn.clock.floatValue
            val i = (y[0] / (Turn.STEP_U * uPx)).toInt().coerceIn(0, Turn.MAX_I)
            val sign = if (Turn.forward) 1f else -1f
            val e: Float
            val deg: Float
            if (role == TurnRole.Out) {
                e = SwingOut.transform(((t - i * Turn.OUT_STEP) / Turn.OUT_MS).coerceIn(0f, 1f))
                deg = -sign * 75f * e
                alpha = 1f - e
            } else {
                e = Swing.transform(((t - i * Turn.IN_STEP) / Turn.IN_MS).coerceIn(0f, 1f))
                deg = sign * 75f * (1f - e)
                alpha = e
            }
            rotationY = deg
            transformOrigin = TransformOrigin(if (size.width > 0f) -30f * uPx / size.width else 0f, 0.5f)
            cameraDistance = 700f * uPx / 72f
        }
}

/** Press feedback: the element sinks slightly while touched (and springs back on release). */
fun Modifier.pressTilt(): Modifier = composed {
    var pressed by remember { mutableStateOf(false) }
    val s by androidx.compose.animation.core.animateFloatAsState(if (pressed) 0.97f else 1f, androidx.compose.animation.core.tween(if (pressed) 90 else 160), label = "press")
    this
        .graphicsLayer { scaleX = s; scaleY = s }
        .pointerInput(Unit) {
            val slop = viewConfiguration.touchSlop
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                pressed = true
                var moved = androidx.compose.ui.geometry.Offset.Zero
                while (true) {
                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                    val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                    if (!c.pressed || c.isConsumed) break
                    moved += c.position - c.previousPosition
                    if (moved.getDistance() > slop) break
                }
                pressed = false
            }
        }
}
