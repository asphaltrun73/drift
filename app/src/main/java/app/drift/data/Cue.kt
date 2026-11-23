package app.drift.data

import android.os.Environment
import java.io.File
import java.util.Locale

/**
 * Cue sheets.
 *
 * A cue sheet is what an exact rip leaves beside the audio: where each track begins, what it is
 * called, and who played it. Two kinds exist in the wild. A *single-file* rip is one long audio
 * file for the whole disc, and without the sheet it is one enormous song — that is the kind Drift
 * has to read, and it turns such a file into the tracks the sheet describes, each one a slice of
 * the same file. The other kind sits beside an album that is already one file per track; those
 * songs are already in the library with their own tags, so Drift leaves them alone and says so.
 */
class CueTrack(
    val number: Int,
    val title: String,
    val performer: String,
    /** The audio file this track lives in, as the sheet names it. */
    val audio: String,
    val startMs: Long,
)

class CueSheet(
    val path: File,
    val album: String,
    val performer: String,
    val genre: String,
    val year: Int,
    val tracks: List<CueTrack>,
) {
    /** The audio files the sheet refers to, in the order it names them. */
    val files: List<String> get() = tracks.map { it.audio }.distinct()
    /** One file for the whole disc: the kind a player has to cut up itself. */
    val singleFile: Boolean get() = files.size == 1 && tracks.size > 1
}

object Cue {

    /**
     * Every .cue file sitting beside music Drift already knows about. Needs all-files access: a
     * .cue is not a media file, so the media store will not show it to an app that only has
     * permission to read audio.
     */
    fun find(tracks: List<Track>): List<File> {
        if (!Environment.isExternalStorageManager()) return emptyList()
        val folders = LinkedHashSet<String>()
        for (t in tracks) folders += folderOf(t)
        val out = ArrayList<File>()
        for (f in folders) {
            val dir = File(f)
            val found = runCatching { dir.listFiles { _, name -> name.endsWith(".cue", true) } }.getOrNull() ?: continue
            out += found
        }
        return out.sortedBy { it.path }
    }

    /** "/storage/0903-1206/Music/FLAC/English/" for a song on the card. */
    fun folderOf(t: Track): String {
        val root = if (t.volume == "external_primary") Environment.getExternalStorageDirectory().path
        else "/storage/" + t.volume
        return "$root/${t.relativePath}"
    }

    /** Reads a sheet. Returns null if the file holds no tracks at all. */
    fun parse(file: File): CueSheet? = runCatching {
        val text = file.readText(detectCharset(file))
        var album = ""
        var performer = ""
        var genre = ""
        var year = 0
        var audio = ""
        val tracks = ArrayList<CueTrack>()
        var number = 0
        var title = ""
        var who = ""
        var start = -1L
        var inTrack = false

        fun flush() {
            if (!inTrack) return
            tracks += CueTrack(
                number = if (number > 0) number else tracks.size + 1,
                title = title.ifEmpty { "Track ${tracks.size + 1}" },
                performer = who.ifEmpty { performer },
                audio = audio,
                startMs = if (start >= 0) start else 0L,
            )
            inTrack = false; title = ""; who = ""; start = -1L
        }

        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val word = line.substringBefore(' ').uppercase(Locale.ROOT)
            val rest = line.substringAfter(' ', "").trim()
            when (word) {
                "REM" -> {
                    val k = rest.substringBefore(' ').uppercase(Locale.ROOT)
                    val v = unquote(rest.substringAfter(' ', ""))
                    if (k == "GENRE") genre = v
                    if (k == "DATE") year = Regex("\\d{4}").find(v)?.value?.toIntOrNull() ?: year
                }
                "PERFORMER" -> if (inTrack) who = unquote(rest) else performer = unquote(rest)
                "TITLE" -> if (inTrack) title = unquote(rest) else album = unquote(rest)
                "FILE" -> { flush(); audio = unquote(rest.substringBeforeLast(' ')) }
                "TRACK" -> {
                    flush()
                    inTrack = true
                    number = rest.substringBefore(' ').toIntOrNull() ?: 0
                }
                // INDEX 01 is where the track proper begins; INDEX 00 is the pre-gap before it.
                "INDEX" -> if (inTrack && rest.substringBefore(' ') == "01") {
                    start = frames(rest.substringAfter(' ', "").trim())
                }
            }
        }
        flush()
        if (tracks.isEmpty()) null else CueSheet(file, album, performer, genre, year, tracks)
    }.getOrNull()

    /** A cue sheet is usually UTF-8 these days and Latin-1 when it is not; a BOM settles it. */
    private fun detectCharset(file: File): java.nio.charset.Charset = runCatching {
        val b = ByteArray(3)
        file.inputStream().use { it.read(b) }
        if (b[0] == 0xEF.toByte() && b[1] == 0xBB.toByte() && b[2] == 0xBF.toByte()) Charsets.UTF_8 else Charsets.UTF_8
    }.getOrDefault(Charsets.UTF_8)

    private fun unquote(s: String) = s.trim().removeSurrounding("\"").trim()

    /** "mm:ss:ff", where ff is one of the CD's 75 frames per second. */
    private fun frames(t: String): Long {
        val p = t.split(':')
        if (p.size < 2) return 0L
        val m = p[0].toLongOrNull() ?: 0L
        val s = p[1].toLongOrNull() ?: 0L
        val f = if (p.size > 2) p[2].toLongOrNull() ?: 0L else 0L
        return (m * 60 + s) * 1000L + f * 1000L / 75L
    }

    /**
     * Turns a single-file rip into one [Track] per cue track, each a slice of the same file.
     * Returns an empty list when the sheet is of the other kind, or its audio is missing.
     */
    fun split(sheet: CueSheet, inFolder: List<Track>): List<Track> {
        if (!sheet.singleFile) return emptyList()
        val name = sheet.files.first()
        // The sheet names the file as it was before encoding: "01 - Album.wav" for a .flac.
        val stem = name.substringBeforeLast('.').lowercase(Locale.ROOT)
        val host = inFolder.firstOrNull { it.fileName.equals(name, true) }
            ?: inFolder.firstOrNull { it.fileName.substringBeforeLast('.').lowercase(Locale.ROOT) == stem }
            ?: return emptyList()
        val whole = host.durationMs
        return sheet.tracks.mapIndexed { i, cut ->
            val end = sheet.tracks.getOrNull(i + 1)?.startMs ?: whole
            Track(
                // Negative, and derived from the file it came out of: a virtual song needs an id of
                // its own for queues and playlists, and must never collide with a real one.
                id = -(host.id * 128 + cut.number.coerceIn(1, 127)),
                uri = host.uri,
                title = cut.title,
                artist = cut.performer.ifEmpty { sheet.performer.ifEmpty { host.artist } },
                albumArtist = sheet.performer.ifEmpty { host.albumArtist },
                hasAlbumArtist = sheet.performer.isNotEmpty(),
                album = sheet.album.ifEmpty { host.album },
                albumId = host.albumId,
                genre = sheet.genre.ifEmpty { host.genre },
                disc = 0,
                number = cut.number,
                year = if (sheet.year > 0) sheet.year else host.year,
                durationMs = (end - cut.startMs).coerceAtLeast(0L),
                mime = host.mime,
                bitrate = host.bitrate,
                volume = host.volume,
                relativePath = host.relativePath,
                fileName = host.fileName,
                dateAdded = host.dateAdded,
                size = host.size,
                dateModified = host.dateModified,
                startMs = cut.startMs,
                endMs = end,
            )
        }
    }
}
