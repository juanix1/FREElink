package com.freelink.app.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.os.Build
import android.util.Base64
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.security.MessageDigest
import javax.crypto.KeyAgreement

/**
 * Device identity primitives backed by Android Keystore.
 *
 * Signatures prove possession of a device key only after the peer has independently
 * trusted/pinned the public-key fingerprint. Never trust a key merely because it
 * arrived over the same unauthenticated Wi-Fi Direct connection.
 */
class DeviceIdentity {
    fun signingPublicKey(): String = signingKeyPair().public.encoded.toBase64()

    fun agreementPublicKey(): String = agreementKeyPair().public.encoded.toBase64()

    fun fingerprint(): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(signingKeyPair().public.encoded)
        return digest.joinToString(":") { "%02X".format(it) }
    }

    fun sign(data: ByteArray): ByteArray {
        val signature = Signature.getInstance("SHA256withECDSA")
        signature.initSign(signingKeyPair().private)
        signature.update(data)
        return signature.sign()
    }

    fun verify(publicKeyBase64: String, data: ByteArray, signatureBytes: ByteArray): Boolean {
        val keyBytes = Base64.decode(publicKeyBase64, Base64.NO_WRAP)
        val publicKey = KeyFactory.getInstance("EC")
            .generatePublic(X509EncodedKeySpec(keyBytes))
        return Signature.getInstance("SHA256withECDSA").run {
            initVerify(publicKey)
            update(data)
            verify(signatureBytes)
        }
    }

    /**
     * Derives a raw ECDH secret. Production protocol must feed this through
     * HKDF-SHA256 with transcript-bound context and authenticated key exchange;
     * do not use the returned bytes directly as an AES key.
     */
    fun deriveAgreementSecret(peerPublicKeyBase64: String): ByteArray {
        val keyBytes = Base64.decode(peerPublicKeyBase64, Base64.NO_WRAP)
        val peerKey = KeyFactory.getInstance("EC")
            .generatePublic(X509EncodedKeySpec(keyBytes))
        return KeyAgreement.getInstance("ECDH").run {
            init(agreementKeyPair().private)
            doPhase(peerKey, true)
            generateSecret()
        }
    }

    fun deriveSessionKey(
        peerPublicKeyBase64: String,
        salt: ByteArray,
        transcriptContext: ByteArray
    ): ByteArray {
        val sharedSecret = deriveAgreementSecret(peerPublicKeyBase64)
        return try {
            HkdfSha256.derive(sharedSecret, salt, transcriptContext, 32)
        } finally {
            sharedSecret.fill(0)
        }
    }

    fun createSessionCipher(
        peerPublicKeyBase64: String,
        salt: ByteArray,
        transcriptContext: ByteArray
    ): SessionCipher {
        val sessionKey = deriveSessionKey(peerPublicKeyBase64, salt, transcriptContext)
        return try {
            SessionCipher(sessionKey)
        } finally {
            sessionKey.fill(0)
        }
    }

    private fun signingKeyPair(): KeyPair = getOrCreateKeyPair(
        SIGNING_ALIAS,
        KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
    )

    private fun agreementKeyPair(): KeyPair {
        check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            "Android 12 or newer is required for hardware-backed ECDH in this build"
        }
        return getOrCreateKeyPair(AGREEMENT_ALIAS, KeyProperties.PURPOSE_AGREE_KEY)
    }

    private fun getOrCreateKeyPair(alias: String, purposes: Int): KeyPair {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val privateKey = keyStore.getKey(alias, null) as? java.security.PrivateKey
        val certificate = keyStore.getCertificate(alias)
        if (privateKey != null && certificate != null) {
            return KeyPair(certificate.publicKey, privateKey)
        }

        val generator = KeyPairGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_EC,
            ANDROID_KEYSTORE
        )
        val spec = KeyGenParameterSpec.Builder(alias, purposes)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
        if (purposes and KeyProperties.PURPOSE_SIGN != 0) {
            spec.setDigests(KeyProperties.DIGEST_SHA256)
        }
        generator.initialize(spec.build())
        return generator.generateKeyPair()
    }

    private fun ByteArray.toBase64(): String = Base64.encodeToString(this, Base64.NO_WRAP)

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val SIGNING_ALIAS = "freelink.identity.sign.v1"
        private const val AGREEMENT_ALIAS = "freelink.identity.agreement.v1"
    }
}
