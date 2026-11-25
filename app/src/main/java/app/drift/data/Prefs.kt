package app.drift.data

import android.content.Context
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** User settings: observable by Compose, persisted immediately. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    var skin by string("skin", "dark")
    var accent by string("accent", "amber")
    /** Pinned albums and artists, newest first: "a:<album id>" / "r:<artist name>", one per line. */
    var pins by string("pins", "")
    var textSize by int("text_size", 120)                    // percent; scales the older views (see Zoom)
    var shuffle by bool("shuffle", false)
    var repeat by string("repeat", "Off")            // Off / One / All
    var askedAccess by bool("asked_access", false)
    /** React to the A306's HOLD slider. Turn off in whichever player isn't in use. */
    var holdSwitch by bool(HOLD_SWITCH, false)
    /** Where Now Playing takes its accent from: see ArtAccent.modes ("loud" is the cover's own colour). */
    var npAccent by string("np_accent", "loud")
    /** Pure: suspends every stage Drift owns. The EQ and ReplayGain keep their settings. */
    var pure by bool("pure", false)
    /** Sony's Source Direct as it was before pure took it over, to be given back afterwards. */
    var pureGaveBack by bool("pure_gave_back", false)
    /** ReplayGain: "off", "track" or "album". Off by default — it is the listener's call. */
    var replayGain by string("replay_gain", "off")
    /** The one level the bike is loud enough for, 0–100. Set on the knob, used by the bike mark. */
    var rideVolume by int("ride_volume", 65)
    /**
     * The volume as it was before ride mode took it over, or -1 when ride mode is off — which is
     * also how Drift knows the bike is lit. It is kept rather than held in memory so that the
     * volume still comes back after the app is killed with the bike on.
     */
    var ridePrev by int("ride_prev", -1)
    /** Recently played album ids, newest first, comma-separated (the hub's history tiles). */
    var history by string("history", "")

    companion object {
        const val FILE = "drift"
        const val HOLD_SWITCH = "hold_switch"
    }

    private fun string(key: String, def: String) = object : ReadWriteProperty<Any?, String> {
        val state = mutableStateOf(sp.getString(key, def) ?: def)
        override fun getValue(thisRef: Any?, property: KProperty<*>) = state.value
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: String) {
            state.value = value; sp.edit().putString(key, value).apply()
        }
    }

    private fun int(key: String, def: Int) = object : ReadWriteProperty<Any?, Int> {
        val state = mutableIntStateOf(sp.getInt(key, def))
        override fun getValue(thisRef: Any?, property: KProperty<*>) = state.intValue
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: Int) {
            state.intValue = value; sp.edit().putInt(key, value).apply()
        }
    }

    private fun bool(key: String, def: Boolean) = object : ReadWriteProperty<Any?, Boolean> {
        val state = mutableStateOf(sp.getBoolean(key, def))
        override fun getValue(thisRef: Any?, property: KProperty<*>) = state.value
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: Boolean) {
            state.value = value; sp.edit().putBoolean(key, value).apply()
        }
    }
}
