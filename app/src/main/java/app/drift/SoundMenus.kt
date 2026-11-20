package app.drift

import android.content.Intent
import app.drift.audio.SonySound
import app.drift.nav.Item
import app.drift.nav.ListScreen

/* Settings → Sony Sound. */

private fun onOff(b: Boolean) = if (b) "On" else "Off"

// ------------------------------------------------------------------------------------ Sony Sound

private val DC_PHASE = listOf("Type A Low", "Type A Standard", "Type A High", "Type B Low", "Type B Standard", "Type B High")
private val VINYL = mapOf(1 to "Standard", 2 to "Arm Resonance", 3 to "Turntable Resonance", 4 to "Surface Noise")

/** Reads a boolean from Sony's engine; re-read whenever [SonySound.version] changes. */
internal fun AppState.sonyBool(getter: String): Boolean { sony.version; return sony.get(getter) as? Boolean ?: false }
private fun AppState.sonyInt(getter: String): Int { sony.version; return sony.get(getter) as? Int ?: 0 }

fun AppState.sonyMenu(): ListScreen = ListScreen("Sony Sound") {
    if (!sony.available) {
        return@ListScreen listOf(
            Item("Sony sound engine not reachable", info = true),
            Item("Open Sony Sound Settings", chevron = true) { openSonySettings() },
        )
    }
    val clear = sonyBool("getEnabledClearAudioPlus")
    val direct = sonyBool("getEnabledSourceDirect")
    val dc = if (sonyBool("getEnabledDcPhaseLinearizer")) DC_PHASE.getOrNull(sonyInt("getDcPhaseFilterType")) ?: "on" else "off"
    val vinyl = if (sonyBool("getEnabledVinylProcessor")) VINYL[sonyInt("getVinylProcessorType")] ?: "on" else "off"
    listOf(
        Item("DSEE Ultimate", "upscales compressed music", toggle = sonyBool("getEnabledDseeAi")) { toggleSony("EnabledDseeAi") },
        Item("ClearAudio+", "Sony's own tuning", toggle = clear) {
            toggleSony("EnabledClearAudioPlus")
            if (!clear) showToast("ClearAudio+ applies Sony's own tuning")
        },
        Item("DC Phase Linearizer", dc, chevron = true) { nav.push(dcPhaseMenu()) },
        Item("Vinyl Processor", vinyl, chevron = true) { nav.push(vinylMenu()) },
        Item("Dynamic Normalizer", "evens out loudness between songs", toggle = sonyBool("getEnabledDynamicNormalizer")) { toggleSony("EnabledDynamicNormalizer") },
        Item("Source Direct", "bypasses Sony's effects", toggle = direct) {
            toggleSony("EnabledSourceDirect")
            if (!direct) showToast("Source Direct bypasses Sony's effects")
        },
        Item("Sony Sound Settings", chevron = true) { openSonySettings() },
    )
}

internal fun AppState.toggleSony(name: String) {
    val now = sony.get("get$name") as? Boolean ?: return
    if (!sony.set("set$name", !now)) showToast("Sony didn't accept the change")
}

private fun AppState.dcPhaseMenu(): ListScreen = ListScreen("DC Phase Linearizer") {
    val on = sonyBool("getEnabledDcPhaseLinearizer")
    val type = sonyInt("getDcPhaseFilterType")
    listOf(Item("Off", check = !on) { sony.set("setEnabledDcPhaseLinearizer", false) }) +
        DC_PHASE.mapIndexed { i, name ->
            Item(name, check = on && type == i) {
                sony.set("setDcPhaseFilterType", i)
                sony.set("setEnabledDcPhaseLinearizer", true)
            }
        }
}

private fun AppState.vinylMenu(): ListScreen = ListScreen("Vinyl Processor") {
    val on = sonyBool("getEnabledVinylProcessor")
    val type = sonyInt("getVinylProcessorType")
    listOf(Item("Off", check = !on) { sony.set("setEnabledVinylProcessor", false) }) +
        VINYL.map { (id, name) ->
            Item(name, check = on && type == id) {
                sony.set("setVinylProcessorType", id)
                sony.set("setEnabledVinylProcessor", true)
            }
        }
}

private fun AppState.openSonySettings() {
    val i = appContext.packageManager.getLaunchIntentForPackage(SonySound.SOUND_APP)
    if (i == null) { showToast("Sony's sound settings app isn't installed"); return }
    appContext.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

// ------------------------------------------------------------------------------------ Home app & Apps

/** True when Drift is the device's default home screen. */
fun AppState.isHomeApp(): Boolean =
    appContext.getSystemService(android.app.role.RoleManager::class.java)?.isRoleHeld(android.app.role.RoleManager.ROLE_HOME) == true

/** Android's own chooser for the default home app. */
fun AppState.openHomeSettings() {
    runCatching { appContext.startActivity(Intent(android.provider.Settings.ACTION_HOME_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { showToast("Couldn't open Android's home app settings") }
}

/** Every app with a launcher icon, so nothing is out of reach when Drift is the home screen. */
fun AppState.appsMenu(): ListScreen = ListScreen("Apps", indexed = true) {
    val pm = appContext.packageManager
    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    pm.queryIntentActivities(launcher, 0)
        .filter { it.activityInfo.packageName != appContext.packageName }
        .map { it.loadLabel(pm).toString() to it.activityInfo }
        .sortedBy { it.first.lowercase() }
        .map { (label, info) ->
            Item(label) {
                runCatching {
                    appContext.startActivity(
                        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                            .setClassName(info.packageName, info.name)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                    )
                }.onFailure { showToast("Couldn't open $label") }
            }
        }
}

// ------------------------------------------------------------------------------------ HOLD switch

/** Settings → HOLD Switch: what the slider can do on this device, and the one-time permissions. */
fun AppState.holdMenu(): ListScreen = ListScreen("HOLD Switch") {
    app.drift.hold.Hold.locked // re-read on change
    val enabled = prefs.holdSwitch
    val toggle = Item("HOLD Switch", "Drift responds to the slider", toggle = enabled) {
        prefs.holdSwitch = !enabled
        if (enabled) app.drift.hold.Hold.disable()
        showToast(if (enabled) "Drift ignores HOLD now" else "Drift responds to HOLD")
    }
    if (!enabled) return@ListScreen listOf(toggle, Item("Turn it on in one player only", info = true))
    val off = app.drift.hold.Hold.canTurnScreenOff(appContext)
    val on = app.drift.hold.Hold.canTurnScreenOn(appContext)
    listOfNotNull(
        toggle,
        Item("Locks touch & side keys", "Always", info = true),
        Item("Screen off on HOLD", if (off) "Allowed" else "Allow", chevron = !off) {
            if (!off) runCatching { appContext.startActivity(app.drift.hold.Hold.adminPrompt(appContext).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        },
        // Android 14 keeps TURN_SCREEN_ON for system apps: there is no screen to send the user to,
        // so say what has to be run instead of pretending it can be tapped.
        Item("Screen on on release", if (on) "Allowed" else "Not allowed", info = true),
        if (on) null else Item("adb shell cmd appops set ${appContext.packageName} TURN_SCREEN_ON allow", "The only way Android grants it", info = true),
    )
}

/** One line for the hub: "DSEE Ultimate off · ClearAudio+ on". */
fun AppState.sonySummary(): String {
    if (!sony.available) return "not reachable"
    if (sonyBool("getEnabledSourceDirect")) return "Source Direct on"
    return "DSEE Ultimate " + (if (sonyBool("getEnabledDseeAi")) "on" else "off") +
        " · ClearAudio+ " + (if (sonyBool("getEnabledClearAudioPlus")) "on" else "off")
}
