# Secure transport decision record

Date: 2026-12-20  
Status: **Decision pending implementation; no cryptographic dependency approved**

## Context

The current TCP path sends JSON message and acknowledgement frames without peer authentication or transport encryption. The app has Android Keystore identity primitives and an AES-GCM helper, but neither is integrated into the live socket path. A hand-written ECDH/signature handshake would create a new security protocol that this project is not equipped to audit.

The project supports Android API 26+, so any candidate must work across the declared minimum SDK or the product must explicitly raise that minimum. A candidate that only works on newer Android releases is not an acceptable silent dependency.

## Candidate review

| Candidate | Relevant facts | Decision |
|---|---|---|
| [Noise for Kotlin](https://github.com/sander/noise-kotlin) | Kotlin Noise implementation; its own README says it has not been independently audited and requires the application to provide cryptographic primitives. | Do not adopt as the sole security solution. |
| [Noise-Java](https://github.com/rweather/noise-java) | Plain Java Noise implementation described by its maintainers as a reference implementation; Android provider compatibility and maintained artifact distribution need verification. | Do not add from an unpinned or ad-hoc JitPack coordinate. |
| [java-noise](https://github.com/jchambers/java-noise) | Broad Noise revision 34 implementation with test vectors, but its README says it has not received an independent security audit and it is not published to an artifact repository. | Do not vendor or integrate without a dependency/provenance and Android compatibility review. |
| [Torann](https://github.com/stonygrey/torann) | Mobile-oriented Noise implementation; the published Kotlin package documents Android 13+ support. | Incompatible with the current minSdk 26 unless the product deliberately raises its minimum to API 33 and the package receives further review. |

This is a preliminary engineering screen, not a security audit. Project activity, release provenance, license compatibility, API compatibility, transitive dependencies, test vectors, and maintenance must be checked again at the time of adoption.

## Requirements before selecting a protocol implementation

1. Use a maintained, version-pinned implementation of the Noise Protocol Framework or another established authenticated key-exchange protocol. Do not invent a handshake or cipher suite.
2. Document one exact protocol name, cipher suite, handshake pattern, and supported Android API range.
3. Bind the remote stable device identity to the authenticated handshake. A public key received over an unauthenticated socket is not trusted merely because the socket is nearby.
4. Provide explicit first-contact fingerprint confirmation and a persistent trust record. Detect and clearly warn on identity-key changes; do not silently accept a replacement key.
5. Derive independent send and receive transport keys through the protocol implementation. Never reuse a single raw ECDH secret as an AES key.
6. Protect every application frame, including acknowledgements and control frames, with authenticated encryption and the protocol's required nonce/sequence handling.
7. Reject plaintext application frames after the handshake, reject malformed or oversized frames, and close the connection on authentication failure.
8. Test both roles against official protocol test vectors and add negative tests for invalid signatures, unknown/changed identities, replay, tampering, truncation, and reconnect/key rotation.
9. Review the implementation and threat model before describing the app as secure.

## Proposed integration sequence

- Keep the current experimental transport warning visible.
- Select and pin a library only after API 26 compatibility and provenance have been demonstrated in CI.
- Implement the handshake as a separate, testable session layer; do not mix handshake parsing with chat UI code.
- Change TCP application frames to carry only encrypted protocol transport payloads after handshake completion.
- Add persistent trust/fingerprint UI before allowing a peer to exchange user messages.
- Update the security documentation only after the live path and negative tests are integrated.

## Frame codec implementation status (2026-12-20)

A bounded authenticated frame codec now exists at `security/SecureTransportFrameCodec.kt`. It wraps application payload bytes with a versioned header, monotonic per-direction sequence number, and AES-GCM ciphertext. The sequence value is authenticated as associated data; the receiver requires the exact next sequence and rejects replay, out-of-order delivery, malformed lengths, and authentication failures. Closing the codec destroys its directional cipher keys.

Unit tests cover round-trip decoding, out-of-order delivery, replay, ciphertext tampering, malformed lengths, payload bounds, and key destruction.

**This does not complete the secure transport.** The codec assumes that a trusted authenticated handshake has already supplied independent send and receive keys. FREElink does not yet have that live handshake, identity-to-session binding, trust-confirmation UI, or TCP integration. The codec must not be instantiated with keys derived from an unauthenticated peer or used to send live application traffic until those pieces are implemented and reviewed. Existing TCP remains plaintext.

## Current outcome

No library is added and no claim of secure transport is made by this decision record. The current direct TCP message and acknowledgement frames remain unauthenticated and unencrypted in transit. The existing ECDH, HKDF, and AES-GCM classes remain primitives only.

## Additional candidate review (2026-12-20)

A further candidate was examined after the original decision:

| Candidate | Verified facts | Decision |
|---|---|---|
| [trancee/noise-protocol](https://github.com/trancee/noise-protocol), release v2.0.2 | Publishes a Noise revision 34 implementation, shared cross-platform test vectors, and an Android/JVM module. Its Android module README currently states **Java 21+**, while FREElink's CI and project toolchain are Java 17. The repository is new (created February 2026), has a single visible owner/maintainer, and reports no independent audit. | Do not integrate into the current build. The Java runtime/toolchain mismatch is a concrete blocker; the small project history and lack of independent audit require further review even if the toolchain is upgraded. |
| [ch.trancee:noise-android-aar:0.1.4](https://central.sonatype.com/artifact/ch.trancee/noise-android-aar) | Maven Central lists an Android AAR wrapper and its POM declares the Unlicense. A third-party package page reports Android API 23 support, but this does not establish that the newer v2.0.2 source and the older 0.1.4 artifact are equivalent or that the artifact is suitable for FREElink's exact build. | Do not assume this older artifact resolves the Java 21+ issue. Verify the exact published sources, bytecode target, transitive dependencies, and Android API behavior before use. |
| [stonygrey/torann](https://github.com/stonygrey/torann) | Current published Android package is described as requiring Android API 33+, above FREElink's current minSdk 26. | Not compatible without a deliberate minimum-OS change; not selected. |

The trancee project's README documents an XX mutual-authentication handshake and transport states, but the project documentation and test vectors are not a substitute for independent security review. The current decision remains **no cryptographic dependency approved**. Do not add a dependency or alter FREElink's minimum Android version solely to make one candidate fit.

### Follow-up checks required

- Obtain a reproducible build of the exact tagged artifact under the project's supported JDK and Android API matrix.
- Verify the published artifact's source correspondence and dependency graph; pin the immutable release and checksums.
- Review the implementation, nonce handling, key destruction, malformed-input behavior, and protocol conformance independently.
- Decide whether Noise XX static keys can be safely backed by a persistent identity store and how a first-contact fingerprint is confirmed and changed.
- Add two-role integration tests using the library's official vectors before wiring any application frame to it.
