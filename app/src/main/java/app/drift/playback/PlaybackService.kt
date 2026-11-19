package app.drift.playback

import android.app.PendingIntent
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import app.drift.MainActivity

/**
 * Plays music in the background (screen off, app closed) and exposes a media session, so the
 * A306's side keys, wired and Bluetooth headsets, and the system media controls all work.
 *
 * Audio path: see [HiResOutputProvider]. Files are decoded at their native sample rate and bit
 * depth and handed to the A306's hi-res DSP path, the same one Sony's player uses, instead of
 * Android's 48 kHz / 16-bit mixer. Gapless playback is handled by Media3.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        app.drift.audio.EqSettings.get(this)   // load the saved EQ before the first buffer
        val player = ExoPlayer.Builder(this, HiResRenderersFactory(this))
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)        // pause when headphones are unplugged
            .setWakeMode(C.WAKE_MODE_LOCAL)           // keep decoding with the screen off
            // Off by default in Media3; with it on, the player reports the music stream's level,
            // which is how Drift's volume line hears about the A306's volume keys (they never
            // reach the app as key events — Sony's volume panel takes them first).
            .setDeviceVolumeControlEnabled(true)
            .experimentalSetDynamicSchedulingEnabled(true)  // wake the playback loop only when the output needs data
            .build()
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, player).setSessionActivity(open).build()
        // The home-screen tile follows the song playing (even with Drift's screen closed).
        player.addListener(object : androidx.media3.common.Player.Listener {
            override fun onMediaItemTransition(item: androidx.media3.common.MediaItem?, reason: Int) = tile(item)
            override fun onMediaMetadataChanged(m: androidx.media3.common.MediaMetadata) = tile(player.currentMediaItem)
        })
    }

    private var tileId: String? = null

    private fun tile(item: androidx.media3.common.MediaItem?) {
        val id = item?.mediaId
        if (id == tileId) return
        tileId = id
        val m = item?.mediaMetadata
        app.drift.tile.NowTile.update(this, m?.title?.toString(), m?.artist?.toString(), item?.localConfiguration?.uri)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    /** Swiping the app away while paused stops the service; while playing, music continues. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = session?.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        session?.run { player.release(); release() }
        session = null
        super.onDestroy()
    }
}
