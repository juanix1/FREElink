package com.freelink.app.voice

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import java.io.Closeable
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Low-latency PCM capture/playback primitive for a future authenticated call transport.
 *
 * The owner must obtain RECORD_AUDIO at runtime before start(). Captured frames must only
 * be sent over an authenticated, encrypted call channel; this class intentionally has no
 * networking code and must not be used to stream microphone data over the current plaintext
 * TCP message transport.
 */
class VoiceAudioEngine(
    private val listener: Listener
) : VoiceAudioSession {
    interface Listener {
        fun onCapturedFrame(pcm16Mono16Khz: ByteArray)
        fun onAudioError(message: String)
    }

    private val closed = AtomicBoolean(false)
    private val running = AtomicBoolean(false)
    private val generation = AtomicLong(0)
    private val playbackQueue = ArrayBlockingQueue<ByteArray>(MAX_QUEUED_PLAYBACK_FRAMES)
    private val captureExecutor = Executors.newSingleThreadExecutor()
    private val playbackExecutor = Executors.newSingleThreadExecutor()
    @Volatile private var recorder: AudioRecord? = null
    @Volatile private var player: AudioTrack? = null

    @Synchronized
    override fun start() {
        check(!closed.get()) { "Audio engine is closed" }
        if (!running.compareAndSet(false, true)) return
        val sessionGeneration = generation.incrementAndGet()
        try {
            val minInput = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            val minOutput = AudioTrack.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            check(minInput > 0 && minOutput > 0) { "16 kHz mono audio is not supported on this device" }

            val input = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minInput, FRAME_BYTES * 4)
            )
            check(input.state == AudioRecord.STATE_INITIALIZED) {
                input.release()
                "Microphone could not be initialized"
            }
            // Publish immediately so every later initialization failure releases the microphone.
            recorder = input

            val output = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(minOutput, FRAME_BYTES * 4))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            check(output.state == AudioTrack.STATE_INITIALIZED) {
                input.release()
                output.release()
                "Speaker output could not be initialized"
            }

            recorder = input
            player = output
            output.play()
            input.startRecording()
            playbackExecutor.execute { playbackLoop(output, sessionGeneration) }
            captureExecutor.execute { captureLoop(input, sessionGeneration) }
        } catch (error: Exception) {
            running.set(false)
            generation.incrementAndGet()
            releaseAudio()
            listener.onAudioError(error.message ?: "Could not start voice audio")
            throw error
        }
    }

    /** Enqueues exactly one 20 ms PCM frame; excess queued frames are dropped to bound latency. */
    override fun playFrame(pcm16Mono16Khz: ByteArray): Boolean {
        if (!running.get() || closed.get() || pcm16Mono16Khz.size != FRAME_BYTES) return false
        val copy = pcm16Mono16Khz.copyOf()
        if (playbackQueue.offer(copy)) return true
        playbackQueue.poll()
        return playbackQueue.offer(copy)
    }

    private fun captureLoop(input: AudioRecord, sessionGeneration: Long) {
        val frame = ByteArray(FRAME_BYTES)
        try {
            while (isCurrent(sessionGeneration)) {
                var offset = 0
                while (offset < frame.size && isCurrent(sessionGeneration)) {
                    val count = input.read(frame, offset, frame.size - offset, AudioRecord.READ_BLOCKING)
                    if (count < 0) throw IllegalStateException("Microphone read failed ($count)")
                    if (count > 0) offset += count
                }
                if (offset == frame.size && isCurrent(sessionGeneration)) {
                    listener.onCapturedFrame(frame.copyOf())
                }
            }
        } catch (error: Exception) {
            if (isCurrent(sessionGeneration)) {
                listener.onAudioError(error.message ?: "Microphone capture stopped")
                stop()
            }
        }
    }

    private fun playbackLoop(output: AudioTrack, sessionGeneration: Long) {
        try {
            while (isCurrent(sessionGeneration)) {
                val frame = playbackQueue.poll(100, TimeUnit.MILLISECONDS) ?: continue
                var offset = 0
                while (offset < frame.size && isCurrent(sessionGeneration)) {
                    val written = output.write(frame, offset, frame.size - offset, AudioTrack.WRITE_BLOCKING)
                    if (written < 0) throw IllegalStateException("Speaker write failed ($written)")
                    if (written > 0) offset += written
                }
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (error: Exception) {
            if (isCurrent(sessionGeneration)) {
                listener.onAudioError(error.message ?: "Speaker playback stopped")
                stop()
            }
        }
    }

    private fun isCurrent(sessionGeneration: Long): Boolean =
        running.get() && !closed.get() && generation.get() == sessionGeneration

    @Synchronized
    override fun stop() {
        if (!running.compareAndSet(true, false)) return
        generation.incrementAndGet()
        playbackQueue.clear()
        try { recorder?.stop() } catch (_: Exception) {}
        try { player?.pause() } catch (_: Exception) {}
        releaseAudio()
    }

    @Synchronized
    private fun releaseAudio() {
        try { recorder?.release() } catch (_: Exception) {}
        try { player?.flush() } catch (_: Exception) {}
        try { player?.release() } catch (_: Exception) {}
        recorder = null
        player = null
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        stop()
        captureExecutor.shutdownNow()
        playbackExecutor.shutdownNow()
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        const val FRAME_DURATION_MILLIS = 20
        const val FRAME_BYTES = SAMPLE_RATE * 2 * FRAME_DURATION_MILLIS / 1_000
        private const val MAX_QUEUED_PLAYBACK_FRAMES = 10
    }
}
