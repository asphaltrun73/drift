package app.drift.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import app.drift.AppState
import app.drift.data.Album
import app.drift.data.Library
import app.drift.data.UserLists
import app.drift.folderEntries
import app.drift.nav.EntriesScreen
import app.drift.nav.HomeScreen
import app.drift.nav.Pivot
import app.drift.playlistEntries
import app.drift.playlists
import app.drift.openUserList
import app.drift.shuffleAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.random.Random

/*
 * Home: "DRIFT" and four big lowercase words over a wall of album covers that slowly turn over.
 * Drag left (or tap the marks at the right edge) for the shelves: pinned, recent, new.
 */

private const val SHELF_W = 320f

/** The home words: seven of them now, so a touch smaller again than the mockup's five. */
private const val WORD_SIZE = 44f
private const val WORD_GAP = 17f

/** The play mark in the corner, and how far of it hangs past the right edge (its tip is off-screen). */
private const val PLAY_D = 174f
private const val PLAY_TUCK = 67f

/** One word of the home menu. [lit] keeps it in the accent whatever its state. */
private class Word(val text: String, val count: String?, val lit: Boolean = false, val go: () -> Unit)

@Composable
fun HomePage(app: AppState, home: HomeScreen) {
    val uPx = with(LocalDensity.current) { 1.u.toPx() }
    val max = SHELF_W * uPx
    val x = remember { Animatable(if (home.shelves) -max else 0f) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(home.shelves) {
        val to = if (home.shelves) -max else 0f
        if (x.value != to) x.animateTo(to, tween(Motion.TAB, easing = Glide))
    }
    Box(
        Modifier.fillMaxSize().clipToBounds()
            .pointerInput(max) {
                val slop = 8f * uPx
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val vt = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }
                    val x0 = x.value
                    var dx = 0f
                    var dy = 0f
                    var locked = false
                    while (true) {
                        val ev = awaitPointerEvent()
                        val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) break
                        if (c.isConsumed && !locked) return@awaitEachGesture     // a shelf row scrolled
                        dx += c.position.x - c.previousPosition.x
                        dy += c.position.y - c.previousPosition.y
                        vt.addPosition(c.uptimeMillis, c.position)
                        if (!locked) {
                            if (abs(dy) > slop && abs(dy) >= abs(dx)) return@awaitEachGesture
                            if (abs(dx) > slop) locked = true
                        }
                        if (locked) {
                            c.consume()
                            var v = x0 + dx
                            if (v > 0f) v *= 0.3f
                            if (v < -max) v = -max + (v + max) * 0.3f
                            scope.launch { x.snapTo(v) }
                        }
                    }
                    if (!locked) return@awaitEachGesture
                    val vel = vt.calculateVelocity().x / uPx / 1000f
                    val open = if (abs(vel) > 0.35f) vel < 0 else x.value < -max / 2f
                    if (open != home.shelves) home.shelves = open
                    else scope.launch { x.animateTo(if (open) -max else 0f, tween(Motion.TAB, easing = Glide)) }
                }
            }
    ) {
        Row(Modifier.fillMaxHeight().wrapContentWidth(unbounded = true, align = Alignment.Start).graphicsLayer { translationX = x.value }) {
            MenuSide(app, home)
            Shelves(app, home)
        }
    }
}

// ------------------------------------------------------------------------------------ menu

@Composable
private fun MenuSide(app: AppState, home: HomeScreen) {
    val acc = accent()
    val lib = app.library.library
    // Clipped to the pane, so the play mark hanging past the right edge is cut by the edge of the
    // screen and never pokes into the shelves when they are pulled over.
    Box(Modifier.requiredWidth(360.u).fillMaxHeight().clipToBounds()) {
        ArtWall(app, Modifier.offset(y = 22.u))
        // No wordmark: the four words are the home screen. The top padding stands in for the line
        // "DRIFT" used to take, so the words stay where they were.
        Column(Modifier.padding(top = 58.u)) {
            val words = listOf(
                Word("music", lib.tracks.size.takeIf { it > 0 }?.toString()) { app.openPivot(Pivot.Albums) },
                // Cover flow always carries the accent: it is the one way in that shows the music
                // itself rather than a list of it.
                Word("cover flow", null, lit = true) { app.openCover() },
                Word("artists", lib.artists.size.takeIf { it > 0 }?.toString()) { app.openArtistFlow() },
                Word("playlists", app.playlists(lib).size.takeIf { it > 0 }?.toString()) { app.openPlaylistFlow() },
                Word("folders", null) { app.openEntries(EntriesScreen("folders") { app.folderEntries() }) },
                Word(app.covers.shown(UserLists.MY_LIST), app.lists.size(UserLists.MY_LIST).takeIf { it > 0 }?.toString()) {
                    app.openUserList(UserLists.MY_LIST)
                },
                Word("settings", null) { app.openSettings() },
            )
            for (word in words) {
                Row(Modifier.padding(bottom = WORD_GAP.u)) {
                    // The 64 u margin the words hang off.
                    Box(Modifier.width(64.u))
                    Row(Modifier.tap(word.go)) {
                        BasicText(
                            word.text, style = dq(WORD_SIZE, if (word.lit) acc.color else D.txt, track = -0.03f * WORD_SIZE, lh = 1f),
                            maxLines = 1, softWrap = false,
                        )
                        if (word.count != null) {
                            BasicText(word.count, Modifier.padding(start = 6.u), style = dq(20f, acc.color, lh = 1f))
                        }
                    }
                }
            }
        }
        // Home carries no mini player, so playback sits in the bottom-right corner instead: a
        // bigger circled play that takes the accent while something is playing, standing the same
        // distance off the right edge as off the bottom. A tap opens Now Playing.
        // Playback lives in the bottom-right corner: Now Playing's own mark, big and with no circle
        // round it, tucked part-way under the right edge. A tap opens Now Playing.
        if (app.player.hasQueue) {
            SonyPlay(
                app, PLAY_D, if (app.player.isPlaying) acc.color else D.txt,
                Modifier.align(Alignment.BottomEnd).offset(x = PLAY_TUCK.u, y = (-16).u),
                ring = false, corner = 11f,
            ) { app.openNowPlaying() }
        }
        // The marks at the right edge: the shelves are over there.
        Column(
            Modifier.align(Alignment.CenterEnd).padding(top = 120.u, bottom = 90.u).width(22.u).fillMaxHeight()
                .tap { home.shelves = true },
            verticalArrangement = Arrangement.spacedBy(5.u, Alignment.CenterVertically),
            horizontalAlignment = Alignment.End,
        ) {
            repeat(3) { Box(Modifier.size(5.u, 26.u).clip(RoundedCornerShape(topStart = 3.u, bottomStart = 3.u)).background(D.ink3)) }
        }
    }
}

// ------------------------------------------------------------------------------------ art wall

private const val WALL_COLS = 4
private const val WALL_ROWS = 12
private const val CELL = 46f
private val TurnEase = CubicBezierEasing(0.45f, 0.05f, 0.2f, 1f)

/** One cell of the wall: two faces and how many times it has turned (even: face A shows). */
private class WallCell {
    var a by mutableStateOf<Album?>(null)
    var b by mutableStateOf<Album?>(null)
    var turns by mutableIntStateOf(0)
    val angle = Animatable(0f)
}

/** The wall outlives the home page (it keeps its covers when you come back). */
private object Wall {
    val cells = List(WALL_COLS * WALL_ROWS) { WallCell() }
    var lib: Library? = null
    val order = mutableStateListOf<Album>()
    var next = 0
    var last = -1

    fun fill(l: Library) {
        if (l === lib) return
        lib = l
        order.clear(); order.addAll(l.albums.shuffled())
        next = 0
        if (order.isEmpty()) { cells.forEach { it.a = null; it.b = null }; return }
        cells.forEachIndexed { i, c -> c.a = order[i % order.size]; c.b = null; c.turns = 0 }
        next = cells.size % order.size
    }

    /** An album not on the wall right now (when the library has enough). */
    fun fresh(): Album? {
        if (order.isEmpty()) return null
        val shown = cells.mapNotNull { if (it.turns % 2 == 0) it.a else it.b }.toHashSet()
        repeat(order.size) {
            val al = order[next % order.size]; next++
            if (al !in shown) return al
        }
        return order[next++ % order.size]
    }
}

@Composable
private fun ArtWall(app: AppState, modifier: Modifier) {
    val lib = app.library.library
    val uPx = with(LocalDensity.current) { 1.u.toPx() }
    Wall.fill(lib)
    // On each beat one cell turns over, slowly, to a cover not already on the wall — beats land often
    // enough that several cells are mid-turn at once, each taking the same 2.8 s. A lazier beat
    // while paused. Only while home is on screen (this effect leaves with the page).
    LaunchedEffect(Unit) {
        Wall.cells.forEach { it.angle.snapTo(it.turns * 180f) }
        delay(1200)
        while (true) {
            if (Wall.order.size > 1) {
                var i: Int
                do { i = Random.nextInt(Wall.cells.size) } while (i == Wall.last && Wall.cells.size > 1)
                Wall.last = i
                val c = Wall.cells[i]
                if (!c.angle.isRunning) {
                    val al = Wall.fresh()
                    val n = c.turns + 1
                    if (n % 2 == 1) c.b = al else c.a = al
                    c.turns = n
                    launch { c.angle.animateTo(n * 180f, tween(Motion.WALL_TURN, easing = TurnEase)) }
                }
            }
            delay((if (app.player.isPlaying) 420L else 760L) + Random.nextLong(340))
        }
    }
    val h = WALL_ROWS * CELL
    Column(
        // The wall stands on pitch black, so every mask is just black painted over it. That saves
        // the offscreen buffer a DstIn mask would need — which the whole wall would have to be
        // re-rendered into every time one cell turned.
        modifier.size((WALL_COLS * CELL).u, h.u)
            .drawWithContent {
                drawContent()
                // The dimming over the covers, deeper towards the right.
                drawRect(Brush.horizontalGradient(0f to Color.Black.copy(alpha = 0.5f), 0.45f to Color.Black.copy(alpha = 0.65f), 1f to Color.Black.copy(alpha = 0.76f)))
                // The last column shaded away; the first three stay whole. Each fade is painted
                // over its own strip only, so the GPU never fills the whole wall twice over.
                val W = size.width
                val H = size.height
                val colX = W * 0.75f
                drawRect(
                    Brush.horizontalGradient(
                        0f to Color.Transparent, 0.32f to Color.Black.copy(alpha = 0.28f),
                        0.68f to Color.Black.copy(alpha = 0.74f), 1f to Color.Black,
                        startX = colX, endX = W,
                    ),
                    topLeft = androidx.compose.ui.geometry.Offset(colX, 0f),
                    size = androidx.compose.ui.geometry.Size(W - colX, H),
                )
                val f = 138f * uPx
                drawRect(
                    Brush.verticalGradient(
                        0f to Color.Transparent, 0.34f to Color.Black.copy(alpha = 0.2f),
                        0.66f to Color.Black.copy(alpha = 0.7f), 1f to Color.Black,
                        startY = H - f, endY = H,
                    ),
                    topLeft = androidx.compose.ui.geometry.Offset(0f, H - f),
                    size = androidx.compose.ui.geometry.Size(W, f),
                )
            },
    ) {
        for (r in 0 until WALL_ROWS) {
            Row {
                for (col in 0 until WALL_COLS) WallTile(lib, Wall.cells[r * WALL_COLS + col], uPx)
            }
        }
    }
}

/**
 * A cell holds both of its covers and turns between them. The angle is read while drawing, never in
 * composition, so a cell mid-turn costs one layer update a frame and nothing else — with a dozen of
 * them turning at once that is the difference between a smooth home screen and a stuttering one.
 */
@Composable
private fun WallTile(lib: Library, c: WallCell, uPx: Float) {
    val a = c.a
    val b = c.b
    Box(Modifier.size(CELL.u)) {
        if (a != null) WallFace(lib, a, c, uPx, back = false)
        if (b != null) WallFace(lib, b, c, uPx, back = true)
    }
}

/** True once the cell has turned past edge-on, when its other face is the one looking out. */
private fun isBack(ang: Float): Boolean {
    val n = ((ang % 360f) + 360f) % 360f
    return n >= 90f && n < 270f
}

@Composable
private fun WallFace(lib: Library, al: Album, c: WallCell, uPx: Float, back: Boolean) {
    Box(
        Modifier.size(CELL.u).graphicsLayer {
            val ang = c.angle.value
            rotationY = if (back) ang + 180f else ang
            cameraDistance = 260f * uPx / 72f
            alpha = if (isBack(ang) == back) 1f else 0f
        }
    ) { AlbumArt(lib, al.cover, CELL) }
}

// ------------------------------------------------------------------------------------ shelves

@Composable
private fun Shelves(app: AppState, home: HomeScreen) {
    val lib = app.library.library
    Rubber(Modifier.requiredWidth(SHELF_W.u).fillMaxHeight()) {
        Column(Modifier.fillMaxSize().verticalScroll(home.shelfScroll).padding(start = 6.u, top = 22.u, bottom = 28.u)) {
            // pinned
            val pins = app.pins.mapNotNull { p ->
                when {
                    p.startsWith("a:") -> p.drop(2).toLongOrNull()?.let { lib.albumById[it] }?.let { al -> ShelfItem(al, al.title, al.artist, round = false) { app.openAlbum(al) } }
                    p.startsWith("r:") -> lib.artists.firstOrNull { it.name == p.drop(2) }?.let { a -> ShelfItem(a.albums.first(), a.name, "artist", round = true, photo = ArtistArt.of(a.name)) { app.openArtist(a) } }
                    else -> null
                }
            }
            ShelfTitle("pinned", pins.size.toString())
            if (pins.isEmpty()) BasicText("Pin an album or artist and it lands here.", Modifier.padding(top = 10.u, bottom = 30.u), style = dq(12.5f, D.mute, lh = 1.3f))
            else ShelfRow(lib, pins)
            // recent
            ShelfTitle("recent", null)
            val recent = app.history.mapNotNull { lib.albumById[it] }.distinct().take(10)
                .map { al -> ShelfItem(al, al.title, al.artist, round = false) { app.openAlbum(al) } }
            ShelfRow(lib, recent, shuffle = { app.shuffleAll() })
            // new
            val fresh = remember(lib) { lib.albums.sortedByDescending { al -> al.tracks.maxOf { it.dateAdded } }.take(10) }
            ShelfTitle("new", "recently added")
            ShelfRow(lib, fresh.map { al -> ShelfItem(al, al.title, al.artist, round = false) { app.openAlbum(al) } })
        }
    }
}

private class ShelfItem(
    val album: Album, val title: String, val sub: String, val round: Boolean,
    val photo: java.io.File? = null, val go: () -> Unit,
)

@Composable
private fun ShelfTitle(s: String, small: String?) {
    Row(Modifier.padding(bottom = 8.u), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.u)) {
        BasicText(s, style = dq(26f, D.txt, track = -0.26f, lh = 1.1f))
        if (small != null) BasicText(small, Modifier.padding(bottom = 4.u), style = dq(11.5f, D.mute, lh = 1.2f))
    }
}

/** The carousel's covers: the one in the middle full size, the others smaller and dimmer. */
private const val SHELF_ITEM = 132f
private const val SHELF_GAP = 12f

/**
 * A shelf as a carousel: it snaps, so one cover always ends up in the middle of the pane, and that
 * cover is the biggest and brightest of them. The size and the dimming are read while drawing, not
 * by recomposing, so a flick costs nothing but the scroll itself.
 */
@Composable
private fun ShelfRow(lib: Library, items: List<ShelfItem>, shuffle: (() -> Unit)? = null) {
    val acc = accent()
    val state = androidx.compose.foundation.lazy.rememberLazyListState()
    val uPx = with(LocalDensity.current) { 1.u.toPx() }
    // Equal padding either side makes "snapped to the start of the content" mean "in the middle".
    val side = (SHELF_W - 6f - SHELF_ITEM) / 2f
    val n = items.size + if (shuffle != null) 1 else 0
    LazyRow(
        Modifier.fillMaxWidth().padding(bottom = 18.u),
        state = state,
        flingBehavior = androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior(state),
        contentPadding = PaddingValues(start = side.u, end = side.u),
        horizontalArrangement = Arrangement.spacedBy(SHELF_GAP.u),
    ) {
        items(n) { k ->
            Box(
                Modifier.width(SHELF_ITEM.u).graphicsLayer {
                    val info = state.layoutInfo
                    val here = info.visibleItemsInfo.firstOrNull { v -> v.index == k }
                    val away = if (here == null) 1f else {
                        val mid = (info.viewportStartOffset + info.viewportEndOffset) / 2f
                        (abs(here.offset + here.size / 2f - mid) / (here.size + SHELF_GAP * uPx)).coerceAtMost(1f)
                    }
                    val s = 1f - 0.2f * away
                    scaleX = s; scaleY = s
                    alpha = 1f - 0.5f * away
                }
            ) {
                if (k < items.size) {
                    val it = items[k]
                    Column(Modifier.tap(it.go)) {
                        val shape = if (it.round) CircleShape else RoundedCornerShape(12.u)
                        val face = it.photo
                        if (face != null) PhotoArt(face, SHELF_ITEM, Modifier.clip(shape))
                        else AlbumArt(lib, it.album.cover, SHELF_ITEM, Modifier.clip(shape))
                        BasicText(it.title, Modifier.padding(top = 6.u), style = dq(14f, D.txt, lh = 1.2f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        BasicText(it.sub, style = dq(12f, D.mute, lh = 1.2f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                } else {
                    Box(
                        Modifier.size(SHELF_ITEM.u).clip(RoundedCornerShape(12.u)).background(acc.color)
                            .tap { shuffle?.invoke() }.padding(12.u),
                        contentAlignment = Alignment.BottomStart,
                    ) { BasicText("shuffle everything", style = dq(22f, acc.ink, lh = 1.05f)) }
                }
            }
        }
    }
}
