package app.drift.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import app.drift.AppState
import app.drift.hold.Hold
import app.drift.nav.CoverScreen
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign
import app.drift.albumCards
import app.drift.artistCards
import app.drift.askNewList
import app.drift.playlistCards
import app.drift.nav.Flow

/*
 * Cover flow: the albums stand in a row you swipe through, each one turned away from the front and
 * mirrored in the floor. The geometry is Alchemy's (perspective 700, 64° turn, pushed back 40 u,
 * reflection at 28 %) and the words are Drift's: Questrial, lowercase, no panel behind them.
 *
 * Tap the front cover and it squares up, flies at you and turns over onto its black back — and the
 * album's page is underneath.
 */

private const val PERSPECTIVE = 700f
/** The flight at the viewer, and the same distance back again. */
private const val FLY_MS = 560
private val FlyEase = CubicBezierEasing(0.55f, 0f, 0.85f, 0.35f)
private val FlyBack = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)

/** One card standing in the row: what it shows, and what happens when it is tapped or held. */
class FlowCard(
    val key: Long,
    val art: app.drift.data.Track?,
    val image: android.net.Uri?,
    /** An artist's own picture, when one has been fetched for them. */
    val photo: java.io.File? = null,
    val title: String,
    val sub: String,
    val onLong: (() -> Unit)? = null,
    val onOpen: () -> Unit,
)

@Composable
fun CoverPage(app: AppState, sc: CoverScreen) {
    val cards = when (sc.flow) {
        Flow.Albums -> app.albumCards()
        Flow.Artists -> app.artistCards()
        Flow.Playlists -> app.playlistCards()
    }
    if (cards.isEmpty()) {
        Box(Modifier.fillMaxSize().background(D.bg), contentAlignment = Alignment.Center) {
            BasicText(sc.flow.none, style = dq(22f, D.mute))
        }
        return
    }
    CoverFlowBody(app, sc, cards)
}

@Composable
private fun CoverFlowBody(app: AppState, sc: CoverScreen, albums: List<FlowCard>) {
    val acc = accent()
    val scope = rememberCoroutineScope()
    // Coming back, the page starts where the flight ended — the cover turned over and filling the
    // screen — so there is no frame of the row before it settles.
    val back = sc.flewInto >= 0
    val fly = remember { Animatable(if (back) 1f else 0f) }   // 0..1 while the front cover flies at you
    val others = remember { Animatable(if (back) 0f else 1f) } // everything else fades out during a fly
    var flyIndex by remember { mutableIntStateOf(sc.flewInto) }

    // Coming back from the album: the cover is still turned over and filling the screen, so it
    // turns back and settles into the row — the same movement, run backwards.
    // Keyed on the page, not on the flag: clearing the flag would otherwise restart this effect
    // and cancel the very animation it started.
    LaunchedEffect(Unit) {
        if (!sc.returning) return@LaunchedEffect
        sc.returning = false
        val i = sc.flewInto
        if (i < 0) return@LaunchedEffect
        flyIndex = i
        fly.snapTo(1f); others.snapTo(0f)
        launch { others.animateTo(1f, tween(Motion.SWAP)) }
        fly.animateTo(0f, tween(FLY_MS, easing = FlyBack))
        flyIndex = -1
        sc.flewInto = -1
    }
    val target = remember { androidx.compose.runtime.mutableFloatStateOf(sc.pos) }
    val centre by remember { derivedStateOf { sc.pos.roundToInt().coerceIn(0, albums.lastIndex) } }

    // Ease towards the target at a fixed rate whatever the frame time, so a slow frame never jumps.
    LaunchedEffect(Unit) {
        snapshotFlow { target.floatValue }.collectLatest { to ->
            var last = 0L
            while (abs(to - sc.pos) > 0.001f) {
                withFrameNanos { now ->
                    val dt = if (last == 0L) 16.67f else (now - last) / 1e6f
                    last = now
                    sc.pos += (to - sc.pos) * (1f - (1f - 0.18f).pow(dt / 16.67f))
                }
            }
            sc.pos = to
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(D.bg)) {
        val density = LocalDensity.current.density
        val uPx = LocalK.current * density
        val w = 230f * uPx
        val side = 0.58f
        val gap = 0.2f
        val cx = constraints.maxWidth / 2f
        val cy = constraints.maxHeight * 0.42f
        val step = w * 0.42f                              // pixels of drag per album

        Box(
            Modifier.fillMaxSize().pointerInput(albums.size, w) {
                val slop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown()
                    // The corners belong to the words written there, not to the row.
                    if (down.position.y < 72f * uPx) return@awaitEachGesture
                    if (Hold.refuse() || flyIndex >= 0) return@awaitEachGesture
                    val vt = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }
                    val p0 = sc.pos
                    var moved = false
                    while (true) {
                        val ev = awaitPointerEvent()
                        val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) break
                        if (c.isConsumed && !moved) return@awaitEachGesture      // the edge swipe took it
                        vt.addPosition(c.uptimeMillis, c.position)
                        val dx = c.position.x - down.position.x
                        if (!moved && abs(dx) > slop) moved = true
                        if (moved) {
                            c.consume()
                            val p = (p0 - dx / step).coerceIn(-0.4f, albums.lastIndex + 0.4f)
                            sc.pos = p; target.floatValue = p
                        }
                    }
                    if (moved) {
                        val v = vt.calculateVelocity().x / 1000f                  // px per ms
                        target.floatValue = (sc.pos - v * 260f / step).roundToInt().coerceIn(0, albums.lastIndex).toFloat()
                        return@awaitEachGesture
                    }
                    // A tap: the front cover opens its album; a side one comes forward first.
                    val x = down.position.x - cx
                    val y = down.position.y - cy
                    val front = sc.pos.roundToInt()
                    val i = if (abs(x) <= w / 2f && abs(y) <= w / 2f) front
                    else (front + sign(x).toInt() * (1 + max(0f, (abs(x) - w / 2f) / (gap * w)).toInt())).coerceIn(0, albums.lastIndex)
                    if (i == front && abs(sc.pos - front) < 0.05f && abs(y) <= w / 2f) {
                        flyIndex = i
                        sc.flewInto = i
                        scope.launch {
                            launch { others.animateTo(0f, tween(Motion.SWAP)) }
                            fly.snapTo(0f)
                            fly.animateTo(1f, tween(FLY_MS, easing = FlyEase))
                            // The cover is edge-on black and filling the screen: the album's page
                            // takes over from there with no slide of its own.
                            albums[i].onOpen()
                        }
                    } else target.floatValue = i.toFloat()
                }
            }
        ) {
            // Far covers first, the front one last (on top); the order only changes with the centre.
            val visible = (max(0, centre - 7)..min(albums.lastIndex, centre + 7)).sortedByDescending { abs(it - centre) }
            for (i in visible) {
                key(albums[i].key) {
                    Box(
                        Modifier
                            .offset { IntOffset((cx - w / 2f).roundToInt(), (cy - w / 2f).roundToInt()) }
                            .size(with(LocalDensity.current) { w.toDp() })
                            .graphicsLayer {
                                val d = i - sc.pos
                                val ad = abs(d)
                                val t = min(ad, 1f)
                                val s = sign(d)
                                var tx = s * (side * t + max(0f, ad - 1f) * gap) * w
                                var z = -t * 40f
                                var rot = s * 64f * t
                                var sc2 = 1f - 0.12f * t
                                var a = if (ad > 6.5f) 0f else 1f
                                if (i == flyIndex) {
                                    val f = fly.value
                                    if (f < 0.2f) {
                                        val e = f / 0.2f
                                        tx *= 1f - e; z *= 1f - e; rot *= 1f - e; sc2 += (1.06f - sc2) * e
                                    } else {
                                        val e = (f - 0.2f) / 0.8f
                                        tx = 0f; z = 640f * e; rot = -180f * e; sc2 = 1.06f
                                    }
                                } else if (flyIndex >= 0) a *= others.value
                                val p = PERSPECTIVE / (PERSPECTIVE - z).coerceAtLeast(1f)
                                translationX = tx * p
                                scaleX = sc2 * p; scaleY = sc2 * p
                                rotationY = rot
                                // Android takes the camera distance in points (1/72 in).
                                cameraDistance = PERSPECTIVE * uPx / 72f
                                alpha = a
                                transformOrigin = TransformOrigin.Center
                            }
                    ) {
                        CoverCard(app, albums[i], w / uPx) { i == flyIndex && fly.value > 0.6f }
                    }
                }
            }
        }

        // Making one: the list page is still under music, but this is where playlists live now.
        if (sc.playlists) {
            // The same buttons an album page wears over its cover.
            Box(
                Modifier.align(Alignment.TopStart).padding(start = 16.u, top = 20.u)
                    .graphicsLayer { alpha = others.value }
            ) { Pill("New playlist", null, primary = true) { app.askNewList() } }
            Box(
                Modifier.align(Alignment.TopEnd).padding(end = 16.u, top = 20.u)
                    .graphicsLayer { alpha = others.value }
            ) { Pill("Edit", null, primary = true) { albums.getOrNull(sc.pos.roundToInt())?.onLong?.invoke() } }
        }

        // What the card in front is, in Drift's words.
        val al = albums[centre]
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 20.u, end = 20.u, bottom = 100.u)
                .graphicsLayer { alpha = others.value },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            BasicText(
                al.title.lowercase(), style = dq(26f, D.txt, track = -0.4f, lh = 1.1f, align = TextAlign.Center),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            BasicText(
                al.sub, Modifier.padding(top = 3.u), style = dq(13.5f, D.mute, lh = 1.3f, align = TextAlign.Center),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            BasicText(
                "${centre + 1} / ${albums.size}", Modifier.padding(top = 8.u),
                style = mt(11f, acc.color, 600, track = 1.4f, align = TextAlign.Center), maxLines = 1,
            )
        }
    }
}

/** A card's face: the artist's own picture, the cover of one of its songs, or the one chosen for it. */
@Composable
private fun Face(lib: app.drift.data.Library, card: FlowCard, sizeU: Float, modifier: Modifier = Modifier) {
    val photo = card.photo
    val image = card.image
    if (photo != null) PhotoArt(photo, sizeU, modifier)
    else if (image != null) ImageArt(image, sizeU, modifier)
    else AlbumArt(lib, card.art, sizeU, modifier)
}

/** One cover with its reflection; once it has turned past edge-on, its black back shows. */
@Composable
private fun CoverCard(app: AppState, card: FlowCard, sizeU: Float, turned: () -> Boolean) {
    val lib = app.library.library
    Box(Modifier.fillMaxSize()) {
        Face(lib, card, sizeU, Modifier.clip(RoundedCornerShape(3.u)))
        // The floor: the bottom of the cover mirrored at 28 %, fading away from it.
        Box(
            Modifier.offset(y = sizeU.u).size(sizeU.u, (sizeU * 0.38f).u).clipToBounds()
                .graphicsLayer { alpha = if (turned()) 0f else 0.28f }
                .drawWithContent {
                    drawContent()
                    drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.8f to Color.Black, startY = 0f, endY = size.height))
                }
        ) {
            Face(lib, card, sizeU, Modifier.graphicsLayer { scaleY = -1f })
        }
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (turned()) 1f else 0f }.background(Color.Black))
    }
}
