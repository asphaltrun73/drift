package app.drift.nav

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import app.drift.data.Track

enum class Glyph { Folder, Card, Chip, Note, Play }

/** One row of a menu. */
@Immutable
data class Item(
    val label: String,
    val right: String? = null,
    val chevron: Boolean = false,
    val check: Boolean = false,
    val swatch: Color? = null,
    val info: Boolean = false,
    val art: Track? = null,           // album art thumbnail (the track's album)
    /** An artist's own picture, which stands in front of [art] when there is one. */
    val photo: java.io.File? = null,
    val glyph: Glyph? = null,
    /** The format and quality tag on the right (songs only). */
    val spec: String? = null,
    /** An on/off setting: drawn as a switch (the row toggles it). */
    val toggle: Boolean? = null,
    /** A long press: a song's context menu. */
    val onLong: (() -> Unit)? = null,
    val action: (() -> Unit)? = null,
)

sealed class Screen(val title: String) {
    /** Stable identity for transitions. */
    val id: Int = nextId++

    private companion object { var nextId = 0 }
}

/**
 * A menu. [build] reads app state, so rows update by themselves when settings or the library change.
 * Rows are cached (derivedStateOf): a 1,500-song list is built once, not on every wheel step.
 */
class ListScreen(
    title: String,
    val split: Boolean = false,
    /** Show the big index letter while scrolling fast (alphabetical lists). */
    val indexed: Boolean = false,
    /** Row to open scrolled to (the Queue opens at the song playing). */
    startAt: Int = 0,
    build: () -> List<Item>,
) : Screen(title) {
    val items: List<Item> by derivedStateOf(build)
    /** Scroll position, kept while the screen is on the stack (back returns to the same spot). */
    val scroll = LazyListState(firstVisibleItemIndex = (startAt - 2).coerceAtLeast(0))
}

class Navigator(root: Screen) {
    val stack = mutableStateListOf(root)
    var forward by mutableStateOf(true)
        private set
    /** The last change needs no slide (swipe-back already moved the page). */
    var instant by mutableStateOf(false)
        private set

    /** A page transition is running: new pushes wait (a second tap would land on the leaving page). */
    var busy = false

    val top: Screen get() = stack.last()
    val depth: Int get() = stack.size
    /** The screen under the top one (what swipe-back reveals). */
    val below: Screen? get() = stack.getOrNull(stack.lastIndex - 1)

    fun push(s: Screen, instant: Boolean = false) { forward = true; this.instant = instant; stack.add(s) }

    fun pop(instant: Boolean = false): Boolean {
        if (stack.size <= 1) return false
        forward = false; this.instant = instant; stack.removeAt(stack.lastIndex); return true
    }

    /** Back to the screen at [index] (with the usual back transition). */
    fun popTo(index: Int) {
        if (index !in 0 until stack.lastIndex) return
        forward = false; instant = false
        while (stack.size > index + 1) stack.removeAt(stack.lastIndex)
    }

    fun toRoot() {
        if (stack.size <= 1) return
        forward = false; instant = false
        while (stack.size > 1) stack.removeAt(stack.lastIndex)
    }
}

// ------------------------------------------------------------------------------------ Drift pages

/** Home: the menu words over the art wall; drag left for the shelves (pinned, recent, new). */
class HomeScreen : Screen("drift") {
    /** The shelves are pulled over (kept so Back closes them first). */
    var shelves by mutableStateOf(false)
    val shelfScroll = androidx.compose.foundation.ScrollState(0)
}

/** The music page's headings, in order. */
enum class Pivot(val label: String) { Albums("albums"), Artists("artists"), Songs("songs"), Genres("genres"), Playlists("playlists") }

/** Music: swipe sideways between [Pivot]s. */
class PivotScreen(start: Pivot) : Screen("music") {
    var item by mutableStateOf(start)
    /** +1: the new heading came from the right (swiped left), −1 from the left. 0: no animation. */
    var shift by mutableIntStateOf(0)
    /** Bumps on every pivot change so the slide-in restarts. */
    var shiftSeq by mutableIntStateOf(0)
    val scrolls: Map<Pivot, androidx.compose.foundation.lazy.grid.LazyGridState> =
        Pivot.entries.associateWith { androidx.compose.foundation.lazy.grid.LazyGridState() }

    fun go(p: Pivot, dir: Int) { if (p == item) return; shift = dir; shiftSeq++; item = p }
}

/** What cover flow stands in its row: albums, artists, or playlists. */
enum class Flow(val title: String, val none: String) {
    Albums("cover flow", "no albums yet"),
    Artists("artists", "no artists yet"),
    Playlists("playlists", "no playlists yet"),
}

/** Cover flow: the covers in a row, turned away from the front. [pos] is the one in front, fractional. */
class CoverScreen(val flow: Flow = Flow.Albums) : Screen(flow.title) {
    /** The playlist row carries buttons of its own (new, edit); the others don't. */
    val playlists: Boolean get() = flow == Flow.Playlists
    var pos by androidx.compose.runtime.mutableFloatStateOf(0f)
    /** The album the front cover flew into, while its page is up: the way back zooms into it again. */
    var flewInto by mutableIntStateOf(-1)
    /** Set when that page closes, so the cover turns back and settles into the row. */
    var returning by mutableStateOf(false)
}

/** An artist. [fromCover] is the one cover flow turns into: no card slide, the artwork fading in. */
class ArtistScreen(val artist: app.drift.data.Artist, val fromCover: Boolean = false) : Screen(artist.name) {
    val scroll = androidx.compose.foundation.ScrollState(0)
}

/** An album. [fromCover] is the one cover flow turns into: no card slide, the artwork fading out behind. */
class AlbumScreen(val album: app.drift.data.Album, val fromCover: Boolean = false) : Screen(album.title) {
    val scroll = LazyListState()
}

/** A main page of rows under a giant title (playlists, folders). */
class EntriesScreen(title: String, build: () -> List<app.drift.Entry>) : Screen(title) {
    val entries: List<app.drift.Entry> by derivedStateOf(build)
    val scroll = LazyListState()
}

/** Settings, with the accent swatches. */
class SettingsScreen : Screen("settings") { val scroll = androidx.compose.foundation.ScrollState(0) }

class SearchScreen : Screen("search") {
    var query by mutableStateOf("")
    val scroll = LazyListState()
}

/** Now Playing, as a page. */
class NowPlayingScreen : Screen("now playing")

/** The equalizer, as a page. */
/** The knob that sets the volume to ride at. */
class RideScreen : Screen("ride volume")

class EqScreen : Screen("equalizer") {
    /** Band selected on the graph (its knobs show in parametric mode). */
    var band by mutableIntStateOf(4)
    val scroll = androidx.compose.foundation.ScrollState(0)
}
