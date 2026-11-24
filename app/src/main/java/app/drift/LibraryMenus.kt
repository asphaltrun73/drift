package app.drift

import app.drift.data.Quality
import app.drift.data.Album
import app.drift.data.Folder
import app.drift.data.Genre
import app.drift.data.Library
import app.drift.data.LibraryStatus
import app.drift.data.Sorter
import app.drift.data.Track
import app.drift.data.isHiRes
import app.drift.nav.Glyph
import app.drift.nav.Item
import app.drift.nav.ListScreen
import app.drift.nav.Pivot

/* The library as Drift shows it: the collection's pivot rows, search, and the drill-down lists. */

fun duration(ms: Long): String {
    val s = (ms / 1000).toInt()
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

internal fun plural(n: Int, one: String) = "$n $one" + if (n == 1) "" else "s"

/** One row of the music page (or of search results). */
sealed interface Entry {
    /** The accent letter that starts a group (tap: the letter grid). */
    class Letter(val letter: String) : Entry
    /** A small heading (search results). */
    class Header(val text: String) : Entry
    /**
     * A row: optional cover, the title with a grey line under it, optional right-hand text (a time).
     * [name]: an artist name, whose last word shows in the accent.
     */
    class Line(
        val title: String, val sub: String?, val accent: Boolean = false,
        val art: Track? = null, val right: String? = null, val name: Boolean = false,
        /** An artist's own picture, which stands in front of [art] when there is one. */
        val photo: java.io.File? = null,
        /** The format and quality tag on the right (songs only). */
        val spec: String? = null,
        /** A long press: a song's context menu. */
        val onLong: (() -> Unit)? = null,
        val action: (() -> Unit)?,
    ) : Entry
    /** An album in the three-across grid: cover, title, a grey line. */
    class AlbumCell(val album: Album, val sub: String, val action: () -> Unit) : Entry
}

/** [items] with a letter square before each new first letter. */
private fun <T> grouped(items: List<T>, name: (T) -> String, row: (T, Int) -> Entry): List<Entry> {
    val out = ArrayList<Entry>(items.size + 27)
    var last = ""
    items.forEachIndexed { i, it ->
        val l = Sorter.letter(name(it)).lowercase()
        if (l != last) { out += Entry.Letter(l); last = l }
        out += row(it, i)
    }
    return out
}

/** The access / loading / empty states, in one place. */
private fun AppState.libraryState(): List<Entry>? = when (library.status) {
    LibraryStatus.NeedsPermission -> listOf(Entry.Line("Allow access", "Drift needs it to read your music", accent = true) { requestAccess() })
    LibraryStatus.Loading -> listOf(Entry.Line("Reading your library…", null, action = null))
    LibraryStatus.Ready -> if (library.library.isEmpty) listOf(Entry.Line("No music found", "Add music to the Music folder", action = null)) else null
}

fun AppState.pivotEntries(p: Pivot): List<Entry> {
    libraryState()?.let { return it }
    val lib = library.library
    // The quality filter: an album stays as long as one of its songs still qualifies.
    val albums = if (quality == Quality.All) lib.albums else lib.albums.filter { al -> al.tracks.any { keeps(it) } }
    val songs = if (quality == Quality.All) lib.songs else lib.songs.filter { keeps(it) }
    return when (p) {
        Pivot.Albums -> {
            // Two copies of one album (a FLAC rip and an MP3 one) each say what they are.
            val twice = albums.groupingBy { it.title.lowercase() + '\u0000' + it.artist.lowercase() }.eachCount()
            grouped(albums, { it.title }) { al, _ ->
                val both = (twice[al.title.lowercase() + '\u0000' + al.artist.lowercase()] ?: 0) > 1
                val sub = if (both) al.artist + " · " + spec(al.cover).substringBefore(' ') else al.artist
                Entry.AlbumCell(al, sub) { openAlbum(al) }
            }
        }
        Pivot.Artists -> {
            val kept = albums.map { it.artist }.toSet()
            grouped(lib.artists.filter { it.name in kept }, { it.name }) { a, _ ->
                Entry.Line(
                    a.name, plural(a.albums.size, "album") + " · " + plural(a.songs.size, "song"),
                    name = true, art = a.albums.first().cover, photo = app.drift.ui.ArtistArt.of(a.name),
                ) { openArtist(a) }
            }
        }
        Pivot.Songs -> grouped(songs, { it.title }) { t, i ->
            Entry.Line(t.title, t.artist, art = t, right = duration(t.durationMs), spec = spec(t), onLong = { songSheet(t) }) { play(songs, i) }
        }
        Pivot.Genres -> lib.genres.mapNotNull { g ->
            val kept = if (quality == Quality.All) g.songs else g.songs.filter { keeps(it) }
            if (kept.isEmpty()) null
            else Entry.Line(g.name, plural(kept.size, "song"), art = kept.firstOrNull()) { openList(genreMenu(g)) }
        }
        Pivot.Playlists -> playlistEntries(lib)
    }
}

/**
 * The playlists page: the ones made here first (with "my list"), then the smart ones and whatever
 * the card's own .m3u files hold. The first row makes a new one.
 */
fun AppState.playlistEntries(lib: Library = library.library): List<Entry> {
    libraryState()?.let { return it }
    val mine = lists.names.map { name ->
        val n = lists.size(name)
        Entry.Line(name, if (n == 0) "empty" else plural(n, "song"), accent = true, onLong = { listSheet(name) }) { openUserList(name) }
    }
    val rest = playlists(lib).map { (name, songs) ->
        Entry.Line(name, plural(songs.size, "song")) { openList(songList(name, songs, showTime = true)) }
    }
    return listOf(Entry.Line("new playlist…", "make one of your own", accent = true) { askNewList() }) + mine + rest
}

/** A long press on a playlist made here: rename it, empty it, or throw it away. */
fun AppState.listSheet(name: String) {
    if (name == app.drift.data.UserLists.MY_LIST) {
        sheet = Sheet(name, "the curated one", listOf(SheetRow("empty it") { lists.delete(name); showToast("my list is empty") }))
        return
    }
    sheet = Sheet(
        name, plural(lists.size(name), "song"),
        listOf(
            SheetRow("rename…") { ask = Ask("rename", name) { typed -> lists.rename(name, typed) } },
            SheetRow("delete") { lists.delete(name); showToast("Deleted $name") },
        ),
    )
}

/** The folders page: one row per storage volume, each wearing a cover and what is on it. */
fun AppState.folderEntries(): List<Entry> {
    libraryState()?.let { return it }
    return library.library.roots.map { f ->
        Entry.Line(f.name, plural(f.count, "song"), art = folderCover(f), spec = folderSpec(f)) { openList(folderMenu(f)) }
    }
}

/** The cover a folder wears: its own album's, or the first album of anything under it. */
internal fun AppState.folderCover(f: Folder): Track? {
    f.album?.let { id -> library.library.albumById[id]?.cover?.let { return it } }
    return f.deepFiles.firstOrNull()
}

/**
 * What is under a folder, as one tag: the full spec when every song matches ("FLAC 24/96"), the
 * format alone when they share one, and the commonest with a count of the rest when they don't —
 * so a folder of mixed rips says so before you open it.
 */
internal fun AppState.folderSpec(f: Folder): String? {
    val files = f.deepFiles
    if (files.isEmpty()) return null
    val specs = files.mapTo(LinkedHashSet()) { spec(it) }
    if (specs.size == 1) return specs.first()
    val kinds = files.groupingBy { spec(it).substringBefore(' ') }.eachCount()
    if (kinds.size == 1) return kinds.keys.first()
    val top = kinds.maxByOrNull { it.value } ?: return null
    return top.key + " +" + (kinds.size - 1)
}

/** Smart playlists first (only those with songs), then the device's own playlists. */
fun AppState.playlists(lib: Library): List<Pair<String, List<Track>>> {
    val info = library.streamInfo
    val smart = listOf(
        "Recently Added" to lib.tracks.sortedByDescending { it.dateAdded }.take(100),
        "Top Rated" to lib.songs.filter { ratings.get(it) >= 4 },
        "Hi-Res" to lib.songs.filter { isHiRes(it, info[it.id]) },
        "Lossless" to lib.songs.filter { it.isFlac || it.ext == "wav" || (it.ext == "m4a" && it.bitrate >= 500_000) },
    ).filter { it.second.isNotEmpty() }
    return smart + lib.playlists.map { it.name to it.tracks }
}

/** Search: artists, albums and songs whose names contain [q]. */
fun AppState.searchEntries(q: String): List<Entry> {
    libraryState()?.let { return it }
    val s = q.trim().lowercase()
    if (s.isEmpty()) return emptyList()
    val lib = library.library
    val out = ArrayList<Entry>()
    val artists = lib.artists.filter { s in it.name.lowercase() }.take(20)
    val albums = lib.albums.filter { s in it.title.lowercase() }.take(30)
    val songs = lib.songs.filter { s in it.title.lowercase() }.take(80)
    if (artists.isNotEmpty()) { out += Entry.Header("artists"); artists.forEach { a -> out += Entry.Line(a.name, plural(a.albums.size, "album"), name = true, art = a.albums.first().cover, photo = app.drift.ui.ArtistArt.of(a.name)) { openArtist(a) } } }
    if (albums.isNotEmpty()) { out += Entry.Header("albums"); albums.forEach { al -> out += Entry.Line(al.title, al.artist, art = al.cover) { openAlbum(al) } } }
    if (songs.isNotEmpty()) {
        out += Entry.Header("songs")
        songs.forEachIndexed { i, t ->
            out += Entry.Line(t.title, t.artist, art = t, right = duration(t.durationMs), spec = spec(t), onLong = { songSheet(t) }) { play(songs, i) }
        }
    }
    if (out.isEmpty()) out += Entry.Line("Nothing found", "Try part of a name", action = null)
    return out
}

fun AppState.shuffleAll() {
    val songs = library.library.songs
    if (songs.isEmpty()) { if (library.status == LibraryStatus.NeedsPermission) requestAccess() else showToast("No music found"); return }
    if (!prefs.shuffle) toggleShuffle()
    play(songs.shuffled(), 0)
}

// ------------------------------------------------------------------------------------ drill-downs

internal fun AppState.genreMenu(g: Genre): ListScreen = ListScreen(g.name) {
    listOf(Item("play all", plural(g.songs.size, "song"), glyph = Glyph.Play) { play(g.songs.shuffled(), 0) }) +
        g.artists.map { a ->
            Item(
                a.name, plural(a.albums.size, "album"), chevron = true,
                art = a.albums.first().cover, photo = app.drift.ui.ArtistArt.of(a.name),
            ) { openArtist(a) }
        }
}

internal fun AppState.folderMenu(f: Folder): ListScreen = ListScreen(f.name) {
    buildList {
        // A folder of folders can be played whole, which is how most rips are filed: one row per
        // album under one row for the artist.
        val deep = f.deepFiles
        if (deep.size > f.files.size) {
            add(
                Item(
                    "play everything here", plural(deep.size, "song") + " · this folder and all under it",
                    glyph = Glyph.Play,
                ) { play(deep, 0) }
            )
        }
        if (f.files.isNotEmpty()) {
            val only = if (f.folders.isEmpty()) "" else " · this folder only"
            add(Item("play these songs", plural(f.files.size, "song") + only, glyph = Glyph.Play) { play(f.files, 0) })
        }
        for (d in f.folders) {
            add(
                Item(
                    d.name, plural(d.count, "song"), chevron = true, art = folderCover(d),
                    glyph = Glyph.Folder, spec = folderSpec(d),
                ) { openList(folderMenu(d)) }
            )
        }
        f.files.forEachIndexed { i, t ->
            add(
                Item(
                    t.fileName.substringBeforeLast('.'), duration(t.durationMs),
                    glyph = Glyph.Note, spec = spec(t), onLong = { songSheet(t) },
                ) { play(f.files, i) }
            )
        }
        if (isEmpty()) add(Item("empty folder", info = true))
    }
}

internal fun AppState.songList(title: String, songs: List<Track>, showTime: Boolean): ListScreen = ListScreen(title) {
    songs.mapIndexed { i, t ->
        Item(
            t.title, if (showTime) t.artist + " · " + duration(t.durationMs) else t.artist,
            glyph = Glyph.Note, spec = spec(t), onLong = { songSheet(t) },
        ) { play(songs, i) }
    }
}

/**
 * The short tag a row carries on the right: "FLAC 24/96", "MP3 320", "ALAC", "DSD". The sample rate
 * and depth are only known for FLAC, which is read from the file headers in the background.
 */
fun AppState.spec(t: Track): String = app.drift.data.formatLabel(t, library.streamInfo[t.id])

/** "FLAC · 96 kHz / 24-bit" for a song (falls back to the short label when the header wasn't read). */
fun AppState.longFormat(t: Track): String {
    val info = library.streamInfo[t.id]
    if (t.isFlac && info != null) {
        val khz = (info.sampleRate / 1000.0).let { if (it % 1.0 == 0.0) it.toInt().toString() else "%.1f".format(it) }
        return "FLAC · $khz kHz / ${info.bits}-bit"
    }
    return app.drift.data.formatLabel(t, info)
}

/** An album's format line (its first song's). */
fun AppState.albumFormat(al: Album): String = longFormat(al.cover)
