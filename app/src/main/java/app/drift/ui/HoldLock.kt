package app.drift.ui

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import app.drift.hold.Hold

/*
 * The HOLD screen: pitch black, a line about music and the padlock in the accent, and nothing on it
 * that can be touched.
 *
 * Coming and going, it is sucked through the HOLD slider itself. The screen is recorded once and
 * then drawn as a row of narrow columns, each one pulled towards the switch and squeezed flat as it
 * arrives — the columns nearest the switch go first and the far side stretches after them, which is
 * what gives it the genie's funnel. Drawing a recorded layer costs the GPU almost nothing, so the
 * whole thing is one texture drawn a hundred times rather than a screen re-rendered a hundred times.
 */

/** Where the HOLD slider sits on the A306, as a fraction of the screen: low down the right edge. */
private const val SWITCH_X = 1.02f
private const val SWITCH_Y = 0.82f

/** How many columns the screen is cut into on the way through the switch. */
private const val COLUMNS = 48

/** How far behind the near side the far side lags: the stretch that makes it a funnel. */
private const val LAG = 0.75f

private val Suck = CubicBezierEasing(0.55f, 0f, 0.78f, 0.22f)
private val Unfurl = CubicBezierEasing(0.2f, 0.9f, 0.25f, 1f)

@Composable
fun HoldLock(modifier: Modifier = Modifier) {
    val acc = accent()
    val ctx = LocalContext.current
    val locked = Hold.locked
    /** 0 is the screen filled; 1 is everything gone through the switch. */
    val gone = remember { Animatable(if (locked) 0f else 1f) }
    LaunchedEffect(locked) {
        if (locked) gone.animateTo(0f, tween(520, easing = Unfurl))
        else gone.animateTo(1f, tween(620, easing = Suck))
    }
    if (!locked && gone.value >= 0.999f) return

    // A new line each time the switch goes on.
    val quote = remember(Hold.locks) { Quotes.pick(ctx) }
    // A refused press nudges the padlock rather than the whole screen.
    val pulse = remember { Animatable(1f) }
    LaunchedEffect(Hold.nudge) { if (Hold.nudge > 0) { pulse.snapTo(1.14f); pulse.animateTo(1f, tween(240, easing = Glide)) } }

    val layer = rememberGraphicsLayer()
    // The screen is recorded once when the suck begins, not on every frame of it: what is being
    // funnelled never changes while it travels.
    val recorded = remember { BooleanArray(1) }

    Box(
        modifier.fillMaxSize()
            .drawWithContent {
                val t = gone.value
                if (t <= 0.001f) { recorded[0] = false; drawContent(); return@drawWithContent }
                if (!recorded[0]) {
                    layer.record { this@drawWithContent.drawContent() }
                    recorded[0] = true
                }
                val target = Offset(size.width * SWITCH_X, size.height * SWITCH_Y)
                val step = size.width / COLUMNS
                // How far along its journey the content at x is: the side nearest the switch goes
                // first and the far side follows, which is what stretches it into a funnel.
                fun travel(x: Float): Float {
                    val far = ((size.width - x) / size.width).coerceIn(0f, 1f)
                    val a = (t * (1f + LAG) - far * LAG).coerceIn(0f, 1f)
                    return a * a * (3f - 2f * a)
                }
                // Where the content at x ends up.
                fun map(x: Float): Float = x + (target.x - x) * travel(x)

                for (i in 0 until COLUMNS) {
                    val xl = i * step
                    val xr = xl + step
                    val e = travel(xl + step / 2f)
                    if (e >= 0.999f) continue                       // this column is through
                    // Both edges are mapped and the column stretched between them, so neighbours
                    // join exactly instead of stepping past each other.
                    val l = map(xl)
                    val r = map(xr)
                    val sx = ((r - l) / step).coerceAtLeast(0.0001f)
                    val sy = 1f - e
                    withTransform({
                        translate(left = l - sx * xl, top = 0f)
                        scale(scaleX = sx, scaleY = sy, pivot = Offset(0f, target.y))
                        clipRect(xl, 0f, xr, size.height)
                    }) { drawLayer(layer) }
                }
            }
            .background(D.bg)
            // Nothing here is for touching: every event is taken and dropped.
            .pointerInput(Unit) {
                awaitEachGesture {
                    while (true) {
                        val ev = awaitPointerEvent(PointerEventPass.Initial)
                        ev.changes.forEach { it.consume() }
                        if (ev.changes.none { it.pressed }) break
                    }
                }
            }
    ) {
        Column(Modifier.align(Alignment.CenterStart).padding(start = 30.u, end = 46.u, bottom = 40.u)) {
            BasicText(
                quote.first,
                style = dq(22f, acc.color, track = -0.2f, lh = 1.45f),
                maxLines = 8, overflow = TextOverflow.Ellipsis,
            )
            BasicText(
                quote.second,
                Modifier.padding(top = 14.u),
                style = dq(12.5f, acc.color.copy(alpha = 0.6f), track = 0.6f, lh = 1.3f),
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        Canvas(
            Modifier.align(Alignment.BottomEnd).padding(end = 26.u, bottom = 26.u).size(34.u, 42.u)
                .graphicsLayer { scaleX = pulse.value; scaleY = pulse.value }
        ) { drawPadlock(acc.color) }
    }
}

/** The lines on the HOLD screen, read from the file bundled with the app the first time one is needed. */
private object Quotes {
    private var lines: List<Pair<String, String>> = emptyList()

    fun pick(ctx: Context): Pair<String, String> {
        if (lines.isEmpty()) {
            lines = runCatching {
                ctx.assets.open("quotes.txt").bufferedReader().useLines { seq ->
                    seq.map { it.trim() }
                        .filter { it.isNotEmpty() && !it.startsWith("#") && it.contains('|') }
                        .map { it.substringBefore('|').trim() to it.substringAfter('|').trim() }
                        .toList()
                }
            }.getOrDefault(emptyList())
        }
        return lines.randomOrNull() ?: ("Without music, life would be a mistake." to "Friedrich Nietzsche")
    }
}

/** Padlock, 34 × 42: shackle arc over a rounded body with a keyhole cut back to the black. */
fun DrawScope.drawPadlock(c: Color) {
    val k = size.width / 34f
    val shackle = Stroke(4.2f * k)
    drawArc(c, 180f, 180f, false, Offset(7f * k, 2f * k), Size(20f * k, 22f * k), style = shackle)
    drawLine(c, Offset(7f * k, 13f * k), Offset(7f * k, 20f * k), 4.2f * k)
    drawLine(c, Offset(27f * k, 13f * k), Offset(27f * k, 20f * k), 4.2f * k)
    drawRoundRect(c, Offset(1f * k, 19f * k), Size(32f * k, 23f * k), CornerRadius(4f * k))
    drawCircle(D.bg, 3f * k, Offset(17f * k, 28.5f * k))
    drawRect(D.bg, Offset(15.6f * k, 29f * k), Size(2.8f * k, 6f * k))
}
