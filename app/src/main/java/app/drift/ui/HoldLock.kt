package app.drift.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import app.drift.hold.Hold

/** iPod-style HOLD indicator: a padlock in the middle of the screen while HOLD is on; pulses on refused presses. */
@Composable
fun HoldLock(modifier: Modifier = Modifier) {
    val pulse = remember { Animatable(1f) }
    LaunchedEffect(Hold.nudge) {
        if (Hold.nudge > 0) { pulse.snapTo(1.12f); pulse.animateTo(1f, tween(220)) }
    }
    AnimatedVisibility(Hold.locked, modifier, enter = fadeIn(tween(120)) + scaleIn(tween(160), initialScale = 0.85f), exit = fadeOut(tween(160))) {
        Column(
            Modifier
                .graphicsLayer { scaleX = pulse.value; scaleY = pulse.value }
                .clip(RoundedCornerShape(12.u))
                .background(Color(0xE0101010))
                .padding(horizontal = 22.u, vertical = 14.u),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.u),
        ) {
            Canvas(Modifier.size(34.u, 42.u)) { drawPadlock(Color.White) }
            BasicText("Hold", style = TextStyle(color = Color.White, fontFamily = Figtree, fontWeight = FontWeight.W800, fontSize = 13.us))
        }
    }
}

/** Padlock, 34 × 42: shackle arc over a rounded body with a keyhole. */
fun DrawScope.drawPadlock(c: Color) {
    val k = size.width / 34f
    val shackle = Stroke(4.2f * k)
    drawArc(c, 180f, 180f, false, Offset(7f * k, 2f * k), Size(20f * k, 22f * k), style = shackle)
    drawLine(c, Offset(7f * k, 13f * k), Offset(7f * k, 20f * k), 4.2f * k)
    drawLine(c, Offset(27f * k, 13f * k), Offset(27f * k, 20f * k), 4.2f * k)
    drawRoundRect(c, Offset(1f * k, 19f * k), Size(32f * k, 23f * k), CornerRadius(4f * k))
    drawCircle(Color(0xFF101010), 3f * k, Offset(17f * k, 28.5f * k))
    drawRect(Color(0xFF101010), Offset(15.6f * k, 29f * k), Size(2.8f * k, 6f * k))
}
