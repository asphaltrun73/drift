package app.drift.playback

import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.media.AudioManager
import android.net.Uri
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.drift.data.Library
import app.drift.data.Track

/**
 * The UI's handle on playback. Connects to [PlaybackService] and mirrors what the screen needs
 * (queue, current song, playing/paused) as Compose state. Position is read on demand only while
 * Now Playing is visible, so nothing polls in the background.
 */
@Stable
class PlayerController(private val context: Context) {
    private var controller: MediaController? = null
    private val prefs = context.getSharedPreferences("playback", Context.MODE_PRIVATE)
    private val audio = context.getSystemService(AudioManager::class.java)

    /** The queue as Tracks, in play order. */
    var queue by mutableStateOf<List<Track>>(emptyList())
        private set
    var index by mutableIntStateOf(0)
        private set
    var isPlaying by mutableStateOf(false)
        private set
    /** Duration reported by the decoder (more exact than the media store's). */
    var durationMs by mutableLongStateOf(0L)
        private set

    val current: Track? get() = queue.getOrNull(index)
    val hasQueue: Boolean get() = queue.isNotEmpty()
    val position: Long get() = controller?.currentPosition ?: savedPosition
    private var savedPosition = 0L

    /** Called once, when the library is ready, to restore the last session (paused). */
    private var pendingRestore: Library? = null

    /** Set by [app.drift.AppState]: the music volume changed, whoever changed it. */
    var onVolume: () -> Unit = {}

    fun connect(onReady: () -> Unit = {}) {
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({
            val c = runCatching { future.get() }.getOrNull() ?: return@addListener
            controller = c
            c.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) = sync(player)
                // The one callback that fires whoever changed the level — including the A306's own
                // volume keys, which never reach the app as key events.
                override fun onDeviceVolumeChanged(volume: Int, muted: Boolean) { onVolume() }
            })
            if (c.mediaItemCount > 0) adoptFromPlayer(c) else pendingRestore?.let { restore(it) }
            onReady()
        }, ContextCompat.getMainExecutor(context))
    }

    fun release() {
        save()
        controller?.release()
        controller = null
    }

    // ---------------------------------------------------------------- commands

    fun play(songs: List<Track>, start: Int, shuffle: Boolean, repeat: String) {
        val c = controller ?: return
        var list = songs
        var at = start
        if (shuffle && songs.size > 1) {   // iPod-style: chosen song first, the rest shuffled
            list = listOf(songs[start]) + (songs.take(start) + songs.drop(start + 1)).shuffled()
            at = 0
        }
        unshuffled = if (list !== songs) songs else null
        queue = list
        index = at
        c.setMediaItems(list.map(::item), at, 0L)
        c.repeatMode = repeatMode(repeat)
        c.shuffleModeEnabled = false
        c.prepare()
        c.play()
        save()
    }

    fun toggle() {
        val c = controller ?: return
        if (c.mediaItemCount == 0) return
        if (c.isPlaying) c.pause() else { if (c.playbackState == Player.STATE_IDLE) c.prepare(); c.play() }
    }

    /** iPod behaviour: previous restarts the song unless it is in its first 3 seconds. */
    fun previous() { controller?.seekToPrevious() }
    fun next() { controller?.let { if (it.hasNextMediaItem()) it.seekToNextMediaItem() else if (it.repeatMode == Player.REPEAT_MODE_ALL) it.seekTo(0, 0) } }
    fun seekTo(ms: Long) { controller?.seekTo(ms.coerceIn(0, (durationMs - 500).coerceAtLeast(0))) }
    fun seekBy(ms: Long) = seekTo(position + ms)
    fun setRepeat(r: String) { controller?.repeatMode = repeatMode(r) }

    /**
     * Puts [t] straight after the song playing. False when there is no queue to put it in, which
     * is the caller's cue to start one.
     */
    fun playNext(t: Track): Boolean {
        val c = controller ?: return false
        if (queue.isEmpty()) return false
        val at = (index + 1).coerceIn(0, queue.size)
        c.addMediaItems(at, listOf(item(t)))
        queue = queue.toMutableList().also { it.add(at, t) }
        save()
        return true
    }

    /** Puts [t] at the end of the queue. False when there is no queue yet. */
    fun addLast(t: Track): Boolean {
        val c = controller ?: return false
        if (queue.isEmpty()) return false
        c.addMediaItems(listOf(item(t)))
        queue = queue + t
        save()
        return true
    }

    /** Drag a song to a new place in the queue; the song playing keeps playing wherever it lands. */
    fun move(from: Int, to: Int) {
        val c = controller ?: return
        if (from == to || from !in queue.indices || to !in queue.indices) return
        val playing = current
        c.moveMediaItem(from, to)
        val list = queue.toMutableList()
        list.add(to, list.removeAt(from))
        queue = list
        if (playing != null) list.indexOfFirst { it.id == playing.id }.takeIf { it >= 0 }?.let { index = it }
        save()
    }

    /** Play queue position [i] (the Queue list). */
    fun skipTo(i: Int) {
        val c = controller ?: return
        if (i !in queue.indices) return
        c.seekTo(i, 0L); c.play()
    }

    /** Order before Shuffle was turned on, so turning it off restores it. */
    private var unshuffled: List<Track>? = null

    /**
     * Shuffle on/off mid-queue, iPod-style: the song playing stays and keeps playing; the rest of the
     * queue is shuffled after it, or put back in the original order around it.
     */
    fun setShuffle(on: Boolean) {
        val c = controller ?: return
        val cur = current ?: return
        if (c.mediaItemCount != queue.size) return
        if (on) {
            if (queue.size < 2) return
            unshuffled = queue
            val rest = (queue.take(index) + queue.drop(index + 1)).shuffled()
            if (index + 1 < c.mediaItemCount) c.removeMediaItems(index + 1, c.mediaItemCount)
            if (index > 0) c.removeMediaItems(0, index)
            c.addMediaItems(1, rest.map(::item))
            queue = listOf(cur) + rest
            index = 0
        } else {
            val orig = unshuffled ?: return
            unshuffled = null
            val at = orig.indexOfFirst { it.id == cur.id }.takeIf { it >= 0 } ?: return
            if (index + 1 < c.mediaItemCount) c.removeMediaItems(index + 1, c.mediaItemCount)
            if (index > 0) c.removeMediaItems(0, index)
            c.addMediaItems(0, orig.take(at).map(::item))
            c.addMediaItems(at + 1, orig.drop(at + 1).map(::item))
            queue = orig
            index = at
        }
        save()
    }

    // ---------------------------------------------------------------- volume (system music stream)

    val maxVolume: Int get() = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    val volume: Int get() = audio.getStreamVolume(AudioManager.STREAM_MUSIC)

    /** Straight to a level (the volume bar being dragged). */
    fun setVolume(level: Int) {
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, level.coerceIn(0, maxVolume), 0)
    }

    /** One step, with no system UI of any kind: Drift draws the level itself. */
    fun stepVolume(dir: Int) {
        setVolume(volume + dir)
    }

    /**
     * Only for the safe-listening limit: Android refuses to raise the level past it until the user
     * confirms, and that confirmation is its own dialog, which only appears with FLAG_SHOW_UI.
     */
    fun askLoud() {
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
    }

    // ---------------------------------------------------------------- state sync & persistence

    private fun sync(p: Player) {
        isPlaying = p.isPlaying
        if (p.currentMediaItemIndex != index && p.currentMediaItemIndex in queue.indices) index = p.currentMediaItemIndex
        val d = p.duration
        durationMs = if (d > 0) d else current?.durationMs ?: 0L
        if (!p.isPlaying) save()
    }

    /** The service kept playing while the UI was gone: rebuild our queue from its items. */
    private fun adoptFromPlayer(c: MediaController) {
        val lib = pendingRestore ?: return
        val byId = lib.tracks.associateBy { it.id }
        queue = (0 until c.mediaItemCount).mapNotNull { byId[c.getMediaItemAt(it).mediaId.toLongOrNull()] }
        sync(c)
    }

    /** Called by the app whenever the library (re)loads. */
    fun onLibrary(lib: Library) {
        pendingRestore = lib
        val c = controller ?: return
        if (c.mediaItemCount > 0 && queue.isEmpty()) adoptFromPlayer(c)
        else if (c.mediaItemCount == 0 && queue.isEmpty()) restore(lib)
    }

    private fun restore(lib: Library) {
        val c = controller ?: return
        val ids = prefs.getString("queue", null)?.split(',')?.mapNotNull { it.toLongOrNull() } ?: return
        val byId = lib.tracks.associateBy { it.id }
        val list = ids.mapNotNull { byId[it] }
        if (list.isEmpty()) return
        val at = prefs.getInt("index", 0).coerceIn(0, list.size - 1)
        savedPosition = prefs.getLong("position", 0L)
        queue = list
        index = at
        c.setMediaItems(list.map(::item), at, savedPosition)
        c.repeatMode = repeatMode(prefs.getString("repeat", "Off") ?: "Off")
        c.prepare()   // ready, but paused, like an iPod waking up
        durationMs = list[at].durationMs
    }

    fun save() {
        val c = controller
        if (queue.isEmpty()) return
        prefs.edit()
            .putString("queue", queue.joinToString(",") { it.id.toString() })
            .putInt("index", index)
            .putLong("position", c?.currentPosition ?: savedPosition)
            .putString("repeat", when (c?.repeatMode) { Player.REPEAT_MODE_ONE -> "One"; Player.REPEAT_MODE_ALL -> "All"; else -> "Off" })
            .apply()
    }

    private fun repeatMode(r: String) = when (r) { "One" -> Player.REPEAT_MODE_ONE; "All" -> Player.REPEAT_MODE_ALL; else -> Player.REPEAT_MODE_OFF }

    private fun item(t: Track): MediaItem = MediaItem.Builder()
        .setMediaId(t.id.toString())
        .setUri(t.uri)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(t.title)
                .setArtist(t.artist)
                .setAlbumTitle(t.album)
                .setAlbumArtist(t.albumArtist)
                .setArtworkUri(ContentUris.withAppendedId(ALBUM_ART, t.albumId))
                .build()
        )
        .build()

    private companion object {
        val ALBUM_ART: Uri = Uri.parse("content://media/external/audio/albumart")
    }
}

/** Star ratings (0–5), keyed by file location so they survive library rescans. */
class Ratings(context: Context) {
    private val sp = context.getSharedPreferences("ratings", Context.MODE_PRIVATE)
    val version = mutableIntStateOf(0)   // bumps on change so Compose re-reads

    private fun key(t: Track) = "${t.volume}/${t.relativePath}${t.fileName}"
    fun get(t: Track): Int { version.intValue; return sp.getInt(key(t), 0) }
    fun set(t: Track, stars: Int) {
        sp.edit().apply { if (stars <= 0) remove(key(t)) else putInt(key(t), stars.coerceAtMost(5)) }.apply()
        version.intValue++
    }
}
