package app.drift.audio

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue

/**
 * ReplayGain, once a song is playing: the one loudness tool that leaves the waveform alone. The
 * tag says how far this recording sits from the reference level; Drift turns the volume by exactly
 * that much and nothing else. Off (0 dB) means not a single sample is touched.
 */
object Loudness {
    /** The gain now in force, in dB. 0 when ReplayGain is off or the song carries no tag. */
    var db by mutableFloatStateOf(0f)
        private set

    /** The same thing as a multiplier, read by the audio thread once per block. */
    @Volatile
    var gain = 1f
        private set

    fun set(db: Float) {
        this.db = db
        gain = if (db == 0f) 1f else Math.pow(10.0, db / 20.0).toFloat()
    }
}
