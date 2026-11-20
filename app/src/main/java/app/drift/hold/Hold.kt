package app.drift.hold

import android.app.AppOpsManager
import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.drift.data.Prefs

/** Device-admin receiver. Its only policy is force-lock: turning the screen off when HOLD goes on. */
class HoldAdmin : DeviceAdminReceiver()

/**
 * The A306's HOLD slider, iPod-style.
 *
 * Sony's system HoldManager broadcasts [ACTION] with extra "state" (1 = HOLD on, 0 = off) on every
 * slide. HOLD on: Drift shows its lock, ignores the wheel and touch, and turns the screen off
 * a moment later. HOLD off: the screen turns on, straight into Drift (no Android lock screen).
 */
object Hold {
    const val ACTION = "android.intent.action.HOLD_SWITCH_STATE_CHANGED"
    // Long enough to read the line on the lock screen before the screen goes dark.
    private const val SCREEN_OFF_DELAY_MS = 3200L

    /** True while the HOLD slider is on. The UI shows the lock and ignores input. */
    var locked by mutableStateOf(false)
        private set
    /** Bumps every time the switch goes on, so the lock screen can take a new line. */
    var locks by mutableStateOf(0)
        private set
    /** Bumps when a press is refused while locked, so the UI can flash the lock. */
    var nudge by mutableStateOf(0)
        private set

    private val main = Handler(Looper.getMainLooper())
    private var registered = false
    private lateinit var app: Context

    fun start(context: Context) {
        if (registered) return
        registered = true
        app = context.applicationContext
        app.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) = onSwitch(i.getIntExtra("state", 0) == 1)
        }, IntentFilter(ACTION), Context.RECEIVER_EXPORTED)
    }

    /** Called when input arrives while locked. Returns true if the input must be ignored. */
    fun refuse(): Boolean {
        if (locked) nudge++
        return locked
    }

    /** Settings → HOLD Switch. Off: the slider is ignored (another player on the device handles it). */
    private fun enabled(): Boolean =
        app.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).getBoolean(Prefs.HOLD_SWITCH, false)

    /** Called when the setting is turned off: drop any lock in place. */
    fun disable() {
        main.removeCallbacksAndMessages(null)
        locked = false
    }

    private fun onSwitch(on: Boolean) {
        if (!enabled()) { if (locked) disable(); return }
        locked = on
        if (on) locks++
        main.removeCallbacksAndMessages(null)
        if (on) {
            main.postDelayed({ if (locked) screenOff() }, SCREEN_OFF_DELAY_MS)
        } else {
            screenOn()
        }
    }

    // ---------------------------------------------------------------- screen control

    val admin: ComponentName get() = ComponentName(app, HoldAdmin::class.java)

    fun canTurnScreenOff(context: Context): Boolean =
        context.getSystemService(DevicePolicyManager::class.java).isAdminActive(ComponentName(context, HoldAdmin::class.java))

    fun canTurnScreenOn(context: Context): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java)
        return runCatching {
            ops.unsafeCheckOpNoThrow("android:turn_screen_on", Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED
        }.getOrDefault(false)
    }

    /** The prompt that lets the user allow screen-off (device admin, force-lock only). */
    fun adminPrompt(context: Context): Intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
        .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, ComponentName(context, HoldAdmin::class.java))
        .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, "Lets the HOLD switch turn the screen off, like an iPod.")

    private fun screenOff() {
        val dpm = app.getSystemService(DevicePolicyManager::class.java)
        if (dpm.isAdminActive(admin)) runCatching { dpm.lockNow() }.onFailure { Log.w(TAG, "lockNow failed", it) }
        else Log.i(TAG, "HOLD on, but screen-off isn't allowed yet (Settings > HOLD Switch)")
    }

    @Suppress("DEPRECATION") // ACQUIRE_CAUSES_WAKEUP needs a screen wake lock; gated by TURN_SCREEN_ON on Android 14.
    private fun screenOn() {
        val pm = app.getSystemService(PowerManager::class.java)
        if (pm.isInteractive) return
        runCatching {
            pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE,
                "Drift:hold",
            ).acquire(1500)
        }.onFailure { Log.w(TAG, "Screen-on failed", it) }
    }

    private const val TAG = "Drift"
}
