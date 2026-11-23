package app.drift.data

import android.content.Context
import androidx.compose.runtime.mutableIntStateOf

/**
 * Playlists made here, kept by Drift itself.
 *
 * Android 14 no longer lets an app write the media store's playlists, and writing .m3u files to the
 * card needs the document picker, so these live in Drift's own preferences. Songs are held by path,
 * not by media-store id, because ids change whenever the card is rescanned (ratings do the same).
 *
 * "my list" is always there, even empty: it is the one curated list the home menu points at.
 */
class UserLists(context: Context) {
    private val sp = context.getSharedPreferences("drift_lists", Context.MODE_PRIVATE)

    /** Bumped on every change so Compose rebuilds the rows that read a list. */
    val version = mutableIntStateOf(0)

    companion object {
        const val MY_LIST = "my list"
        /** A song's identity across rescans: volume + path + file name. */
        fun key(t: Track) = "${t.volume}/${t.relativePath}${t.fileName}"
    }

    /** Every playlist made here, "my list" first. */
    val names: List<String>
        get() {
            version.intValue
            val saved = (sp.getString("names", "") ?: "").split('\n').filter { it.isNotBlank() }
            return listOf(MY_LIST) + saved.filter { it != MY_LIST }
        }

    fun keys(name: String): List<String> {
        version.intValue
        return (sp.getString("l:$name", "") ?: "").split('\n').filter { it.isNotBlank() }
    }

    fun size(name: String) = keys(name).size

    fun exists(name: String) = name == MY_LIST || name in names

    fun has(name: String, t: Track) = key(t) in keys(name)

    /** Makes the list if it is new; returns the name actually used (never a duplicate). */
    fun create(name: String): String {
        val wanted = name.trim().ifEmpty { "playlist" }
        if (wanted == MY_LIST) return MY_LIST
        var n = wanted
        var i = 2
        val taken = names
        while (n in taken) { n = "$wanted $i"; i++ }
        setNames(names.filter { it != MY_LIST } + n)
        return n
    }

    /** Adds [t] to the end, unless it is already there. */
    fun add(name: String, t: Track): Boolean {
        val k = key(t)
        val cur = keys(name)
        if (k in cur) return false
        write(name, cur + k)
        return true
    }

    fun remove(name: String, t: Track) = write(name, keys(name) - key(t))

    fun delete(name: String) {
        sp.edit().remove("l:$name").apply()
        if (name != MY_LIST) setNames(names.filter { it != MY_LIST && it != name })
        version.intValue++
    }

    /** Renames a list and returns the name it ended up with (never a duplicate). */
    fun rename(from: String, to: String): String {
        if (from == MY_LIST) return MY_LIST
        val n = create(to)
        write(n, keys(from))
        delete(from)
        return n
    }

    private fun write(name: String, keys: List<String>) {
        sp.edit().putString("l:$name", keys.joinToString("\n")).apply()
        if (name != MY_LIST && name !in names) setNames(names.filter { it != MY_LIST } + name)
        version.intValue++
    }

    private fun setNames(list: List<String>) {
        sp.edit().putString("names", list.joinToString("\n")).apply()
        version.intValue++
    }
}
