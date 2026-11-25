package app.drift.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import app.drift.AppState
import app.drift.hold.Hold
import app.drift.nav.RideScreen
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * Ride volume: the one level the bike is loud enough for, set once and kept.
 *
 * It is a knob rather than a slider because that is what the Walkman's own volume panel is, and
 * because this is a number you set deliberately and then leave alone for months — a dial earns its
 * place where a slider would be quicker and more forgettable. The ticks, the pointer straight up at
 * half, the ends labelled underneath and the minus and plus beneath that are Sony's panel; the
 * black, the type and the accent are Drift's.
 */

/** How far round the dial goes, in degrees either side of straight up. */
private const val SWEEP = 150f

/** The dial itself, in design units, and how many ticks go round it. */
private const val KNOB = 190f
private const val TICKS = 61

@Composable
fun RidePage(app: AppState, sc: RideScreen) {
    val acc = accent()
    val value = app.prefs.rideVolume

    fun setTo(v: Int) {
        val n = v.coerceIn(0, 100)
        if (n == app.prefs.rideVolume) return
        app.prefs.rideVolume = n
        // Riding right now: the knob is the volume itself, not a setting about it.
        if (app.rideOn) app.applyRide()
    }

    Box(Modifier.fillMaxSize().rubber()) {
        Mega("ride volume")
        Column(
            Modifier.fillMaxSize().padding(top = 104.u, start = 16.u, end = 16.u),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            BasicText(
                value.toString(),
                style = dq(56f, D.txt, track = -1.5f, lh = 1f).copy(fontFeatureSettings = "tnum"),
                maxLines = 1,
            )
            Spacer(Modifier.height(6.u))
            Knob(value, acc.color) { setTo(it) }
            // The ends of the sweep, where Sony puts them: under the dial, left and right.
            Row(
                Modifier.width(KNOB.u).padding(horizontal = 14.u),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                BasicText("0", style = mt(11f, D.off, 600), maxLines = 1)
                BasicText("100", style = mt(11f, D.off, 600), maxLines = 1)
            }
            Spacer(Modifier.height(10.u))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.u),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Step("−", acc.color) { setTo(value - 1) }
                BasicText(
                    "RIDE VOLUME",
                    Modifier.weight(1f),
                    style = mt(11f, D.mute, 700, track = 2f, align = TextAlign.Center),
                    maxLines = 1,
                )
                Step("+", acc.color) { setTo(value + 1) }
            }
            Spacer(Modifier.height(16.u))
            BasicText(
                if (app.rideOn) "riding now — the bike on Now Playing is lit"
                else "the bike on Now Playing switches to this, and back again when you turn it off",
                style = dq(12.5f, D.mute, lh = 1.35f, align = TextAlign.Center),
                maxLines = 3,
            )
        }
    }
}

/** The minus and plus either side of the label, for the one step a finger cannot find. */
@Composable
private fun Step(mark: String, color: Color, onTap: () -> Unit) {
    Box(Modifier.size(44.u).tap(onTap), contentAlignment = Alignment.Center) {
        BasicText(mark, style = dq(26f, color, lh = 1f), maxLines = 1)
    }
}

/**
 * The dial. A finger anywhere on it takes hold and the value follows how far round the finger
 * travels, so it turns the way a knob turns rather than jumping to wherever it landed. Near the
 * middle an angle means nothing, so touches there are ignored until the finger moves out.
 */
@Composable
private fun Knob(value: Int, color: Color, onChange: (Int) -> Unit) {
    val uPx = with(LocalDensity.current) { 1.u.toPx() }
    // The value at full precision while a finger is on it: a degree of travel is worth a third of a
    // point, and rounding every frame would throw most of the small movements away.
    var fine by remember { mutableFloatStateOf(value.toFloat()) }

    Canvas(
        Modifier.size(KNOB.u).pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (Hold.refuse()) return@awaitEachGesture
                down.consume()
                val mid = Offset(size.width / 2f, size.height / 2f)

                /** Degrees from straight up, clockwise; null too near the middle to mean anything. */
                fun angleAt(p: Offset): Float? {
                    val dx = p.x - mid.x
                    val dy = p.y - mid.y
                    if (hypot(dx, dy) < 24f * uPx) return null
                    return Math.toDegrees(atan2(dx.toDouble(), -dy.toDouble())).toFloat()
                }

                fine = value.toFloat()
                var last = angleAt(down.position)
                while (true) {
                    val ev = awaitPointerEvent()
                    val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                    if (!c.pressed) break
                    c.consume()
                    val a = angleAt(c.position)
                    if (a == null) { last = null; continue }
                    val from = last
                    last = a
                    if (from == null) continue
                    // Travel, not position: the dial's ends meet at the bottom, and without this a
                    // finger crossing that gap would fling the value from one end to the other.
                    var d = a - from
                    if (d > 180f) d -= 360f
                    if (d < -180f) d += 360f
                    if (abs(d) > 90f) continue
                    fine = (fine + d / (SWEEP * 2f) * 100f).coerceIn(0f, 100f)
                    onChange(fine.roundToInt())
                }
            }
        }
    ) {
        val mid = Offset(size.width / 2f, size.height / 2f)
        val r = size.minDimension / 2f
        val face = r - 20f * uPx

        // The face: barely lighter than the black it sits on, with a rim to catch the eye.
        drawCircle(D.ink2, face, mid)
        drawCircle(D.ink3, face, mid, style = Stroke(1.5f * uPx))

        // The ticks, lit as far round as the value has turned.
        for (i in 0 until TICKS) {
            val frac = i / (TICKS - 1f)
            val lit = frac <= value / 100f + 0.0001f
            val a = Math.toRadians((-SWEEP + frac * SWEEP * 2f).toDouble())
            val dir = Offset(sin(a).toFloat(), -cos(a).toFloat())
            val inner = face + 4f * uPx
            val outer = inner + (if (lit) 12f else 8f) * uPx
            drawLine(
                if (lit) color else D.off,
                mid + dir * inner, mid + dir * outer,
                strokeWidth = (if (lit) 1.9f else 1.4f) * uPx, cap = StrokeCap.Butt,
            )
        }

        // The pointer, from near the middle of the face out to its edge.
        val pa = Math.toRadians((-SWEEP + value / 100f * SWEEP * 2f).toDouble())
        val pdir = Offset(sin(pa).toFloat(), -cos(pa).toFloat())
        drawLine(
            color, mid + pdir * (face * 0.14f), mid + pdir * (face - 6f * uPx),
            strokeWidth = 2.4f * uPx, cap = StrokeCap.Round,
        )
        drawCircle(color, 3f * uPx, mid)
    }
}
