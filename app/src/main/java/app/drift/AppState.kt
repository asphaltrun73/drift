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
import app.drift.data.Quality
import app.drift.audio.Loudness
import app.drift.playback.OutputStatus
import app.drift.audio.Purity
import app.drift.data.keeps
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
        // Pure outlives the process: the DSP is told about it before a note is played.
        Purity.on = prefs.pure
        // ReplayGain follows the song: the tag of whatever is playing, or nothing at all.
        scope.launch {
            snapshotFlow { Triple(player.current?.id, prefs.replayGain, library.gains.size) }
                .collect { applyLoudness() }
        }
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

    /** Pictures chosen for playlists in cover flow. */
    val covers = app.drift.data.Covers(context)

    /** Set by the activity: Android’s photo picker, for a playlist’s cover. */
    var pickImage: ((android.net.Uri?) -> Unit) -> Unit = {}

    /** Playlists made here, including "my list" (see [UserLists]). */
    val lists = app.drift.data.UserLists(context)

    /** The context menu over the page, if one is open, and the name being typed, if any. */
    var sheet by mutableStateOf<Sheet?>(null)

    /** The quality the library is narrowed to. Starts at everything: a hidden filter is a trap. */
    var quality by mutableStateOf(Quality.All)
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
        // Leaving a page cover flow turned into: no slide, the cover turns back instead.
        val top = nav.top
        if ((top is AlbumScreen && top.fromCover) || (top is ArtistScreen && top.fromCover)) {
            (nav.below as? app.drift.nav.CoverScreen)?.returning = true
            return nav.pop(instant = true)
        }
        if (barOpen) { barOpen = false; return true }
        if (nav.depth == 1 && home.shelves) { home.shelves = false; return true }
        // Anything else that cover flow flew into — a playlist's songs, say — leaves the row with
        // its card still away and the rest faded out, so tell it to fly the card home again.
        (nav.below as? app.drift.nav.CoverScreen)?.let { if (it.flewInto >= 0) it.returning = true }
        return nav.pop()
    }

    // ---------------------------------------------------------------- Drift navigation

    private fun open(s: app.drift.nav.Screen) {
        if (app.drift.hold.Hold.refuse() || nav.busy) return
        barOpen = false; jumpOpen = false; sheet = null; ask = null
        nav.push(s)
    }

    fun openPivot(p: Pivot) = open(PivotScreen(p))
    fun openCover() = open(app.drift.nav.CoverScreen(app.drift.nav.Flow.Albums))
    fun openArtistFlow() = open(app.drift.nav.CoverScreen(app.drift.nav.Flow.Artists))
    fun openPlaylistFlow() = open(app.drift.nav.CoverScreen(app.drift.nav.Flow.Playlists))

    /**
     * The album a cover flew into: it goes up with no slide of its own, because the cover turning
     * over *is* the transition. The way back reverses it.
     */
    fun openAlbumFromCover(al: app.drift.data.Album) {
        if (app.drift.hold.Hold.refuse() || nav.busy) return
        barOpen = false; jumpOpen = false; sheet = null; ask = null
        nav.push(AlbumScreen(al, fromCover = true), instant = true)
    }
    /** The artist a cover flew into: the turning cover is the transition, as it is for an album. */
    fun openArtistFromCover(a: app.drift.data.Artist) {
        if (app.drift.hold.Hold.refuse() || nav.busy) return
        barOpen = false; jumpOpen = false; sheet = null; ask = null
        nav.push(ArtistScreen(a, fromCover = true), instant = true)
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

    // ---------------------------------------------------------------- A–B repeat

    /** The song the marks belong to, so they go with it rather than following the next one. */
    var abTrack by mutableStateOf<Long?>(null)
        private set
    var abA by androidx.compose.runtime.mutableLongStateOf(0L)
        private set
    var abB by androidx.compose.runtime.mutableLongStateOf(0L)
        private set

    /** Both marks are down: the stretch between them is going round. */
    val abLooping: Boolean get() = abTrack != null && abB > abA

    private var abJob: Job? = null

    /**
     * One tap puts A where the song is, the next puts B and the stretch starts going round, a third
     * lets the song run on. The loop is watched a dozen times a second and sent back to A the
     * moment it passes B, so a single phrase holds — and it keeps holding with the screen off,
     * because it is the position that is watched and not the page.
     */
    fun markAb() {
        val t = player.current ?: return
        val at = player.position
        when {
            abTrack != t.id -> {
                stopAb()
                abTrack = t.id; abA = at
                showToast("A set — tap again for B")
            }
            !abLooping -> {
                if (at <= abA + 250L) { showToast("B has to come after A"); return }
                abB = at
                watchAb()
                showToast("A–B repeat on")
            }
            else -> { stopAb(); showToast("A–B repeat off") }
        }
    }

    /** Takes both marks off, and the watcher with them. */
    fun stopAb() {
        abJob?.cancel(); abJob = null
        abTrack = null; abA = 0L; abB = 0L
    }

    private fun watchAb() {
        abJob?.cancel()
        abJob = scope.launch {
            while (true) {
                delay(80)
                if (!abLooping) break
                // The marks are one song's: the next song is not the one they were set in.
                if (player.current?.id != abTrack) { stopAb(); break }
                if (player.position >= abB) player.seekTo(abA)
            }
        }
    }

    // ---------------------------------------------------------------- ride volume

    /** Lit: the volume has been taken over, and the level it was at is being kept for afterwards. */
    val rideOn: Boolean get() = prefs.ridePrev >= 0

    private val audioManager: android.media.AudioManager?
        get() = appContext.getSystemService(android.media.AudioManager::class.java)

    /**
     * The bike mark on Now Playing. On, the volume goes to the one set on the knob; off, it goes
     * back to whatever it was before — not to any remembered level of its own, because the point is
     * that nothing about the way you were listening is lost by using it.
     *
     * Android keeps a volume per output, so this takes and gives back the one in use at the time:
     * press it with the headphones in and it is the headphone volume that moves.
     */
    fun toggleRide() {
        val am = audioManager ?: return
        val max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
        if (max <= 0) return
        if (rideOn) {
            val back = prefs.ridePrev.coerceIn(0, max)
            prefs.ridePrev = -1
            setMusicVolume(back)
            showToast("volume back where it was")
        } else {
            prefs.ridePrev = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
            applyRide()
            showToast("ride volume " + prefs.rideVolume)
        }
    }

    /** Puts the ride level on the output: also called when the knob turns while the bike is lit. */
    fun applyRide() {
        val am = audioManager ?: return
        val max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
        if (max <= 0) return
        // The knob reads 0–100; the hardware has a few dozen steps, so this lands on the nearest.
        setMusicVolume(Math.round(prefs.rideVolume / 100f * max))
    }

    private fun setMusicVolume(index: Int) {
        val am = audioManager ?: return
        // Refused while Do Not Disturb has a hold on the stream: the toggle is not worth a crash.
        runCatching { am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, index, 0) }
            .onFailure { android.util.Log.w("Drift", "volume refused", it) }
    }

    fun openRide() = open(app.drift.nav.RideScreen())

    /** The star on Now Playing: a loved song is rated 5 (it then appears in Top Rated). */
    fun toggleLoved() { val t = player.current ?: return; ratings.set(t, if (ratings.get(t) >= 4) 0 else 5) }

    /** The EQ is a page; opened from Now Playing it goes on top, and Back returns there. */
    val eqOpen: Boolean get() = nav.top is app.drift.nav.EqScreen

    fun openEq() { if (!eqOpen) open(app.drift.nav.EqScreen()) }
    fun closeEq() { if (eqOpen) nav.pop() }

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

    fun isDsd(t: Track) = t.ext == "dsf" || t.ext == "dff"

    fun showToast(msg: String) {
        toast = msg
        toastJob?.cancel()
        toastJob = scope.launch { delay(Motion.TOAST_MS); toast = null }
    }

    /** Play [songs] from [index] (honouring Shuffle and Repeat) and show Now Playing. */
    fun play(songs: List<Track>, index: Int) {
        val first = songs.getOrNull(index) ?: return
        stopAb()
        // Media3 has no DSD decoder: a .dsf would play silence and race to its end, so Drift says so
        // rather than pretending, and keeps DSD out of the queue instead of stumbling into it later.
        if (isDsd(first)) {
            showToast("DSD can't be decoded on this device")
            return
        }
        val queue = if (songs.any { isDsd(it) }) songs.filterNot { isDsd(it) } else songs
        val at = if (queue === songs) index else queue.indexOf(first).coerceAtLeast(0)
        player.play(queue, at, prefs.shuffle, prefs.repeat)
        openNowPlaying()
    }

    fun release() {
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
        Item("loudness", loudnessSummary(), chevron = true) { openList(loudnessMenu()) },
        Item("pure", if (prefs.pure) "nothing in the way" else "off", chevron = true) { openList(pureMenu()) },
        Item("cue sheets", cueSummary(), chevron = true) { openList(cueMenu()) },
        Item("now playing colour", app.drift.ui.ArtAccent.modeName(prefs.npAccent), chevron = true) { openList(npColourMenu()) },
        Item("ride volume", rideSummary(), chevron = true) { openRide() },
        Item("shuffle", onOff(prefs.shuffle), toggle = prefs.shuffle) { toggleShuffle() },
        Item("repeat", when (prefs.repeat) { "All" -> "repeat all"; "One" -> "repeat one"; else -> "off" }) { cycleRepeat() },
        Item("hold switch", onOff(prefs.holdSwitch), chevron = true) { openList(holdMenu()) },
        Item("home screen", if (isHomeApp()) "drift" else "off", chevron = true) { openHomeSettings() },
        Item("apps", "everything else on the device", chevron = true) { openList(appsMenu()) },
        Item("refresh library", "read the music folders again") { library.refresh(); app.drift.ui.ArtCache.clearMisses(); showToast("Refreshing library") },
        Item("about", versionName, chevron = true) { openList(aboutMenu()) },
    )

    private fun rideSummary(): String =
        if (rideOn) prefs.rideVolume.toString() + " · riding now" else prefs.rideVolume.toString() + " · for the bike"

    /** Where Now Playing takes its accent from, song by song. */
    private fun npColourMenu(): ListScreen = ListScreen("now playing colour") {
        app.drift.ui.ArtAccent.modes.map { (key, name) ->
            Item(name, check = prefs.npAccent == key) { prefs.npAccent = key }
        }
    }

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

    /**
     * Sets the gain for the song playing. An untagged song is left alone rather than guessed at,
     * and a boost is held back to whatever the stored peak allows, so nothing ever clips.
     */
    private fun applyLoudness() {
        val mode = prefs.replayGain
        val t = player.current
        val g = if (t == null) null else library.gains[t.id]
        if (mode == "off" || g == null) { Loudness.set(0f); return }
        val raw = if (mode == "album" && !g.album.isNaN()) g.album else if (!g.track.isNaN()) g.track else g.album
        if (raw.isNaN()) { Loudness.set(0f); return }
        val headroom = if (g.peak.isNaN() || g.peak <= 0f) Float.MAX_VALUE
        else (-20.0 * kotlin.math.log10(g.peak.toDouble())).toFloat()
        Loudness.set(kotlin.math.min(raw, headroom).coerceIn(-24f, 12f))
    }

    /** What the loudness row says, and how many songs could use it. */
    private fun loudnessSummary(): String = when (prefs.replayGain) {
        "track" -> "track gain"
        "album" -> "album gain"
        else -> "off"
    }

    /** ReplayGain: a volume change the tagger measured, and nothing else. */
    private fun loudnessMenu(): ListScreen = ListScreen("loudness") {
        val tagged = library.gains.size
        listOf(
            Item("off", "every song at its own level", check = prefs.replayGain == "off") { prefs.replayGain = "off" },
            Item("track gain", "each song to the reference level", check = prefs.replayGain == "track") { prefs.replayGain = "track" },
            Item("album gain", "albums keep their own quiet and loud", check = prefs.replayGain == "album") { prefs.replayGain = "album" },
            Item("Tagged songs", tagged.toString(), info = true),
            Item("Now", if (Loudness.db == 0f) "no change" else "%+.2f dB".format(Loudness.db), info = true),
        )
    }

    /**
     * Pure on or off. Drift's own stages are suspended by the switch itself; Sony's engine is a
     * separate box in the path, so pure asks it for Source Direct and gives back what it found.
     */
    fun setPure(on: Boolean) {
        prefs.pure = on
        Purity.on = on
        if (sony.available) {
            if (on) {
                prefs.pureGaveBack = sony.get("getEnabledSourceDirect") as? Boolean ?: false
                sony.set("setEnabledSourceDirect", true)
            } else {
                sony.set("setEnabledSourceDirect", prefs.pureGaveBack)
            }
        }
        showToast(if (on) "Pure: nothing in the way" else "Pure off")
    }

    /**
     * What is between the file and the DAC, stage by stage. The first row is the only one that is
     * measured rather than reasoned about: the DSP itself says whether it touched the last block.
     */
    fun pureMenu(): ListScreen = ListScreen("pure") {
        val eqOn = eq.enabled
        val placed = eq.balance != 0 || eq.width != 100
        val rg = prefs.replayGain != "off" && Loudness.db != 0f
        val o = OutputStatus
        val file = player.current?.let { library.streamInfo[it.id] }
        val resampled = file != null && o.sampleRate != 0 && file.sampleRate != o.sampleRate
        fun held(what: String) = if (prefs.pure) "suspended — $what" else what
        listOf(
            Item("pure", if (prefs.pure) "nothing of Drift's own in the way" else "off", toggle = prefs.pure) { setPure(!prefs.pure) },
            Item("Samples", if (!player.isPlaying) "nothing playing" else if (Purity.touched) "being changed" else "untouched by Drift", info = true),
            Item("Equalizer", if (eqOn) held(eq.preset.lowercase()) else "off", info = true),
            Item("Balance and width", if (placed) held("${eq.balance} / ${eq.width}%") else "centre, full width", info = true),
            Item("ReplayGain", if (rg) held("%+.2f dB".format(Loudness.db)) else if (prefs.replayGain == "off") "off" else "no tag on this song", info = true),
            Item("Output", if (o.sampleRate == 0) "nothing playing" else
                (if (o.direct && !resampled) "direct to the DAC" else "Android's mixer") +
                    " · ${o.sampleRate / 1000.0} kHz", info = true),
            Item("Bit depth", "16- and 24-bit samples are shifted into 32-bit, not scaled", info = true),
            Item("Sony sound", sonySummary(), chevron = true) { openList(sonyMenu()) },
        )
    }

    private fun allFiles() = android.os.Environment.isExternalStorageManager()

    private fun cueSummary(): String = when {
        !allFiles() -> "needs access to files"
        library.cues == 0 -> "none found"
        else -> library.cues.toString() + if (library.cues == 1) " sheet" else " sheets"
    }

    /**
     * Cue sheets: what Drift found beside the music and what it made of each one. A single-file rip
     * becomes its tracks; a sheet beside an album that is already split changes nothing.
     */
    private fun cueMenu(): ListScreen = ListScreen("cue sheets") {
        if (!allFiles()) {
            return@ListScreen listOf(
                Item("Allow access to files", "a .cue is not a media file, so Android hides it", chevron = true) { askAllFiles() },
                Item("Why", "Drift reads .cue files and nothing else with it", info = true),
            )
        }
        val rows = library.cueReport.map { (name, what) -> Item(name, what, info = true) }
        listOf(Item("Sheets found", library.cues.toString(), info = true)) + rows +
            Item("Read them again", "after adding or editing a sheet") { library.refresh() }
    }

    /** Sends you to the one Android screen that can grant access to files as files. */
    private fun askAllFiles() {
        val i = android.content.Intent(
            android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
            android.net.Uri.parse("package:" + appContext.packageName),
        ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { appContext.startActivity(i) }.onFailure {
            runCatching {
                appContext.startActivity(
                    android.content.Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
        showToast("Allow Drift to manage files, then come back")
    }

    /** Does this song survive the quality filter? */
    fun keeps(t: Track) = quality.keeps(t, library.streamInfo[t.id])

    /** The filter menu: what the shelves should show. */
    fun qualitySheet() {
        sheet = Sheet(
            "quality",
            if (quality == Quality.All) "showing everything" else "showing " + quality.label,
            Quality.entries.map { q ->
                SheetRow(q.label, q.sub, accent = q == quality) {
                    quality = q
                    if (q != Quality.All) showToast(q.label)
                }
            },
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
