package app.drift.tile

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Size
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import app.drift.MainActivity
import app.drift.R
import app.drift.data.Prefs
import app.drift.ui.Accents
import java.util.concurrent.Executors

/**
 * The now-playing tile for launchers that host widgets: the cover, then the song's title and
 * artist on the accent colour, sliding up in turn every five seconds. Tap it for Now Playing.
 * The playback service tells it about every new song, so it stays current with Drift closed.
 */
class NowTile : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = push(context)

    companion object {
        /** Intent action: open Drift straight into Now Playing. */
        const val OPEN_NOW_PLAYING = "app.drift.OPEN_NOW_PLAYING"

        private const val FILE = "tile"
        private val worker = Executors.newSingleThreadExecutor()

        /** A new song (or the queue ended: null title). */
        fun update(context: Context, title: String?, artist: String?, uri: Uri?) {
            context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
                .putString("title", title).putString("artist", artist).putString("uri", uri?.toString())
                .apply()
            push(context)
        }

        /** Redraws every placed tile (song, cover, accent). Does nothing when none is placed. */
        fun push(context: Context) {
            val ctx = context.applicationContext
            val mgr = AppWidgetManager.getInstance(ctx) ?: return
            val ids = runCatching { mgr.getAppWidgetIds(ComponentName(ctx, NowTile::class.java)) }.getOrNull() ?: return
            if (ids.isEmpty()) return
            worker.execute {
                val sp = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)
                val title = sp.getString("title", null)
                val artist = sp.getString("artist", null)
                val uri = sp.getString("uri", null)?.let(Uri::parse)
                val accentKey = ctx.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE).getString("accent", "cobalt") ?: "cobalt"
                val accent = Accents.byKey(accentKey).color.toArgb()
                val cover = uri?.let { runCatching { ctx.contentResolver.loadThumbnail(it, Size(320, 320), null) }.getOrNull() }

                val rv = RemoteViews(ctx.packageName, R.layout.now_tile)
                rv.setInt(R.id.tile, "setBackgroundColor", accent)
                rv.setInt(R.id.back, "setBackgroundColor", accent)
                if (cover != null) rv.setImageViewBitmap(R.id.cover, cover) else rv.setImageViewResource(R.id.cover, android.R.color.transparent)
                rv.setTextViewText(R.id.title, title ?: ctx.getString(R.string.tile_nothing))
                rv.setTextViewText(R.id.artist, artist ?: "")
                val open = Intent(ctx, MainActivity::class.java).setAction(OPEN_NOW_PLAYING)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                rv.setOnClickPendingIntent(
                    R.id.tile,
                    PendingIntent.getActivity(ctx, 1, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
                )
                runCatching { mgr.updateAppWidget(ids, rv) }
            }
        }
    }
}
