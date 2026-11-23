package app.drift.audio

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/* =============================================================================================
 * Drift EQ: 10-band peaking EQ (graphic, or parametric with frequency and Q per band), Bass and
 * Treble shelves, preamp, Balance, Stereo Width and a peak limiter.
 *
 * Runs at the very last step, in the audio output (see playback/HiResOutput.kt), in floating
 * point at the file's native sample rate. With the EQ off, samples pass through unchanged (16-bit
 * audio is carried exactly in float), so switching it on or off never interrupts playback.
 * ============================================================================================= */

object Eq {
    val BANDS = intArrayOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)
    val LABELS = listOf("31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")
    const val Q = 1.41f
    const val MAX_DB = 12f
    const val BASS_F = 120.0
    const val TREBLE_F = 6000.0
    const val F_MIN = 20f
    const val F_MAX = 20000f
    const val Q_MIN = 0.3f
    const val Q_MAX = 8f
    const val PRE_MIN = -12f
    const val PRE_MAX = 6f

    val PRESETS: Map<String, FloatArray> = linkedMapOf(
        "Flat" to floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
        "Bass Boost" to floatArrayOf(6f, 5f, 4f, 2.5f, 1f, 0f, 0f, 0f, 0f, 0f),
        "Bass Reducer" to floatArrayOf(-6f, -5f, -4f, -2.5f, -1f, 0f, 0f, 0f, 0f, 0f),
        "Vocal" to floatArrayOf(-2f, -2f, -1f, 0f, 2f, 3.5f, 3.5f, 2f, 0f, -1f),
        "Warm" to floatArrayOf(3f, 3f, 2f, 1f, 0f, 0f, -1f, -1.5f, -2f, -3f),
        "Bright" to floatArrayOf(-1f, -1f, 0f, 0f, 0f, 1f, 2f, 3.5f, 4.5f, 5f),
        "Loudness" to floatArrayOf(5f, 4f, 1.5f, 0f, -1f, -1f, 0f, 1.5f, 3.5f, 4.5f),
        "Acoustic" to floatArrayOf(3.5f, 3f, 2.5f, 1f, 1.5f, 1.5f, 3f, 3.5f, 3f, 2f),
        "Classical" to floatArrayOf(3.5f, 3f, 2.5f, 1.5f, -1f, -1f, 0f, 2f, 3f, 3.5f),
        "Electronic" to floatArrayOf(5f, 4f, 1.5f, 0f, -1.5f, 1.5f, 0.5f, 1.5f, 4f, 5f),
        "Jazz" to floatArrayOf(3f, 2.5f, 1f, 1.5f, -1.5f, -1.5f, 0f, 1.5f, 2.5f, 3f),
        "Rock" to floatArrayOf(4.5f, 3.5f, 2f, 0.5f, -1f, -0.5f, 1.5f, 3f, 3.5f, 4f),
    )
    val CUSTOM = listOf("Custom 1", "Custom 2", "Custom 3")

    // RBJ cookbook biquads, normalised to a0 = 1: out[0..4] = b0 b1 b2 a1 a2.

    fun peaking(out: DoubleArray, at: Int, f0: Double, db: Double, q: Double, fs: Double) {
        val a = 10.0.pow(db / 40.0)
        val w0 = 2 * PI * f0 / fs
        val alpha = sin(w0) / (2 * q)
        val cw = cos(w0)
        val a0 = 1 + alpha / a
        out[at] = (1 + alpha * a) / a0; out[at + 1] = -2 * cw / a0; out[at + 2] = (1 - alpha * a) / a0
        out[at + 3] = -2 * cw / a0; out[at + 4] = (1 - alpha / a) / a0
    }

    /** Shelf with slope S = 1 (Q 0.707): no overshoot, a gentle tone control. */
    fun shelf(out: DoubleArray, at: Int, f0: Double, db: Double, low: Boolean, fs: Double) {
        val a = 10.0.pow(db / 40.0)
        val w0 = 2 * PI * f0 / fs
        val cw = cos(w0)
        val alpha = sin(w0) / 2 * sqrt(2.0)
        val sa = 2 * sqrt(a) * alpha
        val b0: Double; val b1: Double; val b2: Double; val a0: Double; val a1: Double; val a2: Double
        if (low) {
            b0 = a * ((a + 1) - (a - 1) * cw + sa); b1 = 2 * a * ((a - 1) - (a + 1) * cw); b2 = a * ((a + 1) - (a - 1) * cw - sa)
            a0 = (a + 1) + (a - 1) * cw + sa; a1 = -2 * ((a - 1) + (a + 1) * cw); a2 = (a + 1) + (a - 1) * cw - sa
        } else {
            b0 = a * ((a + 1) + (a - 1) * cw + sa); b1 = -2 * a * ((a - 1) + (a + 1) * cw); b2 = a * ((a + 1) + (a - 1) * cw - sa)
            a0 = (a + 1) - (a - 1) * cw + sa; a1 = 2 * ((a - 1) - (a + 1) * cw); a2 = (a + 1) - (a - 1) * cw - sa
        }
        out[at] = b0 / a0; out[at + 1] = b1 / a0; out[at + 2] = b2 / a0; out[at + 3] = a1 / a0; out[at + 4] = a2 / a0
    }

    /** Magnitude (dB) at [f] of the biquad stored at [c][at]. */
    fun magDb(c: DoubleArray, at: Int, f: Double, fs: Double): Double {
        val w = 2 * PI * f / fs
        val c1 = cos(w); val s1 = sin(w); val c2 = cos(2 * w); val s2 = sin(2 * w)
        val nr = c[at] + c[at + 1] * c1 + c[at + 2] * c2; val ni = -(c[at + 1] * s1 + c[at + 2] * s2)
        val dr = 1 + c[at + 3] * c1 + c[at + 4] * c2; val di = -(c[at + 3] * s1 + c[at + 4] * s2)
        return 10 * log10((nr * nr + ni * ni) / (dr * dr + di * di))
    }

    /** Frequencies for drawing the response curve (20 Hz–20 kHz, log spaced). */
    val CURVE_F = DoubleArray(111) { 20.0 * 1000.0.pow(it / 110.0) }

    /** Drawn at 192 kHz so the curve shows the true shape near 20 kHz. */
    fun response(live: EqSettings.Live): DoubleArray {
        val fs = 192_000.0
        val c = DoubleArray(5)
        val out = DoubleArray(CURVE_F.size) { live.preampDb.toDouble() }
        fun add() { for (i in out.indices) out[i] += magDb(c, 0, CURVE_F[i], fs) }
        for (b in 0 until 10) if (live.gains[b] != 0f) { peaking(c, 0, live.freqs[b].toDouble(), live.gains[b].toDouble(), live.qs[b].toDouble(), fs); add() }
        if (live.bassDb != 0f) { shelf(c, 0, BASS_F, live.bassDb.toDouble(), true, fs); add() }
        if (live.trebleDb != 0f) { shelf(c, 0, TREBLE_F, live.trebleDb.toDouble(), false, fs); add() }
        return out
    }

    fun snapDb(v: Float, min: Float = -MAX_DB, max: Float = MAX_DB) = Math.round(v.coerceIn(min, max) * 2) / 2f
}

/**
 * EQ settings, persisted and observable. The audio thread reads [live] (a plain volatile snapshot),
 * so changes apply on the next buffer with no locking. Saving is debounced, so a knob being dragged
 * doesn't write the preferences file on every frame.
 */
class EqSettings private constructor(context: Context) {
    private val sp = context.getSharedPreferences("eq", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val saver = Runnable { save() }

    var enabled by mutableStateOf(sp.getBoolean("on", false)); private set
    var preset by mutableStateOf(sp.getString("preset", "Flat")?.takeIf { it in Eq.PRESETS || it in Eq.CUSTOM } ?: "Flat"); private set
    var preamp by mutableStateOf(sp.getFloat("preamp", 0f)); private set
    var bass by mutableStateOf(sp.getFloat("bass", 0f)); private set
    var treble by mutableStateOf(sp.getFloat("treble", 0f)); private set
    /** -100 (left only) … 0 (centre) … 100 (right only). */
    var balance by mutableStateOf(sp.getInt("balance", 0)); private set
    /** Stereo width in %: 0 = mono, 100 = as recorded, 200 = twice as wide. */
    var width by mutableStateOf(sp.getInt("width", 100)); private set
    var limiter by mutableStateOf(sp.getBoolean("limiter", sp.getBoolean("clip_guard", true))); private set
    var parametric by mutableStateOf(sp.getBoolean("param", false)); private set
    /** Parametric band frequencies and Qs (used only in parametric mode). */
    var freqs by mutableStateOf(FloatArray(10) { sp.getFloat("f$it", Eq.BANDS[it].toFloat()) }); private set
    var qs by mutableStateOf(FloatArray(10) { sp.getFloat("q$it", Eq.Q) }); private set
    private val customs = Eq.CUSTOM.associateWith { mutableStateOf(load(it)) }

    init {
        // Balance and width used to do nothing unless the EQ was on, so anything left over from
        // then was never actually heard. Now that they always apply, start them at centre.
        if (!sp.getBoolean("placement_live", false)) {
            if (!enabled) { balance = 0; width = 100 }
            sp.edit().putBoolean("placement_live", true).putInt("balance", balance).putInt("width", width).apply()
        }
    }

    val isBuiltIn: Boolean get() = preset in Eq.PRESETS

    /** Band gains of the selected preset. */
    val gains: FloatArray get() = Eq.PRESETS[preset] ?: customs[preset]?.value ?: FloatArray(10)

    fun bandFreq(b: Int): Float = if (parametric) freqs[b] else Eq.BANDS[b].toFloat()
    fun bandQ(b: Int): Float = if (parametric) qs[b] else Eq.Q

    /** The full setting as the audio thread sees it (also used to draw the curve). */
    fun snapshot() = Live(
        enabled, gains.copyOf(), FloatArray(10) { bandFreq(it) }, FloatArray(10) { bandQ(it) },
        preamp, bass, treble, balance, width, limiter,
    )

    fun switchEq(on: Boolean) { enabled = on; changed() }
    fun choose(name: String) { if (name in Eq.PRESETS || name in customs) { preset = name; enabled = true; changed() } }
    fun switchLimiter(on: Boolean) { limiter = on; changed() }
    fun switchParametric(on: Boolean) { parametric = on; changed() }

    fun changePreamp(db: Float) { preamp = Eq.snapDb(db, Eq.PRE_MIN, Eq.PRE_MAX); on() }
    fun changeBass(db: Float) { bass = Eq.snapDb(db); on() }
    fun changeTreble(db: Float) { treble = Eq.snapDb(db); on() }
    // Placement applies on its own, so moving these no longer switches the EQ on.
    fun changeBalance(v: Float) { balance = Math.round(v).coerceIn(-100, 100); changed() }
    fun changeWidth(v: Float) { width = Math.round(v).coerceIn(0, 200); changed() }
    fun changeFreq(b: Int, f: Float) { freqs = freqs.copyOf().also { it[b] = f.coerceIn(Eq.F_MIN, Eq.F_MAX) }; on() }
    fun changeQ(b: Int, q: Float) { qs = qs.copyOf().also { it[b] = q.coerceIn(Eq.Q_MIN, Eq.Q_MAX) }; on() }

    /**
     * Set band [b] to [db]. Editing a built-in preset copies it to Custom 1 first, so the built-ins
     * never change. Returns the name of the preset that was copied, if any.
     */
    fun changeGain(b: Int, db: Float): String? {
        val v = Eq.snapDb(db)
        if (v == gains[b] && enabled) return null
        var copiedFrom: String? = null
        if (isBuiltIn) {
            copiedFrom = preset
            customs.getValue("Custom 1").value = gains.copyOf()
            preset = "Custom 1"
        }
        val slot = customs.getValue(preset)
        slot.value = slot.value.copyOf().also { it[b] = v }
        on()
        return copiedFrom
    }

    fun resetCustom() { customs[preset]?.let { it.value = FloatArray(10); changed() } }

    /** Any edit switches the EQ on (you'd hear nothing otherwise). */
    private fun on() { enabled = true; changed() }

    private fun changed() {
        live = snapshot()
        main.removeCallbacks(saver)
        main.postDelayed(saver, 400)
    }

    private fun load(name: String): FloatArray {
        val s = sp.getString("c_$name", null) ?: return FloatArray(10)
        return runCatching { s.substringBefore(';').split(',').map { it.toFloat() }.toFloatArray().takeIf { it.size == 10 } }.getOrNull() ?: FloatArray(10)
    }

    private fun save() {
        sp.edit().apply {
            putBoolean("on", enabled); putString("preset", preset)
            putFloat("preamp", preamp); putFloat("bass", bass); putFloat("treble", treble)
            putInt("balance", balance); putInt("width", width)
            putBoolean("limiter", limiter); putBoolean("param", parametric)
            for (i in 0 until 10) { putFloat("f$i", freqs[i]); putFloat("q$i", qs[i]) }
            for ((n, c) in customs) putString("c_$n", c.value.joinToString(","))
        }.apply()
    }

    /** What the audio thread uses. */
    class Live(
        val enabled: Boolean, val gains: FloatArray, val freqs: FloatArray, val qs: FloatArray,
        val preampDb: Float, val bassDb: Float, val trebleDb: Float, val balance: Int, val width: Int, val limiter: Boolean,
    )

    companion object {
        @Volatile var live: Live = Live(false, FloatArray(10), FloatArray(10) { Eq.BANDS[it].toFloat() }, FloatArray(10) { Eq.Q }, 0f, 0f, 0f, 0, 100, true)
            private set

        @Volatile private var instance: EqSettings? = null
        fun get(context: Context): EqSettings = instance ?: synchronized(this) {
            instance ?: EqSettings(context.applicationContext).also { instance = it; live = it.snapshot() }
        }
    }
}

/**
 * The EQ's signal path, in double precision (transposed direct form II, so low bands stay stable
 * at high sample rates): preamp → 10 peaking bands → Bass and Treble shelves → Width and Balance →
 * limiter. Works on interleaved float samples in place. Gains glide across each block, so turning
 * a knob never clicks.
 */
class EqDsp(private val channels: Int, private val rate: Int) {
    private companion object {
        const val N = 12                       // 10 bands + low shelf + high shelf
        const val CEILING = 0.966f             // -0.3 dBFS: the limiter's ceiling
    }

    private var applied: EqSettings.Live? = null
    private var active = false
    /** The EQ proper — preamp, bands, shelves — as opposed to balance and width alone. */
    private var bands = false
    /** Balance or width away from centre, which counts as touching the music even with the EQ off. */
    private var placed = false
    private val coef = DoubleArray(N * 5)
    private val state = DoubleArray(N * channels * 2)
    private val on = BooleanArray(N)

    // Gains that glide: current value, and the target from the settings.
    private var pre = 1f; private var preT = 1f
    private var gl = 1f; private var glT = 1f
    private var gr = 1f; private var grT = 1f
    private var wid = 1f; private var widT = 1f
    private var rg = 1f; private var rgT = 1f
    private var limit = false
    private var env = 1f
    private val release = exp(-1.0 / (0.08 * rate)).toFloat()   // 80 ms

    /** Processes [n] interleaved samples of [buf] in place. With the EQ off, samples are untouched. */
    fun process(buf: FloatArray, n: Int) {
        if (Purity.on) {
            // Pure: every target goes to unity and the filters stop. The gains still glide there
            // over one block rather than jumping, so switching it on cannot click.
            if (active) {
                preT = 1f; glT = 1f; grT = 1f; widT = 1f; rgT = 1f
                bands = false; placed = false; limit = false
                on.fill(false)
                applied = null              // the settings are read afresh when pure is let go
            }
            if (!active) { Purity.mark(false); return }
        } else {
            val live = EqSettings.live
            if (live !== applied) prepare(live)
            // ReplayGain changes song by song, not with the settings, so it is read every block.
            val want = Loudness.gain
            if (want != rgT) { rgT = want; active = bands || placed || rgT != 1f || rg != 1f }
        }
        if (!active) { Purity.mark(false); return }
        val frames = n / channels
        if (frames == 0) { Purity.mark(false); return }
        Purity.mark(true)

        // ReplayGain first: it is the level the record was mastered at, before anything else.
        if (rg != 1f || rgT != 1f) {
            ramp(buf, frames, rg, rgT); rg = rgT
            if (rg == 1f && !bands && !placed) { active = false; return }
        }

        // Preamp first, so boosts and cuts are applied to the level the bands will see.
        ramp(buf, frames, pre, preT); pre = preT

        for (b in 0 until N) {
            if (!on[b]) continue
            val c = b * 5
            val b0 = coef[c]; val b1 = coef[c + 1]; val b2 = coef[c + 2]; val a1 = coef[c + 3]; val a2 = coef[c + 4]
            for (ch in 0 until channels) {
                val s = (b * channels + ch) * 2
                var z1 = state[s]; var z2 = state[s + 1]
                var i = ch
                while (i < n) {
                    val x = buf[i].toDouble()
                    val y = b0 * x + z1
                    z1 = b1 * x - a1 * y + z2
                    z2 = b2 * x - a2 * y
                    buf[i] = y.toFloat()
                    i += channels
                }
                state[s] = z1; state[s + 1] = z2
            }
        }

        if (channels == 2 && (wid != 1f || widT != 1f || gl != 1f || glT != 1f || gr != 1f || grT != 1f)) {
            val inv = 1f / frames
            for (f in 0 until frames) {
                val t = (f + 1) * inv
                val w = wid + (widT - wid) * t
                val l = gl + (glT - gl) * t
                val r = gr + (grT - gr) * t
                val i = f * 2
                val m = (buf[i] + buf[i + 1]) * 0.5f
                val sd = (buf[i] - buf[i + 1]) * 0.5f * w
                buf[i] = (m + sd) * l
                buf[i + 1] = (m - sd) * r
            }
            wid = widT; gl = glT; gr = grT
        }

        if (limit) {
            // Instant attack, 80 ms release: the output never exceeds the ceiling.
            var e = env
            for (f in 0 until frames) {
                val i = f * channels
                var peak = 0f
                for (ch in 0 until channels) { val a = abs(buf[i + ch]); if (a > peak) peak = a }
                val g = if (peak > CEILING) CEILING / peak else 1f
                e = if (g < e) g else g + (e - g) * release
                if (e < 1f) for (ch in 0 until channels) buf[i + ch] *= e
            }
            env = e
        }

        // Everything back at unity and no filters running: from the next block on, the samples
        // pass through this object without being read.
        if (!bands && !placed && pre == 1f && gl == 1f && gr == 1f && wid == 1f && rg == 1f) active = false
    }

    fun reset() { state.fill(0.0); env = 1f; pre = preT; gl = glT; gr = grT; wid = widT }

    private fun ramp(buf: FloatArray, frames: Int, from: Float, to: Float) {
        if (from == 1f && to == 1f) return
        if (from == to) { for (i in 0 until frames * channels) buf[i] *= to; return }
        val inv = 1f / frames
        for (f in 0 until frames) {
            val g = from + (to - from) * (f + 1) * inv
            val i = f * channels
            for (ch in 0 until channels) buf[i + ch] *= g
        }
    }

    private fun prepare(live: EqSettings.Live) {
        val wasBands = bands
        val wasActive = active
        applied = live
        bands = live.enabled
        // Balance and stereo width are how the music is placed, not an effect laid over it, so
        // they apply whether or not the EQ is switched on.
        glT = if (live.balance > 0) 1f - live.balance / 100f else 1f
        grT = if (live.balance < 0) 1f + live.balance / 100f else 1f
        widT = live.width / 100f
        placed = glT != 1f || grT != 1f || widT != 1f
        active = bands || placed || rgT != 1f || rg != 1f
        if (!active) { if (wasActive) reset(); return }
        preT = if (bands) 10.0.pow(live.preampDb / 20.0).toFloat() else 1f
        if (live.limiter && !limit) env = 1f
        limit = live.limiter && bands
        if (!wasActive) { state.fill(0.0); pre = preT; gl = glT; gr = grT; wid = widT; env = 1f }
        if (!bands) { preT = 1f; pre = 1f }
        val fs = rate.toDouble()
        val was = on.copyOf()
        if (!bands) {
            // Placement only: every filter off, nothing but the pan and the width.
            if (wasBands) state.fill(0.0)
            on.fill(false)
            return
        }
        for (b in 0 until 10) {
            val g = live.gains[b]
            val f0 = live.freqs[b].toDouble()
            on[b] = g != 0f && f0 < fs * 0.45
            if (on[b]) Eq.peaking(coef, b * 5, f0, g.toDouble(), live.qs[b].toDouble(), fs)
        }
        on[10] = live.bassDb != 0f
        if (on[10]) Eq.shelf(coef, 50, Eq.BASS_F, live.bassDb.toDouble(), true, fs)
        on[11] = live.trebleDb != 0f && Eq.TREBLE_F < fs * 0.45
        if (on[11]) Eq.shelf(coef, 55, Eq.TREBLE_F, live.trebleDb.toDouble(), false, fs)
        // A band switched back on starts from silence, not from what it held when it went quiet.
        for (b in 0 until N) if (on[b] && !was[b]) state.fill(0.0, b * channels * 2, (b + 1) * channels * 2)
    }
}
