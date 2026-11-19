package app.drift.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Velocity
import app.drift.AppState
import app.drift.Key
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

/* Pieces every Drift page shares. Sizes are the mockup's (docs/mockup/drift.html) in design units. */

/** The mockup's card / panel curve: quick start, soft landing. */
val Glide = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)

// ------------------------------------------------------------------------------------ giant title

/**
 * A main page's title: Inter 900 at 142 u, anchored past the top-left corner so about 40% of it is
 * cut off by the screen (`.mega`), with the last two or three letters in the accent. Place it in a
 * box at the page's top-left.
 */
@Composable
fun Mega(text: String, modifier: Modifier = Modifier) {
    val acc = LocalAccent.current.color
    val tail = remember(text, acc) {
        val n = (text.length / 2.5f).toInt().coerceIn(1, 3).coerceAtMost(text.length - 1)
        buildAnnotatedString {
            append(text.dropLast(n))
            withStyle(SpanStyle(color = acc)) { append(text.takeLast(n)) }
        }
    }
    BasicText(
        tail,
        modifier.wrapContentSize(unbounded = true, align = Alignment.TopStart).offset((-36).u, (-76).u),
        style = mt(142f, D.txt, 900, track = -0.06f * 142f, lh = 1f),
        maxLines = 1, softWrap = false,
    )
}

/** The old small caps title (kept for the EQ page until it is restyled). */
@Composable
internal fun AppTitle(s: String, modifier: Modifier = Modifier) {
    BasicText(s.uppercase(), modifier.padding(start = 16.u, top = 12.u), style = mt(11f, D.mute, 600, track = 1.3f), maxLines = 1)
}

/** "WREN ellery": an artist name with its last word in the accent (names of two or more words). */
fun nameText(name: String, accent: Color): AnnotatedString {
    val i = name.trimEnd().lastIndexOf(' ')
    if (i <= 0) return AnnotatedString(name)
    return buildAnnotatedString {
        append(name.substring(0, i + 1))
        withStyle(SpanStyle(color = accent)) { append(name.substring(i + 1)) }
    }
}

// ------------------------------------------------------------------------------------ rubber band

private val RubberEase = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)

/**
 * Overscroll that stretches: past the top or bottom, the content follows the finger with growing
 * resistance (up to [maxPx]), then drifts slowly back when let go (1.25 s).
 */
@Stable
class RubberBand(private val maxPx: Float, private val scope: CoroutineScope) : NestedScrollConnection {
    var value by mutableFloatStateOf(0f)
        private set
    private var raw = 0f
    private var job: Job? = null

    private fun damp(d: Float) = sign(d) * maxPx * (1f - 1f / (abs(d) * 0.6f / maxPx + 1f))
    private fun undamp(o: Float): Float {
        val a = (abs(o) / maxPx).coerceAtMost(0.995f)
        return sign(o) * (1f / (1f - a) - 1f) * maxPx / 0.6f
    }

    private fun grab() { if (job?.isActive == true) { job?.cancel(); raw = undamp(value) } }

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput) return Offset.Zero
        grab()
        if (raw == 0f || available.y == 0f || sign(available.y) == sign(raw)) return Offset.Zero
        // Pushing back towards the content: undo the stretch before the list scrolls again.
        val take = if (abs(available.y) >= abs(raw)) -raw else available.y
        raw += take
        value = damp(raw)
        return Offset(0f, take)
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput || available.y == 0f) return Offset.Zero
        raw += available.y
        value = damp(raw)
        return Offset(0f, available.y)
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (value == 0f) return Velocity.Zero
        release()
        return available
    }

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
        if (value != 0f) release()
        return Velocity.Zero
    }

    private fun release() {
        job?.cancel()
        val from = value
        raw = 0f
        job = scope.launch {
            animate(from, 0f, animationSpec = tween(1250, easing = RubberEase)) { v, _ -> value = v }
        }
    }
}

/**
 * Puts the rubber band on a whole page: anything that scrolls inside this element stretches *it*
 * when it runs out of list, so the giant title and the headings travel with the rows (and the part
 * of the title tucked past the corner comes into view). Put it on the page's root, outside any
 * scrolling modifier.
 */
@Composable
fun Modifier.rubber(): Modifier {
    val uPx = with(LocalDensity.current) { 1.u.toPx() }
    val scope = rememberCoroutineScope()
    val rb = remember(uPx) { RubberBand(260f * uPx, scope) }
    return this.nestedScroll(rb).graphicsLayer { translationY = rb.value }
}

/** A scrolling area with the rubber band: [content] fills the box and moves with the stretch. */
@Composable
fun Rubber(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.clipToBounds().rubber()) { Box(Modifier.fillMaxSize()) { content() } }
}

// ------------------------------------------------------------------------------------ circled icons

/** A circle with a play triangle or two pause bars, all in one heavy stroke (home's play button). */
@Composable
fun CirclePlay(playing: Boolean, sizeU: Float, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(sizeU.u)) {
        val s = size.width / 40f
        val w = 4.5f * s
        drawCircle(color, 17.75f * s, style = Stroke(w))
        if (playing) {
            drawLine(color, Offset(16f * s, 13f * s), Offset(16f * s, 27f * s), w, StrokeCap.Round)
            drawLine(color, Offset(24f * s, 13f * s), Offset(24f * s, 27f * s), w, StrokeCap.Round)
        } else {
            val p = Path().apply { moveTo(16.5f * s, 12.5f * s); lineTo(16.5f * s, 27.5f * s); lineTo(27.5f * s, 20f * s); close() }
            drawPath(p, color)
            drawPath(p, color, style = Stroke(w * 0.5f, join = StrokeJoin.Round))
        }
    }
}

/** A circle with a left arrow in the same heavy stroke (Now Playing's way back). */
@Composable
fun CircleBack(sizeU: Float, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(sizeU.u)) {
        val s = size.width / 40f
        val w = 2.6f * s
        drawCircle(color, 18.6f * s, style = Stroke(w))
        val p = Path().apply { moveTo(22f * s, 12.5f * s); lineTo(14.5f * s, 20f * s); lineTo(22f * s, 27.5f * s); moveTo(15f * s, 20f * s); lineTo(28f * s, 20f * s) }
        drawPath(p, color, style = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** Small line icons for buttons (24-unit viewBox, 2-unit stroke). */
object Line {
    val Back = Glyphs(16f, 16f, IconPart("M10 2.5L4.5 8l5.5 5.5", 2.2f))
    val Pin = Glyphs(24f, 24f, IconPart("M9 4h6l-1 5 3 3v2H7v-2l3-3zM12 14v6", 2f))
    val Shuffle = Ico.Shuffle
    val Play = Ico.Play
}

// ------------------------------------------------------------------------------------ controls

/** A rounded action button (`.actions button`): grey, or the accent for the main one. */
@Composable
fun Pill(label: String, icon: Glyphs?, primary: Boolean, iconScale: Float = 0.62f, onTap: () -> Unit) {
    val acc = LocalAccent.current
    val fg = if (primary) acc.ink else D.txt
    Row(
        Modifier.height(36.u).clip(RoundedCornerShape(18.u)).background(if (primary) acc.color else D.ink2)
            .tap(onTap).padding(horizontal = 14.u),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.u),
    ) {
        if (icon != null) Icon(icon, fg, iconScale)
        BasicText(label, style = dq(14f, fg))
    }
}

/** The on/off switch (`.sw`): a rounded track, grey or accent, with a white knob. */
@Composable
fun Sw(on: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val acc = LocalAccent.current
    val x by animateFloatAsState(if (on) 1f else 0f, tween(200, easing = Glide), label = "sw")
    Box(
        modifier.size(42.u, 24.u).clip(RoundedCornerShape(12.u))
            .background(androidx.compose.ui.graphics.lerp(D.ink3, acc.color, x))
            .clickable(interactionSource = null, indication = null) { if (!app.drift.hold.Hold.refuse()) onClick() }
    ) {
        Box(Modifier.offset((3f + 18f * x).u, 3.u).size(18.u).clip(CircleShape).background(Color.White))
    }
}

/** The small grey caps label (`.kick`). */
@Composable
fun Kick(s: String, modifier: Modifier = Modifier, color: Color = D.mute) {
    BasicText(s.uppercase(), modifier, style = dq(11.5f, color, track = 11.5f * 0.16f), maxLines = 1)
}

/** A list row (`.li`): optional cover, title over a grey line, optional time on the right. */
@Composable
fun RowLine(
    title: AnnotatedString, sub: String?, art: app.drift.data.Track?, lib: app.drift.data.Library,
    right: String? = null, titleColor: Color = D.txt, trailing: (@Composable () -> Unit)? = null, onTap: (() -> Unit)?,
) {
    Row(
        Modifier.fillMaxWidth().then(if (onTap != null) Modifier.tap(onTap) else Modifier).padding(vertical = 9.u),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.u),
    ) {
        if (art != null) AlbumArt(lib, art, 46f, Modifier.clip(RoundedCornerShape(6.u)))
        Column(Modifier.weight(1f)) {
            BasicText(title, style = dq(22f, titleColor, track = -0.3f, lh = 1.15f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub != null) BasicText(sub, style = dq(13f, D.mute, lh = 1.3f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (right != null) BasicText(right, style = mt(12.5f, D.mute).copy(fontFeatureSettings = "tnum"))
        trailing?.invoke()
    }
}

// ------------------------------------------------------------------------------------ mini player

/**
 * Always at the bottom (except on Now Playing): cover, song, artist, play/pause and next, on the
 * same pitch black as everything else, flush with the bottom edge. Tap it for Now Playing.
 */
@Composable
fun MiniPlayer(app: AppState, modifier: Modifier = Modifier) {
    val t = app.player.current
    val show = t != null && !app.npOpen
    val gone by animateFloatAsState(if (show) 0f else 1f, tween(300, easing = Glide), label = "mini")
    if (t == null || gone >= 1f) return
    val uPx = with(LocalDensity.current) { 1.u.toPx() }
    Row(
        modifier.fillMaxWidth().height(69.u)
            .graphicsLayer { translationY = 80f * uPx * gone; alpha = 1f - gone }
            .background(D.bg)
            .clickable(interactionSource = null, indication = null) {}
            .padding(horizontal = 14.u),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.u),
    ) {
        Row(
            Modifier.weight(1f).tap { app.openNowPlaying() },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.u),
        ) {
            AlbumArt(app.library.library, t, 40f, Modifier.clip(RoundedCornerShape(7.u)))
            Column(Modifier.weight(1f)) {
                BasicText(t.title, style = dq(16f, D.txt, lh = 1.2f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                BasicText(t.artist, style = dq(12.5f, D.mute, lh = 1.3f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        val playing = app.player.isPlaying
        Box(Modifier.size(40.u).tap { app.press(Key.PlayPause) }, contentAlignment = Alignment.Center) {
            Icon(if (playing) Ico.Pause else Ico.Play, D.txt, 0.68f, Modifier.offset(x = if (playing) 0.u else 1.u))
        }
        Box(Modifier.size(40.u).tap { app.press(Key.Next) }, contentAlignment = Alignment.Center) {
            Icon(Ico.Next, D.txt, 0.78f)
        }
    }
}

/** A tap with no ripple (Drift's feedback is the press tilt). Refused while HOLD is on. */
fun Modifier.tap(onTap: () -> Unit): Modifier = this.pressTilt().clickable(interactionSource = null, indication = null) {
    if (!app.drift.hold.Hold.refuse()) onTap()
}

/** Text style shorthand for a grey line. */
@Composable
fun muteStyle(size: Float = 12f): TextStyle = mt(size, D.mute)
