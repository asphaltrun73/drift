package app.drift.data

import android.net.Uri
import androidx.compose.runtime.Immutable
import java.text.CollationKey
import java.text.Collator
import java.util.Locale

/** One audio file, as indexed by Android's media store. */
@Immutable
class Track(
    val id: Long,
    val uri: Uri,
    val title: String,
    val artist: String,
    val albumArtist: String,          // falls back to artist
    val hasAlbumArtist: Boolean,      // true if the file has a real album-artist tag
    val album: String,
    val albumId: Long,
    val genre: String,
    val disc: Int,
    val number: Int,
    val year: Int,
    val durationMs: Long,
    val mime: String,
    val bitrate: Int,
    val volume: String,
    val relativePath: String,         // "Music/FLAC/English/"
    val fileName: String,
    val dateAdded: Long,
    val size: Long,
    val dateModified: Long,
    /** A cue sheet's slice of a longer file: where this song starts and ends in it. */
    val startMs: Long = 0L,
    val endMs: Long = 0L,
) {
    /** True for a song a cue sheet cut out of a single-file rip. */
    val isCut: Boolean get() = endMs > startMs
    val ext: String get() = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
    val isFlac: Boolean get() = mime == "audio/flac" || ext == "flac"
}

@Immutable
class Album(
    val id: Long,
    val title: String,
    val artist: String,
    val year: Int,
    val genre: String,
    val tracks: List<Track>,
) {
    /** Track whose embedded art represents the album. */
    val cover: Track get() = tracks.first()
}

@Immutable
class Artist(val name: String, val albums: List<Album>) {
    val songs: List<Track> by lazy { albums.flatMap { it.tracks } }
}

@Immutable
class Genre(val name: String, val artists: List<Artist>, val songs: List<Track>)

@Immutable
class Playlist(val name: String, val tracks: List<Track>)

/** A folder in the storage tree. */
@Immutable
class Folder(
    val name: String,
    val volume: String,
    val path: String,                 // relative path with trailing slash, "" for a volume root
    val folders: List<Folder>,
    val files: List<Track>,
) {
    val count: Int by lazy { files.size + folders.sumOf { it.count } }
    /** Every song under this folder: the ones in it first, then each subfolder's in turn. */
    val deepFiles: List<Track> by lazy { files + folders.flatMap { it.deepFiles } }
    /** The album, if every file directly in this folder belongs to one album (used for folder art). */
    val album: Long? by lazy { files.map { it.albumId }.distinct().singleOrNull() }
}

/** Technical stream info read from the file header (FLAC only for now). */
@Immutable
data class StreamInfo(val sampleRate: Int, val bits: Int)

/**
 * ReplayGain, as the tagger left it: how many dB this song (or its album) sits from the reference
 * level, and the loudest sample in it. NaN where a file carries no such tag. Nothing here changes
 * a waveform — a gain is a volume change, and the peak is what keeps it from clipping.
 */
data class Gain(val track: Float, val album: Float, val peak: Float) {
    val any: Boolean get() = !track.isNaN() || !album.isNaN()
}

@Immutable
class Library(
    val tracks: List<Track>,
    val songs: List<Track>,           // sorted by title
    val albums: List<Album>,          // sorted by title
    val artists: List<Artist>,        // album artists, sorted
    val genres: List<Genre>,
    val playlists: List<Playlist>,    // from the media store (.m3u etc.)
    val roots: List<Folder>,          // one per storage volume
    val albumById: Map<Long, Album>,
    val folderArt: Map<String, Uri>,  // "volume/relative/path/" -> cover image
) {
    val isEmpty get() = tracks.isEmpty()

    companion object {
        val EMPTY = Library(emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyMap(), emptyMap())
    }
}

/** Locale-aware, case-insensitive sort that ignores a leading "The ", like an iPod. */
class Sorter {
    private val collator: Collator = Collator.getInstance().apply { strength = Collator.SECONDARY }
    private val cache = HashMap<String, CollationKey>()
    fun key(s: String): CollationKey = cache.getOrPut(s) { collator.getCollationKey(strip(s)) }
    fun <T> sort(list: List<T>, by: (T) -> String): List<T> = list.sortedWith { a, b -> key(by(a)).compareTo(key(by(b))) }

    companion object {
        fun strip(s: String): String = s.trim().removePrefix("The ").removePrefix("the ").trim()

        /** Index letter for fast scrolling: A–Z, or # for digits and symbols. */
        fun letter(s: String): String {
            val c = strip(s).firstOrNull() ?: return "#"
            return if (c.isLetter()) c.uppercaseChar().toString() else "#"
        }
    }
}

object LibraryBuilder {
    const val UNKNOWN_GENRE = "Unknown Genre"

    fun build(
        tracks: List<Track>,
        playlists: List<Pair<String, List<Long>>>,
        volumeLabels: Map<String, String>,
        folderArt: Map<String, Uri>,
    ): Library {
        val s = Sorter()
        val byId = tracks.associateBy { it.id }

        /*
         * Album grouping, in the order people expect:
         * 1. Songs with the same album name in the same folder are one album, whatever their artist
         *    tags say (soundtracks and compilations often tag every song with a different artist).
         * 2. The album's artist is the album artist shared by at least half its songs, else
         *    "Various Artists".
         * 3. Same-named albums with the same artist in different folders are merged (e.g. FLAC and
         *    MP3 copies of one album).
         */
        fun norm(x: String) = x.trim().lowercase()
        fun resolveArtist(ts: List<Track>): String {
            val (name, n) = ts.groupingBy { it.albumArtist }.eachCount().maxByOrNull { it.value } ?: return "Unknown Artist"
            return if (n * 2 >= ts.size) name else "Various Artists"
        }
        val perFolder = tracks.groupBy { norm(it.album) + '\u0000' + it.volume + '/' + it.relativePath }.values
        // …but a lossless copy and a lossy one are different records to anybody who cares, so the
        // quality is part of what makes two folders the same album.
        val merged = perFolder
            .groupBy { ts -> norm(ts.first().album) + '\u0000' + norm(resolveArtist(ts)) + '\u0000' + isLossless(ts.first()) }
            .values
        val albums = merged.map { groups ->
            val ts = groups.flatten()
            val sorted = ts.sortedWith(compareBy<Track>({ it.disc }, { if (it.number == 0) Int.MAX_VALUE else it.number }).thenBy { s.key(it.title) })
            Album(
                id = ts.first().albumId,
                title = ts.first().album,
                artist = resolveArtist(ts),
                year = ts.maxOf { it.year },
                genre = ts.groupingBy { it.genre }.eachCount().maxByOrNull { it.value }?.key ?: UNKNOWN_GENRE,
                tracks = sorted,
            )
        }
        val albumsSorted = s.sort(albums) { it.title }
        val albumOfTrack = HashMap<Long, Album>().apply { for (al in albums) for (t in al.tracks) put(t.id, al) }

        val artists = albums.groupBy { it.artist }.map { (name, als) ->
            Artist(name, als.sortedWith(compareBy<Album> { it.year }.thenBy { s.key(it.title) }))
        }.let { s.sort(it) { a -> a.name } }

        val genres = tracks.groupBy { it.genre }.map { (g, ts) ->
            val names = ts.mapNotNull { albumOfTrack[it.id]?.artist }.toSet()
            Genre(g, artists.filter { it.name in names }, s.sort(ts) { it.title })
        }.sortedWith(compareBy<Genre> { it.name == UNKNOWN_GENRE }.thenBy { s.key(it.name) })

        val pls = playlists.mapNotNull { (name, ids) ->
            ids.mapNotNull { byId[it] }.takeIf { it.isNotEmpty() }?.let { Playlist(name, it) }
        }

        return Library(
            tracks = tracks,
            songs = s.sort(tracks) { it.title },
            albums = albumsSorted,
            artists = artists,
            genres = genres,
            playlists = s.sort(pls) { it.name },
            roots = folderTree(tracks, volumeLabels, s),
            // Every media-store album id (including split halves) points at its merged album.
            albumById = buildMap { for (al in albums) for (t in al.tracks) put(t.albumId, al) },
            folderArt = folderArt,
        )
    }

    private class Node(val name: String, val volume: String, val path: String) {
        val children = LinkedHashMap<String, Node>()
        val files = ArrayList<Track>()
    }

    private fun folderTree(tracks: List<Track>, labels: Map<String, String>, s: Sorter): List<Folder> {
        val roots = LinkedHashMap<String, Node>()
        for (t in tracks) {
            var n = roots.getOrPut(t.volume) { Node(labels[t.volume] ?: t.volume, t.volume, "") }
            var path = ""
            for (part in t.relativePath.split('/').filter { it.isNotEmpty() }) {
                path += "$part/"
                n = n.children.getOrPut(part) { Node(part, t.volume, path) }
            }
            n.files += t
        }
        fun freeze(n: Node): Folder = Folder(
            n.name, n.volume, n.path,
            s.sort(n.children.values.map(::freeze)) { it.name },
            n.files.sortedWith { a, b -> s.key(a.fileName).compareTo(s.key(b.fileName)) },
        )
        // Internal storage first, then removable cards.
        return roots.values.map(::freeze).sortedBy { if (it.volume == "external_primary") 0 else 1 }
    }
}
