package app.drift

import android.net.Uri
import app.drift.data.Quality
import app.drift.data.Covers
import app.drift.data.Track
import app.drift.data.UserLists
import app.drift.nav.Glyph
import app.drift.nav.Item
import app.drift.nav.ListScreen
import app.drift.ui.FlowCard

/*
 * What cover flow stands in its row: albums, or playlists.
 *
 * A playlist wears the cover most of its songs come from, unless a cover has been chosen for it —
 * one of the albums inside it, or a picture from the device (see [Covers]).
 */

fun AppState.albumCards(): List<FlowCard> = library.library.albums
    .filter { al -> quality == Quality.All || al.tracks.any { keeps(it) } }
    .map { al ->
    FlowCard(key = al.id, art = al.cover, image = null, title = al.title, sub = al.artist) {
        openAlbumFromCover(al)
    }
}

/**
 * Artists, in the same row. Each one wears their own picture where there is one — fetched onto the
 * device by `tools/fetch-artist-art.js` and drawn in monochrome, so a row of faces reads as one set
 * beside the colour of the album covers. Where there is none, the cover of their first album stands
 * in, which is what every artist used to wear.
 */
fun AppState.artistCards(): List<FlowCard> = library.library.artists
    .filter { a -> quality == Quality.All || a.songs.any { keeps(it) } }
    .map { a ->
        FlowCard(
            key = a.name.hashCode().toLong(),
            art = a.albums.first().cover,
            image = null,
            photo = app.drift.ui.ArtistArt.of(a.name),
            title = a.name,
            sub = plural(a.albums.size, "album") + " · " + plural(a.songs.size, "song"),
        ) { openArtistFromCover(a) }
    }

fun AppState.playlistCards(): List<FlowCard> {
    val lib = library.library
    covers.version.intValue          // rebuild when a cover is chosen
    lists.version.intValue           // …or when a list made here changes
    val mine = lists.names.map { name -> name to listSongs(name) }
    val rest = playlists(lib).map { it.first to it.second }
    return (mine + rest).mapIndexed { i, (name, songs) ->
        val (art, image) = playlistCover(name, songs)
        FlowCard(
            key = name.hashCode().toLong() * 31 + i,
            art = art,
            image = image,
            title = covers.shown(name),
            sub = if (songs.isEmpty()) "empty" else "${songs.size} song" + if (songs.size == 1) "" else "s",
            onLong = { coverSheet(name, songs) },
        ) {
            if (lists.exists(name)) openUserList(name) else openList(songList(name, songs, showTime = true))
        }
    }
}

/** The picture a playlist shows: the one chosen for it, or the album most of its songs come from. */
fun AppState.playlistCover(name: String, songs: List<Track>): Pair<Track?, Uri?> {
    val chosen = covers.get(name)
    if (chosen != null) {
        if (chosen.startsWith("uri:")) return null to Uri.parse(chosen.removePrefix("uri:"))
        if (chosen.startsWith("album:")) {
            val id = chosen.removePrefix("album:").toLongOrNull()
            library.library.albumById[id]?.let { return it.cover to null }
        }
    }
    val common = songs.groupingBy { it.albumId }.eachCount().maxByOrNull { it.value }?.key
    return (songs.firstOrNull { it.albumId == common } ?: songs.firstOrNull()) to null
}

/** The edit menu for the playlist in front: its name, its cover, and getting rid of it. */
fun AppState.coverSheet(name: String, songs: List<Track>) {
    if (app.drift.hold.Hold.refuse()) return
    val mine = lists.exists(name)
    sheet = Sheet(
        covers.shown(name), if (songs.isEmpty()) "empty" else "${songs.size} song" + if (songs.size == 1) "" else "s",
        buildList {
            add(SheetRow("rename…", accent = true) { askRename(name) })
            add(SheetRow("pick a picture…", "anything on the device") { pickCover(name) })
            if (songs.isNotEmpty()) add(SheetRow("choose a cover from its songs") { openList(coverFromSongs(name, songs)) })
            if (covers.get(name) != null) add(SheetRow("back to the automatic cover") { covers.set(name, null) })
            if (name == UserLists.MY_LIST) add(SheetRow("empty it") { lists.delete(name); showToast("my list is empty") })
            else if (mine) add(SheetRow("delete") { deleteList(name) })
        },
    )
}

/**
 * Type a new name. A list made here is really renamed, cover and all; everything else — my list,
 * the smart ones, the card's own .m3u files — keeps its name underneath and is shown by yours.
 */
fun AppState.askRename(name: String) {
    ask = Ask("rename", covers.shown(name)) { typed ->
        val wanted = typed.trim()
        if (wanted.isEmpty() || wanted == covers.shown(name)) return@Ask
        if (lists.exists(name) && name != UserLists.MY_LIST) {
            val now = lists.rename(name, wanted)
            val cover = covers.get(name)
            if (cover != null) { covers.set(now, cover); covers.set(name, null) }
        } else {
            covers.rename(name, wanted.takeIf { it != name })
        }
        showToast("Renamed to $wanted")
    }
}

private fun AppState.deleteList(name: String) {
    lists.delete(name)
    covers.set(name, null)
    covers.rename(name, null)
    showToast("Deleted $name")
}

/** The albums inside a playlist, to pick one of their covers. */
private fun AppState.coverFromSongs(name: String, songs: List<Track>): ListScreen = ListScreen("its cover") {
    val lib = library.library
    songs.map { it.albumId }.distinct().mapNotNull { id -> lib.albumById[id] }.map { al ->
        Item(al.title, al.artist, art = al.cover, glyph = Glyph.Card, check = covers.get(name) == Covers.album(al.id)) {
            covers.set(name, Covers.album(al.id))
            showToast("Cover set")
            back()
        }
    }.ifEmpty { listOf(Item("no covers in this playlist", info = true)) }
}

/** Android's photo picker, then the choice is kept for good. */
private fun AppState.pickCover(name: String) {
    pickImage { uri ->
        if (uri == null) return@pickImage
        covers.set(name, Covers.image(uri.toString()))
        showToast("Cover set")
    }
}
