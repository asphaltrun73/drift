package app.drift.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import app.drift.AppState
import app.drift.Key
import app.drift.duration
import app.drift.hold.Hold
import app.drift.longFormat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/*
 * Now Playing: the artist's name in huge light type running off the edge, over a darkened copy of
 * the cover that drifts slowly; the cover in front with the next two songs beside it; then the
 * song, a thin seek bar, round transport buttons and a row of options. Always light-on-dark.
 */

private val White = Color.White

// ------------------------------------------------------------------------------------ backdrop

/**
 * The drifting cover behind Now Playing, under the status bar too. Drawn by the host behind the
 * pages, so the page itself turns in and out like any other; it fades with the page.
 */
@Composable
fun NpBackdrop(app: AppState) {
    val show by animateFloatAsState(if (app.npOpen) 1f else 0f, tween(if (app.npOpen) 260 else 220), label = "npBackdrop")
    if (show == 0f) return
    val t = app.player.current
    val drift = rememberInfiniteTransition(label = "drift")
    // 28 s each way, like the mockup's Ken Burns: scale 1.05 → 1.18 → 1.1 while sliding a little.
    val p by drift.animateFloat(0f, 1f, infiniteRepeatable(tween(28_000, easing = LinearEasing), RepeatMode.Reverse), label = "p")
    val uPx = with(LocalDensity.current) { 1.u.toPx() }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = show }.background(Color.Black)) {
        if (t != null) {
            AlbumArt(
                app.library.library, t, 370f,
                Modifier
                    .offset((-190).u, (-50).u)
                    .graphicsLayer {
                        val e = FastOutSlowInEasing.transform(if (p < 0.5f) p * 2f else (1f - p) * 2f)
                        val half = p < 0.5f
                        // 0 → 0.5: towards (−26, 14) at 1.18; 0.5 → 1: on to (18, −12) at 1.1.
                        val s = if (half) 1.05f + 0.13f * e else 1.1f + 0.08f * e
                        val tx = if (half) -26f * e else 18f + (-26f - 18f) * e
                        val ty = if (half) 14f * e else -12f + (14f + 12f) * e
                        transformOrigin = TransformOrigin(0f, 0f)
                        scaleX = 2f * s; scaleY = 2f * s
                        translationX = tx * uPx - (2f * s - 2f) * 185f * uPx
                        translationY = ty * uPx - (2f * s - 2f) * 185f * uPx
                    },
            )
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to Color(0xA6000000), 0.26f to Color(0x80000000), 0.48f to Color(0x99000000),
                    0.68f to Color(0xEB000000), 1f to Color.Black,
                )
            )
        )
    }
}

// ------------------------------------------------------------------------------------ page

@Composable
fun NowPlayingPage(app: AppState) {
    val t = app.player.current ?: return
    val acc = LocalAccent.current
    val bright = lerp(acc.color, White, 0.25f)
    val lib = app.library.library
    val playing = app.player.isPlaying

    Box(Modifier.fillMaxSize()) {
        BasicText("NOW PLAYING", Modifier.offset(22.u, 10.u).turn(), style = mt(13f, White, 600, track = 0.91f))
        // Track changes slide the new song in (artist, cover, titles), the way pages turn in.
        key(t.id) {
            val enter = remember { Animatable(0f) }
            LaunchedEffect(Unit) { enter.animateTo(1f, tween(380, easing = Swing)) }
            val slide = Modifier.graphicsLayer {
                val e = enter.value
                translationX = (1f - e) * 40f * density
                alpha = e
            }
            BasicText(
                (t.albumArtist.ifBlank { t.artist }).lowercase(),
                Modifier.offset(18.u, 24.u).wrapContentWidth(unbounded = true, align = Alignment.Start).turn().then(slide),
                style = mt(66f, White, 300, track = -3f, lh = 1.2f), maxLines = 1, softWrap = false,
            )
            CoverSwipe(app, Modifier.offset(22.u, 122.u).turn().then(slide)) {
                AlbumArt(lib, t, 196f, Modifier.shadow(14.u))
            }
            Column(Modifier.offset(0.u, 330.u).padding(horizontal = 22.u).fillMaxWidth().then(slide)) {
                BasicText(t.title, Modifier.turn(), style = mt(27f, White, lh = 1.15f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                val album = lib.albumById[t.albumId]
                val year = (album?.year ?: t.year).takeIf { it > 0 }
                BasicText(
                    t.album + (year?.let { " · $it" } ?: ""), Modifier.turn().padding(top = 2.u).graphicsLayer { alpha = 0.72f },
                    style = mt(15f, White), maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                BasicText(app.longFormat(t), Modifier.turn().padding(top = 7.u), style = mt(10.5f, bright, 600, track = 0.84f), maxLines = 1)
            }
        }
        NextUp(app, Modifier.offset(232.u, 122.u).width(116.u))
        Column(Modifier.offset(0.u, 412.u).padding(horizontal = 22.u).fillMaxWidth()) {
            SeekBar(app, acc.color)
            Row(Modifier.turn().fillMaxWidth().padding(top = 18.u), horizontalArrangement = Arrangement.spacedBy(26.u, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                RoundButton(54f, Ico.Prev, 1f) { app.press(Key.Prev) }
                RoundButton(76f, if (playing) Ico.Pause else Ico.Play, 1f) { app.press(Key.PlayPause) }
                RoundButton(54f, Ico.Next, 1f) { app.press(Key.Next) }
            }
            val loved = app.ratings.get(t) >= 4
            val repeat = app.prefs.repeat
            Row(Modifier.turn().fillMaxWidth().padding(top = 18.u), horizontalArrangement = Arrangement.SpaceBetween) {
                Opt(Ico.Shuffle, "shuffle", app.prefs.shuffle, bright) { app.toggleShuffle() }
                Opt(Ico.Repeat, when (repeat) { "All" -> "repeat all"; "One" -> "repeat one"; else -> "repeat" }, repeat != "Off", bright) { app.cycleRepeat() }
                Opt(if (loved) Ico.HeartFull else Ico.Heart, "love", loved, bright) { app.toggleLoved() }
                Opt(Ico.Eq, "eq", app.eq.enabled, bright) { app.openEq() }
                Opt(Ico.List, "queue", false, bright) { app.openQueue() }
                Opt(Ico.Album, "album", false, bright) { app.goToAlbum() }
            }
        }
    }
}

/** The cover: swipe it left for the next song, right for the previous one. */
@Composable
private fun CoverSwipe(app: AppState, modifier: Modifier, content: @Composable () -> Unit) {
    val uPx = with(LocalDensity.current) { 1.u.toPx() }
    val dx = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    Box(
        modifier
            .graphicsLayer { translationX = dx.value }
            .pointerInput(Unit) {
                val slop = 10f * uPx
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    var x = 0f
                    var y = 0f
                    var locked = false
                    while (true) {
                        val ev = awaitPointerEvent(PointerEventPass.Initial)
                        val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) break
                        if (c.isConsumed && !locked) return@awaitEachGesture
                        x += c.position.x - c.previousPosition.x
                        y += c.position.y - c.previousPosition.y
                        if (!locked) {
                            if (abs(y) > slop && abs(y) > abs(x)) return@awaitEachGesture
                            if (abs(x) > slop) locked = true
                        }
                        if (locked) { c.consume(); scope.launch { dx.snapTo(x * 0.5f) } }
                    }
                    if (!locked) return@awaitEachGesture
                    scope.launch { dx.animateTo(0f, tween(220, easing = Swing)) }
                    if (abs(x) > 50f * uPx) app.press(if (x < 0) Key.Next else Key.Prev)
                }
            }
    ) { content() }
}

@Composable
private fun NextUp(app: AppState, modifier: Modifier) {
    val q = app.player.queue
    val i = app.player.index
    val next = listOfNotNull(q.getOrNull(i + 1), q.getOrNull(i + 2))
    Column(modifier) {
        BasicText("NEXT", Modifier.turn().padding(bottom = 6.u).graphicsLayer { alpha = 0.75f }, style = mt(11f, White, 600, track = 0.77f))
        if (next.isEmpty()) BasicText("end of queue", Modifier.turn().graphicsLayer { alpha = 0.6f }, style = mt(13f, White))
        next.forEachIndexed { k, n ->
            Column(Modifier.turn().fillMaxWidth().padding(bottom = 8.u).graphicsLayer { alpha = 0.85f }.tap { app.player.skipTo(i + 1 + k) }) {
                BasicText(n.title, style = mt(14f, White, lh = 1.25f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                BasicText(n.artist, Modifier.graphicsLayer { alpha = 0.7f }, style = mt(11.5f, White), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Thin bar: tap or drag to seek. Times under it (elapsed, remaining). */
@Composable
private fun SeekBar(app: AppState, accent: Color) {
    val t = app.player.current ?: return
    val playing = app.player.isPlaying
    var seq by remember { mutableIntStateOf(0) }
    val pos by produceState(app.player.position, t.id, playing, seq) {
        while (true) {
            value = app.player.position
            if (!playing) { delay(400); value = app.player.position; break }
            delay(250)
        }
    }
    val dur = app.player.durationMs.takeIf { it > 0 } ?: t.durationMs
    var dragFrac by remember { mutableStateOf<Float?>(null) }
    val frac = dragFrac ?: if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f
    val shown = dragFrac?.let { (it * dur).toLong() } ?: pos
    Column(Modifier.turn()) {
        Box(
            Modifier.fillMaxWidth().height(24.u)
                .pointerInput(dur) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (Hold.refuse()) return@awaitEachGesture
                        down.consume()
                        dragFrac = (down.position.x / size.width).coerceIn(0f, 1f)
                        while (true) {
                            val ev = awaitPointerEvent()
                            val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (!c.pressed) break
                            c.consume()
                            dragFrac = (c.position.x / size.width).coerceIn(0f, 1f)
                        }
                        dragFrac?.let { app.player.seekTo((it * dur).toLong()) }
                        dragFrac = null
                        seq++
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxWidth().height(4.u)) {
                drawRect(Color(0x38FFFFFF))
                drawRect(accent, size = Size(size.width * frac, size.height))
            }
        }
        Row(Modifier.fillMaxWidth().graphicsLayer { alpha = 0.75f }) {
            BasicText(duration(shown), style = mt(12f, White).copy(fontFeatureSettings = "tnum"))
            Box(Modifier.weight(1f))
            BasicText("-" + duration((dur - shown).coerceAtLeast(0)), style = mt(12f, White).copy(fontFeatureSettings = "tnum"))
        }
    }
}

/** Round outlined button; fills white (icon black) while pressed. */
@Composable
private fun RoundButton(d: Float, g: Glyphs, scale: Float, onTap: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    Box(
        Modifier.size(d.u).border(2.u, White, CircleShape)
            .then(if (pressed) Modifier.background(White, CircleShape) else Modifier)
            .clickable(interactionSource = src, indication = null) { if (!Hold.refuse()) onTap() },
        contentAlignment = Alignment.Center,
    ) { Icon(g, if (pressed) Color.Black else White, scale) }
}

@Composable
private fun Opt(g: Glyphs, label: String, on: Boolean, bright: Color, onTap: () -> Unit) {
    val c = if (on) bright else White
    Column(
        Modifier.width(52.u).graphicsLayer { alpha = if (on) 1f else 0.7f }.tap(onTap),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.height(18.u), contentAlignment = Alignment.Center) { Icon(g, c) }
        BasicText(label, Modifier.padding(top = 4.u), style = mt(10.5f, c), maxLines = 1, softWrap = false)
    }
}
