package app.drift

import app.drift.data.Library
import app.drift.data.Track
import app.drift.data.UserLists
import app.drift.nav.EntriesScreen

/*
 * What a long press on a song offers, and the playlists made here.
 *
 * Drift keeps its own playlists ([UserLists]); "my list" is the curated one the home menu points
 * at. Songs are held by path, so a rescan of the card never empties a list.
 */

// ------------------------------------------------------------------------------------ resolving

private var keyLib: Library? = null
private var keyMap: Map<String, Track> = emptyMap()

/** The songs of a list, in the order they were added (ones no longer on the card drop out). */
fun AppState.listSongs(name: String): List<Track> {
    val lib = library.library
    if (keyLib !== lib) { keyMap = lib.tracks.associateBy { UserLists.key(it) }; keyLib = lib }
    return lists.keys(name).mapNotNull { keyMap[it] }
}

// ------------------------------------------------------------------------------------ the menu

/**
 * The long-press menu for [t]. [inList] is the playlist being looked at, if any, so the song can be
 * taken out of it again.
 */
fun AppState.songSheet(t: Track, inList: String? = null) {
    if (app.drift.hold.Hold.refuse()) return
    val lib = library.library
    val mine = lists.has(UserLists.MY_LIST, t)
    val loved = ratings.get(t) >= 4
    val album = lib.albumById[t.albumId]
    val artist = lib.artists.firstOrNull { it.name == t.albumArtist || it.name == t.artist }
    sheet = Sheet(
        t.title, t.artist,
        buildList {
            add(SheetRow("play next") { if (!player.playNext(t)) play(listOf(t), 0) else showToast("Playing next") })
            add(SheetRow("add to queue") { if (!player.addLast(t)) play(listOf(t), 0) else showToast("Added to the queue") })
            add(
                SheetRow(if (mine) "remove from my list" else "add to my list", accent = !mine) {
                    if (mine) { lists.remove(UserLists.MY_LIST, t); showToast("Removed from my list") }
                    else { lists.add(UserLists.MY_LIST, t); showToast("Added to my list") }
                }
            )
            add(SheetRow("add to playlist…") { pickListSheet(t) })
            if (inList != null) add(
                SheetRow("remove from $inList") { lists.remove(inList, t); showToast("Removed from $inList") }
            )
            add(SheetRow(if (loved) "unlove" else "love") { ratings.set(t, if (loved) 0 else 5) })
            if (album != null) add(SheetRow("go to album", album.title) { openAlbum(album) })
            if (artist != null) add(SheetRow("go to artist", artist.name) { openArtist(artist) })
        },
    )
}

/** Which playlist to add [t] to — or a new one. */
fun AppState.pickListSheet(t: Track) {
    sheet = Sheet(
        "add to…", t.title,
        buildList {
            add(SheetRow("new playlist…", accent = true) { askNewList(t) })
            for (name in lists.names) {
                val n = lists.size(name)
                add(SheetRow(name, if (n == 0) "empty" else "$n song${if (n == 1) "" else "s"}") {
                    if (lists.add(name, t)) showToast("Added to $name") else showToast("Already in $name")
                })
            }
        },
    )
}

/** Type a name, make the list, and drop [t] (if given) into it. */
fun AppState.askNewList(t: Track? = null) {
    ask = Ask("new playlist", "") { typed ->
        val name = lists.create(typed)
        if (t != null) lists.add(name, t)
        showToast(if (t != null) "Added to $name" else "Made $name")
    }
}

// ------------------------------------------------------------------------------------ pages

/** A playlist made here, as a page of song rows (long press to take one out again). */
fun AppState.userListEntries(name: String): List<Entry> {
    val songs = listSongs(name)
    if (songs.isEmpty()) return listOf(
        Entry.Line("Nothing here yet", "Long press a song to add it", action = null)
    )
    return songs.mapIndexed { i, t ->
        Entry.Line(
            t.title, t.artist, art = t, right = duration(t.durationMs), spec = spec(t),
            onLong = { songSheet(t, inList = name) },
        ) { play(songs, i) }
    }
}

fun AppState.openUserList(name: String) = openEntries(EntriesScreen(covers.shown(name)) { userListEntries(name) })
