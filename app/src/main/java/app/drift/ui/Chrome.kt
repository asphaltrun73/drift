package app.drift.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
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
import app.drift.hold.Hold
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
    val acc = accent().color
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
            animate(from, 0f, animationSpec = tween(Motion.RUBBER, easing = RubberEase)) { v, _ -> value = v }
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

/**
 * Drift's button: a thin outlined circle with a glyph centred in it. Every circled control uses it
 * — the transport row, the way back, the heart — so they are all the same weight.
 */
@Composable
fun Ring(d: Float, g: Glyphs, color: Color, modifier: Modifier = Modifier, scale: Float = 1f, onTap: () -> Unit) {
    Box(
        modifier.size(d.u).border(1.6.u, color.copy(alpha = 0.55f), CircleShape).tap(onTap),
        contentAlignment = Alignment.Center,
    ) { Icon(g, color, scale * d / 58f * 1.1f) }
}

/**
 * The play/pause button with Sony's 3D turn: the triangle grows a shaded side, splits into two
 * wedges, and the wedges' faces narrow until only the sides remain as the pause bars — drawn in
 * Sony's own 192-unit frame, as in Alchemy. A tap flashes a soft glow inside the ring.
 *
 * The same button on Now Playing and on home, so the two read as one control; [onTap] is what
 * changes (play/pause there, open Now Playing here).
 */
@Composable
fun SonyPlay(
    app: AppState, sizeU: Float, color: Color = D.txt, modifier: Modifier = Modifier,
    /** The thin circle around it; without it the mark stands on its own. */
    ring: Boolean = true,
    /** Rounds the mark's own corners, in Sony's 192-unit frame (0 keeps them sharp). */
    corner: Float = 0f,
    onTap: (() -> Unit)? = null,
) {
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
        modifier.size(sizeU.u).then(if (ring) Modifier.clip(CircleShape) else Modifier).clickable(interactionSource = null, indication = null) {
            if (Hold.refuse()) return@clickable
            if (onTap != null) onTap() else app.press(Key.PlayPause)
            scope.launch { glow.snapTo(0f); glow.animateTo(1f, tween(620, easing = GlowEase)) }
        }
    ) {
        val g = glow.value
        if (g > 0f && g < 1f) drawGlow(g, color)
        if (ring) drawCircle(color, size.minDimension / 2f - ringPx / 2f, style = Stroke(ringPx))
        drawSonyPlayPause(turn.value, color, corner)
    }
}

private val GlowEase = CubicBezierEasing(0.2f, 0.7f, 0.3f, 1f)

/** The pressed glow: grows from a quarter size and fades. */
private fun DrawScope.drawGlow(p: Float, color: Color) {
    val (op, sc) = when {
        p < 0.18f -> (p / 0.18f) to (0.25f + 0.65f * (p / 0.18f))
        p < 0.42f -> 1f to (0.9f + 0.1f * ((p - 0.18f) / 0.24f))
        else -> (1f - (p - 0.42f) / 0.58f) to 1f
    }
    val r = size.minDimension / 2f * sc
    drawCircle(
        Brush.radialGradient(listOf(color.copy(alpha = 0.6f), color.copy(alpha = 0.3f), color.copy(alpha = 0.12f)), center, r),
        r, alpha = op,
    )
}

private fun clamp01(x: Float) = x.coerceIn(0f, 1f)
private fun sm(x: Float): Float { val c = clamp01(x); return c * c * (3f - 2f * c) }

private fun DrawScope.drawSonyPlayPause(t: Float, fg: Color, round: Float = 0f) {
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
    val side = androidx.compose.ui.graphics.lerp(fg.copy(alpha = 0.78f), fg, p3)
    val face = androidx.compose.ui.graphics.lerp(fg, fg.copy(alpha = 0.87f), 0.2f + 0.5f * p2)
    scale(k, k, Offset.Zero) {
        fun prism(x: Float) {
            if (rw > 0.5f) {
                val box = androidx.compose.ui.geometry.Size(rw, bot - top)
                if (round > 0f) drawRoundRect(side, Offset(x, top), box, androidx.compose.ui.geometry.CornerRadius(minOf(round, rw / 2f)))
                else drawRect(side, Offset(x, top), box)
            }
            if (tw > 0.5f) {
                val p = Path().apply { moveTo(x + rw, top); lineTo(x + rw + tw, mid); lineTo(x + rw, bot); close() }
                drawPath(p, face)
                // A stroke with round joins takes the sharpness off the tip and the two back corners.
                if (round > 0f) drawPath(p, face, style = Stroke(round, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            if (rw > 1f && tw > 1f) drawLine(Color.Black.copy(alpha = 0.18f), Offset(x + rw, top), Offset(x + rw, bot), 1.4f)
        }
        if (p2 > 0f) prism(apexB - rw - tw)
        prism(apexA - rw - tw)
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
    val acc = accent()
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
    val acc = accent()
    val x by animateFloatAsState(if (on) 1f else 0f, tween(Motion.SHEET, easing = Glide), label = "sw")
    Box(
        modifier.size(42.u, 24.u).clip(RoundedCornerShape(12.u))
            .background(androidx.compose.ui.graphics.lerp(D.ink3, acc.color, x))
            .clickable(interactionSource = null, indication = null) { if (!app.drift.hold.Hold.refuse()) onClick() }
    ) {
        Box(Modifier.offset((3f + 18f * x).u, 3.u).size(18.u).clip(CircleShape).background(Color.White))
    }
}

private val LOSSLESS = listOf("FLAC", "WAV", "DSD", "ALAC", "AIFF", "APE")

/**
 * A song's format and quality, on the right of its row: the accent for anything lossless, the same
 * accent half-lit for a compressed file, so the good copies stand out without the list turning
 * into a table.
 */
@Composable
fun Spec(label: String, modifier: Modifier = Modifier) {
    val acc = accent().color
    val lossless = LOSSLESS.any { label.startsWith(it) }
    BasicText(
        label, modifier,
        style = mt(10.5f, if (lossless) acc else acc.copy(alpha = 0.66f), 700, track = 0.5f)
            .copy(fontFeatureSettings = "tnum"),
        maxLines = 1,
    )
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
    right: String? = null, spec: String? = null, titleColor: Color = D.txt,
    trailing: (@Composable () -> Unit)? = null,
    onLong: (() -> Unit)? = null, onTap: (() -> Unit)?,
) {
    Row(
        Modifier.fillMaxWidth().tapHold(onTap, onLong).padding(vertical = 9.u),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.u),
    ) {
        if (art != null) AlbumArt(lib, art, 46f, Modifier.clip(RoundedCornerShape(6.u)))
        Column(Modifier.weight(1f)) {
            BasicText(title, style = dq(22f, titleColor, track = -0.3f, lh = 1.15f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub != null) BasicText(sub, style = dq(13f, D.mute, lh = 1.3f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (spec != null || right != null) {
            Column(horizontalAlignment = Alignment.End) {
                if (spec != null) Spec(spec)
                if (right != null) {
                    BasicText(
                        right, Modifier.padding(top = if (spec != null) 3.u else 0.u),
                        style = mt(12.5f, D.mute).copy(fontFeatureSettings = "tnum"), maxLines = 1,
                    )
                }
            }
        }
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
    val show = t != null && !app.npOpen && !app.homeOpen
    val gone by animateFloatAsState(if (show) 0f else 1f, tween(Motion.MINI, easing = Glide), label = "mini")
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
    if (!Hold.refuse()) onTap()
}

/**
 * A row's tap and its long press (a song's context menu), with a tick of haptic feedback when the
 * press takes. Either may be absent; with neither, the row is only drawn.
 */
@Composable
fun Modifier.tapHold(onTap: (() -> Unit)?, onLong: (() -> Unit)?): Modifier {
    if (onTap == null && onLong == null) return this
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    return this.pressTilt().combinedClickable(
        interactionSource = null, indication = null,
        onLongClick = if (onLong == null) null else ({
            if (!Hold.refuse()) {
                haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                onLong()
            }
        }),
    ) { if (!Hold.refuse()) onTap?.invoke() }
}

