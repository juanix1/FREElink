package com.freelink.app.data

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/**
 * Decodes a network frame as strict UTF-8.
 *
 * The default String(byteArray, UTF_8) constructor replaces malformed byte
 * sequences. Network protocol frames must instead reject malformed input.
 */
internal object FrameUtf8Decoder {
    fun decode(bytes: ByteArray): String = StandardCharsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes))
        .toString()
}
