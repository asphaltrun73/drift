package app.drift.ui

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import app.drift.data.Library
import app.drift.data.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The colours a cover is made of, for Now Playing to wear as its accent.
 *
 * It costs almost nothing: the work is done on a 48-pixel copy of the artwork (the same thumbnail
 * machinery the lists use, so it is usually already on disk), off the main thread, once per album.
 * The answer is kept, so coming back to a song is free and nothing is computed while drawing.
 */
object ArtAccent {
    private const val PX = 48
    private const val BINS = 8

    /** What a cover gives us: the colour it is mostly made of, and the one it uses least. */
    class Shades(val loud: Color, val quiet: Color)

    /** How Now Playing should take its colour from the cover. */
    const val LOUD = "loud"
    const val SOFT = "soft"
    const val QUIET = "quiet"
    const val OPPOSITE = "opposite"
    const val FIXED = "fixed"

    /** The settings menu's rows, in order: the key and how it is written. */
    val modes = listOf(
        LOUD to "the cover's colour",
        SOFT to "the cover's colour, softer",
        QUIET to "the cover's quiet colour",
        OPPOSITE to "the cover's opposite",
        FIXED to "the accent you chose",
    )

    fun modeName(key: String): String = modes.firstOrNull { it.first == key }?.second ?: modes[0].second

    /** [art] at PX × PX, for counting colours. */
    private fun small(art: ImageBitmap): ImageBitmap? = runCatching {
        android.graphics.Bitmap.createScaledBitmap(art.asAndroidBitmap(), PX, PX, true).asImageBitmap()
    }.getOrNull()

    private val cache = HashMap<Long, Shades>()
    private val missing = HashSet<Long>()

    /** The cover's colours, or null when there is no artwork worth reading. */
    suspend fun of(context: Context, lib: Library, track: Track): Shades? {
        val id = track.albumId
        synchronized(cache) {
            cache[id]?.let { return it }
            if (id in missing) return null
        }
        // The cover the page is already showing is enough to read a colour off: scaling it down
        // costs a fraction of decoding a second copy. Only when nothing is in memory do we ask for
        // the small thumbnail.
        val art = ArtCache.peekAny(id)?.let { small(it) }
            ?: ArtCache.load(context, lib, track, PX)
            ?: run {
                synchronized(cache) { missing += id }
                return null
            }
        val shades = withContext(Dispatchers.Default) { read(art) }
        synchronized(cache) { if (shades == null) missing += id else cache[id] = shades }
        return shades
    }

    /** The colour to paint with, for [mode]; null means "leave the chosen accent alone". */
    fun shade(s: Shades, mode: String): Color? = when (mode) {
        LOUD -> s.loud
        SOFT -> s.loud.shift(sat = 0.5f, value = 0.98f)
        QUIET -> s.quiet
        OPPOSITE -> s.loud.shift(hue = 180f)
        else -> null
    }

    /**
     * Pixels that are too dark, too pale or too grey are dropped; the rest are binned coarsely by
     * colour. The heaviest bin is what the cover is made of, and the lightest bin that still holds a
     * real share of it — and is a different hue — is its quiet colour.
     */
    private fun read(art: ImageBitmap): Shades? {
        val px = art.toPixelMap()
        val n = BINS * BINS * BINS
        val weight = FloatArray(n)
        val rs = FloatArray(n)
        val gs = FloatArray(n)
        val bs = FloatArray(n)
        val hsv = FloatArray(3)
        var kept = 0
        var total = 0f

        for (y in 0 until px.height) {
            for (x in 0 until px.width) {
                val c = px[x, y]
                val r = c.red
                val g = c.green
                val b = c.blue
                android.graphics.Color.RGBToHSV((r * 255).toInt(), (g * 255).toInt(), (b * 255).toInt(), hsv)
                val sat = hsv[1]
                val value = hsv[2]
                if (value < 0.18f || value > 0.97f || sat < 0.2f) continue
                // Colourful, mid-bright pixels count for more than washed-out ones.
                val w = sat * sat * (0.4f + 0.6f * value)
                val bin = (r * (BINS - 1)).toInt() * BINS * BINS +
                    (g * (BINS - 1)).toInt() * BINS +
                    (b * (BINS - 1)).toInt()
                weight[bin] += w
                rs[bin] += r * w
                gs[bin] += g * w
                bs[bin] += b * w
                total += w
                kept++
            }
        }
        if (kept < px.width * px.height / 40) return null      // a grey or black cover: leave it alone

        var best = -1
        var most = 0f
        for (i in 0 until n) if (weight[i] > most) { most = weight[i]; best = i }
        if (best < 0) return null
        val loud = lift(binColour(best, weight, rs, gs, bs))

        // The quiet one: the smallest bin that still carries its weight, and is not the loud one again.
        val floor = total * 0.015f
        var quietBin = -1
        var least = Float.MAX_VALUE
        for (i in 0 until n) {
            val w = weight[i]
            if (w < floor || w >= least || i == best) continue
            val c = lift(binColour(i, weight, rs, gs, bs))
            if (hueGap(c, loud) < 25f) continue
            least = w
            quietBin = i
        }
        val quiet = if (quietBin >= 0) lift(binColour(quietBin, weight, rs, gs, bs)) else loud.shift(hue = 150f)
        return Shades(loud, quiet)
    }

    private fun binColour(bin: Int, weight: FloatArray, rs: FloatArray, gs: FloatArray, bs: FloatArray): Color {
        val w = weight[bin]
        return Color(rs[bin] / w, gs[bin] / w, bs[bin] / w)
    }

    /** Bright and saturated enough to read on pitch black, never so pale it turns white. */
    private fun lift(c: Color): Color {
        val hsv = c.hsv()
        hsv[1] = hsv[1].coerceIn(0.45f, 0.85f)
        hsv[2] = hsv[2].coerceAtLeast(0.86f)
        return Color(android.graphics.Color.HSVToColor(hsv))
    }

    private fun hueGap(a: Color, b: Color): Float {
        val d = kotlin.math.abs(a.hsv()[0] - b.hsv()[0])
        return if (d > 180f) 360f - d else d
    }
}

private fun Color.hsv(): FloatArray {
    val out = FloatArray(3)
    android.graphics.Color.RGBToHSV((red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt(), out)
    return out
}

/** The same colour with its hue turned, or its saturation and brightness set. */
private fun Color.shift(hue: Float = 0f, sat: Float? = null, value: Float? = null): Color {
    val hsv = hsv()
    hsv[0] = (hsv[0] + hue + 360f) % 360f
    if (sat != null) hsv[1] = sat
    if (value != null) hsv[2] = value
    return Color(android.graphics.Color.HSVToColor(hsv))
}

/** Black or white, whichever can be read on [colour] (what an accent's own text uses). */
fun inkOn(colour: Color): Color =
    if (colour.red * 0.299f + colour.green * 0.587f + colour.blue * 0.114f > 0.6f) Color.Black else Color.White
