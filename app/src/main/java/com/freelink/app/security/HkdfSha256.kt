package com.freelink.app.security

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * HKDF-SHA256 (RFC 5869). The caller must supply an authenticated ECDH secret
 * and a transcript-derived context; HKDF does not authenticate peers itself.
 */
object HkdfSha256 {
    private const val HASH_LENGTH = 32
    private const val HMAC_ALGORITHM = "HmacSHA256"

    fun derive(
        inputKeyMaterial: ByteArray,
        salt: ByteArray,
        info: ByteArray,
        outputLength: Int = HASH_LENGTH
    ): ByteArray {
        require(inputKeyMaterial.isNotEmpty()) { "Input key material must not be empty" }
        require(outputLength in 1..(255 * HASH_LENGTH)) { "Invalid HKDF output length" }

        val effectiveSalt = if (salt.isEmpty()) ByteArray(HASH_LENGTH) else salt
        val extractMac = Mac.getInstance(HMAC_ALGORITHM)
        extractMac.init(SecretKeySpec(effectiveSalt, HMAC_ALGORITHM))
        val pseudoRandomKey = extractMac.doFinal(inputKeyMaterial)

        var previousBlock = ByteArray(0)
        try {
            val expandMac = Mac.getInstance(HMAC_ALGORITHM)
            expandMac.init(SecretKeySpec(pseudoRandomKey, HMAC_ALGORITHM))
            val output = ByteArray(outputLength)
            var offset = 0
            var counter = 1

            while (offset < outputLength) {
                expandMac.reset()
                expandMac.update(previousBlock)
                expandMac.update(info)
                expandMac.update(counter.toByte())
                val nextBlock = expandMac.doFinal()

                // Clear the prior expansion block before replacing the reference.
                previousBlock.fill(0)
                previousBlock = nextBlock

                val bytesToCopy = minOf(previousBlock.size, outputLength - offset)
                previousBlock.copyInto(output, offset, 0, bytesToCopy)
                offset += bytesToCopy
                counter++
            }

            return output
        } finally {
            pseudoRandomKey.fill(0)
            previousBlock.fill(0)
        }
    }
}
