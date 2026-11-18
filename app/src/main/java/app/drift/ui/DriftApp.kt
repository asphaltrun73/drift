package app.drift.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import app.drift.AppState
import app.drift.nav.AlbumScreen
import app.drift.nav.ArtistScreen
import app.drift.nav.EntriesScreen
import app.drift.nav.EqScreen
import app.drift.nav.HomeScreen
import app.drift.nav.ListScreen
import app.drift.nav.NowPlayingScreen
import app.drift.nav.PivotScreen
import app.drift.nav.Screen
import app.drift.nav.SearchScreen
import app.drift.nav.SettingsScreen
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * Drift's interface. Measurements are the mockup's (docs/mockup/drift.html) in design units:
 * the display is 360 u wide whatever Android's density setting is.
 */

internal const val STATUS_H = 24f

@Composable
fun DriftApp(app: AppState) {
    BoxWithConstraints(Modifier.fillMaxSize().background(D.bg)) {
        // Design units: the display is 360 u wide (Drift is portrait only).
        val k = maxWidth.value / Geo.DISPLAY_W

        CompositionLocalProvider(
            LocalK provides k, LocalSkin provides app.skin, LocalAccent provides app.accent,
            LocalPal provides app.palette, LocalTone provides app.tone,
            // Drift's own rubber band replaces Android's stretch-and-glow everywhere.
            androidx.compose.foundation.LocalOverscrollFactory provides null,
        ) {
            NpBackdrop(app)
            Pages(app, Modifier.fillMaxSize().padding(top = STATUS_H.u))
            MiniPlayer(app, Modifier.align(Alignment.BottomCenter))
            StatusBar(clear = app.npOpen)
            HoldLock(Modifier.align(Alignment.Center))
            Toast(app.toast, Modifier.align(Alignment.BottomCenter).padding(bottom = 84.u))
        }
    }
}

// ------------------------------------------------------------------------------------ status bar

/** Clock on the left, battery on the right, in grey over black (transparent on Now Playing). */
@Composable
private fun StatusBar(clear: Boolean) {
    val bg = if (clear) Color.Transparent else D.bg
    val fg = if (clear) Color.White else D.mute
    val battery = rememberBattery()
    val clock = rememberClock()
    Row(
        Modifier.fillMaxWidth().height(STATUS_H.u).background(bg).padding(horizontal = 12.u),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        BasicText(clock, style = mt(11.5f, fg, 500).copy(fontFeatureSettings = "tnum"))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.u)) {
            BasicText("${(battery.level * 100).roundToInt()}%", style = mt(11.5f, fg, 500).copy(fontFeatureSettings = "tnum"))
            Canvas(Modifier.size(20.u, 10.u)) { drawBattery(fg, battery.level, battery.charging, bolt = bg) }
        }
    }
}

private class Battery(val level: Float, val charging: Boolean)

@Composable
private fun rememberBattery(): Battery {
    val ctx = LocalContext.current
    var state by remember { mutableStateOf(Battery(1f, false)) }
    DisposableEffect(ctx) {
        val rx = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                val lvl = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                val st = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                if (lvl >= 0) state = Battery(lvl / scale.toFloat(), st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL)
            }
        }
        ctx.registerReceiver(rx, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        onDispose { ctx.unregisterReceiver(rx) }
    }
    return state
}

/** "3:30" (or "15:30" with the 24-hour setting), updated on the minute. */
@Composable
private fun rememberClock(): String {
    val ctx = LocalContext.current
    fun now(): String {
        val t = java.time.LocalTime.now()
        return if (android.text.format.DateFormat.is24HourFormat(ctx)) "%d:%02d".format(t.hour, t.minute)
        else "%d:%02d".format(if (t.hour % 12 == 0) 12 else t.hour % 12, t.minute)
    }
    var s by remember { mutableStateOf(now()) }
    LaunchedEffect(Unit) {
        while (true) { s = now(); delay(60_000L - System.currentTimeMillis() % 60_000L + 50) }
    }
    return s
}

// ------------------------------------------------------------------------------------ pages

/** Back: the top card leaves with a slow start. */
private val CardOut = CubicBezierEasing(0.4f, 0f, 0.6f, 1f)

/**
 * The page stack as cards. Going deeper, the new page slides over from the right while the one
 * under it drifts left and darkens; going back, the top page slides off to the right and the one
 * below comes forward. A swipe in from either edge goes back.
 */
@Composable
private fun Pages(app: AppState, modifier: Modifier) {
    val nav = app.nav
    val target = nav.top
    var top by remember { mutableStateOf(target) }
    var under by remember { mutableStateOf<Screen?>(null) }
    var fwd by remember { mutableStateOf(true) }
    val p = remember { Animatable(1f) }
    val uPx = with(LocalDensity.current) { 1.u.toPx() }

    LaunchedEffect(target.id) {
        if (target === top) return@LaunchedEffect
        val old = top
        if (nav.instant) { top = target; under = null; return@LaunchedEffect }
        try {
            nav.busy = true
            Transition.sliding = true
            fwd = nav.forward
            p.snapTo(0f)
            if (fwd) {
                under = old; top = target
                p.animateTo(1f, tween(380, easing = Glide))
            } else {
                under = target; top = old
                p.animateTo(1f, tween(320, easing = CardOut))
            }
        } finally {
            under = null
            top = target
            Transition.sliding = false
            nav.busy = false
        }
    }

    BoxWithConstraints(
        modifier
            .clipToBounds()
            .pointerInput(uPx) {
                val edge = 22f * uPx
                val need = 36f * uPx
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val fromLeft = down.position.x < edge
                    val fromRight = down.position.x > size.width - edge
                    if (!fromLeft && !fromRight) return@awaitEachGesture
                    if (nav.depth <= 1) return@awaitEachGesture
                    var dx = 0f
                    var dy = 0f
                    while (true) {
                        val ev = awaitPointerEvent(PointerEventPass.Initial)
                        val c = ev.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                        if (!c.pressed) return@awaitEachGesture
                        dx += c.position.x - c.previousPosition.x
                        dy += c.position.y - c.previousPosition.y
                        if (abs(dy) > need && abs(dy) > abs(dx)) return@awaitEachGesture   // a scroll after all
                        val inward = if (fromLeft) dx else -dx
                        if (inward > 8f) c.consume()
                        if (inward > need && inward > 1.5f * abs(dy)) {
                            app.back()
                            while (true) {
                                val e2 = awaitPointerEvent(PointerEventPass.Initial)
                                val c2 = e2.changes.firstOrNull { it.id == down.id } ?: break
                                c2.consume()
                                if (!c2.pressed) break
                            }
                            return@awaitEachGesture
                        }
                    }
                }
            }
    ) {
        val w = constraints.maxWidth.toFloat()
        val moving = under
        for (s in listOfNotNull(moving, top)) {
            key(s.id) {
                val isUnder = s === moving
                Box(
                    Modifier.fillMaxSize().graphicsLayer {
                        val t = p.value
                        translationX = when {
                            moving == null -> 0f
                            isUnder && fwd -> -0.26f * w * t
                            isUnder -> -0.26f * w * (1f - t)
                            fwd -> (1f - t) * w
                            else -> t * w
                        }
                    }.then(if (s is NowPlayingScreen) Modifier else Modifier.background(D.bg))
                ) {
                    PageContent(app, s)
                    if (moving != null) {
                        if (isUnder) {
                            Box(Modifier.fillMaxSize().graphicsLayer { alpha = 0.55f * (if (fwd) p.value else 1f - p.value) }.background(Color.Black))
                        } else {
                            // The card's shadow falling on the page under it.
                            Box(
                                Modifier.fillMaxHeight().width(40.u).offset(x = (-40).u)
                                    .background(Brush.horizontalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.5f))))
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PageContent(app: AppState, s: Screen) {
    when (s) {
        is HomeScreen -> HomePage(app, s)
        is PivotScreen -> PivotPage(app, s)
        is ArtistScreen -> ArtistPage(app, s)
        is AlbumScreen -> AlbumPage(app, s)
        is SearchScreen -> SearchPage(app, s)
        is ListScreen -> ListPage(app, s)
        is EntriesScreen -> EntriesPage(app, s)
        is SettingsScreen -> SettingsPage(app, s)
        is NowPlayingScreen -> NowPlayingPage(app)
        is EqScreen -> EqPage(app, s)
    }
}

// ------------------------------------------------------------------------------------ toast

@Composable
private fun Toast(msg: String?, modifier: Modifier) {
    var shown by remember { mutableStateOf("") }
    if (msg != null) shown = msg
    val acc = LocalAccent.current
    AnimatedVisibility(msg != null, modifier, enter = fadeIn(tween(160)), exit = fadeOut(tween(200))) {
        BasicText(
            shown,
            Modifier.background(acc.color, androidx.compose.foundation.shape.RoundedCornerShape(18.u)).padding(horizontal = 14.u, vertical = 8.u),
            style = mt(13f, acc.ink, 600), maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}
