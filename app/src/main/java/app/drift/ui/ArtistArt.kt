package app.drift.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Environment
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.text.Normalizer
import kotlin.math.roundToInt

/**
 * Pictures of the artists themselves.
 *
 * Drift asks for no network permission and never will — it is an offline player, and a music player
 * that phones out is a different kind of thing. So the pictures are fetched on a computer by
 * `tools/fetch-artist-art.js` and pushed to the device as ordinary files, in `Drift/artists` on
 * internal storage or on the card. An artist with no file keeps the cover of its first album,
 * exactly as before: nothing here can make a page look broken.
 *
 * They are drawn in high-contrast monochrome rather than as they arrive. Press photographs come
 * from forty years of different cameras, lighting and taste, and in full colour a row of them looks
 * like a search result. In mono they read as one set, they sit inside Drift's black, and they are
 * instantly distinguishable from the album covers beside them — which stay in colour, because the
 * sleeve is the record's own work. The treatment is applied when the picture is drawn, not baked
 * into the files, so it can be changed without fetching 400 images again.
 */
object ArtistArt {
    private const val DIR = "Drift/artists"

    /** Contrast, and the offset that keeps mid-grey where it is while the ends spread. */
    private const val C = 1.22f
    private const val O = (0.5f - 0.5f * C) * 255f

    // Rec. 709 luminance: a straight channel average turns reds muddy and skies white.
    private val MONO = ColorMatrix(
        floatArrayOf(
            C * 0.2126f, C * 0.7152f, C * 0.0722f, 0f, O,
            C * 0.2126f, C * 0.7152f, C * 0.0722f, 0f, O,
            C * 0.2126f, C * 0.7152f, C * 0.0722f, 0f, O,
            0f, 0f, 0f, 1f, 0f,
        )
    )

    /** What every artist picture is drawn through. */
    val filter: ColorFilter = ColorFilter.colorMatrix(MONO)

    @Volatile private var files: Map<String, File> = emptyMap()

    private val mem = object : LruCache<String, ImageBitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }
    private val missing = HashSet<String>()
    private val gate = Semaphore(2)

    /** Whether there are any at all: pages ask before leaving room for one. */
    val any: Boolean get() = files.isNotEmpty()

    val count: Int get() = files.size

    /**
     * The file name a picture is kept under: the artist's name with its accents dropped, lowercased,
     * and everything that is not a letter or a digit turned into a dash. "A. R. Rahman" and
     * "A.R. Rahman" land on the same file on purpose — they are the same person. A name with no
     * Latin letters at all has no readable slug and falls back to its hash, which the fetch script
     * computes the same way.
     */
    fun slug(name: String): String {
        val n = Normalizer.normalize(name, Normalizer.Form.NFD).lowercase()
        val sb = StringBuilder()
        for (c in n) {
            if (c in 'a'..'z' || c in '0'..'9') sb.append(c)
            else if (sb.isNotEmpty() && sb.last() != '-') sb.append('-')
        }
        while (sb.isNotEmpty() && sb.last() == '-') sb.setLength(sb.length - 1)
        if (sb.isNotEmpty()) return sb.toString()
        return "x" + (name.hashCode().toLong() and 0xFFFFFFFFL).toString(16)
    }

    /** Looks again for pictures: once at startup, and whenever the library is rescanned. */
    fun refresh() {
        val roots = ArrayList<File>(4)
        runCatching { roots += Environment.getExternalStorageDirectory() }
        runCatching {
            File("/storage").listFiles()?.forEach {
                if (it.isDirectory && it.name != "self" && it.name != "emulated") roots += it
            }
        }
        val found = HashMap<String, File>()
        for (r in roots) {
            val listed = runCatching { File(r, DIR).listFiles() }.getOrNull() ?: continue
            for (f in listed) {
                if (!f.isFile || f.length() < 1024) continue
                val k = f.name.substringBeforeLast('.').lowercase()
                if (k !in found) found[k] = f
            }
        }
        files = found
        synchronized(missing) { missing.clear() }
    }

    /** The picture of this artist, if one was ever fetched or dropped in by hand. */
    fun of(name: String): File? = files[slug(name)]

    private fun key(f: File, px: Int) = "${f.path}_$px"

    fun peek(f: File, px: Int): ImageBitmap? = mem.get(key(f, px))

    suspend fun load(f: File, px: Int): ImageBitmap? {
        val k = key(f, px)
        mem.get(k)?.let { return it }
        synchronized(missing) { if (k in missing) return null }
        return gate.withPermit {
            withContext(Dispatchers.IO) {
                mem.get(k) ?: decode(f, px)?.also { mem.put(k, it) }
                ?: null.also { synchronized(missing) { missing += k } }
            }
        }
    }

    private fun decode(f: File, px: Int): ImageBitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { BitmapFactory.decodeFile(f.path, bounds) }
        if (bounds.outWidth <= 0) return null
        // The files are 1000 px squares and most slots are far smaller: decode down on the way in.
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= px && sample < 16) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = runCatching { BitmapFactory.decodeFile(f.path, opts) }.getOrNull() ?: return null
        return square(bmp, px).asImageBitmap()
    }

    private fun square(src: Bitmap, px: Int): Bitmap {
        val side = minOf(src.width, src.height)
        val cropped =
            if (side == src.width && side == src.height) src
            else Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
        return if (side == px) cropped else Bitmap.createScaledBitmap(cropped, px, px, true)
    }
}

/** An artist's picture, square like a cover and drawn in Drift's monochrome. */
@Composable
fun PhotoArt(file: File, sizeU: Float, modifier: Modifier = Modifier) {
    val skin = LocalSkin.current
    val px = with(LocalDensity.current) { sizeU.u.toPx() }.roundToInt().coerceAtLeast(16)
    val img by produceState(ArtistArt.peek(file, px), file.path, px) {
        value = ArtistArt.peek(file, px)
        if (value == null) value = ArtistArt.load(file, px)
    }
    Canvas(modifier.size(sizeU.u)) {
        val i = img
        if (i != null) {
            drawImage(
                i,
                dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                dstOffset = IntOffset.Zero,
                colorFilter = ArtistArt.filter,
            )
        } else drawRect(skin.track)
    }
}
