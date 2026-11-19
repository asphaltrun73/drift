package app.drift.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import app.drift.AppState
import app.drift.Key
import app.drift.data.Album
import app.drift.data.LibraryBuilder
import app.drift.duration
import app.drift.longFormat
import app.drift.hold.Hold
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/*
 * Now Playing, as the mockup draws it (docs/mockup/drift.html, `.npv`): the album and the ones
 * around it drifting blurred behind the top of the screen, a circled arrow pushed off the left
 * edge, the cover you can throw sideways, the song, what is up next, and a panel of controls that
 * comes up on a tap and goes away again by itself.
 */

/** Everything sits 12 u lower than the mockup, which left room for a status bar Drift no longer draws. */
private const val DROP = 12f
private const val BACKDROP_H = 300f
private const val ART = 216f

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
    val acc = LocalAccent.current
    val lib = app.library.library
    val album = lib.albumById[t.albumId]
    val uPx = with(LocalDensity.current) { 1.u.toPx() }

    var ctl by remember { mutableStateOf(false) }
    var ctlSeq by remember { mutableIntStateOf(0) }
    // Up again on every touch of the panel; away on its own after four and a half seconds.
    fun wake() { ctl = true; ctlSeq++ }
    LaunchedEffect(ctl, ctlSeq) { if (ctl) { delay(4500); ctl = false } }

    Box(Modifier.fillMaxSize()) {
        // Underneath everything: a tap on bare screen brings the controls up or sends them away.
        Box(Modifier.fillMaxSize().clickable(interactionSource = null, indication = null) {
            if (!Hold.refuse()) { if (ctl) ctl = false else wake() }
        })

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

        // The cover, and the song under it: both come in from the side when the track changes.
        key(t.id) {
            val enter = remember { Animatable(0f) }
            LaunchedEffect(Unit) { enter.animateTo(1f, tween(400, easing = Glide)) }
            CoverSwipe(
                app,
                Modifier.align(Alignment.TopCenter).offset(y = (112f + DROP).u).size(ART.u)
                    .graphicsLayer {
                        val e = enter.value
                        translationX = (1f - e) * 60f * uPx
                        rotationZ = (1f - e) * 2f
                        alpha = e
                    },
            ) { AlbumArt(lib, t, ART, Modifier.shadow(20.u, RoundedCornerShape(14.u)).clip(RoundedCornerShape(14.u))) }

            Column(
                Modifier.fillMaxWidth().offset(y = (344f + DROP).u).padding(horizontal = 20.u)
                    .graphicsLayer { alpha = enter.value },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                BasicText(
                    t.title.lowercase(), style = dq(32f, D.txt, track = -0.5f, lh = 1.15f, align = TextAlign.Center),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                BasicText(
                    "${t.artist} · ${t.album}", Modifier.padding(top = 4.u),
                    style = dq(13.5f, D.soft, lh = 1.3f, align = TextAlign.Center), maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }

        UpNext(app, Modifier.fillMaxWidth().offset(y = (420f + DROP).u).padding(horizontal = 16.u), dim = ctl)

        Controls(app, ctl, ::wake, Modifier.align(Alignment.BottomCenter))

        val cue by animateFloatAsState(if (ctl) 0f else 1f, tween(300), label = "cue")
        if (cue > 0f) {
            BasicText(
                "tap for controls",
                Modifier.align(Alignment.BottomCenter).padding(bottom = 14.u).graphicsLayer { alpha = cue },
                style = dq(11.5f, D.mute),
            )
        }
    }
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

// ------------------------------------------------------------------------------------ up next

@Composable
private fun UpNext(app: AppState, modifier: Modifier, dim: Boolean) {
    val lib = app.library.library
    val q = app.player.queue
    val i = app.player.index
    val next = listOfNotNull(q.getOrNull(i + 1), q.getOrNull(i + 2), q.getOrNull(i + 3))
    val alpha by animateFloatAsState(if (dim) 0.25f else 1f, tween(300), label = "up")
    Column(modifier.graphicsLayer { this.alpha = alpha }) {
        Kick("up next", Modifier.padding(bottom = 4.u))
        if (next.isEmpty()) BasicText("End of queue", style = dq(13.5f, D.mute, lh = 1.3f))
        next.forEachIndexed { k, n ->
            Row(
                Modifier.fillMaxWidth().tap { app.player.skipTo(i + 1 + k) }.padding(vertical = 6.u),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.u),
            ) {
                AlbumArt(lib, n, 34f, Modifier.clip(RoundedCornerShape(6.u)))
                Column(Modifier.weight(1f)) {
                    BasicText(n.title, style = dq(14f, D.txt, lh = 1.2f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    BasicText(n.artist, style = dq(11.5f, D.mute, lh = 1.25f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

// ------------------------------------------------------------------------------------ controls

/** The panel that slides up from the bottom: seek, times, and the transport. */
@Composable
private fun Controls(app: AppState, on: Boolean, wake: () -> Unit, modifier: Modifier) {
    val acc = LocalAccent.current
    val t = app.player.current ?: return
    val playing = app.player.isPlaying
    val y by animateFloatAsState(if (on) 0f else 1f, tween(340, easing = Glide), label = "ctl")
    val uPx = with(LocalDensity.current) { 1.u.toPx() }
    Column(
        modifier.fillMaxWidth().height(200.u)
            .graphicsLayer { translationY = y * 200f * uPx }
            .background(Brush.verticalGradient(0f to Color.Transparent, 0.26f to Color(0xF5000000), 1f to Color(0xF5000000)))
            .padding(start = 20.u, end = 20.u, top = 16.u),
    ) {
        Seek(app, wake, Modifier.padding(top = 20.u))
        Row(Modifier.fillMaxWidth().padding(top = 10.u), verticalAlignment = Alignment.CenterVertically) {
            val shuffle = app.prefs.shuffle
            val repeat = app.prefs.repeat
            Tp(44f, Ico.Shuffle, if (shuffle) acc.color else D.soft, 0.9f) { wake(); app.toggleShuffle() }
            Box(Modifier.weight(1f))
            Tp(44f, Ico.Prev, D.txt, 1f) { wake(); app.press(Key.Prev) }
            Box(Modifier.weight(1f))
            Box(
                Modifier.size(64.u).clip(CircleShape).background(acc.color).tap { wake(); app.press(Key.PlayPause) },
                contentAlignment = Alignment.Center,
            ) { Icon(if (playing) Ico.Pause else Ico.Play, acc.ink, 1.2f, Modifier.offset(x = if (playing) 0.u else 2.u)) }
            Box(Modifier.weight(1f))
            Tp(44f, Ico.Next, D.txt, 1f) { wake(); app.press(Key.Next) }
            Box(Modifier.weight(1f))
            Box(contentAlignment = Alignment.Center) {
                Tp(44f, Ico.Repeat, if (repeat != "Off") acc.color else D.soft, 0.9f) { wake(); app.cycleRepeat() }
                if (repeat == "One") {
                    BasicText("1", Modifier.offset(x = 13.u, y = 7.u), style = mt(9f, acc.color, 700))
                }
            }
        }
        BasicText(app.longFormat(t), Modifier.align(Alignment.CenterHorizontally).padding(top = 10.u), style = mt(11f, D.mute, 600, track = 1.3f), maxLines = 1)
    }
}

@Composable
private fun Tp(d: Float, g: Glyphs, color: Color, scale: Float, onTap: () -> Unit) {
    Box(Modifier.size(d.u).clip(CircleShape).tap(onTap), contentAlignment = Alignment.Center) { Icon(g, color, scale) }
}

/** The bar: touch anywhere on it to seek, and the times underneath it. */
@Composable
private fun Seek(app: AppState, wake: () -> Unit, modifier: Modifier = Modifier) {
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
                        wake()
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
                        wake()
                    }
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            Canvas(Modifier.fillMaxWidth().height(14.u)) {
                val h = 4f * uPx
                val y = (size.height - h) / 2f
                drawRoundRect(Color(0xFF2A2A2A), androidx.compose.ui.geometry.Offset(0f, y), Size(size.width, h), androidx.compose.ui.geometry.CornerRadius(h / 2))
                val w = size.width * frac
                drawRoundRect(Color.White, androidx.compose.ui.geometry.Offset(0f, y), Size(w, h), androidx.compose.ui.geometry.CornerRadius(h / 2))
                drawCircle(Color.White, 7f * uPx, androidx.compose.ui.geometry.Offset(w, size.height / 2f))
            }
        }
        Row(Modifier.fillMaxWidth()) {
            BasicText(duration(shown), style = mt(11.5f, D.mute).copy(fontFeatureSettings = "tnum"))
            Box(Modifier.weight(1f))
            BasicText("-" + duration((dur - shown).coerceAtLeast(0)), style = mt(11.5f, D.mute).copy(fontFeatureSettings = "tnum"))
        }
    }
}
