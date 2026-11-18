package app.drift.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.drift.data.Library
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private class Slot(val img: ImageBitmap, val start: Float, val dir: Int)

/** Set while a menu slide is running, so other animations hold still and the slide only moves layers. */
object Transition {
    var sliding by mutableStateOf(false)
}

/**
 * The preview's state lives here, not in the composable, so leaving and returning to a menu
 * continues the same drift instead of restarting it (and reloading covers) mid-slide.
 */
private object Preview {
    val clock = mutableFloatStateOf(0f)        // seconds of visible, non-sliding time
    var slots by mutableStateOf(emptyList<Slot>())
    var order: List<app.drift.data.Album> = emptyList()
    var orderFor: Library? = null
    var next = 0
    var count = 0
    var nextAt = 0f
}

/**
 * Split-screen art: album covers drifting slowly (Ken Burns) and cross-fading every few seconds.
 * Its clock only runs while the app is visible and no slide is running, so it costs nothing with
 * the screen off and never competes with menu transitions.
 */
@Composable
fun ArtPreview(lib: Library, modifier: Modifier = Modifier) {
    val skin = LocalSkin.current
    val ctx = LocalContext.current
    val clock = Preview.clock
    val slots = Preview.slots
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    BoxWithConstraints(modifier.clipToBounds()) {
        val px = with(LocalDensity.current) { maxOf(maxWidth, maxHeight).toPx() }.roundToInt().coerceIn(128, 640)

        // Clock. The drift moves a few pixels per second and positions snap to whole pixels, so
        // 5 fps (about one pixel per step) looks the same as 60; cross-fades run at 30 fps.
        LaunchedEffect(lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                var last = System.nanoTime()
                while (true) {
                    val now = System.nanoTime()
                    if (!Transition.sliding) clock.floatValue += (now - last) / 1e9f
                    last = now
                    val fading = Preview.slots.lastOrNull()?.let { clock.floatValue - it.start < 1.3f } == true
                    delay(if (fading) 33 else 200)
                }
            }
        }
        // Next cover every 6 s of visible time, skipping albums without art.
        LaunchedEffect(lib, px) {
            if (lib.albums.isEmpty()) return@LaunchedEffect
            if (Preview.orderFor !== lib) { Preview.order = lib.albums.shuffled(); Preview.orderFor = lib; Preview.next = 0 }
            while (true) {
                if (clock.floatValue >= Preview.nextAt || Preview.slots.isEmpty()) {
                    var img: ImageBitmap? = null
                    var tries = 0
                    while (img == null && tries++ < 25) img = ArtCache.load(ctx, lib, Preview.order[Preview.next++ % Preview.order.size].cover, px)
                    if (img != null) Preview.slots = Preview.slots.takeLast(1) + Slot(img, clock.floatValue, if (Preview.count++ % 2 == 0) 1 else -1)
                    Preview.nextAt = clock.floatValue + 6f
                }
                delay(250)
            }
        }

        Canvas(Modifier.fillMaxSize()) {
            drawRect(Color.Black)
            val t = clock.floatValue
            for (s in slots) {
                val age = t - s.start
                val alpha = (age / 1.2f).coerceIn(0f, 1f)
                val p = (age / 14f).coerceIn(0f, 1f)
                val base = maxOf(size.width, size.height) / s.img.width
                val scale = base * (1.1f + 0.16f * p)
                val w = s.img.width * scale
                val h = s.img.height * scale
                val dx = s.dir * (p - 0.5f) * size.width * 0.08f
                val dy = (p - 0.5f) * size.height * 0.06f
                drawImage(
                    s.img,
                    dstOffset = IntOffset(((size.width - w) / 2f + dx).roundToInt(), ((size.height - h) / 2f + dy).roundToInt()),
                    dstSize = IntSize(w.roundToInt(), h.roundToInt()),
                    alpha = alpha,
                )
            }
            // Soft shade where the art meets the list.
            drawRect(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.35f), Color.Transparent), 0f, size.width * 0.3f))
            drawLine(skin.line, Offset(0f, 0f), Offset(0f, size.height), 1f)
        }
    }
}
