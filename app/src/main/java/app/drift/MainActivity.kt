package app.drift

import android.os.Bundle
import android.view.OrientationEventListener
import android.content.pm.ActivityInfo
import android.graphics.Rect
import androidx.compose.runtime.LaunchedEffect
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import app.drift.data.LibraryStatus
import app.drift.hold.Hold
import app.drift.tile.NowTile
import app.drift.data.UserLists
import app.drift.data.audioPermission
import app.drift.data.imagePermission
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import app.drift.ui.DriftApp

/** Drift's own animation speed (the system scale is 0 on this device). `--ef slowmo 10` slows it down for checking motion. */
private object FixedMotion : MotionDurationScale {
    var factor = 1f
    override val scaleFactor: Float get() = factor
}

class MainActivity : ComponentActivity() {
    private lateinit var app: AppState
    private lateinit var recomposer: Recomposer

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app = AppState(applicationContext, lifecycleScope)
        goImmersive()
        // The only way an app can turn the screen off is the device admin's lockNow(), which also
        // raises the keyguard. Drift is the whole device here, so it shows over that keyguard and
        // asks for it to go: with no PIN or pattern set, Android simply dismisses it and the music
        // is back on screen, instead of a lock screen nobody asked for.
        setShowWhenLocked(true)
        setTurnScreenOn(true)

        // Music library access: ask once on first launch; menus offer "Allow access" if declined.
        val access = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            app.library.refresh()
            app.backToRoot()
        }
        app.requestAccess = {
            if (shouldShowRequestPermissionRationale(audioPermission) || !app.prefs.askedAccess) {
                app.prefs.askedAccess = true
                access.launch(arrayOf(audioPermission, imagePermission).distinct().toTypedArray())
            } else {
                // Permanently declined: Android only lets the user change it in app settings.
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            }
        }
        // A picture for a playlist's cover. Android's photo picker needs no permission of its own,
        // and the grant it hands back is kept, so the cover still loads on the next launch.
        var onPicked: ((Uri?) -> Unit)? = null
        val picker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) {
                runCatching {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
            onPicked?.invoke(uri)
            onPicked = null
        }
        app.pickImage = { done ->
            onPicked = done
            picker.launch(
                androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        }

        if (app.library.hasPermission()) app.library.refresh() else app.requestAccess()
        if (intent?.action == NowTile.OPEN_NOW_PLAYING) app.openNowPlayingWhenReady()
        importFrom(intent)

        // Drift's motion is part of its design, so it ignores the system "animation scale"
        // developer setting (which is 0 on this device and would make every slide jump).
        val ctx = AndroidUiDispatcher.CurrentThread + FixedMotion
        recomposer = Recomposer(ctx)
        lifecycleScope.launch(ctx) { recomposer.runRecomposeAndApplyChanges() }
        setContentView(ComposeView(this).apply {
            setParentCompositionContext(recomposer)
            setContent {
                // At the top menu Back does nothing: Drift may be the home screen, with nothing behind it.
                BackHandler(enabled = true) { app.back() }
                // Drift is portrait only (the manifest locks it too).
                DriftApp(app)
            }
        })
        // The black window background covers launch; after the first frame the interface paints every
        // pixel itself, so the window stops drawing a full-screen fill underneath it each frame.
        window.decorView.post { window.setBackgroundDrawable(null) }
        // Drift's own swipe-back handles sideways swipes: ask Android to keep its edge Back gesture
        // (and its arrow animation) off both edges. Android grants up to 200 dp of each edge.
        window.decorView.addOnLayoutChangeListener { v, l, t, r, b, _, _, _, _ ->
            val w = r - l; val h = b - t
            val edge = (40 * resources.displayMetrics.density).toInt()
            v.systemGestureExclusionRects = listOf(Rect(0, 0, edge, h), Rect(w - edge, 0, w, h))
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        // Home button while Drift is the home screen: back to the top menu, like an iPod.
        if (intent.hasCategory(Intent.CATEGORY_HOME)) { app.backToRoot(); return }
        if (intent.action == NowTile.OPEN_NOW_PLAYING) { app.openNowPlayingWhenReady(); return }
        importFrom(intent)
        if (intent.getBooleanExtra("bench_slides", false)) app.runSlideBench()
        if (intent.hasExtra("slowmo")) FixedMotion.factor = intent.getFloatExtra("slowmo", 1f).coerceIn(1f, 20f)
        if (intent.getBooleanExtra("sony_dump", false)) app.sony.dump()
    }

    /** `--es import_list <file>` (and optionally `--es into <list>`): songs gathered elsewhere. */
    private fun importFrom(intent: Intent?) {
        val file = intent?.getStringExtra("import_list") ?: return
        app.importList(file, intent.getStringExtra("into") ?: UserLists.MY_LIST)
    }

    override fun onResume() {
        super.onResume()
        dismissKeyguard()
        if (app.library.hasPermission() && app.library.status == LibraryStatus.NeedsPermission) app.library.refresh()
    }

    /** Sends the keyguard away whenever it turns up over Drift (it has nothing to ask for). */
    private fun dismissKeyguard() {
        val km = getSystemService(android.app.KeyguardManager::class.java) ?: return
        if (!km.isKeyguardLocked) return
        runCatching { km.requestDismissKeyguard(this, null) }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) { goImmersive(); dismissKeyguard() }
    }

    /** The whole 720×1280 panel belongs to the player: no status or navigation bar. */
    private fun goImmersive() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    /** Side keys. */
    /**
     * The A306's side keys while Drift is on screen (with the screen off, the media session in
     * PlaybackService receives them). Press = act once; hold ⏮/⏭ = rewind / fast-forward.
     */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (Hold.locked && keyCode != KeyEvent.KEYCODE_VOLUME_UP && keyCode != KeyEvent.KEYCODE_VOLUME_DOWN) { Hold.refuse(); return true }
        val zone = when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> Key.PlayPause
            KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> Key.Next
            KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_REWIND -> Key.Prev
            else -> return super.onKeyDown(keyCode, event)
        }
        val seekKey = keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD || keyCode == KeyEvent.KEYCODE_MEDIA_REWIND
        when {
            event.repeatCount == 0 && !seekKey -> event.startTracking()
            event.repeatCount == 0 && seekKey -> app.hold(zone)
            event.repeatCount == 3 && zone != Key.PlayPause -> app.hold(zone)   // held ≈ 0.5 s
        }
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (Hold.locked && keyCode != KeyEvent.KEYCODE_VOLUME_UP && keyCode != KeyEvent.KEYCODE_VOLUME_DOWN) return true
        val zone = when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> Key.PlayPause
            KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> Key.Next
            KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_REWIND -> Key.Prev
            else -> return super.onKeyUp(keyCode, event)
        }
        val wasHold = event.isLongPress || (event.eventTime - event.downTime) >= 450 ||
            keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD || keyCode == KeyEvent.KEYCODE_MEDIA_REWIND
        app.endHold()
        if (!wasHold || zone == Key.PlayPause) app.press(zone)
        return true
    }

    override fun onStop() {
        super.onStop()
        app.player.save()
    }

    override fun onDestroy() {
        super.onDestroy()
        app.release()
        recomposer.cancel()
    }
}
