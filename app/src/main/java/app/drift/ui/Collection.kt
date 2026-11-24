package app.drift.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import app.drift.AppState
import app.drift.data.Quality
import app.drift.Entry
import app.drift.nav.Pivot
import app.drift.nav.PivotScreen
import app.drift.pivotEntries
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/*
 * Music: the giant "music" past the top-left corner, the headings row under it (the current one at
 * the left margin, earlier ones off the left edge, later ones trailing off the right), and the list.
 * Swipe the list sideways for the next heading: the row follows at 0.8× and the title at 0.24×.
 */

private const val BODY_TOP = 126f

@Composable
fun PivotPage(app: AppState, sc: PivotScreen) {
    val uPx = with(LocalDensity.current) { 1.u.toPx() }
    val all = Pivot.entries
    val n = all.size
    val lib = app.library.library
    val status = app.library.status
    val item = sc.item
    val entries = remember(item, lib, status, app.quality, app.ratings.version.intValue) { app.pivotEntries(item) }
    val grid = sc.scrolls.getValue(item)
    val scope = rememberCoroutineScope()

    // The headings row: x of each heading, measured; the row slides so the current one sits at 16 u.
    val tabX = remember { mutableStateMapOf<Pivot, Float>() }
    val base = remember { Animatable(0f) }
    var placed by remember { mutableStateOf(false) }
    val target = 16f * uPx - (tabX[item] ?: 0f)
    LaunchedEffect(target, tabX.size) {
        if (tabX.size < n) return@LaunchedEffect
        if (!placed) { base.snapTo(target); placed = true } else base.animateTo(target, tween(Motion.TAB, easing = Glide))
    }
    val drag = remember { Animatable(0f) }     // the finger's sideways travel, px

    // The whole page stretches on overscroll — title, headings and rows together — so pulling down
    // at the top of a list brings the tucked-away top of "music" into view.
    Box(Modifier.fillMaxSize().rubber()) {
        // The giant title stays put while the headings and rows swipe sideways under it: it is the
        // page's name, not part of the list, and moving it with every swipe only read as jitter.
        Mega("music")
        Row(
            Modifier.padding(top = 74.u).wrapContentWidth(unbounded = true, align = Alignment.Start)
                .graphicsLayer { translationX = base.value + drag.value * 0.8f; alpha = if (placed) 1f else 0f },
            horizontalArrangement = Arrangement.spacedBy(18.u),
        ) {
            for (p in all) {
                val on by animateFloatAsState(if (p == item) 1f else 0f, tween(Motion.SWAP), label = "tab")
                BasicText(
                    p.label.uppercase(),
                    Modifier.onPlaced { tabX[p] = it.positionInParentX() }.tap {
                        val fwd = p.ordinal > item.ordinal
                        sc.go(p, if (fwd) 1 else -1)
                    },
                    style = mt(30f, androidx.compose.ui.graphics.lerp(D.off, D.txt, on), 700, track = -0.9f, lh = 1.2f),
                    maxLines = 1, softWrap = false,
                )
            }
        }
        // Search had no way in at all until now: the same button the playlists wear, and beside it
        // the quality filter, which lights up while the shelves are narrowed.
        Row(
            Modifier.align(Alignment.TopEnd).padding(end = 16.u, top = 18.u),
            horizontalArrangement = Arrangement.spacedBy(8.u),
        ) {
            Pill(app.quality.short, null, primary = app.quality != Quality.All) { app.qualitySheet() }
            Pill("Search", Ico.Search, primary = false, iconScale = 0.9f) { app.openSearch() }
        }
        Box(
            Modifier.fillMaxSize().padding(top = BODY_TOP.u)
                .pointerInput(sc) {
                    val slop = 10f * uPx
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val vt = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }
                        var dx = 0f
                        var dy = 0f
                        var locked = false
                        while (true) {
                            val ev = awaitPointerEvent(PointerEventPass.Initial)
                            val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (!c.pressed) break
                            if (c.isConsumed && !locked) return@awaitEachGesture     // the edge swipe took it
                            dx += c.position.x - c.previousPosition.x
                            dy += c.position.y - c.previousPosition.y
                            vt.addPosition(c.uptimeMillis, c.position)
                            if (!locked) {
                                if (abs(dy) > slop && abs(dy) >= abs(dx)) return@awaitEachGesture
                                if (abs(dx) > slop) locked = true
                            }
                            if (locked) { c.consume(); scope.launch { drag.snapTo(dx) } }
                        }
                        if (!locked) return@awaitEachGesture
                        val vel = vt.calculateVelocity().x / uPx / 1000f
                        val dir = if (dx < 0) 1 else -1
                        val cur = sc.item.ordinal
                        val go = (abs(dx / uPx) > 60f || abs(vel) > 0.4f) && cur + dir in 0 until n
                        if (go) {
                            // The row and title carry on from where the finger left them.
                            scope.launch {
                                val from = drag.value
                                base.snapTo(base.value + from * 0.8f)
                                drag.snapTo(0f)
                                sc.go(all[cur + dir], dir)
                            }
                        } else scope.launch { drag.animateTo(0f, tween(Motion.TAB, easing = Glide)) }
                    }
                }
        ) {
            key(item) {
                val enter = remember { Animatable(if (sc.shift == 0) 1f else 0f) }
                LaunchedEffect(Unit) { if (enter.value < 1f) enter.animateTo(1f, tween(Motion.SWAP, easing = Glide)) }
                Box(
                    Modifier.fillMaxSize().graphicsLayer {
                        val p = enter.value
                        translationX = sc.shift * 60f * uPx * (1f - p)
                        alpha = p
                    }
                ) { EntryGrid(app, entries, grid, onLetter = { app.jumpOpen = true }) }
            }
            LetterBadge(entries, grid, Modifier.align(Alignment.TopEnd).offset(x = (-18).u, y = (-6).u))
        }
        if (app.jumpOpen) JumpGrid(app, entries, grid)
    }
}

private fun androidx.compose.ui.layout.LayoutCoordinates.positionInParentX(): Float =
    parentLayoutCoordinates?.localPositionOf(this, androidx.compose.ui.geometry.Offset.Zero)?.x ?: 0f

// ------------------------------------------------------------------------------------ rows

/** Rows of [Entry]: letters and rows across the full width, albums three across. */
@Composable
internal fun EntryGrid(
    app: AppState, entries: List<Entry>, state: LazyGridState, top: Float = 8f, onLetter: () -> Unit = {},
    header: (@Composable () -> Unit)? = null,
) {
    LazyVerticalGrid(
        GridCells.Fixed(3),
        Modifier.fillMaxSize(),
        state = state,
        contentPadding = PaddingValues(start = 16.u, end = 16.u, top = top.u, bottom = 80.u),
        horizontalArrangement = Arrangement.spacedBy(8.u),
    ) {
        if (header != null) item(key = "header", span = { GridItemSpan(maxLineSpan) }) { header() }
        items(
            entries.size,
            span = { GridItemSpan(if (entries[it] is Entry.AlbumCell) 1 else maxLineSpan) },
            contentType = { entries[it]::class },
        ) { i -> EntryCell(app, entries[i], onLetter) }
    }
}

@Composable
internal fun EntryCell(app: AppState, e: Entry, onLetter: () -> Unit) {
    val acc = accent()
    val lib = app.library.library
    when (e) {
        is Entry.Letter -> BasicText(
            e.letter, Modifier.padding(top = 10.u, bottom = 2.u).tap(onLetter),
            style = dq(27f, acc.color, lh = 1.2f),
        )
        is Entry.Header -> Kick(e.text, Modifier.padding(top = 18.u, bottom = 4.u))
        is Entry.Line -> RowLine(
            if (e.name) nameText(e.title, acc.color) else AnnotatedString(e.title),
            e.sub, e.art, lib, e.right, e.spec, photo = e.photo,
            titleColor = if (e.accent) acc.color else D.txt,
            onLong = e.onLong,
            onTap = e.action,
        )
        is Entry.AlbumCell -> Column(Modifier.padding(bottom = 12.u).tap(e.action)) {
            AlbumArtFill(lib, e.album.cover, Modifier.clip(RoundedCornerShape(8.u)))
            BasicText(e.album.title, Modifier.padding(top = 5.u), style = dq(13f, D.txt, lh = 1.2f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicText(e.sub, style = dq(11.5f, D.mute, lh = 1.2f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A cover as wide as its column (a square). */
@Composable
internal fun AlbumArtFill(lib: app.drift.data.Library, t: app.drift.data.Track, modifier: Modifier = Modifier) {
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxWidth()) {
        val k = LocalK.current
        AlbumArt(lib, t, maxWidth.value / k)
    }
}

// ------------------------------------------------------------------------------------ letter badge

/** While the list scrolls, the letter at the top shows big in the accent, then fades. */
@Composable
private fun LetterBadge(entries: List<Entry>, grid: LazyGridState, modifier: Modifier) {
    val acc = accent()
    val letter by remember(entries) {
        derivedStateOf {
            val first = grid.firstVisibleItemIndex
            var l: String? = null
            for (i in first downTo 0) { val e = entries.getOrNull(i); if (e is Entry.Letter) { l = e.letter; break } }
            l
        }
    }
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(grid.isScrollInProgress) {
        if (grid.isScrollInProgress) show = true else { delay(700); show = false }
    }
    val p by animateFloatAsState(if (show && letter != null) 1f else 0f, tween(Motion.FADE), label = "badge")
    if (p <= 0f) return
    Box(
        modifier.size(64.u).graphicsLayer { alpha = p; scaleX = 0.8f + 0.2f * p; scaleY = scaleX }
            .clip(RoundedCornerShape(16.u)).background(acc.color),
        contentAlignment = Alignment.Center,
    ) { BasicText(letter ?: "", style = dq(40f, acc.ink, lh = 1f)) }
}

// ------------------------------------------------------------------------------------ letter grid

private val KEYS = listOf("#") + ('a'..'z').map { it.toString() }

/** Every letter; those with rows are lit. Tap one to jump there. */
@Composable
private fun JumpGrid(app: AppState, entries: List<Entry>, grid: LazyGridState) {
    val at = remember(entries) {
        HashMap<String, Int>().apply { entries.forEachIndexed { i, e -> if (e is Entry.Letter) putIfAbsent(e.letter.lowercase(), i) } }
    }
    val scope = rememberCoroutineScope()
    val show = remember { Animatable(0f) }
    LaunchedEffect(Unit) { show.animateTo(1f, tween(Motion.SHEET, easing = Glide)) }
    Box(
        Modifier.fillMaxSize()
            .graphicsLayer { val p = show.value; alpha = p; scaleX = 1.06f - 0.06f * p; scaleY = scaleX }
            .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.94f))
            .clickable(interactionSource = null, indication = null) { app.jumpOpen = false },
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(Modifier.padding(top = 56.u), verticalArrangement = Arrangement.spacedBy(8.u)) {
            KEYS.chunked(5).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.u)) {
                    for (k in row) {
                        val idx = at[k]
                        Box(
                            Modifier.size(56.u).clip(RoundedCornerShape(12.u)).background(if (idx != null) D.ink3 else D.ink2)
                                .then(if (idx != null) Modifier.tap { app.jumpOpen = false; scope.launch { grid.scrollToItem(idx) } } else Modifier),
                            contentAlignment = Alignment.Center,
                        ) { BasicText(k, style = dq(26f, if (idx != null) D.txt else D.off, align = TextAlign.Center)) }
                    }
                }
            }
        }
    }
}
