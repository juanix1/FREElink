package com.freelink.app.voice

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Call-control signal carried only inside an authenticated peer session. */
data class VoiceCallControlFrame(
    val type: Type,
    val callId: String
) {
    enum class Type(val wireValue: Int) {
        INVITE(1),
        ACCEPT(2),
        REJECT(3),
        CANCEL(4),
        HANG_UP(5),
        BUSY(6);

        companion object {
            fun fromWireValue(value: Int): Type =
                values().firstOrNull { it.wireValue == value }
                    ?: throw IllegalArgumentException("Unknown call-control type")
        }
    }

    init {
        require(callId.isNotBlank() && callId.length <= MAX_CALL_ID_CHARS &&
            callId.none { it.isISOControl() }) { "Invalid call ID" }
    }

    fun encode(): ByteArray {
        val id = callId.toByteArray(Charsets.UTF_8)
        require(id.size in 1..MAX_CALL_ID_BYTES) { "Call ID is too long when encoded" }
        return ByteBuffer.allocate(HEADER_BYTES + id.size)
            .order(ByteOrder.BIG_ENDIAN)
            .putInt(MAGIC)
            .put(VERSION)
            .put(type.wireValue.toByte())
            .put(id.size.toByte())
            .put(id)
            .array()
    }

    companion object {
        private const val MAGIC = 0x46524C43 // "FRLC"
        private const val VERSION: Byte = 1
        private const val HEADER_BYTES = 4 + 1 + 1 + 1
        private const val MAX_CALL_ID_CHARS = 64
        private const val MAX_CALL_ID_BYTES = 64

        fun decode(bytes: ByteArray): VoiceCallControlFrame {
            require(bytes.size in (HEADER_BYTES + 1)..(HEADER_BYTES + MAX_CALL_ID_BYTES)) {
                "Invalid call-control frame size"
            }
            val input = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
            require(input.int == MAGIC) { "Invalid call-control frame magic" }
            require(input.get() == VERSION) { "Unsupported call-control frame version" }
            val type = Type.fromWireValue(input.get().toInt() and 0xff)
            val idLength = input.get().toInt() and 0xff
            require(idLength in 1..MAX_CALL_ID_BYTES && input.remaining() == idLength) {
                "Invalid call ID length"
            }
            val idBytes = ByteArray(idLength)
            input.get(idBytes)
            val id = idBytes.toString(Charsets.UTF_8)
            require(id.toByteArray(Charsets.UTF_8).contentEquals(idBytes)) {
                "Invalid call ID encoding"
            }
            return VoiceCallControlFrame(type, id)
        }
    }
}
