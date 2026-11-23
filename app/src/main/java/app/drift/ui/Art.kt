package app.drift.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.util.Size
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.drawscope.translate
import app.drift.data.Library
import app.drift.data.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/**
 * Album artwork: embedded art (via the media store's thumbnailer) or the folder's cover.jpg.
 * Each image is decoded once per pixel size, kept in memory (LRU) and on disk as a small JPEG,
 * so scrolling never decodes the same cover twice. Decoding runs two at a time, off the main thread.
 */
object ArtCache {
    private val mem = object : LruCache<String, ImageBitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }
    private val missing = HashSet<String>()
    private val gate = Semaphore(2)

    private fun key(albumId: Long, px: Int) = "${albumId}_$px"

    fun peek(albumId: Long, px: Int): ImageBitmap? = mem.get(key(albumId, px))

    /** Any size of this album's art that is already decoded, whatever size was asked for. */
    fun peekAny(albumId: Long): ImageBitmap? {
        val prefix = "${albumId}_"
        return mem.snapshot().entries.firstOrNull { it.key.startsWith(prefix) }?.value
    }

    /** A picture of the user's own (a playlist's chosen cover), decoded and cached the same way. */
    suspend fun loadImage(context: Context, uri: android.net.Uri, px: Int): ImageBitmap? {
        val k = "u${uri}_$px"
        mem.get(k)?.let { return it }
        synchronized(missing) { if (k in missing) return null }
        return gate.withPermit {
            withContext(Dispatchers.IO) {
                mem.get(k) ?: runCatching { context.contentResolver.loadThumbnail(uri, Size(px, px), null) }
                    .getOrNull()
                    ?.let { centerCrop(it, px).asImageBitmap() }
                    ?.also { mem.put(k, it) }
                ?: null.also { synchronized(missing) { missing += k } }
            }
        }
    }

    suspend fun load(context: Context, lib: Library, track: Track, px: Int): ImageBitmap? {
        val k = key(track.albumId, px)
        mem.get(k)?.let { return it }
        synchronized(missing) { if (k in missing) return null }
        return gate.withPermit {
            withContext(Dispatchers.IO) {
                mem.get(k) ?: decode(context, lib, track, px, k)?.also { mem.put(k, it) }
                    ?: null.also { synchronized(missing) { missing += k } }
            }
        }
    }

    fun clearMisses() = synchronized(missing) { missing.clear() }

    private fun decode(context: Context, lib: Library, track: Track, px: Int, k: String): ImageBitmap? {
        val dir = File(context.cacheDir, "art").apply { mkdirs() }
        val file = File(dir, "$k.jpg")
        if (file.exists()) {
            if (file.length() == 0L) return null // remembered: no art for this album
            BitmapFactory.decodeFile(file.path)?.let { return it.asImageBitmap() }
        }
        val r = context.contentResolver
        val bmp: Bitmap? = runCatching { r.loadThumbnail(track.uri, Size(px, px), null) }.getOrNull()
            ?: lib.folderArt["${track.volume}/${track.relativePath}"]?.let { runCatching { r.loadThumbnail(it, Size(px, px), null) }.getOrNull() }
        if (bmp == null) { runCatching { file.writeBytes(ByteArray(0)) }; return null }
        val square = centerCrop(bmp, px)
        runCatching { file.outputStream().use { square.compress(Bitmap.CompressFormat.JPEG, 88, it) } }
        return square.asImageBitmap()
    }

    private fun centerCrop(src: Bitmap, px: Int): Bitmap {
        val side = minOf(src.width, src.height)
        val x = (src.width - side) / 2
        val y = (src.height - side) / 2
        val cropped = if (side == src.width && side == src.height) src else Bitmap.createBitmap(src, x, y, side, side)
        return if (side == px) cropped else Bitmap.createScaledBitmap(cropped, px, px, true)
    }
}

/** A picture chosen by hand, drawn square like a cover. */
@Composable
fun ImageArt(uri: android.net.Uri, sizeU: Float, modifier: Modifier = Modifier) {
    val skin = LocalSkin.current
    val px = with(LocalDensity.current) { sizeU.u.toPx() }.roundToInt().coerceAtLeast(16)
    val ctx = LocalContext.current
    val img by produceState<ImageBitmap?>(null, uri, px) { value = ArtCache.loadImage(ctx, uri, px) }
    Canvas(modifier.size(sizeU.u)) {
        val i = img
        if (i != null) drawImage(i, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), dstOffset = IntOffset.Zero)
        else drawRect(skin.track)
    }
}

/**
 * Square album art. Shows the theme's placeholder until the image is ready; a cache hit renders
 * on the first frame. [sizeU] is in (zoomed) design units.
 */
@Composable
fun AlbumArt(lib: Library, track: Track?, sizeU: Float, modifier: Modifier = Modifier) {
    val skin = LocalSkin.current
    val px = with(LocalDensity.current) { sizeU.u.toPx() }.roundToInt().coerceAtLeast(16)
    val ctx = LocalContext.current
    // produceState keeps its value across key changes, so reset it first: otherwise switching to a
    // different album (next track, side keys) would keep showing the previous album's cover.
    val img by produceState(track?.let { ArtCache.peek(it.albumId, px) }, track?.albumId, px) {
        value = track?.let { ArtCache.peek(it.albumId, px) }
        if (value == null && track != null) value = ArtCache.load(ctx, lib, track, px)
    }
    Canvas(modifier.size(sizeU.u)) {
        val i = img
        if (i != null) drawImage(i, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), dstOffset = IntOffset.Zero)
        else {
            drawRect(skin.track)
            val n = size.minDimension * 0.42f
            translate((size.width - n) / 2f, (size.height - n) / 2f) {
                drawNote(skin.dim, n)
            }
        }
    }
}
