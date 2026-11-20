package app.drift.ui

import android.content.Context
import androidx.compose.animation.core.Animatable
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import app.drift.hold.Hold

/*
 * The HOLD screen: pitch black, a line about music and the padlock in the accent, and nothing on it
 * that can be touched. It fades in when the switch goes on and fades out when it comes off — the
 * one thing a screen can do that costs nothing at all.
 */


@Composable
fun HoldLock(modifier: Modifier = Modifier) {
    val acc = accent()
    val ctx = LocalContext.current
    val locked = Hold.locked
    val shown = remember { Animatable(if (locked) 1f else 0f) }
    LaunchedEffect(locked) { shown.animateTo(if (locked) 1f else 0f, tween(if (locked) 240 else 320, easing = Glide)) }
    if (!locked && shown.value <= 0.001f) return

    // A new line each time the switch goes on.
    val quote = remember(Hold.locks) { Quotes.pick(ctx) }
    // A refused press nudges the padlock rather than the whole screen.
    val pulse = remember { Animatable(1f) }
    LaunchedEffect(Hold.nudge) { if (Hold.nudge > 0) { pulse.snapTo(1.14f); pulse.animateTo(1f, tween(240, easing = Glide)) } }

    Box(
        modifier.fillMaxSize()
            .graphicsLayer { alpha = shown.value }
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
