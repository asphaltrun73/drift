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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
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
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * Now Playing, as the mockup draws it (docs/mockup/drift.html, `.npv`): the album and the ones
 * around it drifting blurred behind the top of the screen, a circled arrow pushed off the left
 * edge, the cover you can throw sideways, the song, what is up next, and a panel of controls that
 * comes up on a tap and goes away again by itself.
 */

/** Everything sits 12 u lower than the mockup, which left room for a status bar Drift no longer draws. */
private const val DROP = 12f
private const val BACKDROP_H = 300f
private const val ART = 196f

// ------------------------------------------------------------------------------------ related

/** Which of the related albums is showing behind Now Playing, shared by the backdrop and the page. */
internal object Related {
    var list by mutableStateOf<List<Album>>(emptyList())
    var label by mutableStateOf("")
    var index by mutableIntStateOf(0)

    /** The album, then the artist's others — or, failing those, more of the same genre. */
    fun rebuild(app: AppState) {
        val t = app.player.current
        val lib = app.library.library
        val al = t?.let { lib.albumById[it.albumId] }
        if (al == null) { list = emptyList(); label = ""; index = 0; return }
        var more = lib.albums.filter { it.artist == al.artist && it.id != al.id }
        var name = "more from ${al.artist.lowercase()}"
        if (more.isEmpty() && al.genre != LibraryBuilder.UNKNOWN_GENRE) {
            more = lib.albums.filter { it.genre == al.genre && it.id != al.id }.shuffled().take(3)
            name = "more ${al.genre.lowercase()}"
        }
        if (more.isEmpty()) name = al.artist.lowercase()
        list = (listOf(al) + more).take(4)
        label = name
        index = 0
    }
}

// ------------------------------------------------------------------------------------ backdrop

/**
 * Behind Now Playing: the related albums blurred across the top of the screen, one slowly drifting
 * while the next fades in over it. Drawn by the host behind the pages so it outlives the page's own
 * slide in and out.
 */
@Composable
fun NpBackdrop(app: AppState) {
    val show by animateFloatAsState(if (app.npOpen) 1f else 0f, tween(if (app.npOpen) 260 else 220), label = "npBackdrop")
    if (show == 0f) return
    val t = app.player.current
    val lib = app.library.library

    LaunchedEffect(t?.albumId, lib) { Related.rebuild(app) }
    // One album at a time, six seconds each.
    LaunchedEffect(Related.list) {
        if (Related.list.size < 2) return@LaunchedEffect
        while (true) {
            delay(6000)
            Related.index = (Related.index + 1) % Related.list.size
        }
    }
    // The slow pan: restarted whenever the album changes (12 s, like the mockup's `drift`).
    val pan = remember { Animatable(0f) }
    LaunchedEffect(Related.index, Related.list) {
        pan.snapTo(0f)
        pan.animateTo(1f, tween(12_000, easing = LinearEasing))
    }
    val uPx = with(LocalDensity.current) { 1.u.toPx() }

    Box(Modifier.fillMaxSize().graphicsLayer { alpha = show }.background(Color.Black)) {
        Box(Modifier.fillMaxWidth().height(BACKDROP_H.u).clipToBounds()) {
            Related.list.forEachIndexed { i, al ->
                val on = i == Related.index
                val a by animateFloatAsState(if (on) 1f else 0f, tween(1400), label = "slide")
                if (a > 0f) {
                    AlbumArt(
                        lib, al.cover, 420f,
                        Modifier.align(Alignment.Center).blur(3.u).graphicsLayer {
                            alpha = a
                            val p = if (on) pan.value else 0f
                            val s = 1.15f + 0.10f * p
                            scaleX = s; scaleY = s
                            translationX = (10f - 30f * p) * uPx
                            transformOrigin = TransformOrigin(0.5f, 0.5f)
                        },
                    )
                }
            }
            // brightness .5
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.58f)))
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(0f to Color(0x33000000), 0.5f to Color(0x59000000), 1f to Color.Black)
                )
            )
        }
    }
}

// ------------------------------------------------------------------------------------ page

@Composable
fun NowPlayingPage(app: AppState) {
    val t = app.player.current ?: return
    val acc = accent()
    val lib = app.library.library
    val album = lib.albumById[t.albumId]
    val uPx = with(LocalDensity.current) { 1.u.toPx() }

    Box(Modifier.fillMaxSize()) {
        CircleBack(70f, Color.White, Modifier.offset((-22).u, (6f + DROP).u).tap { app.back() })

        val loved = app.ratings.get(t) >= 4
        Box(
            Modifier.align(Alignment.TopEnd).offset((-12).u, (10f + DROP).u).size(34.u)
                .clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)).tap { app.toggleLoved() },
            contentAlignment = Alignment.Center,
        ) { Icon(if (loved) Ico.HeartFull else Ico.Heart, if (loved) acc.color else D.txt, 0.9f) }

        // What the backdrop is showing, and a dot for each album behind this one.
        Row(
            Modifier.fillMaxWidth().padding(start = 64.u, end = 16.u).offset(y = (52f + DROP).u),
            verticalAlignment = Alignment.Bottom,
        ) {
            val first = Related.index == 0
            Column(Modifier.weight(1f)) {
                Kick(if (first) "from" else "also", color = D.soft)
                BasicText(
                    (if (first) album?.title?.lowercase() ?: t.album.lowercase() else Related.label),
                    Modifier.padding(top = 2.u), style = dq(20f, D.txt, lh = 1.2f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Row(Modifier.padding(bottom = 4.u), horizontalArrangement = Arrangement.spacedBy(4.u)) {
                for (i in Related.list.indices) {
                    Box(Modifier.size(5.u).clip(CircleShape).background(if (i == Related.index) acc.color else D.off))
                }
            }
        }

        // Top to bottom from here: the cover and the song, the time, the format, the buttons.
        key(t.id) {
            val enter = remember { Animatable(0f) }
            LaunchedEffect(Unit) { enter.animateTo(1f, tween(400, easing = Glide)) }
            Column(
                Modifier.fillMaxWidth().offset(y = (112f + DROP).u).padding(horizontal = 20.u),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CoverSwipe(
                    app,
                    Modifier.size(ART.u).graphicsLayer {
                        val e = enter.value
                        translationX = (1f - e) * 60f * uPx
                        rotationZ = (1f - e) * 2f
                        alpha = e
                    },
                ) { AlbumArt(lib, t, ART, Modifier.shadow(20.u, RoundedCornerShape(14.u)).clip(RoundedCornerShape(14.u))) }
                Column(
                    Modifier.fillMaxWidth().padding(top = 14.u).graphicsLayer { alpha = enter.value },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    BasicText(
                        t.title.lowercase(), style = dq(30f, D.txt, track = -0.5f, lh = 1.15f, align = TextAlign.Center),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    BasicText(
                        "${t.artist} · ${t.album}", Modifier.padding(top = 4.u),
                        style = dq(13.5f, D.soft, lh = 1.3f, align = TextAlign.Center), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Seek(app, Modifier.fillMaxWidth().offset(y = 418.u).padding(horizontal = 24.u))
        BasicText(
            npFormat(app, t),
            Modifier.fillMaxWidth().offset(y = 470.u),
            style = mt(11f, D.mute, 600, track = 1.2f, align = TextAlign.Center), maxLines = 1,
        )
        Transport(app, Modifier.fillMaxWidth().offset(y = 506.u).padding(horizontal = 18.u))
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
            .graphicsLayer { translationX = dx.value * 0.6f; rotationZ = dx.value / uPx * 0.03f }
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
                    scope.launch { dx.animateTo(0f, tween(300, easing = Glide)) }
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
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Ring(46f, Ico.Shuffle, if (shuffle) acc.color else D.soft, 0.82f) { app.toggleShuffle() }
        Ring(58f, Ico.Prev, D.txt, 1f) { app.press(Key.Prev) }
        SonyPlayPause(app, 86f)
        Ring(58f, Ico.Next, D.txt, 1f) { app.press(Key.Next) }
        Box(contentAlignment = Alignment.Center) {
            Ring(46f, Ico.Repeat, if (repeat != "Off") acc.color else D.soft, 0.82f) { app.cycleRepeat() }
            if (repeat == "One") BasicText("1", Modifier.offset(x = 11.u, y = 9.u), style = mt(9f, acc.color, 700))
        }
    }
}

/** A thin outlined circle with a glyph in it. */
@Composable
private fun Ring(d: Float, g: Glyphs, color: Color, scale: Float, onTap: () -> Unit) {
    Box(
        Modifier.size(d.u).border(1.6.u, color.copy(alpha = 0.55f), CircleShape).tap(onTap),
        contentAlignment = Alignment.Center,
    ) { Icon(g, color, scale * d / 58f * 1.1f) }
}

/**
 * The play/pause button with Sony's 3D turn: the triangle grows a shaded side, splits into two
 * wedges, and the wedges' faces narrow until only the sides remain as the pause bars — drawn in
 * Sony's own 192-unit frame, as in Alchemy. A tap also flashes a soft glow inside the ring.
 */
@Composable
private fun SonyPlayPause(app: AppState, sizeU: Float) {
    val playing = app.player.isPlaying
    val turn = remember { Animatable(if (playing) 1f else 0f) }
    val glow = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val ringPx = with(LocalDensity.current) { 1.6.u.toPx() }
    LaunchedEffect(playing) {
        val to = if (playing) 1f else 0f
        turn.animateTo(to, tween((320 * abs(to - turn.value)).toInt().coerceAtLeast(1), easing = LinearEasing))
    }
    Canvas(
        Modifier.size(sizeU.u).clip(CircleShape).clickable(interactionSource = null, indication = null) {
            if (Hold.refuse()) return@clickable
            app.press(Key.PlayPause)
            scope.launch { glow.snapTo(0f); glow.animateTo(1f, tween(620, easing = CubicBezierEasing(0.2f, 0.7f, 0.3f, 1f))) }
        }
    ) {
        val g = glow.value
        if (g > 0f && g < 1f) drawGlow(g)
        drawCircle(D.txt, size.minDimension / 2f - ringPx / 2f, style = Stroke(ringPx))
        drawSonyPlayPause(turn.value, D.txt)
    }
}

/** The pressed glow: grows from a quarter size and fades. */
private fun DrawScope.drawGlow(p: Float) {
    val (op, sc) = when {
        p < 0.18f -> (p / 0.18f) to (0.25f + 0.65f * (p / 0.18f))
        p < 0.42f -> 1f to (0.9f + 0.1f * ((p - 0.18f) / 0.24f))
        else -> (1f - (p - 0.42f) / 0.58f) to 1f
    }
    val r = size.minDimension / 2f * sc
    drawCircle(
        Brush.radialGradient(listOf(Color.White.copy(alpha = 0.6f), Color.White.copy(alpha = 0.3f), Color.White.copy(alpha = 0.12f)), center, r),
        r, alpha = op,
    )
}

private fun clamp01(x: Float) = x.coerceIn(0f, 1f)
private fun sm(x: Float): Float { val c = clamp01(x); return c * c * (3f - 2f * c) }

private fun DrawScope.drawSonyPlayPause(t: Float, fg: Color) {
    val k = size.minDimension / 192f
    val e1 = clamp01(t / 0.32f)
    val p1 = 1f - (1f - e1) * (1f - e1)
    val p2 = sm((t - 0.22f) / 0.3f)
    val p3 = sm((t - 0.5f) / 0.5f)
    val rw = 12f * p1 + 10f * p3
    val tw = (75f - 12f * p1 - 24f * p2) * (1f - p3)
    val top = 63f; val bot = 129f; val mid = 96f
    val apexA = 138f - 28f * p2 - 22f * p3
    val apexB = 138f - 12f * p3
    val side = lerp(Color(0xFFC9C9C9), fg, p3)
    val face = lerp(fg, Color(0xFFDEDEDE), 0.2f + 0.5f * p2)
    scale(k, k, Offset.Zero) {
        fun prism(x: Float) {
            if (rw > 0.5f) drawRect(side, Offset(x, top), Size(rw, bot - top))
            if (tw > 0.5f) {
                val p = Path().apply { moveTo(x + rw, top); lineTo(x + rw + tw, mid); lineTo(x + rw, bot); close() }
                drawPath(p, face)
            }
            if (rw > 1f && tw > 1f) drawLine(Color.Black.copy(alpha = 0.18f), Offset(x + rw, top), Offset(x + rw, bot), 1.4f)
        }
        if (p2 > 0f) prism(apexB - rw - tw)
        prism(apexA - rw - tw)
    }
}

// ------------------------------------------------------------------------------------ seek

/** The bar: touch anywhere on it to seek, and the times underneath it. */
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
    val frac = dragFrac ?: if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f
    val shown = dragFrac?.let { (it * dur).toLong() } ?: pos
    val uPx = with(LocalDensity.current) { 1.u.toPx() }
    Column(modifier) {
        Box(
            Modifier.fillMaxWidth().height(22.u)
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
            contentAlignment = Alignment.CenterStart,
        ) {
            Canvas(Modifier.fillMaxWidth().height(14.u)) {
                val h = 4f * uPx
                val y = (size.height - h) / 2f
                drawRoundRect(Color(0xFF2A2A2A), Offset(0f, y), Size(size.width, h), CornerRadius(h / 2))
                val w = size.width * frac
                drawRoundRect(acc.color, Offset(0f, y), Size(w, h), CornerRadius(h / 2))
                drawCircle(acc.color, 7f * uPx, Offset(w, size.height / 2f))
            }
        }
        Row(Modifier.fillMaxWidth()) {
            BasicText(duration(shown), style = mt(11.5f, D.mute).copy(fontFeatureSettings = "tnum"))
            Box(Modifier.weight(1f))
            BasicText("-" + duration((dur - shown).coerceAtLeast(0)), style = mt(11.5f, D.mute).copy(fontFeatureSettings = "tnum"))
        }
    }
}
