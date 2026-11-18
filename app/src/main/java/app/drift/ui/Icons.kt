package app.drift.ui

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke

/*
 * Vector glyphs, in the same coordinates as the mockup's SVGs.
 *
 * Paths are built once per (glyph, pixel size) and reused. Re-using the same Path object lets the
 * GPU renderer hit its path cache instead of re-rasterising and re-uploading every frame.
 */

private val cache = HashMap<String, Path>()

private inline fun memo(key: String, k: Float, build: () -> Path): Path =
    cache.getOrPut("$key@$k", build)

private fun DrawScope.s(vbW: Float) = size.width / vbW

private fun poly(k: Float, vararg pts: Float) = Path().apply {
    moveTo(pts[0] * k, pts[1] * k)
    var i = 2
    while (i < pts.size) { lineTo(pts[i] * k, pts[i + 1] * k); i += 2 }
    close()
}

private fun DrawScope.bar(x: Float, y: Float, w: Float, h: Float, k: Float, c: Color) =
    drawRoundRect(c, Offset(x * k, y * k), Size(w * k, h * k), CornerRadius(1f * k))

/** 22 × 16 */
fun DrawScope.drawPrev(c: Color) {
    val k = s(22f)
    bar(1f, 2f, 2.4f, 12f, k, c)
    drawPath(memo("prev", k) { poly(k, 12f, 8f, 21f, 2f, 21f, 14f).apply { addPath(poly(k, 3.5f, 8f, 12.5f, 2f, 12.5f, 14f)) } }, c)
}

/** 22 × 16 */
fun DrawScope.drawNext(c: Color) {
    val k = s(22f)
    bar(18.6f, 2f, 2.4f, 12f, k, c)
    drawPath(memo("next", k) { poly(k, 10f, 8f, 1f, 2f, 1f, 14f).apply { addPath(poly(k, 18.5f, 8f, 9.5f, 2f, 9.5f, 14f)) } }, c)
}

/** 28 × 16 */
fun DrawScope.drawPlayPause(c: Color) {
    val k = s(28f)
    drawPath(memo("pp", k) { poly(k, 1f, 2f, 12f, 8f, 1f, 14f) }, c)
    bar(16f, 2f, 3.4f, 12f, k, c)
    bar(22.6f, 2f, 3.4f, 12f, k, c)
}

/** 7 × 11 */
fun DrawScope.drawChevron(c: Color) {
    val k = s(7f)
    val p = memo("chev", k) { Path().apply { moveTo(1f * k, 1f * k); lineTo(5.5f * k, 5.5f * k); lineTo(1f * k, 10f * k) } }
    drawPath(p, c, style = Stroke(1.8f * k, cap = StrokeCap.Butt, join = StrokeJoin.Miter))
}

/** 12 × 10 */
fun DrawScope.drawCheck(c: Color) {
    val k = s(12f)
    val p = memo("check", k) { Path().apply { moveTo(1f * k, 5f * k); lineTo(4.5f * k, 8.5f * k); lineTo(11f * k, 1f * k) } }
    drawPath(p, c, style = Stroke(2f * k))
}

/** 9 × 10 */
fun DrawScope.drawPlay(c: Color) {
    val k = s(9f)
    drawPath(memo("play", k) { poly(k, 0f, 0f, 9f, 5f, 0f, 10f) }, c)
}

/** 9 × 10 */
fun DrawScope.drawPause(c: Color) {
    val k = s(9f)
    drawRect(c, Offset.Zero, Size(3f * k, 10f * k))
    drawRect(c, Offset(6f * k, 0f), Size(3f * k, 10f * k))
}

/** 22 × 11, [level] 0..1 */
fun DrawScope.drawBattery(c: Color, level: Float, charging: Boolean, bolt: Color = Color.Black) {
    val k = s(22f)
    drawRoundRect(c, Offset(0.5f * k, 0.5f * k), Size(18f * k, 10f * k), CornerRadius(2f * k), style = Stroke(1f * k))
    drawRoundRect(c, Offset(2f * k, 2f * k), Size(15f * level.coerceIn(0.06f, 1f) * k, 7f * k), CornerRadius(1f * k))
    drawRoundRect(c, Offset(19.5f * k, 3.5f * k), Size(2f * k, 4f * k), CornerRadius(1f * k))
    if (charging) {
        val boltPath = memo("bolt", k) {
            Path().apply {
                moveTo(10.5f * k, 1.5f * k); lineTo(6.5f * k, 6f * k); lineTo(9.3f * k, 6f * k)
                lineTo(8.5f * k, 9.5f * k); lineTo(12.5f * k, 5f * k); lineTo(9.7f * k, 5f * k); close()
            }
        }
        drawPath(boltPath, bolt)
    }
}

/** 12 × 14 music note. [w] lets the glyph be drawn inside a sub-area of the canvas. */
fun DrawScope.drawNote(c: Color, w: Float = size.width) {
    val k = w / 12f
    val p = memo("note", k) {
        Path().apply {
            addPath(poly(k, 4.2f, 2.2f, 12f, 0f, 12f, 3.1f, 4.2f, 5.2f))
            addRect(androidx.compose.ui.geometry.Rect(4.2f * k, 2.2f * k, 5.7f * k, 12.2f * k))
            addRect(androidx.compose.ui.geometry.Rect(10.5f * k, 0f, 12f * k, 10.2f * k))
            addOval(androidx.compose.ui.geometry.Rect(0.2f * k, 10.3f * k, 5.6f * k, 14f * k))
            addOval(androidx.compose.ui.geometry.Rect(6.6f * k, 8.3f * k, 12f * k, 12f * k))
        }
    }
    drawPath(p, c)
}

/** 16 × 13 folder */
fun DrawScope.drawFolder(c: Color) {
    val k = s(16f)
    drawRoundRect(c, Offset(0f, 1f * k), Size(6.6f * k, 3f * k), CornerRadius(1f * k))
    drawRoundRect(c, Offset(0f, 2.7f * k), Size(16f * k, 10.3f * k), CornerRadius(1f * k))
}

/** 12 × 15 memory card */
fun DrawScope.drawCard(c: Color) {
    val k = s(12f)
    drawPath(memo("card", k) { poly(k, 3.5f, 0f, 12f, 0f, 12f, 15f, 0f, 15f, 0f, 3.5f) }, c)
}

/** 14 × 14 internal storage chip */
fun DrawScope.drawChip(c: Color) {
    val k = s(14f)
    drawRoundRect(c, Offset(2f * k, 0f), Size(10f * k, 14f * k), CornerRadius(1.5f * k))
}
