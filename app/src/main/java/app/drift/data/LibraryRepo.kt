package app.drift.data

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.storage.StorageManager
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class LibraryStatus { NeedsPermission, Loading, Ready }

/**
 * Builds the music library from Android's media store and keeps it current.
 * All I/O runs off the main thread; the UI observes [library], [status] and [streamInfo].
 */
class LibraryRepo(private val context: Context, private val scope: CoroutineScope) {
    var library by mutableStateOf(Library.EMPTY)
        private set
    var status by mutableStateOf(LibraryStatus.NeedsPermission)
        private set

    /** FLAC bit depth / sample rate, filled in progressively after a load. */
    val streamInfo = mutableStateMapOf<Long, StreamInfo>()
    /** ReplayGain tags, by track id, for the songs that carry them. */
    val gains = mutableStateMapOf<Long, Gain>()
    /** What was made of each cue sheet found, for Settings. */
    var cueReport by mutableStateOf<List<Pair<String, String>>>(emptyList())
        private set
    var cues by mutableIntStateOf(0)
        private set

    private val resolver = context.contentResolver
    private var loadJob: Job? = null
    private var observing = false
    private val infoCache = File(context.filesDir, "streaminfo.v1")
    private val gainCache = File(context.filesDir, "gains.v1")

    fun hasPermission(): Boolean =
        context.checkSelfPermission(audioPermission) == PackageManager.PERMISSION_GRANTED

    /** Loads (or reloads) the library if access has been granted. */
    fun refresh() {
        if (!hasPermission()) { status = LibraryStatus.NeedsPermission; return }
        if (library.isEmpty) status = LibraryStatus.Loading
        loadJob?.cancel()
        loadJob = scope.launch {
            // The artist pictures are files beside the music, not something the app carries: look
            // again for them whenever the library is read, so a fresh push shows up on a rescan.
            withContext(Dispatchers.IO) { app.drift.ui.ArtistArt.refresh() }
            // The media store can refuse a query outright — "Volume external_primary not found"
            // while the card is settling, say. That is worth a retry, never a crash.
            var lib = withContext(Dispatchers.IO) { runCatching { query() }.getOrNull() }
            if (lib == null) {
                android.util.Log.w("Drift", "Library query refused; trying again shortly")
                kotlinx.coroutines.delay(1500)
                lib = withContext(Dispatchers.IO) { runCatching { query() }.getOrNull() }
            }
            if (lib == null) { status = LibraryStatus.Ready; return@launch }
            library = lib
            android.util.Log.i("Drift", "Library: ${lib.tracks.size} songs, ${lib.albums.size} albums, ${lib.artists.size} artists, ${lib.genres.size} genres, ${lib.playlists.size} playlists")
            status = LibraryStatus.Ready
            observe()
            withContext(Dispatchers.IO) { readStreamInfo(lib) }
            withContext(Dispatchers.IO) { readGains(lib) }
        }
    }

    /** New, changed or removed files show up by themselves (debounced: the scanner fires in bursts). */
    private fun observe() {
        if (observing) return
        observing = true
        var pending: Job? = null
        resolver.registerContentObserver(
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL), true,
            object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    pending?.cancel()
                    pending = scope.launch { delay(1500); refresh() }
                }
            },
        )
    }

    // ------------------------------------------------------------------------------- media store

    private fun query(): Library {
        val uri = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val cols = arrayOf(
            MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM_ARTIST, MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.GENRE, MediaStore.Audio.Media.TRACK, MediaStore.Audio.Media.YEAR,
            MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.MIME_TYPE, MediaStore.Audio.Media.BITRATE,
            MediaStore.Audio.Media.VOLUME_NAME, MediaStore.Audio.Media.RELATIVE_PATH, MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.DATE_ADDED, MediaStore.Audio.Media.SIZE, MediaStore.Audio.Media.DATE_MODIFIED,
        )
        // Music only: no ringtones/notifications, and no MIDI (sample packs, not songs).
        val where = "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.MIME_TYPE} NOT LIKE '%midi%'"
        val tracks = ArrayList<Track>(2048)
        resolver.query(uri, cols, where, null, null)?.use { c ->
            fun str(i: Int) = c.getString(i)?.trim()?.takeIf { it.isNotEmpty() && it != "<unknown>" }
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val name = str(14) ?: continue
                val artist = str(2) ?: "Unknown Artist"
                val tn = c.getInt(7)
                tracks += Track(
                    id = id,
                    uri = ContentUris.withAppendedId(uri, id),
                    title = cleanTitle(str(1), name),
                    artist = artist,
                    albumArtist = str(3) ?: artist,
                    hasAlbumArtist = str(3) != null,
                    album = str(4) ?: "Unknown Album",
                    albumId = c.getLong(5),
                    genre = str(6) ?: LibraryBuilder.UNKNOWN_GENRE,
                    disc = tn / 1000,
                    number = tn % 1000,
                    year = c.getInt(8),
                    durationMs = c.getLong(9),
                    mime = str(10) ?: "",
                    bitrate = c.getInt(11),
                    volume = str(12) ?: MediaStore.VOLUME_EXTERNAL_PRIMARY,
                    relativePath = str(13) ?: "",
                    fileName = name,
                    dateAdded = c.getLong(15),
                    size = c.getLong(16),
                    dateModified = c.getLong(17),
                )
            }
        }
        return LibraryBuilder.build(applyCues(tracks), queryPlaylists(), volumeLabels(), queryFolderArt())
    }

    /**
     * Cue sheets: a single-file rip becomes the songs its sheet describes, and the one enormous
     * file it came out of leaves the library. A sheet beside an album that is already one file per
     * track changes nothing — those songs are in the library with their own tags already.
     */
    private fun applyCues(tracks: List<Track>): List<Track> {
        val sheets = Cue.find(tracks)
        cues = sheets.size
        if (sheets.isEmpty()) {
            cueReport = if (Environment.isExternalStorageManager()) emptyList()
            else listOf("All-files access" to "needed to see .cue files at all")
            return tracks
        }
        val byFolder = tracks.groupBy { Cue.folderOf(it) }
        val report = ArrayList<Pair<String, String>>()
        val drop = HashSet<Long>()
        val add = ArrayList<Track>()
        for (file in sheets) {
            val sheet = Cue.parse(file)
            val name = file.name
            if (sheet == null) { report += name to "could not be read"; continue }
            val near = byFolder[file.parent + "/"] ?: byFolder[file.parent] ?: emptyList()
            val cut = Cue.split(sheet, near)
            when {
                cut.isNotEmpty() -> {
                    drop += cut.first().let { c -> near.first { it.fileName == c.fileName }.id }
                    add += cut
                    report += name to "${cut.size} tracks out of one file"
                }
                !sheet.singleFile -> report += name to "album is already one file per track"
                else -> report += name to "its audio file is not in the library"
            }
        }
        cueReport = report
        if (add.isEmpty()) return tracks
        android.util.Log.i("Drift", "Cue sheets: ${add.size} tracks from ${drop.size} single-file rips")
        return tracks.filterNot { it.id in drop } + add
    }

    @Suppress("DEPRECATION") // Audio.Playlists is still the way to read .m3u playlists the scanner found.
    private fun queryPlaylists(): List<Pair<String, List<Long>>> = runCatching {
        val out = ArrayList<Pair<String, List<Long>>>()
        val pUri = MediaStore.Audio.Playlists.getContentUri(MediaStore.VOLUME_EXTERNAL)
        resolver.query(pUri, arrayOf(MediaStore.Audio.Playlists._ID, MediaStore.Audio.Playlists.NAME), null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val pid = c.getLong(0)
                val name = c.getString(1) ?: continue
                val ids = ArrayList<Long>()
                val mUri = MediaStore.Audio.Playlists.Members.getContentUri(MediaStore.VOLUME_EXTERNAL, pid)
                resolver.query(mUri, arrayOf(MediaStore.Audio.Playlists.Members.AUDIO_ID), null, null, MediaStore.Audio.Playlists.Members.PLAY_ORDER)?.use { m ->
                    while (m.moveToNext()) ids += m.getLong(0)
                }
                out += cleanTitle(null, "$name.m3u") to ids
            }
        }
        out
    }.getOrDefault(emptyList())

    /** cover.jpg / folder.jpg / front.jpg / albumart*.jpg next to the music, keyed by folder. */
    private fun queryFolderArt(): Map<String, Uri> = runCatching {
        if (context.checkSelfPermission(imagePermission) != PackageManager.PERMISSION_GRANTED) return emptyMap()
        val iUri = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        val out = HashMap<String, Uri>()
        val prio = listOf("cover", "folder", "front", "albumart")
        val where = prio.joinToString(" OR ") { "${MediaStore.Images.Media.DISPLAY_NAME} LIKE '$it%'" }
        resolver.query(
            iUri,
            arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.VOLUME_NAME, MediaStore.Images.Media.RELATIVE_PATH, MediaStore.Images.Media.DISPLAY_NAME),
            where, null, null,
        )?.use { c ->
            val rank = HashMap<String, Int>()
            while (c.moveToNext()) {
                val key = "${c.getString(1)}/${c.getString(2)}"
                val r = prio.indexOfFirst { c.getString(3).lowercase().startsWith(it) }.let { if (it < 0) 99 else it }
                if (r < (rank[key] ?: 100)) { rank[key] = r; out[key] = ContentUris.withAppendedId(iUri, c.getLong(0)) }
            }
        }
        out
    }.getOrDefault(emptyMap())

    private fun volumeLabels(): Map<String, String> {
        val sm = context.getSystemService(StorageManager::class.java)
        val out = HashMap<String, String>()
        for (v in sm.storageVolumes) {
            val name = v.mediaStoreVolumeName ?: continue
            out[name] = if (v.isPrimary) "Internal storage" else if (v.isRemovable) "SD card" else v.getDescription(context)
        }
        return out
    }

    // ------------------------------------------------------------------------------- FLAC headers

    /**
     * Reads bit depth and sample rate from each FLAC file's STREAMINFO block (first ~42 bytes,
     * after an optional ID3 tag). Results are cached on disk keyed by id + size + modified time,
     * so only new or changed files are read again.
     */
    private suspend fun readStreamInfo(lib: Library) {
        val cached = loadInfoCache()
        val fresh = HashMap<Long, StreamInfo>()
        val lines = StringBuilder()
        var dirty = false
        for (t in lib.tracks) {
            if (!readable(t)) continue
            val stamp = "${t.id},${t.size},${t.dateModified}"
            val info = cached[stamp] ?: readHeader(t)?.also { dirty = true } ?: continue
            fresh[t.id] = info
            lines.append(stamp).append(',').append(info.sampleRate).append(',').append(info.bits).append('\n')
        }
        withContext(Dispatchers.Main) { streamInfo.clear(); streamInfo.putAll(fresh) }
        if (dirty || cached.size != fresh.size) runCatching { infoCache.writeText(lines.toString()) }
    }

    // ------------------------------------------------------------------------------- ReplayGain

    /**
     * Reads ReplayGain tags: Vorbis comments in FLAC and Ogg-family files (including R128, which
     * newer taggers write against -23 LUFS), TXXX frames in MP3's ID3v2, and iTunes atoms in MP4.
     * Cached on disk exactly as the stream info is, so each file is read once.
     */
    private suspend fun readGains(lib: Library) {
        val cached = loadGainCache()
        val fresh = HashMap<Long, Gain>()
        val lines = StringBuilder()
        var written = 0
        var dirty = false
        for (t in lib.tracks) {
            if (!taggable(t)) continue
            val stamp = "${t.id},${t.size},${t.dateModified}"
            val g = cached[stamp] ?: readGain(t).also { dirty = true }
            if (g.any) fresh[t.id] = g
            lines.append(stamp).append(',').append(g.track).append(',').append(g.album)
                .append(',').append(g.peak).append('\n')
            written++
        }
        withContext(Dispatchers.Main) { gains.clear(); gains.putAll(fresh) }
        if (dirty || cached.size != written) runCatching { gainCache.writeText(lines.toString()) }
    }

    private fun loadGainCache(): Map<String, Gain> = runCatching {
        gainCache.readLines().mapNotNull { l ->
            val p = l.split(',')
            if (p.size == 6) "${p[0]},${p[1]},${p[2]}" to Gain(p[3].toFloat(), p[4].toFloat(), p[5].toFloat()) else null
        }.toMap()
    }.getOrDefault(emptyMap())

    /** The formats whose tags Drift can read a gain out of. */
    private fun taggable(t: Track) = t.isFlac || t.ext == "mp3" || t.ext == "m4a" || t.ext == "mp4" ||
        t.ext == "ogg" || t.ext == "opus"

    private val NONE = Gain(Float.NaN, Float.NaN, Float.NaN)

    private fun readGain(t: Track): Gain = runCatching {
        val tags = when {
            t.isFlac -> flacTags(t.uri)
            t.ext == "mp3" -> id3Tags(t.uri)
            else -> atomTags(t.uri)
        }
        if (tags.isEmpty()) return NONE
        Gain(gainOf(tags, "track"), gainOf(tags, "album"), peakOf(tags))
    }.getOrDefault(NONE)

    /** "-7.23 dB", "-7.23", or an R128 integer in Q7.8 LU against -23 LUFS (5 dB below ReplayGain). */
    private fun gainOf(tags: Map<String, String>, which: String): Float {
        tags["replaygain_${which}_gain"]?.let { v ->
            Regex("[-+]?[0-9]*\\.?[0-9]+").find(v)?.value?.toFloatOrNull()?.let { return it }
        }
        tags["r128_${which}_gain"]?.trim()?.toIntOrNull()?.let { return it / 256f + 5f }
        return Float.NaN
    }

    private fun peakOf(tags: Map<String, String>): Float {
        val v = tags["replaygain_track_peak"] ?: tags["replaygain_album_peak"] ?: return Float.NaN
        return v.trim().toFloatOrNull() ?: Float.NaN
    }

    /** FLAC's VORBIS_COMMENT block, keys lower-cased. */
    private fun flacTags(uri: Uri): Map<String, String> {
        val out = HashMap<String, String>()
        resolver.openInputStream(uri)?.use { input ->
            val magic = ByteArray(4)
            if (input.readFully(magic, 0, 4) < 4 || String(magic) != "fLaC") return out
            val head = ByteArray(4)
            repeat(32) {
                if (input.readFully(head, 0, 4) < 4) return out
                val last = (head[0].toInt() and 0x80) != 0
                val type = head[0].toInt() and 0x7F
                val size = ((head[1].toInt() and 0xFF) shl 16) or ((head[2].toInt() and 0xFF) shl 8) or (head[3].toInt() and 0xFF)
                if (type == 4) {
                    val b = ByteArray(size.coerceAtMost(1 shl 20))
                    if (input.readFully(b, 0, b.size) < b.size) return out
                    var i = 4 + le32(b, 0)                       // past the vendor string
                    if (i + 4 > b.size) return out
                    val n = le32(b, i); i += 4
                    repeat(n.coerceIn(0, 512)) {
                        if (i + 4 > b.size) return out
                        val len = le32(b, i); i += 4
                        if (len < 0 || i + len > b.size) return out
                        val s = String(b, i, len, Charsets.UTF_8); i += len
                        val eq = s.indexOf('=')
                        if (eq > 0) out[s.substring(0, eq).lowercase()] = s.substring(eq + 1)
                    }
                    return out
                }
                if (last) return out
                input.skipFully(size.toLong())
            }
        }
        return out
    }

    /** ID3v2 TXXX frames (MP3), keyed by their description. */
    private fun id3Tags(uri: Uri): Map<String, String> {
        val out = HashMap<String, String>()
        resolver.openInputStream(uri)?.use { input ->
            val h = ByteArray(10)
            if (input.readFully(h, 0, 10) < 10 || String(h, 0, 3) != "ID3") return out
            val ver = h[3].toInt()
            val size = ((h[6].toInt() and 127) shl 21) or ((h[7].toInt() and 127) shl 14) or
                ((h[8].toInt() and 127) shl 7) or (h[9].toInt() and 127)
            val b = ByteArray(size.coerceIn(0, 1 shl 20))
            if (input.readFully(b, 0, b.size) < b.size) return out
            var i = 0
            while (i + 10 <= b.size) {
                val id = String(b, i, 4, Charsets.ISO_8859_1)
                if (id[0].code == 0) break
                val len = if (ver >= 4) {
                    ((b[i + 4].toInt() and 127) shl 21) or ((b[i + 5].toInt() and 127) shl 14) or
                        ((b[i + 6].toInt() and 127) shl 7) or (b[i + 7].toInt() and 127)
                } else be32(b, i + 4)
                i += 10
                if (len <= 0 || i + len > b.size) break
                if (id == "TXXX") {
                    // One encoding byte, then the description and the value, each NUL-terminated.
                    val enc = b[i].toInt()
                    val body = String(b, i + 1, len - 1, if (enc == 1 || enc == 2) Charsets.UTF_16 else Charsets.UTF_8)
                    val parts = body.split(0.toChar())
                    if (parts.size >= 2) out[parts[0].trim().lowercase()] = parts[1].trim()
                }
                i += len
            }
        }
        return out
    }

    /** MP4's iTunes "----" atoms: a mean, a name, then the value in a data atom. */
    private fun atomTags(uri: Uri): Map<String, String> {
        val out = HashMap<String, String>()
        resolver.openInputStream(uri)?.use { input ->
            val b = ByteArray(512 * 1024)
            val n = input.readFully(b, 0, b.size)
            if (n <= 0) return out
            val text = String(b, 0, n, Charsets.ISO_8859_1)
            for (key in listOf("replaygain_track_gain", "replaygain_album_gain", "replaygain_track_peak")) {
                val at = text.indexOf(key, ignoreCase = true)
                if (at < 0) continue
                val data = text.indexOf("data", at)
                if (data < 4) continue
                val size = be32(b, data - 4)
                val from = data + 12
                val to = data - 4 + size
                if (size in 17..4096 && to <= n && from < to) out[key] = String(b, from, to - from, Charsets.UTF_8).trim()
            }
        }
        return out
    }

    private fun loadInfoCache(): Map<String, StreamInfo> = runCatching {
        infoCache.readLines().mapNotNull { l ->
            val p = l.split(',')
            if (p.size == 5) "${p[0]},${p[1]},${p[2]}" to StreamInfo(p[3].toInt(), p[4].toInt()) else null
        }.toMap()
    }.getOrDefault(emptyMap())

    /** The formats whose headers say what rate and depth they hold. */
    private fun readable(t: Track) = t.isFlac || t.ext == "wav" || t.ext == "aif" || t.ext == "aiff" ||
        t.ext == "m4a" || t.ext == "mp4" || t.ext == "alac"

    private fun readHeader(t: Track): StreamInfo? = when {
        t.isFlac -> readFlacHeader(t.uri)
        t.ext == "wav" -> readRiffHeader(t.uri)
        t.ext == "aif" || t.ext == "aiff" -> readAiffHeader(t.uri)
        else -> readMp4Header(t.uri)
    }

    /** WAV: the fmt chunk, found by walking the RIFF chunks from the top. */
    private fun readRiffHeader(uri: Uri): StreamInfo? = runCatching {
        resolver.openInputStream(uri)?.use { input ->
            val head = ByteArray(12)
            if (input.readFully(head, 0, 12) < 12) return null
            if (String(head, 0, 4) != "RIFF" || String(head, 8, 4) != "WAVE") return null
            val c = ByteArray(8)
            repeat(16) {
                if (input.readFully(c, 0, 8) < 8) return null
                val id = String(c, 0, 4)
                val size = le32(c, 4)
                if (id == "fmt ") {
                    val fmt = ByteArray(size.coerceIn(16, 64))
                    if (input.readFully(fmt, 0, fmt.size) < fmt.size) return null
                    val rate = le32(fmt, 4)
                    var bits = le16(fmt, 14)
                    // WAVE_FORMAT_EXTENSIBLE keeps the real depth in its own field.
                    if (le16(fmt, 0) == 0xFFFE && fmt.size >= 20) bits = le16(fmt, 18).takeIf { it > 0 } ?: bits
                    return@use if (rate in 8000..768000 && bits in 8..64) StreamInfo(rate, bits) else null
                }
                input.skipFully(size.toLong() + (size and 1))
            }
            null
        }
    }.getOrNull()

    /** AIFF: the COMM chunk, whose sample rate is an 80-bit float. */
    private fun readAiffHeader(uri: Uri): StreamInfo? = runCatching {
        resolver.openInputStream(uri)?.use { input ->
            val head = ByteArray(12)
            if (input.readFully(head, 0, 12) < 12) return null
            if (String(head, 0, 4) != "FORM") return null
            val c = ByteArray(8)
            repeat(16) {
                if (input.readFully(c, 0, 8) < 8) return null
                val id = String(c, 0, 4)
                val size = be32(c, 4)
                if (id == "COMM") {
                    val comm = ByteArray(size.coerceIn(18, 64))
                    if (input.readFully(comm, 0, comm.size) < comm.size) return null
                    val bits = be16(comm, 6)
                    val exp = be16(comm, 8) - 16383
                    var mant = 0L
                    for (i in 10 until 18) mant = (mant shl 8) or (comm[i].toLong() and 0xFF)
                    val rate = (mant.toDouble() * Math.pow(2.0, (exp - 63).toDouble())).toInt()
                    return@use if (rate in 8000..768000 && bits in 8..64) StreamInfo(rate, bits) else null
                }
                input.skipFully(size.toLong() + (size and 1))
            }
            null
        }
    }.getOrNull()

    /**
     * ALAC in an MP4: the "alac" entry inside moov/trak/mdia/minf/stbl/stsd carries the depth and
     * the real sample rate. AAC files have no such entry, so they keep their bitrate label.
     */
    private fun readMp4Header(uri: Uri): StreamInfo? = runCatching {
        resolver.openInputStream(uri)?.use { input ->
            val buf = ByteArray(96 * 1024)
            val n = input.readFully(buf, 0, buf.size)
            var i = 0
            while (i + 36 < n) {
                if (buf[i] == 'a'.code.toByte() && buf[i + 1] == 'l'.code.toByte() &&
                    buf[i + 2] == 'a'.code.toByte() && buf[i + 3] == 'c'.code.toByte()
                ) {
                    // The magic cookie follows: 4 bytes size, 4 "alac", 4 version, 4 frame length,
                    // then compatible version, bit depth, …, and the sample rate last.
                    val c = i + 4 + 12
                    if (c + 24 < n) {
                        val bits = buf[c + 5].toInt() and 0xFF
                        val rate = be32(buf, c + 20)
                        if (rate in 8000..768000 && bits in 8..32) return@use StreamInfo(rate, bits)
                    }
                }
                i++
            }
            null
        }
    }.getOrNull()

    private fun le16(b: ByteArray, i: Int) = (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8)
    private fun le32(b: ByteArray, i: Int) = (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8) or
        ((b[i + 2].toInt() and 0xFF) shl 16) or ((b[i + 3].toInt() and 0xFF) shl 24)
    private fun be16(b: ByteArray, i: Int) = ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)
    private fun be32(b: ByteArray, i: Int) = ((b[i].toInt() and 0xFF) shl 24) or ((b[i + 1].toInt() and 0xFF) shl 16) or
        ((b[i + 2].toInt() and 0xFF) shl 8) or (b[i + 3].toInt() and 0xFF)

    private fun readFlacHeader(uri: Uri): StreamInfo? = runCatching {
        resolver.openInputStream(uri)?.use { input ->
            val head = ByteArray(10)
            if (input.readFully(head, 0, 10) < 10) return null
            var skip = 0L
            val buf: ByteArray
            if (head[0] == 'I'.code.toByte() && head[1] == 'D'.code.toByte() && head[2] == '3'.code.toByte()) {
                skip = ((head[6].toLong() and 127) shl 21) or ((head[7].toLong() and 127) shl 14) or
                    ((head[8].toLong() and 127) shl 7) or (head[9].toLong() and 127)
                input.skipFully(skip)
                buf = ByteArray(42)
                if (input.readFully(buf, 0, 42) < 42) return null
            } else {
                buf = ByteArray(42)
                System.arraycopy(head, 0, buf, 0, 10)
                if (input.readFully(buf, 10, 32) < 32) return null
            }
            if (buf[0] != 'f'.code.toByte() || buf[1] != 'L'.code.toByte() || buf[2] != 'a'.code.toByte() || buf[3] != 'C'.code.toByte()) return null
            fun u(i: Int) = buf[i].toInt() and 0xFF
            val o = 8 // "fLaC" + 4-byte metadata block header, then STREAMINFO
            val rate = (u(o + 10) shl 12) or (u(o + 11) shl 4) or (u(o + 12) shr 4)
            val bits = (((u(o + 12) and 1) shl 4) or (u(o + 13) shr 4)) + 1
            if (rate in 8000..768000 && bits in 8..32) StreamInfo(rate, bits) else null
        }
    }.getOrNull()
}

/** Short format label shown in the UI, e.g. "FLAC 24/96", "ALAC", "MP3 320". */
fun formatLabel(t: Track, info: StreamInfo?): String {
    fun khz(r: Int) = (r / 1000.0).let { if (it % 1.0 == 0.0) it.toInt().toString() else "%.1f".format(it) }
    return when {
        t.isFlac -> if (info != null) "FLAC ${info.bits}/${khz(info.sampleRate)}" else "FLAC"
        t.ext == "wav" -> if (info != null) "WAV ${info.bits}/${khz(info.sampleRate)}" else "WAV"
        t.ext == "aif" || t.ext == "aiff" -> if (info != null) "AIFF ${info.bits}/${khz(info.sampleRate)}" else "AIFF"
        t.mime == "audio/mpeg" || t.ext == "mp3" -> if (t.bitrate > 0) "MP3 ${(t.bitrate + 500) / 1000}" else "MP3"
        t.mime == "audio/mp4" || t.ext == "m4a" -> when {
            info != null -> "ALAC ${info.bits}/${khz(info.sampleRate)}"
            t.bitrate >= 500_000 -> "ALAC"
            t.bitrate > 0 -> "AAC ${(t.bitrate + 500) / 1000}"
            else -> "AAC"
        }
        t.ext == "dsf" || t.ext == "dff" -> "DSD"
        else -> t.ext.uppercase()
    }
}

/** Kept by the file itself rather than squeezed: FLAC, WAV, AIFF, ALAC, DSD. */
fun isLossless(t: Track): Boolean = t.isFlac || t.ext == "wav" || t.ext == "aif" || t.ext == "aiff" ||
    t.ext == "dsf" || t.ext == "dff" || t.ext == "ape" || (t.ext == "m4a" && t.bitrate >= 500_000)

/**
 * What a library can be narrowed to, for the two questions worth asking of a collection: what is
 * better than CD, and what is lossy and wants re-ripping.
 */
enum class Quality(val short: String, val label: String, val sub: String) {
    All("quality", "everything", "no filter"),
    HiRes("hi-res", "above CD quality", "24-bit, or faster than 48 kHz"),
    Lossless("lossless", "lossless", "FLAC, WAV, AIFF, ALAC, DSD"),
    CD("CD", "CD quality", "lossless, 16-bit, 44.1 or 48 kHz"),
    Lossy("lossy", "lossy", "MP3 and AAC — the ones to re-rip"),
}

fun Quality.keeps(t: Track, info: StreamInfo?): Boolean = when (this) {
    Quality.All -> true
    Quality.HiRes -> isHiRes(t, info)
    Quality.Lossless -> isLossless(t)
    Quality.CD -> isLossless(t) && !isHiRes(t, info)
    Quality.Lossy -> !isLossless(t)
}

/** Hi-res = more than CD quality: FLAC above 16-bit or 48 kHz, ALAC at high bitrates, DSD. */
fun isHiRes(t: Track, info: StreamInfo?): Boolean = when {
    info != null -> info.bits > 16 || info.sampleRate > 48_000
    t.ext == "m4a" -> t.bitrate > 1_700_000
    t.ext == "dsf" || t.ext == "dff" -> true
    else -> false
}

private fun java.io.InputStream.readFully(b: ByteArray, off: Int, len: Int): Int {
    var n = 0
    while (n < len) { val r = read(b, off + n, len - n); if (r < 0) break; n += r }
    return n
}

private fun java.io.InputStream.skipFully(count: Long) {
    var left = count
    while (left > 0) {
        val s = skip(left)
        if (s <= 0) { if (read() < 0) return; left-- } else left -= s
    }
}

/** Runtime permissions for reading music and cover images on this Android version. */
val audioPermission: String
    get() = if (android.os.Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
val imagePermission: String
    get() = if (android.os.Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE

/**
 * Untagged files get the file name as their title from the media store ("01 - My_Song_Name").
 * For those only, drop a leading track number and turn underscores into spaces. Real tags are kept as-is.
 */
internal fun cleanTitle(tagTitle: String?, fileName: String): String {
    val base = fileName.substringBeforeLast('.')
    val t = tagTitle ?: base
    if (t != base) return t
    val cleaned = base
        .replace(Regex("""^\s*\d{1,3}\s*[-._)]?\s+"""), "")
        .replace('_', ' ')
        .replace(Regex("""\s{2,}"""), " ")
        .trim()
    return cleaned.ifEmpty { base }
}
