package app.drift

import android.app.Application
import app.drift.hold.Hold

/** Process start: listen for the HOLD switch for as long as Drift runs (home app, playback). */
class DriftApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        Hold.start(this)
    }
}
