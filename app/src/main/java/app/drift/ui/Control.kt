package app.drift.ui

import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import app.drift.AppState
import app.drift.Key
import app.drift.hold.Hold
import app.drift.sonyBool
import app.drift.toggleSony
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * Drift's own control centre. The system's pulldown belongs to SystemUI and cannot be replaced, so
 * this is a panel of Drift's own, opened by the small handle in the top-right corner of every page:
 * what is playing, how it is playing, the sound engine, the HOLD switch and the screen.
 *
 * It is written like the rest of Drift — words, not tiles: a row is its name with its state under
 * it, and the accent says it is on.
 */

/** The mark in the corner: two short strokes, the accent. Tap it, or pull it down. */
@Composable
fun ControlHandle(app: AppState, modifier: Modifier = Modifier) {
    val acc = accent()
    val uPx = with(LocalDensity.current) { 1.u.toPx() }
    val shown = !app.panelOpen
    Box(
        modifier.size(46.u).graphicsLayer { alpha = if (shown) 1f else 0f }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (Hold.refuse() || app.panelOpen) return@awaitEachGesture
                    down.consume()
                    var dy = 0f
                    while (true) {
                        val ev = awaitPointerEvent()
                        val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) break
                        c.consume()
                        dy += c.position.y - c.previousPosition.y
                    }
                    // A tap opens it; so does a pull downwards.
                    if (abs(dy) < 14f * uPx || dy > 0f) app.panelOpen = true
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(22.u, 14.u)) {
            val w = size.width
            val h = 2.2f * uPx
            val r = CornerRadius(h / 2f)
            drawRoundRect(acc.color, Offset(0f, 0f), Size(w, h), r)
            drawRoundRect(acc.color.copy(alpha = 0.55f), Offset(w * 0.3f, size.height - h), Size(w * 0.7f, h), r)
        }
    }
}

/** The panel itself: black, sliding down from the corner it came out of. */
@Composable
fun ControlPanel(app: AppState) {
    val open = app.panelOpen
    val show = remember { Animatable(0f) }
    LaunchedEffect(open) { show.animateTo(if (open) 1f else 0f, tween(Motion.SHEET, easing = Glide)) }
    if (show.value <= 0.001f && !open) return
    val acc = accent()
    val uPx = with(LocalDensity.current) { 1.u.toPx() }
    val t = app.player.current

    Box(
        Modifier.fillMaxSize()
            .graphicsLayer { alpha = show.value }
            .background(Color.Black.copy(alpha = 0.975f))
            .clickable(interactionSource = null, indication = null) { app.panelOpen = false },
    ) {
        Column(
            Modifier.fillMaxSize().padding(start = 24.u, end = 24.u, top = 34.u)
                .graphicsLayer { translationY = -(1f - show.value) * 26f * uPx },
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                Kick("control", Modifier.padding(bottom = 2.u), color = acc.color)
                Box(Modifier.weight(1f))
                BasicText(battery(), style = mt(11.5f, D.mute, 600, track = 1f).copy(fontFeatureSettings = "tnum"), maxLines = 1)
            }

            // What is playing, and the three ways of playing it.
            if (t != null) {
                CtlRow(t.title.lowercase(), "${t.artist} · ${if (app.player.isPlaying) "playing" else "paused"}", on = app.player.isPlaying) {
                    app.press(Key.PlayPause)
                }
            }
            CtlRow("shuffle", if (app.prefs.shuffle) "on" else "off", on = app.prefs.shuffle) { app.toggleShuffle() }
            CtlRow(
                "repeat",
                when (app.prefs.repeat) { "All" -> "repeat all"; "One" -> "repeat one"; else -> "off" },
                on = app.prefs.repeat != "Off",
            ) { app.cycleRepeat() }

            // The sound engine.
            CtlRow("equalizer", if (app.eq.enabled) app.eq.preset.lowercase() else "off", on = app.eq.enabled) {
                app.panelOpen = false
                app.openEq()
            }
            if (app.sony.available) {
                val dsee = app.sonyBool("getEnabledDseeAi")
                val clear = app.sonyBool("getEnabledClearAudioPlus")
                val direct = app.sonyBool("getEnabledSourceDirect")
                CtlRow("dsee ultimate", if (dsee) "on" else "off", on = dsee) { app.toggleSony("EnabledDseeAi") }
                CtlRow("clearaudio+", if (clear) "on" else "off", on = clear) { app.toggleSony("EnabledClearAudioPlus") }
                CtlRow("source direct", if (direct) "on" else "off", on = direct) { app.toggleSony("EnabledSourceDirect") }
            }

            // The device.
            CtlRow("hold switch", if (app.prefs.holdSwitch) "on" else "off", on = app.prefs.holdSwitch) {
                app.prefs.holdSwitch = !app.prefs.holdSwitch
                if (!app.prefs.holdSwitch) Hold.disable()
            }
            Brightness(app)
        }
    }
}

/** A row: its name, its state underneath, the accent when it is on. */
@Composable
private fun CtlRow(label: String, value: String, on: Boolean, onTap: () -> Unit) {
    val acc = accent()
    Column(Modifier.fillMaxWidth().tap(onTap).padding(vertical = 7.u)) {
        BasicText(
            label, style = dq(24f, if (on) acc.color else D.txt, track = -0.3f, lh = 1.1f),
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        BasicText(value, style = dq(12.5f, D.mute, lh = 1.3f), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * The screen's brightness, as a line to slide. Android keeps this behind "modify system settings",
 * which is one grant away; until it is given the row says so and opens the right screen.
 */
@Composable
private fun Brightness(app: AppState) {
    val acc = accent()
    val ctx = LocalContext.current
    val uPx = with(LocalDensity.current) { 1.u.toPx() }
    val allowed = remember(app.panelOpen) { Settings.System.canWrite(ctx) }
    if (!allowed) {
        CtlRow("brightness", "needs \"modify system settings\"", on = false) {
            app.panelOpen = false
            runCatching {
                ctx.startActivity(
                    android.content.Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS)
                        .setData(android.net.Uri.parse("package:${ctx.packageName}"))
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
        return
    }
    var level by remember {
        mutableFloatStateOf(
            runCatching { Settings.System.getInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f }
                .getOrDefault(0.5f)
        )
    }
    fun set(v: Float) {
        level = v.coerceIn(0.02f, 1f)
        runCatching {
            Settings.System.putInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS, (level * 255f).roundToInt())
        }
    }
    Column(Modifier.fillMaxWidth().padding(top = 10.u)) {
        BasicText("brightness", style = dq(24f, D.txt, track = -0.3f, lh = 1.1f), maxLines = 1)
        Box(
            Modifier.fillMaxWidth().height(26.u).pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (Hold.refuse()) return@awaitEachGesture
                    down.consume()
                    set(down.position.x / size.width)
                    while (true) {
                        val ev = awaitPointerEvent()
                        val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) break
                        c.consume()
                        set(c.position.x / size.width)
                    }
                }
            },
            contentAlignment = Alignment.CenterStart,
        ) {
            Canvas(Modifier.fillMaxWidth().height(14.u)) {
                val h = 3f * uPx
                val y = (size.height - h) / 2f
                val r = CornerRadius(h / 2f)
                drawRoundRect(acc.color.copy(alpha = 0.22f), Offset(0f, y), Size(size.width, h), r)
                drawRoundRect(acc.color, Offset(0f, y), Size(size.width * level, h), r)
            }
        }
    }
}

/** "93%", read when the panel opens. */
@Composable
private fun battery(): String {
    val ctx = LocalContext.current
    return remember {
        val bm = ctx.getSystemService(android.os.BatteryManager::class.java)
        val pct = bm?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
        if (pct in 0..100) "$pct%" else ""
    }
}
