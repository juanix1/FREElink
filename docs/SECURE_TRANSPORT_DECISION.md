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

## Current outcome

No library is added and no claim of secure transport is made by this decision record. The current direct TCP message and acknowledgement frames remain unauthenticated and unencrypted in transit. The existing ECDH, HKDF, and AES-GCM classes remain primitives only.
