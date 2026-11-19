package app.drift.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import app.drift.AppState

/*
 * The context menu and the name prompt: full-screen, pitch black, Drift's own words — no panels,
 * no separators, nothing borrowed from Android's own sheets.
 */

/** The long-press menu: the song at the top, what can be done with it underneath. */
@Composable
fun SheetView(app: AppState) {
    val s = app.sheet ?: return
    val acc = accent()
    val uPx = with(androidx.compose.ui.platform.LocalDensity.current) { 1.u.toPx() }
    val show = remember { Animatable(0f) }
    LaunchedEffect(s) { show.snapTo(0f); show.animateTo(1f, tween(Motion.SHEET, easing = Glide)) }
    Box(
        Modifier.fillMaxSize()
            .graphicsLayer { alpha = show.value }
            .background(Color.Black.copy(alpha = 0.975f))
            .clickable(interactionSource = null, indication = null) { app.sheet = null },
        contentAlignment = Alignment.BottomStart,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(start = 22.u, end = 22.u, bottom = 26.u)
                .graphicsLayer { translationY = (1f - show.value) * 34f * uPx },
        ) {
            BasicText(s.title.lowercase(), style = dq(26f, D.txt, track = -0.4f, lh = 1.1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!s.sub.isNullOrEmpty()) {
                BasicText(s.sub, Modifier.padding(top = 2.u), style = dq(13f, D.mute, lh = 1.3f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(16.u))
            for (r in s.rows) {
                Column(
                    Modifier.fillMaxWidth().tap { app.sheet = null; r.action() }.padding(vertical = 9.u),
                ) {
                    BasicText(
                        r.label, style = dq(24f, if (r.accent) acc.color else D.txt, track = -0.3f, lh = 1.1f),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (!r.sub.isNullOrEmpty()) {
                        BasicText(r.sub, style = dq(12.5f, D.mute, lh = 1.3f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** Typing a playlist's name. */
@Composable
fun AskView(app: AppState) {
    val a = app.ask ?: return
    val acc = accent()
    var text by remember(a) { mutableStateOf(a.initial) }
    val focus = remember { FocusRequester() }
    val show = remember { Animatable(0f) }
    LaunchedEffect(a) { show.animateTo(1f, tween(Motion.SHEET, easing = Glide)); runCatching { focus.requestFocus() } }
    fun done() { app.ask = null; a.done(text) }
    Box(
        Modifier.fillMaxSize()
            .graphicsLayer { alpha = show.value }
            .background(Color.Black.copy(alpha = 0.96f))
            .clickable(interactionSource = null, indication = null) { app.ask = null },
        contentAlignment = Alignment.TopStart,
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 22.u, end = 22.u, top = 120.u)) {
            Kick(a.title)
            BasicTextField(
                text, { text = it },
                Modifier.fillMaxWidth().padding(top = 10.u).clip(RoundedCornerShape(10.u))
                    .background(D.ink2).padding(horizontal = 12.u, vertical = 10.u).focusRequester(focus),
                textStyle = dq(24f, D.txt, track = -0.3f),
                singleLine = true,
                cursorBrush = SolidColor(acc.color),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { done() }),
                decorationBox = { inner ->
                    Box {
                        if (text.isEmpty()) BasicText("name it", style = dq(24f, D.off, track = -0.3f))
                        inner()
                    }
                },
            )
            BasicText(
                "save", Modifier.padding(top = 18.u).tap { done() },
                style = dq(24f, acc.color, track = -0.3f),
            )
            BasicText(
                "cancel", Modifier.padding(top = 10.u).tap { app.ask = null },
                style = dq(24f, D.mute, track = -0.3f),
            )
        }
    }
}
