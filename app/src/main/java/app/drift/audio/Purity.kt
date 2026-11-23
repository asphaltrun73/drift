package app.drift.audio

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Pure: nothing of Drift's own between the file and the DAC.
 *
 * [on] suspends the equalizer, the balance and width, and ReplayGain — not by unsetting them, so
 * they are all still there when it is switched off again. [touched] is not a guess: the DSP sets
 * it on every block it processes, and clears it on every block it hands straight through. So the
 * answer to "was a single sample changed?" comes from the code that would have changed it.
 */
object Purity {
    var on by mutableStateOf(false)

    /** True while the DSP is doing something to the samples. Written by the audio thread. */
    @Volatile
    var touched = false

    /** Blocks handed through untouched since the last one that was not, for the readout. */
    @Volatile
    var clean = 0L

    fun mark(changed: Boolean) {
        touched = changed
        clean = if (changed) 0L else clean + 1L
    }
}
