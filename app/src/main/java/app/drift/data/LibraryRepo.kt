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
import android.provider.MediaStore
import androidx.compose.runtime.getValue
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

    private val resolver = context.contentResolver
    private var loadJob: Job? = null
    private var observing = false
    private val infoCache = File(context.filesDir, "streaminfo.v1")

    fun hasPermission(): Boolean =
        context.checkSelfPermission(audioPermission) == PackageManager.PERMISSION_GRANTED

    /** Loads (or reloads) the library if access has been granted. */
    fun refresh() {
        if (!hasPermission()) { status = LibraryStatus.NeedsPermission; return }
        if (library.isEmpty) status = LibraryStatus.Loading
        loadJob?.cancel()
        loadJob = scope.launch {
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
        return LibraryBuilder.build(tracks, queryPlaylists(), volumeLabels(), queryFolderArt())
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
