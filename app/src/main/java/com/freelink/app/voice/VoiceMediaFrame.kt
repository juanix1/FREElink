package com.freelink.app.voice

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Versioned 20 ms PCM media-frame wire format.
 *
 * This codec does not encrypt or authenticate frames. Do not send its output over the
 * current TCP transport. It is intended to be carried only inside a future authenticated,
 * encrypted call-media channel.
 */
data class VoiceMediaFrame(
    val callId: String,
    val sequence: Long,
    val pcm16Mono16Khz: ByteArray
) {
    init {
        require(callId.isNotBlank() && callId.length <= MAX_CALL_ID_LENGTH &&
            callId.none { it.isISOControl() }) { "Invalid call ID" }
        require(sequence >= 0) { "Sequence must be non-negative" }
        require(pcm16Mono16Khz.size == PCM_FRAME_BYTES) { "Invalid PCM frame size" }
    }

    fun encode(): ByteArray {
        val callBytes = callId.toByteArray(Charsets.UTF_8)
        require(callBytes.size in 1..MAX_CALL_ID_BYTES) { "Call ID is too long when encoded" }
        return ByteBuffer.allocate(HEADER_BYTES + callBytes.size + pcm16Mono16Khz.size)
            .order(ByteOrder.BIG_ENDIAN)
            .putInt(MAGIC)
            .put(VERSION)
            .put(callBytes.size.toByte())
            .put(callBytes)
            .putLong(sequence)
            .putShort(pcm16Mono16Khz.size.toShort())
            .put(pcm16Mono16Khz)
            .array()
    }

    companion object {
        private const val MAGIC = 0x46524C4B // "FRLK"
        private const val VERSION: Byte = 1
        private const val HEADER_BYTES = 4 + 1 + 1 + 8 + 2
        private const val MAX_CALL_ID_LENGTH = 64
        private const val MAX_CALL_ID_BYTES = 64
        const val PCM_FRAME_BYTES = 640

        fun decode(encoded: ByteArray): VoiceMediaFrame {
            require(encoded.size >= HEADER_BYTES + 1 + PCM_FRAME_BYTES) { "Media frame is truncated" }
            val buffer = ByteBuffer.wrap(encoded).order(ByteOrder.BIG_ENDIAN)
            require(buffer.int == MAGIC) { "Invalid media frame magic" }
            require(buffer.get() == VERSION) { "Unsupported media frame version" }
            val callIdLength = buffer.get().toInt() and 0xff
            require(callIdLength in 1..MAX_CALL_ID_BYTES) { "Invalid call ID length" }
            require(buffer.remaining() >= callIdLength + 8 + 2 + PCM_FRAME_BYTES) {
                "Media frame is truncated"
            }
            val callBytes = ByteArray(callIdLength)
            buffer.get(callBytes)
            val callId = callBytes.toString(Charsets.UTF_8)
            require(callId.toByteArray(Charsets.UTF_8).contentEquals(callBytes)) {
                "Invalid call ID encoding"
            }
            val sequence = buffer.long
            val payloadLength = buffer.short.toInt() and 0xffff
            require(payloadLength == PCM_FRAME_BYTES) { "Invalid PCM frame length" }
            require(buffer.remaining() == payloadLength) { "Unexpected media frame length" }
            val payload = ByteArray(payloadLength)
            buffer.get(payload)
            return VoiceMediaFrame(callId, sequence, payload)
        }
    }
}

/** Enforces ordered, non-replayed media frames for the current TCP call stream. */
class VoiceMediaSequenceGuard {
    private var lastAccepted = -1L

    @Synchronized
    fun accept(sequence: Long): Boolean {
        if (sequence < 0 || sequence <= lastAccepted) return false
        lastAccepted = sequence
        return true
    }

    @Synchronized
    fun reset() {
        lastAccepted = -1L
    }
}
