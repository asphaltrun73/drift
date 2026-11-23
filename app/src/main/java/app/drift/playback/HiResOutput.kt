package app.drift.playback

import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.util.Clock
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider
import androidx.media3.exoplayer.audio.DefaultAudioSink
import app.drift.audio.EqDsp
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The A306's hi-res path, and where the EQ runs.
 *
 * An app's music normally goes through Android's mixer, which on this Walkman runs at 48 kHz /
 * 16-bit. Sony's own player avoids that with "PCM offload": PCM at the file's native rate handed
 * straight to the audio DSP (AUDIO_OUTPUT_FLAG_DIRECT | COMPRESS_OFFLOAD). A normal app can open
 * that path too, with two rules found on the device:
 *
 *  1. Sony's sound service only accepts 32-bit *integer* PCM there. Float is accepted by Android
 *     but rejected underneath ("Cannot create … IAudioTrack for: HighRes") and silently discarded,
 *     so the song races ahead with no sound.
 *  2. Media3 skips its processing chain for high-resolution input (all FLAC arrives as float), so
 *     the EQ can't live in that chain.
 *
 * So every PCM output opens as 32-bit integer, and [EqOutput] runs the EQ and converts there, on
 * every sample of every format. If the direct path refuses, it falls back to the normal mixer.
 */
@OptIn(UnstableApi::class)
class HiResOutputProvider(context: Context) : AudioOutputProvider {
    private val direct: AudioTrackAudioOutputProvider = AudioTrackAudioOutputProvider.Builder(context)
        .setAudioTrackBuilderModifier { builder, cfg ->
            if (cfg.encoding == C.ENCODING_PCM_32BIT && !cfg.isOffload && !cfg.isTunneling) builder.setOffloadedPlayback(true)
        }
        .build()
    private val mixer: AudioTrackAudioOutputProvider = AudioTrackAudioOutputProvider.Builder(context).build()

    override fun getFormatSupport(formatConfig: AudioOutputProvider.FormatConfig) = direct.getFormatSupport(formatConfig)
    override fun getOutputConfig(formatConfig: AudioOutputProvider.FormatConfig) = direct.getOutputConfig(formatConfig)

    override fun getAudioOutput(config: AudioOutputProvider.OutputConfig): AudioOutput {
        val inBytes = bytesPerSample(config.encoding)
        if (inBytes == 0 || config.isOffload || config.isTunneling) return mixer.getAudioOutput(config)   // not plain PCM
        val channels = Integer.bitCount(config.channelMask).coerceAtLeast(1)
        // Same frames, 32-bit samples: scale the byte buffer size accordingly.
        val int32 = config.buildUpon()
            .setEncoding(C.ENCODING_PCM_32BIT)
            .setBufferSize(config.bufferSize / inBytes * 4)
            .build()
        try {
            val out = direct.getAudioOutput(int32)
            OutputStatus.set(true, config.sampleRate, config.encoding)
            return NoFlushOutput(EqOutput(out, config.encoding, channels, config.sampleRate))
        } catch (e: Exception) {
            Log.w("Drift", "Hi-res direct output refused (${config.sampleRate} Hz); using mixer", e)
        }
        val out = mixer.getAudioOutput(int32)
        OutputStatus.set(false, config.sampleRate, config.encoding)
        return EqOutput(out, config.encoding, channels, config.sampleRate)
    }

    override fun addListener(listener: AudioOutputProvider.Listener) { direct.addListener(listener); mixer.addListener(listener) }
    override fun removeListener(listener: AudioOutputProvider.Listener) { direct.removeListener(listener); mixer.removeListener(listener) }
    override fun setClock(clock: Clock) { direct.setClock(clock); mixer.setClock(clock) }
    override fun hasPendingReleases() = direct.hasPendingReleases() || mixer.hasPendingReleases()
    override fun release() { direct.release(); mixer.release() }

    private fun bytesPerSample(enc: Int) = when (enc) {
        C.ENCODING_PCM_16BIT -> 2
        C.ENCODING_PCM_24BIT -> 3
        C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
        else -> 0
    }
}

/**
 * Runs the EQ and converts to 32-bit integer PCM on the way to the hardware.
 *
 * Input is whatever Media3 produces (16-bit, 24-bit, 32-bit or float); the wrapped output is
 * always 32-bit integer. The EQ is stateful, so each sample must be processed exactly once even
 * when the hardware accepts only part of a write: a block is processed into [pending], and the
 * input is only marked consumed once [pending] has been fully written.
 */
@OptIn(UnstableApi::class)
private class EqOutput(
    private val out: AudioOutput,
    private val inEncoding: Int,
    channels: Int,
    rate: Int,
) : AudioOutput by out {
    private val dsp = EqDsp(channels, rate)
    private var pending: ByteBuffer = ByteBuffer.allocateDirect(0)
    private var pendingInputBytes = -1                // input bytes covered by [pending]; -1 = none
    private var scratch = FloatArray(0)

    override fun write(buffer: ByteBuffer, encodedAccessUnitCount: Int, presentationTimeUs: Long): Boolean {
        if (pendingInputBytes < 0) {
            val inBytes = buffer.remaining()
            val n = toFloat(buffer)                   // reads without moving buffer.position
            dsp.process(scratch, n)
            if (pending.capacity() < n * 4) pending = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder())
            pending.clear()
            val ints = pending.asIntBuffer()
            // 2^31, not 2^31-1: a 16- or 24-bit sample then lands on exactly its own value shifted
            // up, so with the EQ off what reaches the hardware is the file, bit for bit.
            for (i in 0 until n) {
                val v = scratch[i] * 2147483648.0
                ints.put(if (v >= 2147483647.0) Int.MAX_VALUE else if (v <= -2147483648.0) Int.MIN_VALUE else v.toInt())
            }
            pending.limit(n * 4)
            pendingInputBytes = inBytes
        }
        out.write(pending, encodedAccessUnitCount, presentationTimeUs)
        if (pending.hasRemaining()) return false
        buffer.position(buffer.position() + pendingInputBytes)
        pendingInputBytes = -1
        return true
    }

    override fun flush() {
        pendingInputBytes = -1
        pending.clear().limit(0)
        dsp.reset()
        out.flush()
    }

    /** Copies the buffer's remaining samples into [scratch] as float in -1..1. Returns the sample count. */
    private fun toFloat(src: ByteBuffer): Int {
        val b = src.duplicate().order(ByteOrder.nativeOrder())
        val n = when (inEncoding) {
            C.ENCODING_PCM_16BIT -> b.remaining() / 2
            C.ENCODING_PCM_24BIT -> b.remaining() / 3
            else -> b.remaining() / 4
        }
        if (scratch.size < n) scratch = FloatArray(n)
        when (inEncoding) {
            C.ENCODING_PCM_FLOAT -> b.asFloatBuffer().get(scratch, 0, n)
            C.ENCODING_PCM_16BIT -> { val s = b.asShortBuffer(); for (i in 0 until n) scratch[i] = s.get() / 32768f }
            C.ENCODING_PCM_32BIT -> { val s = b.asIntBuffer(); for (i in 0 until n) scratch[i] = (s.get() / 2147483648.0).toFloat() }
            C.ENCODING_PCM_24BIT -> for (i in 0 until n) {
                val v = (b.get().toInt() and 0xFF) or ((b.get().toInt() and 0xFF) shl 8) or (b.get().toInt() shl 16)
                scratch[i] = v / 8388608f
            }
        }
        return n
    }
}

/**
 * Guards a PCM-offload output against an Android bug found on the A306: writing to an offloaded
 * PCM AudioTrack after it has been flushed aborts the process inside AudioTrack::write
 * ("releaseBuffer: mUnreleased out of range"). Media3 flushes and reuses the output on every
 * seek or skip, so after a flush this output refuses further writes with a *recoverable* error;
 * Media3 then releases it and opens a fresh one. Song-to-song transitions don't flush, so gapless
 * playback is unaffected.
 */
@OptIn(UnstableApi::class)
private class NoFlushOutput(private val out: AudioOutput) : AudioOutput by out {
    @Volatile private var flushed = false

    override fun flush() {
        flushed = true
        runCatching { out.pause() }   // silence it now; it is never written to again
    }

    override fun write(buffer: ByteBuffer, encodedAccessUnitCount: Int, presentationTimeUs: Long): Boolean {
        if (flushed) throw AudioOutput.WriteException(android.media.AudioTrack.ERROR_DEAD_OBJECT, /* isRecoverable = */ true)
        return out.write(buffer, encodedAccessUnitCount, presentationTimeUs)
    }

    override fun play() { if (!flushed) out.play() }
}

/**
 * Renderers whose sink keeps 24-bit sources in float (no truncation to 16-bit) and hands every
 * PCM output to [HiResOutputProvider]. No processing chain: the EQ runs in the output instead.
 */
@OptIn(UnstableApi::class)
class HiResRenderersFactory(context: Context) : DefaultRenderersFactory(context) {
    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
        DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(true)
            .setAudioOutputProvider(HiResOutputProvider(context))
            .setAudioProcessorChain(NoProcessing)
            .build()
}

/** An empty processing chain (no speed change or silence skipping, which Drift doesn't use). */
@OptIn(UnstableApi::class)
private object NoProcessing : androidx.media3.common.audio.AudioProcessorChain {
    override fun getAudioProcessors() = emptyArray<androidx.media3.common.audio.AudioProcessor>()
    override fun applyPlaybackParameters(p: androidx.media3.common.PlaybackParameters) = androidx.media3.common.PlaybackParameters.DEFAULT
    override fun applySkipSilenceEnabled(enabled: Boolean) = false
    override fun getMediaDuration(playoutDuration: Long) = playoutDuration
    override fun getSkippedOutputFrameCount() = 0L
}

/** What the hardware is receiving right now, for the UI (About → Audio Output). */
object OutputStatus {
    var direct by mutableStateOf(false)
        private set
    var sampleRate by mutableStateOf(0)
        private set
    var bits by mutableStateOf(0)
        private set

    /** [encoding] is the source format; the hardware always receives 32-bit. */
    fun set(direct: Boolean, rate: Int, encoding: Int) {
        this.direct = direct
        sampleRate = rate
        bits = 32
        Log.i("Drift", "Output: ${if (direct) "hi-res direct" else "mixer"} $rate Hz, 32-bit (source encoding $encoding)")
    }
}
