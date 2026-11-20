package app.drift

import android.content.Context
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.Stable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import app.drift.data.LibraryRepo
import app.drift.data.Prefs
import app.drift.data.Track
import app.drift.nav.AlbumScreen
import app.drift.nav.ArtistScreen
import app.drift.nav.HomeScreen
import app.drift.nav.SettingsScreen
import app.drift.nav.Item
import app.drift.nav.Pivot
import app.drift.nav.PivotScreen
import app.drift.nav.SearchScreen
import app.drift.nav.ListScreen
import app.drift.nav.Navigator
import app.drift.playback.PlayerController
import app.drift.playback.Ratings
import app.drift.ui.Accent
import app.drift.ui.Accents
import app.drift.ui.Motion
import app.drift.ui.Palette
import app.drift.ui.Palettes
import app.drift.ui.Skin
import app.drift.ui.Skins
import app.drift.ui.Tone
import app.drift.ui.Tones
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first

private const val HISTORY_MAX = 12

/** The A306's side keys. */
enum class Key { Next, PlayPause, Prev }

/** One line of a context menu. */
class SheetRow(val label: String, val sub: String? = null, val accent: Boolean = false, val action: () -> Unit)

/** The context menu itself: what it is about, and what can be done with it. */
class Sheet(val title: String, val sub: String?, val rows: List<SheetRow>)

/** A name being typed (a new playlist). */
class Ask(val title: String, val initial: String, val done: (String) -> Unit)

/** App controller: owns navigation and turns touch and side keys into actions. UI only renders it. */
@Stable
class AppState(context: Context, private val scope: CoroutineScope) {
    val prefs = Prefs(context)
    private val versionName = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull() ?: "?"

    val library = LibraryRepo(context, scope)
    val player = PlayerController(context)
    val ratings = Ratings(context)
    val sony = app.drift.audio.SonySound(context)
    val eq = app.drift.audio.EqSettings.get(context)
    val appContext: Context = context.applicationContext


    init {
        player.connect()
        sony.connect()
        // Restore the last queue (paused) once the library it refers to is loaded.
        scope.launch { snapshotFlow { library.library }.collect { if (!it.isEmpty) player.onLibrary(it) } }
        // History: every album that starts playing moves to the front (the hub's history tiles).
        scope.launch {
            snapshotFlow { player.current?.albumId }.collect { id ->
                if (id == null) return@collect
                val al = library.library.albumById[id]?.id ?: id
                val list = listOf(al) + history.filter { it != al }
                prefs.history = list.take(HISTORY_MAX).joinToString(",")
            }
        }
    }

    /** Recently played albums, newest first (album ids). */
    val history: List<Long> get() = prefs.history.split(',').mapNotNull { it.toLongOrNull() }

    /** Set by the activity: shows Android's permission prompt for music and artwork. */
    var requestAccess: () -> Unit = {}

    val home = HomeScreen()
    val nav = Navigator(home)

    /** Drift's theme: dark or light. */
    val tone: Tone get() = Tones.byKey(prefs.skin)

    /** Colours of the views carried over from Alchemy (EQ, Now Playing, Cover View), matched to the tone. */
    val skin: Skin get() = if (tone.dark) Skins.Amoled else Skins.Silver
    val palette: Palette get() = Palettes.byKey(if (tone.dark) "amoled" else "silver")

    val accent: Accent get() = Accents.byKey(prefs.accent)

    /** Playlists made here, including "my list" (see [UserLists]). */
    val lists = app.drift.data.UserLists(context)

    /** The context menu over the page, if one is open, and the name being typed, if any. */
    var sheet by mutableStateOf<Sheet?>(null)
    var ask by mutableStateOf<Ask?>(null)

    /** The collection's letter grid is open over the pivot. */
    var jumpOpen by mutableStateOf(false)
    /** The app bar is expanded (labels and its menu showing). */
    var barOpen by mutableStateOf(false)

    /** Scale of the older views' text (Text Size, 1.2 = 120%). */
    val zoom: Float get() = prefs.textSize / 100f

    var toast by mutableStateOf<String?>(null)
        private set
    private var toastJob: Job? = null

    // ---------------------------------------------------------------- volume

    /**
     * Drift draws the volume itself (a line at the right edge), so the system's own panel never
     * appears: every change goes through here and the bar shows for a moment afterwards.
     */
    var volume by androidx.compose.runtime.mutableIntStateOf(0)
        private set
    var volumeShown by mutableStateOf(false)
        private set
    private var volumeJob: Job? = null

    val volumeMax: Int get() = player.maxVolume.coerceAtLeast(1)

    /**
     * The A306's volume keys never reach an app: Sony's volume panel takes them first. So the bar
     * also listens for the level changing, whoever changed it, and comes up just the same.
     */
    private val volumeWatch = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            if (player.volume != volume) showVolume()
        }
    }

    init {
        volume = player.volume
        // Two ways of hearing about it, because neither is sure on this device: the player's own
        // device-volume callback, and the settings the audio service writes the level into.
        player.onVolume = { if (player.volume != volume) showVolume() }
        runCatching {
            appContext.contentResolver.registerContentObserver(android.provider.Settings.System.CONTENT_URI, true, volumeWatch)
        }
    }

    fun stepVolume(dir: Int) {
        val before = player.volume
        player.stepVolume(dir)
        showVolume()
        // The level is read back a moment later: the audio service applies it asynchronously, and
        // if a raise simply did not take, it is the safe-listening limit asking to be confirmed.
        scope.launch {
            delay(140)
            volume = player.volume
            if (dir > 0 && player.volume == before && before < volumeMax) player.askLoud()
        }
    }

    /** The bar being dragged: [frac] is 0 at the bottom, 1 at the top. */
    fun setVolume(frac: Float) {
        player.setVolume(Math.round(frac.coerceIn(0f, 1f) * volumeMax))
        showVolume()
    }

    /** Brings the bar up (or keeps it up) and reads the level back from the system. */
    fun showVolume(keep: Boolean = false) {
        volume = player.volume
        volumeShown = true
        volumeJob?.cancel()
        if (keep) return
        volumeJob = scope.launch { delay(1500); volumeShown = false }
    }

    // ---------------------------------------------------------------- input

    /** A tap on row [index] of the menu on top. */
    fun tapRow(screen: ListScreen, index: Int) {
        if (app.drift.hold.Hold.refuse()) return
        if (nav.top !== screen) return          // a tap that lands mid-slide on the old page
        screen.items.getOrNull(index)?.action?.invoke()
    }

    fun press(key: Key) {
        if (app.drift.hold.Hold.refuse()) return
        when (key) {
            Key.Next -> player.next()
            Key.Prev -> player.previous()
            Key.PlayPause -> if (player.hasQueue) player.toggle() else shuffleAll()
        }
    }

    private var seekJob: Job? = null

    /** Side key held: ⏮/⏭ rewind / fast-forward while held, speeding up after two seconds. */
    fun hold(key: Key) {
        if (app.drift.hold.Hold.refuse()) return
        if (key == Key.PlayPause || !player.hasQueue) return
        val dir = if (key == Key.Next) 1 else -1
        seekJob?.cancel()
        seekJob = scope.launch {
            var n = 0
            while (true) { player.seekBy(dir * (if (n++ < 16) 2500L else 6000L)); delay(125) }
        }
    }

    /** The side key was released: stop any hold action. */
    fun endHold() { seekJob?.cancel(); seekJob = null }

    fun back(): Boolean {
        if (app.drift.hold.Hold.refuse()) return true
        if (ask != null) { ask = null; return true }
        if (sheet != null) { sheet = null; return true }
        if (jumpOpen) { jumpOpen = false; return true }
        if (npOpen && npQueue) { npQueue = false; return true }
        // Leaving an album cover flow turned into: no slide, the cover turns back instead.
        val top = nav.top
        if (top is AlbumScreen && top.fromCover) {
            (nav.below as? app.drift.nav.CoverScreen)?.returning = true
            return nav.pop(instant = true)
        }
        if (barOpen) { barOpen = false; return true }
        if (nav.depth == 1 && home.shelves) { home.shelves = false; return true }
        return nav.pop()
    }

    // ---------------------------------------------------------------- Drift navigation

    private fun open(s: app.drift.nav.Screen) {
        if (app.drift.hold.Hold.refuse() || nav.busy) return
        barOpen = false; jumpOpen = false; sheet = null; ask = null
        nav.push(s)
    }

    fun openPivot(p: Pivot) = open(PivotScreen(p))
    fun openCover() = open(app.drift.nav.CoverScreen())

    /**
     * The album a cover flew into: it goes up with no slide of its own, because the cover turning
     * over *is* the transition. The way back reverses it.
     */
    fun openAlbumFromCover(al: app.drift.data.Album) {
        if (app.drift.hold.Hold.refuse() || nav.busy) return
        barOpen = false; jumpOpen = false; sheet = null; ask = null
        nav.push(AlbumScreen(al, fromCover = true), instant = true)
    }
    fun openArtist(a: app.drift.data.Artist) = open(ArtistScreen(a))
    fun openAlbum(al: app.drift.data.Album) = open(AlbumScreen(al))
    fun openSearch() = open(SearchScreen())
    fun openList(s: ListScreen) = open(s)
    fun openSettings() = open(SettingsScreen())
    fun openEntries(s: app.drift.nav.EntriesScreen) = open(s)

    /** Back to the home menu. */
    fun toHome() {
        barOpen = false; jumpOpen = false
        home.shelves = false
        nav.toRoot()
    }

    // ---------------------------------------------------------------- pins (the shelves' first row)

    /** "a:<album id>" or "r:<artist name>", newest first. */
    val pins: List<String> get() = prefs.pins.split('\n').filter { it.isNotBlank() }

    fun isPinned(al: app.drift.data.Album) = "a:${al.id}" in pins
    fun isPinned(a: app.drift.data.Artist) = "r:${a.name}" in pins
    fun togglePin(al: app.drift.data.Album) = togglePin("a:${al.id}")
    fun togglePin(a: app.drift.data.Artist) = togglePin("r:${a.name}")

    private fun togglePin(key: String) {
        val p = pins
        prefs.pins = (if (key in p) p - key else listOf(key) + p).joinToString("\n")
        showToast(if (key in p) "Unpinned" else "Pinned to the shelves")
    }

    fun setTone(key: String) { prefs.skin = key }
    fun setAccent(key: String) { prefs.accent = key; app.drift.tile.NowTile.push(appContext) }

    /** From the home-screen tile: Now Playing as soon as the restored queue is there (a few seconds at most). */
    fun openNowPlayingWhenReady() {
        scope.launch {
            kotlinx.coroutines.withTimeoutOrNull(5000) { snapshotFlow { player.hasQueue }.first { it } }
            openNowPlaying()
        }
    }

    // ---------------------------------------------------------------- Now Playing

    /** Now Playing is a page like the others, so it turns in and out and Back leaves it. */
    val npOpen: Boolean get() = nav.top is app.drift.nav.NowPlayingScreen

    /** The home screen carries no mini player: the circled play beside "music" stands in for it. */
    val homeOpen: Boolean get() = nav.top is app.drift.nav.HomeScreen

    fun openNowPlaying() {
        if (!player.hasQueue || npOpen) return
        // Already further down the stack (Now Playing → album → now playing): go back to it.
        val at = nav.stack.indexOfLast { it is app.drift.nav.NowPlayingScreen }
        if (at >= 0 && !nav.busy) { barOpen = false; jumpOpen = false; nav.popTo(at); return }
        open(app.drift.nav.NowPlayingScreen())
    }

    fun closeNowPlaying() { if (npOpen) nav.pop() }

    /** Now Playing is pushed up and the queue is showing underneath it. */
    var npQueue by mutableStateOf(false)

    /** A page opened from Now Playing goes on top of it; Back returns to Now Playing. */
    private fun fromNowPlaying(s: app.drift.nav.Screen) = open(s)

    fun toggleShuffle() { prefs.shuffle = !prefs.shuffle; player.setShuffle(prefs.shuffle) }

    /** Off → All → One → Off (Repeat, Repeat All, Repeat 1). */
    fun cycleRepeat() {
        prefs.repeat = when (prefs.repeat) { "Off" -> "All"; "All" -> "One"; else -> "Off" }
        player.setRepeat(prefs.repeat)
    }

    /** The star on Now Playing: a loved song is rated 5 (it then appears in Top Rated). */
    fun toggleLoved() { val t = player.current ?: return; ratings.set(t, if (ratings.get(t) >= 4) 0 else 5) }

    /** The EQ is a page; opened from Now Playing it goes on top, and Back returns there. */
    val eqOpen: Boolean get() = nav.top is app.drift.nav.EqScreen

    fun openEq() { if (!eqOpen) open(app.drift.nav.EqScreen()) }
    fun closeEq() { if (eqOpen) nav.pop() }

    fun openQueue() = fromNowPlaying(ListScreen("Queue", startAt = player.index) {
        val q = player.queue
        val at = player.index
        q.mapIndexed { i, t -> Item(t.title, duration(t.durationMs), check = i == at, art = t, spec = spec(t)) { player.skipTo(i) } }
    })

    fun goToAlbum() {
        val t = player.current ?: return
        val al = library.library.albumById[t.albumId] ?: return
        fromNowPlaying(AlbumScreen(al))
    }

    fun goToArtist() {
        val t = player.current ?: return
        val a = library.library.artists.firstOrNull { it.name == t.albumArtist || it.name == t.artist } ?: return
        fromNowPlaying(ArtistScreen(a))
    }

    fun backToRoot() = nav.toRoot()

    fun showToast(msg: String) {
        toast = msg
        toastJob?.cancel()
        toastJob = scope.launch { delay(Motion.TOAST_MS); toast = null }
    }

    /** Play [songs] from [index] (honouring Shuffle and Repeat) and show Now Playing. */
    fun play(songs: List<Track>, index: Int) {
        if (songs.getOrNull(index) == null) return
        player.play(songs, index, prefs.shuffle, prefs.repeat)
        openNowPlaying()
    }

    fun release() {
        runCatching { appContext.contentResolver.unregisterContentObserver(volumeWatch) }
        player.release()
    }

    /**
     * A one-off import into a list made here, for songs gathered somewhere else:
     * `am start -n app.drift/.MainActivity --es import_list <file> [--es into <list>]`.
     * The file holds one song per line, as `<volume>/<relative path><file name>` — the same way
     * [app.drift.data.UserLists] holds them, so a rescan of the card cannot break them.
     */
    fun importList(path: String?, into: String = app.drift.data.UserLists.MY_LIST) {
        val file = if (path.isNullOrBlank()) java.io.File(appContext.getExternalFilesDir(null), "import.txt") else java.io.File(path)
        scope.launch {
            val keys = runCatching { file.readLines() }.getOrNull()?.map { it.trim() }?.filter { it.isNotEmpty() }
            if (keys.isNullOrEmpty()) { showToast("Nothing to import"); return@launch }
            kotlinx.coroutines.withTimeoutOrNull(20_000) { snapshotFlow { library.library }.first { !it.isEmpty } }
            val known = library.library.tracks.associateBy { app.drift.data.UserLists.key(it) }
            var added = 0
            var gone = 0
            for (k in keys) {
                val t = known[k]
                if (t == null) gone++ else if (lists.add(into, t)) added++
            }
            showToast("$into: $added added" + if (gone > 0) ", $gone not on the card" else "")
        }
    }

    /** Slide self-test (`--ez bench_slides true`): 8 push/pop pairs, nothing else moving. */
    fun runSlideBench() = scope.launch {
        nav.toRoot()
        delay(800)
        repeat(8) {
            openList(aboutMenu())
            delay(900L)
            back()
            delay(900L)
        }
    }

    // ---------------------------------------------------------------- menus

    /**
     * The hub's settings section, below theme and accent. Each row is a light label with its value
     * underneath (in the accent when it opens something, dim when it only informs).
     */
    fun settingsItems(): List<Item> = listOf(
        Item("equalizer", if (eq.enabled) eq.preset.lowercase() else "off", chevron = true) { openEq() },
        Item("sony sound", sonySummary(), chevron = true) { openList(sonyMenu()) },
        Item("shuffle", onOff(prefs.shuffle), toggle = prefs.shuffle) { toggleShuffle() },
        Item("repeat", when (prefs.repeat) { "All" -> "repeat all"; "One" -> "repeat one"; else -> "off" }) { cycleRepeat() },
        Item("hold switch", onOff(prefs.holdSwitch), chevron = true) { openList(holdMenu()) },
        Item("home screen", if (isHomeApp()) "drift" else "off", chevron = true) { openHomeSettings() },
        Item("apps", "everything else on the device", chevron = true) { openList(appsMenu()) },
        Item("refresh library", "read the music folders again") { library.refresh(); app.drift.ui.ArtCache.clearMisses(); showToast("Refreshing library") },
        Item("about", versionName, chevron = true) { openList(aboutMenu()) },
    )

    private fun aboutMenu(): ListScreen = ListScreen("About") {
        listOf(
            Item("Version", versionName, info = true),
            Item("Audio Output", outputLabel(), info = true),
            Item("Songs", library.library.tracks.size.toString(), info = true),
            Item("Albums", library.library.albums.size.toString(), info = true),
            Item("Hi-Res Songs", library.library.tracks.count { app.drift.data.isHiRes(it, library.streamInfo[it.id]) }.toString(), info = true),
            Item("Device", Build.MODEL.replace('_', ' '), info = true),
            Item("Android", Build.VERSION.RELEASE, info = true),
            Item("Display", "3.6″ 720×1280", info = true),
            Item("Output", "3.5 mm · LDAC", info = true),
        )
    }

    private fun onOff(b: Boolean) = if (b) "on" else "off"

    /** What the hardware receives right now, e.g. "Direct · 96 kHz / 32-bit". */
    private fun outputLabel(): String {
        val o = app.drift.playback.OutputStatus
        if (o.sampleRate == 0) return "Not playing"
        val khz = (o.sampleRate / 1000.0).let { if (it % 1.0 == 0.0) it.toInt().toString() else "%.1f".format(it) }
        return (if (o.direct) "Direct" else "Mixer") + " · $khz kHz / ${o.bits}-bit"
    }
}
