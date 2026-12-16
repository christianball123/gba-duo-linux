package android.media

import org.lwjgl.sdl.SDLAudio.*
import org.lwjgl.sdl.SDLInit.SDL_INIT_AUDIO
import org.lwjgl.sdl.SDLInit.SDL_InitSubSystem
import org.lwjgl.sdl.SDL_AudioSpec
import org.lwjgl.system.MemoryStack
import org.lwjgl.system.MemoryUtil
import java.nio.ByteBuffer

/**
 * GBADuo for Linux: Android's AudioTrack (16-bit stereo, streaming) on an SDL3 audio stream, so upstream's AudioOut with
 * its rate control runs unchanged. The play head is what SDL has taken from the stream.
 */
class AudioTrack private constructor(private val rate: Int, private val capacityFrames: Int) {
    private val stream: Long
    private var buffer: ByteBuffer = MemoryUtil.memAlloc(16384)
    private var writtenFrames = 0L
    private var underruns = 0
    private var playing = false

    init {
        ensureAudio()
        stream = MemoryStack.stackPush().use { s ->
            val spec = SDL_AudioSpec.malloc(s).format(SDL_AUDIO_S16).channels(2).freq(rate)
            SDL_OpenAudioDeviceStream(SDL_AUDIO_DEVICE_DEFAULT_PLAYBACK, spec, null, 0L)
        }
        if (stream == 0L) System.err.println("W/AudioTrack: no audio device (${org.lwjgl.sdl.SDLError.SDL_GetError()})")
    }

    val bufferCapacityInFrames: Int get() = capacityFrames
    fun setBufferSizeInFrames(frames: Int): Int = capacityFrames

    private fun queuedFrames(): Int = if (stream == 0L) 0 else SDL_GetAudioStreamQueued(stream) / 4

    val playbackHeadPosition: Int get() = (writtenFrames - queuedFrames()).toInt()
    val underrunCount: Int get() { checkUnderrun(); return underruns }

    private fun checkUnderrun() {
        if (playing && writtenFrames > 0 && queuedFrames() == 0) underruns++
    }

    fun play() { playing = true; if (stream != 0L) SDL_ResumeAudioStreamDevice(stream) }
    fun pause() { playing = false; if (stream != 0L) SDL_PauseAudioStreamDevice(stream) }
    fun flush() {
        if (stream == 0L) return
        val q = queuedFrames()
        SDL_ClearAudioStream(stream)
        writtenFrames -= q
    }
    fun stop() { pause(); flush() }
    fun release() {
        if (stream != 0L) SDL_DestroyAudioStream(stream)
        MemoryUtil.memFree(buffer)
    }

    fun write(data: ShortArray, offset: Int, size: Int): Int = write(data, offset, size, WRITE_BLOCKING)

    fun write(data: ShortArray, offset: Int, size: Int, mode: Int): Int {
        if (stream == 0L) { writtenFrames += size / 2; return size }
        checkUnderrun()
        var shorts = size and 1.inv()
        if (mode == WRITE_NON_BLOCKING) {
            shorts = minOf(shorts, (capacityFrames - queuedFrames()).coerceAtLeast(0) * 2)
        } else {
            val deadline = System.nanoTime() + 200_000_000L
            while (playing && queuedFrames() + shorts / 2 > capacityFrames && System.nanoTime() < deadline) Thread.sleep(1)
        }
        if (shorts <= 0) return 0
        if (buffer.capacity() < shorts * 2) { MemoryUtil.memFree(buffer); buffer = MemoryUtil.memAlloc(shorts * 2) }
        buffer.clear()
        buffer.asShortBuffer().put(data, offset, shorts)
        buffer.limit(shorts * 2)
        SDL_PutAudioStreamData(stream, buffer)
        writtenFrames += shorts / 2
        return shorts
    }

    class Builder {
        private var rate = 48000
        private var bytes = 48000
        fun setAudioAttributes(a: AudioAttributes) = this
        fun setAudioFormat(f: AudioFormat) = apply { rate = f.sampleRate }
        fun setBufferSizeInBytes(n: Int) = apply { bytes = n }
        fun setPerformanceMode(m: Int) = this
        fun setTransferMode(m: Int) = this
        fun build(): AudioTrack = AudioTrack(rate, (bytes / 4).coerceAtLeast(256))
    }

    companion object {
        const val PERFORMANCE_MODE_LOW_LATENCY = 1
        const val MODE_STREAM = 1
        const val WRITE_BLOCKING = 0
        const val WRITE_NON_BLOCKING = 1

        @Volatile private var audioReady = false
        @Synchronized private fun ensureAudio() {
            if (!audioReady) audioReady = SDL_InitSubSystem(SDL_INIT_AUDIO)
        }

        @JvmStatic fun getNativeOutputSampleRate(streamType: Int): Int {
            ensureAudio()
            return MemoryStack.stackPush().use { s ->
                val spec = SDL_AudioSpec.malloc(s)
                if (SDL_GetAudioDeviceFormat(SDL_AUDIO_DEVICE_DEFAULT_PLAYBACK, spec, s.mallocInt(1)) && spec.freq() > 0) spec.freq() else 48000
            }
        }

        @JvmStatic fun getMinBufferSize(rate: Int, channelMask: Int, encoding: Int): Int = rate / 50 * 4
    }
}

object AudioManager { const val STREAM_MUSIC = 3 }

class AudioAttributes private constructor() {
    class Builder {
        fun setUsage(u: Int) = this
        fun setContentType(c: Int) = this
        fun build() = AudioAttributes()
    }
    companion object {
        const val USAGE_GAME = 14
        const val CONTENT_TYPE_SONIFICATION = 4
        const val CONTENT_TYPE_MUSIC = 2
    }
}

class AudioFormat private constructor(val sampleRate: Int) {
    class Builder {
        private var rate = 48000
        fun setSampleRate(r: Int) = apply { rate = r }
        fun setChannelMask(m: Int) = this
        fun setEncoding(e: Int) = this
        fun build() = AudioFormat(rate)
    }
    companion object {
        const val CHANNEL_OUT_STEREO = 12
        const val ENCODING_PCM_16BIT = 2
    }
}
