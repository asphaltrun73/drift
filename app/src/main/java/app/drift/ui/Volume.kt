package app.drift.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import kotlin.math.abs
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import app.drift.AppState
import app.drift.hold.Hold

/*
 * The volume, Drift's way: a single line standing at the right edge with the level above it, both
 * always in the accent. It replaces Android's own panel — every change goes through AppState, which
 * sets the level with no system UI — and it fades away a moment after the last change.
 */

private const val VOL_TOP = 66f
private const val VOL_H = 266f
private const val VOL_RIGHT = 30f
private const val VOL_W = 2f
/** The band your finger can slide: wider than the line, and centred on it. */
private const val VOL_TOUCH_W = 40f

@Composable
fun VolumeBar(app: AppState, modifier: Modifier = Modifier) {
    val acc = accent()
    val shown = app.volumeShown
    val p by animateFloatAsState(if (shown) 1f else 0f, tween(if (shown) 140 else 420), label = "vol")
    val level = app.volume
    val max = app.volumeMax
    val frac = (level.toFloat() / max).coerceIn(0f, 1f)
    val fill by animateFloatAsState(frac, tween(140), label = "fill")

    // Nothing is drawn while the level is still: the line and its number fade in together when the
    // volume moves — by the keys or by a finger on the line — and fade out again after a moment.
    if (p <= 0f) return
    Box(modifier.fillMaxHeight().width((VOL_RIGHT * 2f + VOL_W).u).graphicsLayer { alpha = p }) {
        BasicText(
            level.toString(),
            Modifier.align(Alignment.TopEnd).offset(x = (-VOL_RIGHT + VOL_W / 2f + 14f).u, y = (VOL_TOP - 32f).u)
                .width(28.u),
            style = dq(20f, acc.color, lh = 1f, align = TextAlign.Center), maxLines = 1,
        )
        Canvas(
            Modifier.align(Alignment.TopEnd).offset(x = (-VOL_RIGHT).u, y = VOL_TOP.u).width(VOL_W.u).height(VOL_H.u)
        ) {
            val r = CornerRadius(size.width / 2f)
            drawRoundRect(acc.color.copy(alpha = 0.18f), Offset.Zero, size, r)
            val h = size.height * fill
            drawRoundRect(acc.color, Offset(0f, size.height - h), Size(size.width, h), r)
        }
    }
}

/**
 * Slide the line itself to set the level. The strip covers only the line's own band at the right
 * edge, and it takes the gesture only once the finger has really moved up or down, so a tap there
 * still reaches the page and a flat list scroll elsewhere is untouched.
 */
@Composable
fun VolumeTouch(app: AppState, modifier: Modifier = Modifier) {
    val uPx = with(androidx.compose.ui.platform.LocalDensity.current) { 1.u.toPx() }
    Box(
        modifier.offset(x = (-(VOL_RIGHT - VOL_TOUCH_W / 2f + VOL_W / 2f)).u, y = ((VOL_TOP + VOL_H / 2f) - 320f).u)
            .width(VOL_TOUCH_W.u).height(VOL_H.u)
            .pointerInput(uPx) {
                val slop = 6f * uPx
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (Hold.refuse()) return@awaitEachGesture
                    var dy = 0f
                    var taken = false
                    fun set(y: Float) = app.setVolume(1f - (y / size.height).coerceIn(0f, 1f))
                    while (true) {
                        val ev = awaitPointerEvent()
                        val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) break
                        dy += c.position.y - c.previousPosition.y
                        if (!taken && abs(dy) > slop) { taken = true; app.showVolume(keep = true) }
                        if (taken) { c.consume(); set(c.position.y) }
                    }
                    if (taken) app.showVolume()
                }
            }
    )
}
