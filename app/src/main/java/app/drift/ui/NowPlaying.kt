package app.drift.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import app.drift.AppState
import app.drift.Key
import app.drift.data.Album
import app.drift.data.LibraryBuilder
import app.drift.data.Track
import app.drift.duration
import app.drift.hold.Hold
import app.drift.longFormat
import app.drift.playback.OutputStatus
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.animation.animateColorAsState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext

/*
 * Now Playing, as the mockup draws it (docs/mockup/drift.html, `.npv`): the album and the ones
 * around it drifting blurred behind the top of the screen, a circled arrow pushed off the left
 * edge, the cover you can throw sideways, the song, what is up next, and a panel of controls that
 * comes up on a tap and goes away again by itself.
 */

/** The artwork: the full width of the screen from the very top, fading out above the controls. */
private const val ART_H = 430f

// ------------------------------------------------------------------------------------ page

/** How far the song is pushed up when the queue is open. */
private const val LIFT = 270f
/** Where the queue starts once the page is all the way up. */
private const val QUEUE_TOP = 348f

/**
 * Now Playing wears the cover's own colour: everything accented on this page — the bar, the marks
 * that are on, the queue — follows the artwork, and changes with the song. The colour is read off a
 * 48-pixel copy of the cover off the main thread and remembered per album, so nothing is computed
 * while drawing; the change itself is a fade, so songs don't snap from one colour to the next.
 */
@Composable
fun NowPlayingPage(app: AppState) {
    val t = app.player.current ?: return
    val lib = app.library.library
    val ctx = LocalContext.current
    val chosen = accent()
    val mode = app.prefs.npAccent
    var shades by remember { mutableStateOf<ArtAccent.Shades?>(null) }
    // Nothing is read from the artwork at all when the chosen accent is what is wanted.
    LaunchedEffect(t.albumId, mode) {
        shades = if (mode == ArtAccent.FIXED) null else ArtAccent.of(ctx, lib, t)
    }
    val target = shades?.let { ArtAccent.shade(it, mode) } ?: chosen.color
    val colour by animateColorAsState(target, tween(Motion.PAGE_IN, easing = Glide), label = "artAccent")
    val accentOfArt = remember(colour) { Accent("art", "art", colour, inkOn(colour)) }

    CompositionLocalProvider(LocalAccent provides accentOfArt) { NowPlayingBody(app, t) }
}

@Composable
private fun NowPlayingBody(app: AppState, t: Track) {
    val lib = app.library.library
    val uPx = with(LocalDensity.current) { 1.u.toPx() }
    val scope = rememberCoroutineScope()

    // Swipe up and the whole song slides up out of the way, the artwork fading as it goes, with the
    // queue underneath. The lift is held as pixels so the drag can drive it straight.
    val maxLift = LIFT * uPx
    val lift = remember { Animatable(0f) }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(app.npQueue) {
        if (dragging) return@LaunchedEffect
        val to = if (app.npQueue) maxLift else 0f
        if (lift.value != to) lift.animateTo(to, tween(Motion.PAGE_IN, easing = Glide))
    }

    Box(
        Modifier.fillMaxSize().background(D.bg).pointerInput(maxLift) {
            val slop = 10f * uPx
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                // Once the queue is up, a drag that starts in it belongs to the list.
                if (lift.value > 0f && down.position.y > (QUEUE_TOP - 24f) * uPx) return@awaitEachGesture
                var dx = 0f
                var dy = 0f
                var locked = false
                val from = lift.value
                while (true) {
                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                    val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                    if (!c.pressed) break
                    dx += c.position.x - c.previousPosition.x
                    dy += c.position.y - c.previousPosition.y
                    if (!locked) {
                        // Sideways belongs to the artwork: leave it alone.
                        if (abs(dx) > slop && abs(dx) >= abs(dy)) return@awaitEachGesture
                        if (abs(dy) > slop) { locked = true; dragging = true }
                    }
                    if (locked) {
                        c.consume()
                        scope.launch { lift.snapTo((from - dy).coerceIn(0f, maxLift)) }
                    }
                }
                if (!locked) return@awaitEachGesture
                dragging = false
                val open = if (app.npQueue) lift.value > maxLift * 0.65f else lift.value > maxLift * 0.3f
                app.npQueue = open
                scope.launch { lift.animateTo(if (open) maxLift else 0f, tween(Motion.PAGE_IN, easing = Glide)) }
            }
        }
    ) {
        // The queue sits under everything else and comes up with the lift.
        QueuePanel(app, lift, maxLift, uPx)
        // The artwork fills the top of the screen edge to edge and sinks into the black above the
        // buttons. Throw it sideways for the next song or the one before, as before.
        key(t.id) {
            val enter = remember { Animatable(0f) }
            LaunchedEffect(Unit) { enter.animateTo(1f, tween(Motion.PAGE_IN, easing = Glide)) }
            CoverSwipe(
                app,
                Modifier.fillMaxWidth().height(ART_H.u).graphicsLayer {
                    val p = if (maxLift > 0f) lift.value / maxLift else 0f
                    translationY = -lift.value * 0.42f
                    alpha = 1f - 0.72f * p
                },
            ) {
                Box(
                    Modifier.fillMaxSize().clipToBounds().drawWithContent {
                        drawContent()
                        drawRect(
                            Brush.verticalGradient(
                                0f to Color.Transparent, 0.45f to Color.Black.copy(alpha = 0.22f),
                                0.72f to Color.Black.copy(alpha = 0.72f), 0.9f to Color.Black, 1f to Color.Black,
                            )
                        )
                    }
                ) {
                    // Square art across a taller box: cropped left and right rather than letterboxed.
                    AlbumArt(
                        lib, t, ART_H,
                        Modifier.align(Alignment.Center).graphicsLayer {
                            val e = enter.value
                            alpha = e
                            scaleX = 1.04f - 0.04f * e; scaleY = scaleX
                        },
                    )
                }
            }
            Column(
                Modifier.fillMaxWidth().offset(y = 330.u).padding(horizontal = 24.u)
                    .graphicsLayer {
                        alpha = enter.value
                        translationY = (1f - enter.value) * 10f * uPx - lift.value
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                BasicText(
                    t.title.lowercase(), style = dq(30f, D.txt, track = -0.5f, lh = 1.15f, align = TextAlign.Center),
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                BasicText(
                    "${t.artist} · ${t.album}", Modifier.padding(top = 4.u),
                    style = dq(13.5f, D.soft, lh = 1.3f, align = TextAlign.Center), maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Seek(
            app,
            Modifier.fillMaxWidth().offset(y = 436.u).graphicsLayer { translationY = -lift.value }
                .padding(horizontal = 24.u),
        )
        Column(
            Modifier.fillMaxWidth().offset(y = 488.u).graphicsLayer { translationY = -lift.value },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            BasicText(
                npFormat(app, t),
                Modifier.fillMaxWidth(),
                style = mt(11f, D.mute, 600, track = 1.2f, align = TextAlign.Center), maxLines = 1,
            )
            // What the hardware is actually being handed, which is not always what the file holds.
            val out = Output.of(app, t)
            if (out != null) {
                BasicText(
                    out.text,
                    Modifier.fillMaxWidth().padding(top = 3.u),
                    style = mt(9f, if (out.clean) accent().color else D.off, 600, track = 1.4f, align = TextAlign.Center),
                    maxLines = 1,
                )
            }
        }
        Transport(
            app,
            Modifier.fillMaxWidth().offset(y = 522.u).graphicsLayer { translationY = -lift.value }
                .padding(horizontal = 22.u),
        )
    }
}

// ------------------------------------------------------------------------------------ the queue

/** One row of the queue, and how far a finger must travel to push a song past the next one. */
private const val Q_ROW = 60f

/**
 * Everything queued up — whatever playlist, album or folder the music came from — in the space the
 * song leaves when it is pushed up. Tap a row to jump to it; drag it by the handle on the right to
 * move it, and the queue itself moves with it, song playing and all.
 */
@Composable
private fun QueuePanel(app: AppState, lift: Animatable<Float, *>, maxLift: Float, uPx: Float) {
    val queue = app.player.queue
    if (queue.isEmpty()) return
    val acc = accent()
    val lib = app.library.library
    val state = androidx.compose.foundation.lazy.rememberLazyListState()
    val rowPx = Q_ROW * uPx

    // The song being dragged, by id, where it sits now, and how far it is pulled from its slot.
    var dragId by remember { mutableStateOf<Long?>(null) }
    var dragBy by remember { mutableFloatStateOf(0f) }
    var dragAt by remember { mutableIntStateOf(-1) }
    // The finger down the window, how far into the row it took hold, and where it set off from.
    var fingerY by remember { mutableFloatStateOf(0f) }
    var grab by remember { mutableFloatStateOf(0f) }
    var fromY by remember { mutableFloatStateOf(0f) }
    // Where the window belongs in the list. Reordering makes a keyed list chase the song it had at
    // the top, so the drag keeps its own mark and puts the window back after every swap.
    var anchor by remember { mutableFloatStateOf(0f) }

    fun scrolled() = state.firstVisibleItemIndex * rowPx + state.firstVisibleItemScrollOffset

    // Put the held song where the finger is, handing it past every row it has cleared on the way.
    fun settle() {
        if (dragAt < 0) return
        val last = app.player.queue.lastIndex
        val top = fingerY - grab + anchor
        val want = (top / rowPx + 0.5f).toInt().coerceIn(0, last)
        while (dragAt < want) { app.player.move(dragAt, dragAt + 1); dragAt++ }
        while (dragAt > want) { app.player.move(dragAt, dragAt - 1); dragAt-- }
        dragBy = top - dragAt * rowPx
    }

    // While a song is held: bring the list to the finger when it reaches an end of the window,
    // undo the list's own attempts to follow the song, and keep the song under the finger.
    LaunchedEffect(dragId) {
        if (dragId == null) return@LaunchedEffect
        var prev = 0L
        while (true) {
            val now = withFrameNanos { it }
            val ms = if (prev == 0L) 0f else ((now - prev) / 1_000_000f).coerceAtMost(40f)
            prev = now
            val info = state.layoutInfo
            val zone = rowPx * 0.6f
            // The list only comes to the finger once the finger has carried the song that way.
            val edge = when {
                fingerY < info.viewportStartOffset + zone && fingerY < fromY && dragAt > 0 -> -1f
                fingerY > info.viewportEndOffset - zone && fingerY > fromY &&
                    dragAt < app.player.queue.lastIndex -> 1f
                else -> 0f
            }
            anchor += edge * rowPx * 0.004f * ms
            val off = anchor - scrolled()
            if (abs(off) > 0.5f) anchor -= off - state.dispatchRawDelta(off)
            settle()
        }
    }

    Box(
        Modifier.fillMaxSize().graphicsLayer {
            val p = if (maxLift > 0f) lift.value / maxLift else 0f
            translationY = maxLift - lift.value
            alpha = p
        }
    ) {
        Kick("queue", Modifier.offset(x = 16.u, y = (QUEUE_TOP - 22f).u), color = acc.color)
        BasicText(
            "${app.player.index + 1} / ${queue.size}",
            Modifier.align(Alignment.TopEnd).offset(x = (-16).u, y = (QUEUE_TOP - 22f).u),
            style = mt(11f, D.mute, 600, track = 1f).copy(fontFeatureSettings = "tnum"), maxLines = 1,
        )
        androidx.compose.foundation.lazy.LazyColumn(
            Modifier.fillMaxSize().padding(top = QUEUE_TOP.u),
            state = state,
        ) {
            items(queue.size, key = { queue[it].id }) { i ->
                val track = queue[i]
                val held = dragId == track.id
                Row(
                    Modifier.fillMaxWidth().height(Q_ROW.u)
                        .graphicsLayer {
                            if (held) { translationY = dragBy; scaleX = 1.02f; scaleY = 1.02f; shadowElevation = 8f }
                        }
                        .tap { app.player.skipTo(i) }
                        .padding(start = 16.u, end = 10.u),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.u),
                ) {
                    AlbumArt(lib, track, 42f, Modifier.clip(RoundedCornerShape(6.u)))
                    Column(Modifier.weight(1f)) {
                        BasicText(
                            track.title,
                            style = dq(20f, if (i == app.player.index) acc.color else D.txt, track = -0.3f, lh = 1.15f),
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        BasicText(
                            track.artist, style = dq(12f, D.mute, lh = 1.3f),
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    // The handle: drag it and the song travels, one place per row height.
                    Box(
                        Modifier.size(44.u).pointerInput(queue.size, rowPx) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                if (Hold.refuse()) return@awaitEachGesture
                                down.consume()
                                val at = app.player.queue.indexOfFirst { it.id == track.id }
                                if (at < 0) return@awaitEachGesture
                                dragId = track.id
                                dragBy = 0f
                                dragAt = at
                                val slot = state.layoutInfo.visibleItemsInfo
                                    .firstOrNull { it.index == at }?.offset ?: 0
                                // The handle sits centred in the row, so the finger took hold this
                                // far down the row itself.
                                grab = (Q_ROW - 44f) / 2f * uPx + down.position.y
                                fingerY = slot + grab
                                fromY = fingerY
                                anchor = scrolled()
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!c.pressed) break
                                    c.consume()
                                    // The finger's own travel only: the list scrolling under it
                                    // must not count, or the two would chase each other.
                                    fingerY += c.position.y - c.previousPosition.y
                                    settle()
                                }
                                dragId = null
                                dragBy = 0f
                                dragAt = -1
                            }
                        },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Ico.Grip, if (held) acc.color else D.off, 1f) }
                }
            }
        }
    }
}

/**
 * What the DAC is being handed right now: the hi-res direct path at the file's own rate, or
 * Android's mixer, which resamples. [clean] is the first of those, and the only one worth lighting.
 */
private class Output(val text: String, val clean: Boolean) {
    companion object {
        fun of(app: AppState, t: Track): Output? {
            val o = OutputStatus
            if (o.sampleRate == 0) return null
            val file = app.library.streamInfo[t.id]
            val khz = khz(o.sampleRate)
            val bits = file?.bits
            val resampled = file != null && file.sampleRate != o.sampleRate
            return if (o.direct && !resampled) {
                Output("DIRECT · $khz kHz" + if (bits != null) " · $bits-bit" else "", true)
            } else {
                Output("MIXER · $khz kHz" + if (resampled) " · RESAMPLED" else "", false)
            }
        }

        private fun khz(rate: Int) =
            (rate / 1000.0).let { if (it % 1.0 == 0.0) it.toInt().toString() else "%.1f".format(it) }
    }
}

/** The format with its unit: "FLAC · 44.1 kHz / 24-bit", "MP3 · 320 kbps", "AAC · 256 kbps". */
private fun npFormat(app: AppState, t: Track): String {
    val info = app.library.streamInfo[t.id]
    val kbps = ((t.bitrate + 500) / 1000).takeIf { it > 0 }
    if (info != null && (t.isFlac || t.ext == "wav")) {
        val khz = (info.sampleRate / 1000.0).let { if (it % 1.0 == 0.0) it.toInt().toString() else "%.1f".format(it) }
        return "${if (t.isFlac) "FLAC" else "WAV"} · $khz kHz / ${info.bits}-bit"
    }
    val short = app.longFormat(t).substringBefore(' ')
    return if (kbps != null && !t.isFlac && t.ext != "dsf" && t.ext != "dff") "$short · $kbps kbps" else app.longFormat(t)
}

// ------------------------------------------------------------------------------------ cover

/** The cover: throw it left for the next song, right for the one before. */
@Composable
private fun CoverSwipe(app: AppState, modifier: Modifier, content: @Composable () -> Unit) {
    val uPx = with(LocalDensity.current) { 1.u.toPx() }
    val dx = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    Box(
        modifier
            .graphicsLayer { translationX = dx.value * 0.45f }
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
                        if (locked) { c.consume(); scope.launch { dx.snapTo(x) } }
                    }
                    if (!locked) return@awaitEachGesture
                    scope.launch { dx.animateTo(0f, tween(Motion.SWAP, easing = Glide)) }
                    if (abs(x) > 50f * uPx) app.press(if (x < 0) Key.Next else Key.Prev)
                }
            }
    ) { content() }
}

// ------------------------------------------------------------------------------------ transport

/**
 * The row of controls in the open middle of the screen: thin rings, Lumia style, with shuffle and
 * repeat on the outside, the skips next to them and the play/pause in the centre.
 */
@Composable
private fun Transport(app: AppState, modifier: Modifier) {
    val acc = accent()
    val shuffle = app.prefs.shuffle
    val repeat = app.prefs.repeat
    // Shuffle and repeat sit where the skips used to be, either side of the play mark, and the
    // space out at the edges is left open.
    Box(modifier) {
      Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.u, Alignment.CenterHorizontally),
      ) {
        Press(50f, Ico.Shuffle, if (shuffle) acc.color else D.soft, 1.15f) { app.toggleShuffle() }
        // No skip buttons: throwing the artwork sideways does that, so the space either side of the
        // play mark is left open.
        SonyPlay(app, 86f, acc.color, ring = false)
        Box(contentAlignment = Alignment.Center) {
            Press(50f, Ico.Repeat, if (repeat != "Off") acc.color else D.soft, 1.15f) { app.cycleRepeat() }
            if (repeat == "One") BasicText("1", Modifier.offset(x = 13.u, y = 11.u), style = mt(9f, acc.color, 700))
        }
      }
      // The bike goes in the open space beyond repeat rather than in the row, so the three marks
      // that were here keep the middle of the screen to themselves: nothing moves to make room.
      Press(
        50f, Ico.Bike, if (app.rideOn) acc.color else D.soft, 1.3f,
        Modifier.align(Alignment.CenterEnd),
      ) { app.toggleRide() }
    }
}

/** A plain glyph you can press: no circle around it, just the mark and room for a finger. */
@Composable
private fun Press(d: Float, g: Glyphs, color: Color, scale: Float, modifier: Modifier = Modifier, onTap: () -> Unit) {
    Box(modifier.size(d.u).tap(onTap), contentAlignment = Alignment.Center) { Icon(g, color, scale) }
}

// ------------------------------------------------------------------------------------ seek

/**
 * The bar: touch anywhere on it to seek, and the times underneath it.
 *
 * Precise seek: a drag moves the song by the finger's own travel rather than jumping to where it
 * landed, and drawing the finger away from the bar slows that travel down — a quarter of it a
 * finger's width out, a sixteenth further still — so a one-second edit is as easy to find on a
 * nine-minute song as a one-minute one. The elapsed time counts tenths while a drag is on.
 *
 * Between the two times sits the A–B mark: a tap for A, another for B, and the stretch between them
 * goes round until a third tap (or a long press) lets the song run on. Both marks are drawn on the
 * bar, with the stretch lit between them.
 */
@Composable
private fun Seek(app: AppState, modifier: Modifier = Modifier) {
    val acc = accent()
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
    /** 1, a quarter or a sixteenth: how much of the finger's travel the song is taking. */
    var rate by remember { mutableFloatStateOf(1f) }
    val frac = dragFrac ?: if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f
    val shown = dragFrac?.let { (it * dur).toLong() } ?: pos
    val uPx = with(LocalDensity.current) { 1.u.toPx() }
    val marked = app.abTrack == t.id
    Column(modifier) {
        Box(
            Modifier.fillMaxWidth().height(22.u)
                .pointerInput(dur) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (Hold.refuse()) return@awaitEachGesture
                        down.consume()
                        var f = (down.position.x / size.width).coerceIn(0f, 1f)
                        dragFrac = f
                        rate = 1f
                        while (true) {
                            val ev = awaitPointerEvent()
                            val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (!c.pressed) break
                            c.consume()
                            // How far the finger has strayed from the bar sets how fine it is.
                            val away = abs(c.position.y - down.position.y)
                            rate = when {
                                away < 34f * uPx -> 1f
                                away < 84f * uPx -> 0.25f
                                else -> 0.0625f
                            }
                            f = (f + (c.position.x - c.previousPosition.x) / size.width * rate)
                                .coerceIn(0f, 1f)
                            dragFrac = f
                        }
                        app.player.seekTo((f * dur).toLong())
                        dragFrac = null
                        rate = 1f
                        seq++
                    }
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            Canvas(Modifier.fillMaxWidth().height(14.u)) {
                val h = 4f * uPx
                val y = (size.height - h) / 2f
                drawRoundRect(Color(0xFF2A2A2A), Offset(0f, y), Size(size.width, h), CornerRadius(h / 2))
                // The A–B marks go under the played part, so the bar still reads as a bar.
                if (marked && dur > 0) {
                    val a = size.width * (app.abA.toFloat() / dur).coerceIn(0f, 1f)
                    val b = if (app.abLooping) size.width * (app.abB.toFloat() / dur).coerceIn(0f, 1f) else a
                    val tall = Size(2f * uPx, h + 8f * uPx)
                    if (b > a) drawRect(acc.color.copy(alpha = 0.3f), Offset(a, y - 4f * uPx), Size(b - a, h + 8f * uPx))
                    drawRect(acc.color, Offset(a - uPx, y - 4f * uPx), tall)
                    if (b > a) drawRect(acc.color, Offset(b - uPx, y - 4f * uPx), tall)
                }
                val w = size.width * frac
                drawRoundRect(acc.color, Offset(0f, y), Size(w, h), CornerRadius(h / 2))
                drawCircle(acc.color, (if (dragFrac != null) 9f else 7f) * uPx, Offset(w, size.height / 2f))
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            BasicText(
                if (dragFrac != null) tenths(shown) else duration(shown),
                style = mt(11.5f, if (dragFrac != null) acc.color else D.mute).copy(fontFeatureSettings = "tnum"),
                maxLines = 1,
            )
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                if (dragFrac != null) {
                    // Mid-drag the middle says how fine the drag is rather than offering a mark.
                    BasicText(
                        if (rate == 1f) "SEEK" else "FINE ×" + (1f / rate).toInt(),
                        style = mt(10f, acc.color, 700, track = 1.4f), maxLines = 1,
                    )
                } else {
                    BasicText(
                        if (!marked) "A–B" else if (app.abLooping) "A–B ON" else "SET B",
                        Modifier.tapHold({ app.markAb() }, { app.stopAb() }).padding(horizontal = 12.u, vertical = 2.u),
                        style = mt(10f, if (marked) acc.color else D.off, 700, track = 1.4f), maxLines = 1,
                    )
                }
            }
            BasicText(
                "-" + duration((dur - shown).coerceAtLeast(0)),
                style = mt(11.5f, D.mute).copy(fontFeatureSettings = "tnum"), maxLines = 1,
            )
        }
    }
}

/** "1:23.4": while a drag is on, the tenth of a second is the whole point of it. */
private fun tenths(ms: Long): String {
    val s = (ms / 1000).toInt()
    return "%d:%02d.%d".format(s / 60, s % 60, (ms % 1000) / 100)
}
