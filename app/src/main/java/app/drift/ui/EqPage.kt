package app.drift.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import app.drift.AppState
import app.drift.audio.Eq
import app.drift.hold.Hold
import app.drift.nav.EqScreen
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin

/*
 * The equalizer, as a Drift page: an on/off switch, the presets as a row of light words, the
 * response graph (touch a band, drag it up or down), knobs for preamp, bass, treble, balance and
 * width, then the limiter and parametric switches. Parametric adds frequency, Q and gain knobs for
 * the selected band. Everything square: no rounded corners, flat strokes.
 */

private const val GRAPH_W = 336f
private const val GRAPH_H = 164f
private const val KNOB = 58f

private fun db(v: Float): String = (if (v > 0) "+" else if (v < 0) "−" else "") + "%.1f".format(abs(v))
private fun hz(f: Float): String = if (f >= 1000f) "%.1f kHz".format(f / 1000f) else "${Math.round(f)} Hz"
private fun hzShort(f: Float): String = if (f >= 1000f) (if (f >= 10000f) "${Math.round(f / 1000f)}k" else "%.1fk".format(f / 1000f)) else "${Math.round(f)}"

@Composable
fun EqPage(app: AppState, sc: EqScreen) {
    val tone = LocalTone.current
    val eq = app.eq
    Column(Modifier.fillMaxSize().verticalScroll(sc.scroll).padding(bottom = 24.u)) {
        AppTitle("drift")
        Row(Modifier.fillMaxWidth().padding(end = 22.u), verticalAlignment = Alignment.CenterVertically) {
            BasicText(
                "equalizer", Modifier.weight(1f).turn().padding(start = 20.u),
                style = mt(46f, tone.fg, 300, track = -1.5f, lh = 1.1f), maxLines = 1, softWrap = false,
            )
            MetroSwitch(eq.enabled, Modifier.turn()) { eq.switchEq(!eq.enabled) }
        }
        Presets(app)
        Graph(app, sc.band) { sc.band = it }
        Row(Modifier.turn().fillMaxWidth().padding(horizontal = 6.u, vertical = 4.u)) {
            for (k in mainKnobs(app)) Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { Knob(k) }
        }
        if (eq.parametric) {
            BasicText(
                "band ${sc.band + 1} · ${hz(eq.bandFreq(sc.band))}", Modifier.turn().padding(start = 22.u, top = 10.u),
                style = mt(13f, LocalAccent.current.color, 600, track = 0.5f),
            )
            Row(Modifier.turn().fillMaxWidth().padding(horizontal = 6.u, vertical = 4.u), horizontalArrangement = Arrangement.SpaceEvenly) {
                for (k in bandKnobs(app, sc.band)) Knob(k)
            }
        }
        Spacer(Modifier.height(8.u))
        SwitchRow("limiter", "no clipping on boosts", eq.limiter) { eq.switchLimiter(!eq.limiter) }
        SwitchRow("parametric", "frequency and Q for each band", eq.parametric) { eq.switchParametric(!eq.parametric) }
    }
}

// ------------------------------------------------------------------------------------ presets

/** Presets as light words in a sideways row; the current one is in the accent. */
@Composable
private fun Presets(app: AppState) {
    val tone = LocalTone.current
    val acc = LocalAccent.current
    val names = remember { Eq.PRESETS.keys.toList() + Eq.CUSTOM }
    val state = rememberLazyListState(names.indexOf(app.eq.preset).coerceAtLeast(0))
    // Editing a built-in makes Custom 1 current: bring it into view if it's off screen.
    LaunchedEffect(app.eq.preset) {
        val i = names.indexOf(app.eq.preset)
        val info = state.layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.index == i }
        val inView = item != null && item.offset >= info.viewportStartOffset && item.offset + item.size <= info.viewportEndOffset
        if (!inView) state.animateScrollToItem(i.coerceAtLeast(0))
    }
    LazyRow(
        Modifier.turn().fillMaxWidth().padding(top = 4.u, bottom = 8.u),
        state = state,
        contentPadding = PaddingValues(horizontal = 22.u),
        horizontalArrangement = Arrangement.spacedBy(18.u),
    ) {
        items(names) { n ->
            val on = app.eq.preset == n
            BasicText(
                n.lowercase(), Modifier.tap { app.eq.choose(n) },
                style = mt(22f, if (on) acc.color else tone.dim, 300, lh = 1.3f), maxLines = 1, softWrap = false,
            )
        }
    }
}

@Composable
private fun SwitchRow(name: String, note: String, on: Boolean, onClick: () -> Unit) {
    val tone = LocalTone.current
    Row(
        Modifier.turn().fillMaxWidth().padding(start = 22.u, end = 22.u, top = 8.u, bottom = 6.u).tap(onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            BasicText(name, style = mt(24f, tone.fg, 300, lh = 1.2f), maxLines = 1)
            BasicText(note, style = mt(13f, tone.dim), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        MetroSwitch(on, onClick = onClick)
    }
}

// ------------------------------------------------------------------------------------ graph

/** Graph geometry in pixels (336 × 164; plot from x 22 to 322, +12 dB at 10, −12 dB at 142). */
private class GraphGeo(val u: Float) {
    val x0 = 22 * u
    val x1 = (GRAPH_W - 14) * u
    val top = 10 * u
    val bot = (GRAPH_H - 22) * u
    fun x(f: Double) = x0 + (ln(f / 20.0) / ln(1000.0)).toFloat() * (x1 - x0)
    fun y(d: Float) = top + (bot - top) * (12f - d) / 24f
    fun db(y: Float) = 12f - (y - top) / (bot - top) * 24f
}

@Composable
private fun Graph(app: AppState, sel: Int, onSelect: (Int) -> Unit) {
    val tone = LocalTone.current
    val accent = LocalAccent.current
    val eq = app.eq
    val uPx = LocalK.current * LocalDensity.current.density
    val measurer = rememberTextMeasurer()
    val live = eq.snapshot()
    val response = remember(live.gains.contentHashCode(), live.freqs.contentHashCode(), live.qs.contentHashCode(), live.preampDb, live.bassDb, live.trebleDb) { Eq.response(live) }
    val scaleStyle = mt(9f, tone.dim2)
    val labelStyle = mt(10f, tone.dim)
    val labelSel = mt(10f, tone.fg, 600)
    val selNow = androidx.compose.runtime.rememberUpdatedState(sel)

    Canvas(
        Modifier
            .turn()
            .padding(horizontal = 12.u)
            .size(GRAPH_W.u, GRAPH_H.u)
            .pointerInput(Unit) {
                // Touch picks the nearest band; dragging sets its gain.
                awaitEachGesture {
                    val down = awaitFirstDown()
                    if (Hold.refuse()) return@awaitEachGesture
                    val g = GraphGeo(uPx)
                    val b = (0 until 10).minBy { abs(g.x(eq.bandFreq(it).toDouble()) - down.position.x) }
                    onSelect(b)
                    down.consume()
                    var moved = false
                    while (true) {
                        val e = awaitPointerEvent()
                        val c = e.changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) break
                        if (!moved && abs(c.position.y - down.position.y) > viewConfiguration.touchSlop / 2) moved = true
                        if (moved) eq.changeGain(b, g.db(c.position.y))?.let { app.showToast("$it copied to Custom 1") }
                        c.consume()
                    }
                }
            }
    ) {
        val g = GraphGeo(uPx)
        for (d in listOf(12f, 6f, 0f, -6f, -12f)) {
            val y = g.y(d)
            drawLine(if (d == 0f) tone.dim2 else tone.fill, Offset(g.x0, y), Offset(g.x1, y), 1f * uPx)
            label(measurer, if (d > 0) "+${d.toInt()}" else d.toInt().toString(), scaleStyle, g.x0 - 4 * uPx, y + 3 * uPx, end = true)
        }
        val on = eq.enabled
        val line = Path()
        val area = Path()
        val y0 = g.y(0f)
        Eq.CURVE_F.forEachIndexed { i, f ->
            val x = g.x(f)
            val y = g.y(response[i].toFloat().coerceIn(-13f, 13f))
            if (i == 0) { line.moveTo(x, y); area.moveTo(x, y0); area.lineTo(x, y) } else { line.lineTo(x, y); area.lineTo(x, y) }
        }
        area.lineTo(g.x(Eq.CURVE_F.last()), y0); area.close()
        drawPath(area, accent.color.copy(alpha = if (on) 0.22f else 0.07f))
        drawPath(line, accent.color.copy(alpha = if (on) 1f else 0.35f), style = Stroke(2.5f * uPx))

        val s = selNow.value
        for (b in 0 until 10) {
            val f = live.freqs[b]
            val cx = g.x(f.toDouble())
            val cy = g.y(live.gains[b])
            val isSel = b == s
            // Square handles: filled accent when selected, outlined otherwise.
            val h = (if (isSel) 13f else 10f) * uPx
            val tl = Offset(cx - h / 2, cy - h / 2)
            if (isSel) drawRect(accent.color, tl, Size(h, h))
            else { drawRect(tone.bg, tl, Size(h, h)); drawRect(tone.fg, tl, Size(h, h), style = Stroke(2f * uPx)) }
            label(measurer, if (eq.parametric) hzShort(f) else Eq.LABELS[b], if (isSel) labelSel else labelStyle, cx, (GRAPH_H - 6) * uPx, center = true)
        }
    }
}

/** Text placed by its baseline, like SVG text. */
private fun DrawScope.label(m: TextMeasurer, s: String, style: TextStyle, x: Float, baseline: Float, end: Boolean = false, center: Boolean = false) {
    val r = m.measure(s, style)
    val left = when { end -> x - r.size.width; center -> x - r.size.width / 2f; else -> x }
    drawText(r, topLeft = Offset(left, baseline - r.firstBaseline))
}

// ------------------------------------------------------------------------------------ knobs

private class KnobSpec(
    val id: String, val name: String, val value: Float, val min: Float, val max: Float, val def: Float,
    val fmt: (Float) -> String, val log: Boolean = false, val set: (Float) -> Unit,
)

private fun mainKnobs(app: AppState): List<KnobSpec> {
    val eq = app.eq
    return listOf(
        KnobSpec("pre", "preamp", eq.preamp, Eq.PRE_MIN, Eq.PRE_MAX, 0f, ::db) { eq.changePreamp(it) },
        KnobSpec("bass", "bass", eq.bass, -12f, 12f, 0f, ::db) { eq.changeBass(it) },
        KnobSpec("treble", "treble", eq.treble, -12f, 12f, 0f, ::db) { eq.changeTreble(it) },
        KnobSpec("bal", "balance", eq.balance.toFloat(), -100f, 100f, 0f, { v -> val r = Math.round(v); if (r == 0) "C" else (if (r < 0) "L" else "R") + abs(r) }) { eq.changeBalance(it) },
        KnobSpec("width", "width", eq.width.toFloat(), 0f, 200f, 100f, { "${Math.round(it)}%" }) { eq.changeWidth(it) },
    )
}

private fun bandKnobs(app: AppState, b: Int): List<KnobSpec> {
    val eq = app.eq
    return listOf(
        KnobSpec("freq$b", "frequency", eq.freqs[b], Eq.F_MIN, Eq.F_MAX, Eq.BANDS[b].toFloat(), ::hz, log = true) { eq.changeFreq(b, it) },
        KnobSpec("q$b", "Q", eq.qs[b], Eq.Q_MIN, Eq.Q_MAX, Eq.Q, { "%.2f".format(it) }) { eq.changeQ(b, it) },
        KnobSpec("gain$b", "gain", eq.gains[b], -12f, 12f, 0f, ::db) { v -> eq.changeGain(b, v)?.let { app.showToast("$it copied to Custom 1") } },
    )
}

/** A flat knob: a 270° track with the value in the accent and a pointer. Drag up or down; double-tap resets. */
@Composable
private fun Knob(k: KnobSpec) {
    val tone = LocalTone.current
    val accent = LocalAccent.current
    val uPx = LocalK.current * LocalDensity.current.density
    val spec = androidx.compose.runtime.rememberUpdatedState(k)
    val lastTap = remember { mutableLongStateOf(0L) }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(
            Modifier
                .size(KNOB.u)
                .pointerInput(k.id) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        if (Hold.refuse()) return@awaitEachGesture
                        down.consume()
                        val s = spec.value
                        if (down.uptimeMillis - lastTap.longValue < 300) { s.set(s.def); lastTap.longValue = 0L; return@awaitEachGesture }
                        lastTap.longValue = down.uptimeMillis
                        val v0 = s.value
                        while (true) {
                            val e = awaitPointerEvent()
                            val c = e.changes.firstOrNull { it.id == down.id } ?: break
                            if (!c.pressed) break
                            val d = (down.position.y - c.position.y) / (160f * uPx)
                            val v = if (s.log) v0 * 2f.pow(d * 4f) else v0 + d * (s.max - s.min)
                            s.set(v.coerceIn(s.min, s.max))
                            c.consume()
                        }
                    }
                }
        ) {
            val f = if (k.log) (ln(k.value / k.min) / ln(k.max / k.min)).coerceIn(0f, 1f) else ((k.value - k.min) / (k.max - k.min)).coerceIn(0f, 1f)
            drawKnob(f, tone.fill, tone.fg, accent.color, uPx)
        }
        BasicText(k.fmt(k.value), style = mt(15f, tone.fg, 300).copy(fontFeatureSettings = "tnum"), maxLines = 1)
        BasicText(k.name, style = mt(11f, tone.dim), maxLines = 1)
    }
}

private fun DrawScope.drawKnob(f: Float, track: Color, fg: Color, acc: Color, u: Float) {
    val c = Offset(size.width / 2, size.height / 2)
    val r = 23 * u
    val box = Size(2 * r, 2 * r)
    val tl = Offset(c.x - r, c.y - r)
    val stroke = Stroke(5 * u, cap = StrokeCap.Butt)
    drawArc(track, -225f, 270f, false, tl, box, style = stroke)
    if (f > 0.001f) drawArc(acc, -225f, 270f * f, false, tl, box, style = stroke)
    val a = (-135f + 270f * f - 90f) * PI.toFloat() / 180f
    drawLine(fg, Offset(c.x + 6 * u * cos(a), c.y + 6 * u * sin(a)), Offset(c.x + 17 * u * cos(a), c.y + 17 * u * sin(a)), 3f * u, cap = StrokeCap.Butt)
}
