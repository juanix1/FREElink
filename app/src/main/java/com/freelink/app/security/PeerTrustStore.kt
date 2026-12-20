package com.freelink.app.security

import android.content.Context
import android.util.Base64
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.spec.X509EncodedKeySpec

/**
 * Persistent trust-on-first-use records for remote signing keys.
 *
 * This store does not perform a network handshake. Callers must only inspect/trust
 * keys received from a completed protocol handshake, and must display the fingerprint
 * to the user before calling trustFirstUse() or confirmKeyChange().
 */
class PeerTrustStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE
    )

    @Synchronized
    fun inspect(peerId: String, signingPublicKeyBase64: String): TrustResult {
        requireValidPeerId(peerId)
        val presented = decodeAndFingerprint(signingPublicKeyBase64)
        val stored = preferences.getString(storageKey(peerId), null)
            ?: return TrustResult.Unknown(presented.fingerprint)

        val trusted = decodeAndFingerprint(stored)
        return if (MessageDigest.isEqual(trusted.encodedKey, presented.encodedKey)) {
            TrustResult.Trusted(presented.fingerprint)
        } else {
            TrustResult.KeyChanged(trusted.fingerprint, presented.fingerprint)
        }
    }

    /**
     * Records a first-contact key only after the UI has shown and the user has
     * explicitly confirmed the exact fingerprint being stored.
     */
    @Synchronized
    fun trustFirstUse(
        peerId: String,
        signingPublicKeyBase64: String,
        confirmedFingerprint: String
    ) {
        requireValidPeerId(peerId)
        check(preferences.getString(storageKey(peerId), null) == null) {
            "Peer already has a trust record; key changes require explicit confirmation"
        }
        val presented = decodeAndFingerprint(signingPublicKeyBase64)
        require(presented.fingerprint == confirmedFingerprint) {
            "Confirmed fingerprint does not match the presented key"
        }
        check(preferences.edit().putString(storageKey(peerId), presented.canonicalBase64).commit()) {
            "Could not persist peer trust record"
        }
    }

    /**
     * Replaces a pinned key only when both the currently trusted fingerprint and
     * the newly displayed fingerprint match the user's explicit confirmation.
     */
    @Synchronized
    fun confirmKeyChange(
        peerId: String,
        signingPublicKeyBase64: String,
        expectedTrustedFingerprint: String,
        confirmedNewFingerprint: String
    ) {
        requireValidPeerId(peerId)
        val storageKey = storageKey(peerId)
        val stored = preferences.getString(storageKey, null)
            ?: throw IllegalStateException("Peer has no existing trust record")
        val trusted = decodeAndFingerprint(stored)
        require(trusted.fingerprint == expectedTrustedFingerprint) {
            "Trusted key changed while confirmation was pending"
        }
        val presented = decodeAndFingerprint(signingPublicKeyBase64)
        require(presented.fingerprint == confirmedNewFingerprint) {
            "Confirmed fingerprint does not match the presented key"
        }
        require(!MessageDigest.isEqual(trusted.encodedKey, presented.encodedKey)) {
            "Presented key is unchanged"
        }
        check(preferences.edit().putString(storageKey, presented.canonicalBase64).commit()) {
            "Could not update peer trust record"
        }
    }

    @Synchronized
    fun forgetPeer(peerId: String): Boolean {
        requireValidPeerId(peerId)
        return preferences.edit().remove(storageKey(peerId)).commit()
    }

    private fun decodeAndFingerprint(publicKeyBase64: String): DecodedKey {
        require(publicKeyBase64.isNotBlank() && publicKeyBase64.length <= MAX_PUBLIC_KEY_CHARS) {
            "Invalid peer public key"
        }
        val encoded = try {
            Base64.decode(publicKeyBase64, Base64.NO_WRAP)
        } catch (_: IllegalArgumentException) {
            throw IllegalArgumentException("Peer public key is not valid Base64")
        }
        require(encoded.isNotEmpty() && encoded.size <= MAX_PUBLIC_KEY_BYTES) {
            "Invalid peer public key size"
        }
        // Parse as an EC public key before accepting it into the trust database.
        KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(encoded))
        val fingerprint = MessageDigest.getInstance("SHA-256")
            .digest(encoded)
            .joinToString(":") { "%02X".format(it) }
        return DecodedKey(
            encodedKey = encoded,
            canonicalBase64 = Base64.encodeToString(encoded, Base64.NO_WRAP),
            fingerprint = fingerprint
        )
    }

    private fun storageKey(peerId: String): String =
        "peer_" + Base64.encodeToString(peerId.toByteArray(Charsets.UTF_8), Base64.URL_SAFE or Base64.NO_WRAP)

    private fun requireValidPeerId(peerId: String) {
        require(peerId.isNotBlank() && peerId.length <= 128 && !peerId.any { it.isISOControl() }) {
            "Invalid peer ID"
        }
    }

    private data class DecodedKey(
        val encodedKey: ByteArray,
        val canonicalBase64: String,
        val fingerprint: String
    )

    sealed class TrustResult {
        data class Unknown(val presentedFingerprint: String) : TrustResult()
        data class Trusted(val fingerprint: String) : TrustResult()
        data class KeyChanged(
            val trustedFingerprint: String,
            val presentedFingerprint: String
        ) : TrustResult()
    }

    companion object {
        private const val PREFERENCES_NAME = "freelink_peer_trust_v1"
        private const val MAX_PUBLIC_KEY_CHARS = 2_048
        private const val MAX_PUBLIC_KEY_BYTES = 1_024
    }
}
