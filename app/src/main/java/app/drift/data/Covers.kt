package app.drift.data

import android.content.Context
import androidx.compose.runtime.mutableIntStateOf

/**
 * What a playlist shows in cover flow when it has been given something of its own: a picture, a
 * name, or both.
 *
 * A choice is either an album already in the library ("album:<id>") or a picture from the device
 * ("uri:<uri>"); with nothing chosen, the playlist wears the cover most of its songs come from.
 */
class Covers(context: Context) {
    private val sp = context.getSharedPreferences("drift_covers", Context.MODE_PRIVATE)

    /** Bumped on every change, so the rows that read a cover rebuild. */
    val version = mutableIntStateOf(0)

    fun get(name: String): String? {
        version.intValue
        return sp.getString(key(name), null)
    }

    /** null puts the playlist back to picking its own cover. */
    fun set(name: String, value: String?) {
        sp.edit().apply { if (value == null) remove(key(name)) else putString(key(name), value) }.apply()
        version.intValue++
    }

    /** The name it goes by, which is its own unless one has been typed for it. */
    fun shown(name: String): String {
        version.intValue
        return sp.getString(alias(name), null) ?: name
    }

    /** null puts the playlist back to its own name. */
    fun rename(name: String, shown: String?) {
        sp.edit().apply { if (shown == null) remove(alias(name)) else putString(alias(name), shown) }.apply()
        version.intValue++
    }

    private fun key(name: String) = "c:$name"
    private fun alias(name: String) = "n:$name"

    companion object {
        fun album(id: Long) = "album:$id"
        fun image(uri: String) = "uri:$uri"
    }
}
