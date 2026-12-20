# FREElink security status

Last reviewed: 2026-12-20

## Current security boundary

FREElink is an experimental Android prototype. It is **not safe for confidential communication**.

Implemented foundations:
- Local message payloads are encrypted at rest with an Android Keystore-backed AES-GCM key.
- Device identity code can create P-256 signing and ECDH key pairs.
- HKDF-SHA256 and an AES-GCM session-cipher helper have unit tests.
- Message frames are length-bounded and message envelopes validate protocol version, timestamps, hop count, identifiers, and text size.

Not implemented in the live network path:
- An authenticated peer handshake that binds a peer ID to a verified public key and invokes the peer trust store.
- Public-key exchange, trust-on-first-use confirmation, key-change warnings, or out-of-band fingerprint verification.
- Derivation, rotation, and destruction of session keys as part of each live TCP connection.
- Encryption and authentication of message and acknowledgement frames.
- Replay protection and authenticated sequence numbers for a live session.
- A reviewed relay threat model and authenticated relay authorization.

Consequently, current direct TCP message payloads and acknowledgements are not end-to-end encrypted or authenticated. Local database encryption does not protect data while it is in transit.

## Threats that must be addressed before a secure release

1. **Impersonation:** a nearby device must not be able to claim another device ID. Bind the claimed identity to a signature over a fresh handshake transcript.
2. **Man-in-the-middle:** authenticate the ephemeral ECDH exchange using the identity key and show a stable fingerprint for user verification.
3. **Replay:** include fresh nonces and session identifiers; reject duplicate or out-of-window message and acknowledgement identifiers.
4. **Tampering:** authenticate all security-relevant envelope fields as AEAD associated data or inside the encrypted, authenticated payload.
5. **Relay abuse:** enforce expiry, hop limits, quotas, deduplication, and authenticated ingress identity. Never treat a relay receipt as final-recipient delivery.
6. **Key lifecycle:** clear temporary key material where practical, rotate session keys, and handle identity-key loss or replacement explicitly.
7. **Local compromise:** explain that Android Keystore and at-rest encryption do not protect a device that is already unlocked or compromised.

## Release gates

- [ ] Live handshake is implemented and reviewed against a written protocol.
- [ ] Both peers authenticate the handshake transcript before accepting application frames.
- [ ] Live messages and acknowledgements use authenticated encryption.
- [ ] Tests cover invalid signatures, unknown identities, changed fingerprints, replay, tampering, nonce reuse prevention, and key rotation.
- [ ] A protocol review is completed before describing the app as secure.
- [ ] Physical-device tests confirm the secure handshake and encrypted transport work without internet access.

Until every gate above is met, keep the in-app warning and do not send sensitive information.
