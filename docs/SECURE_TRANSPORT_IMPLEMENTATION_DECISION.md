# Secure transport implementation decision

Status: **P2pKit 0.8.0-rc16 is the leading PoC candidate; production protocol not yet approved**

Last reviewed: 2026-12-23

## Why this gate exists

The current app has cryptographic primitives and a secure-frame codec, but the live TCP path does not authenticate peers or encrypt frames. A codec is not a handshake. Do not connect the existing codec to TCP by inventing a handshake or trusting an unauthenticated public key.

## Requirements

1. Run offline over an already reachable local TCP/Wi-Fi Direct link; no cloud identity server, internet rendezvous, or remote relay.
2. Support Android API 26+ and Java 17, or provide a clearly scoped compatibility plan.
3. Authenticate both peers and bind stable device identity to a fresh ephemeral key exchange.
4. Provide forward secrecy, directional traffic keys, authenticated encryption, replay protection, and explicit protocol-version handling.
5. Expose a transport-independent API so discovery and message/relay layers remain separate.
6. Have a maintained implementation, clear license, reproducible artifacts, documented wire protocol, and meaningful interoperability/security tests.
7. Support first-contact fingerprint confirmation and key-change warnings; discovery alone must never establish trust.

## Candidates reviewed

### Google Tink

Tink is a maintained cryptographic library with Android support and safe high-level primitives. It is not, by itself, a peer-to-peer authenticated handshake protocol or a complete secure channel. Adopting it alone would still leave FREElink responsible for protocol design, identity authentication, key exchange, framing, and replay semantics. It is not selected as the transport protocol.

Reference: https://developers.google.com/tink/setup/java

### libp2p Noise secure-channel specification

The libp2p Noise specification defines a concrete Noise_XX_25519_ChaChaPoly_SHA256 handshake and explains how a static Noise key is authenticated using a separate identity key. It is a useful protocol reference, but adopting it requires a compatible maintained Android implementation and compatible wire/connection-upgrade stack. Dropping only a Noise handshake into the existing raw TCP protocol would not make the implementation libp2p-compatible.

Reference: https://github.com/libp2p/specs/tree/master/noise

### P2pKit Kotlin Multiplatform 0.8.0-rc16

P2pKit now publishes an immutable Maven Central release candidate under `io.github.p2pkit`. It advertises Android API 24+, JVM 17, persistent X25519 identities, Noise_XX_25519_ChaChaPoly_SHA256 authenticated sessions, pairing QR/fingerprint pinning, bounded framing, and a Kotlin API. It is the leading candidate for an isolated proof of concept.

Important limits: rc16 remains a release candidate and is not an independent professional cryptographic audit or complete physical-device qualification. Its LAN transport uses JmDNS/Bonjour plus TCP over an already reachable local network; compatibility with FREElink's existing Wi-Fi Direct socket/group lifecycle is not established. P2pKit also does not supply application-level relay authorization or end-recipient delivery semantics.

There is a toolchain mismatch: FREElink currently uses Kotlin Android plugin 2.0.21 and AGP 8.7.3, while P2pKit rc16 source uses Kotlin 2.4.20 and AGP 9.3.1. Do not upgrade the production app just to test the candidate.

Detailed findings and the PoC acceptance criteria are in [P2pKit 0.8.0-rc16 evaluation](P2PKIT_RC16_EVALUATION.md).

Reference: https://github.com/p2pKit/P2pKit

## Decision

Do not implement a custom cryptographic handshake and do not add a release-candidate dependency to the production app solely because its feature list matches the project.

Build a separate consumer/compatibility proof against the immutable P2pKit rc16 artifacts first. It must resolve and build without changing FREElink's production toolchain, verify authenticated QR/fingerprint pinning and fail-closed unknown-peer behavior, test two peers on a normal local Wi-Fi network, and separately determine whether Wi-Fi Direct is a supported underlying network path. Verify identity persistence and reconnect. Physical Android device tests remain mandatory.

If the proof of concept fails any mandatory requirement, evaluate a maintained Noise implementation with its supported transport framing, or a standard mutually authenticated TLS design with carefully pinned device identities. Do not write a bespoke handshake.

## Integration sequence after protocol selection

1. Define peer identity and trust UX; unknown peers remain untrusted until explicit confirmation.
2. Establish and verify the authenticated handshake before accepting application frames.
3. Wrap every message, acknowledgement, relay receipt, and call-control frame in the secure channel.
4. Bind authenticated peer identity to PeerSessionRegistry; reject stale-session callbacks.
5. Replace the single-peer TCP assumption with bounded concurrent peer sessions.
6. Connect durable relay attempts to authenticated peer sessions and distinguish hop acceptance from final-recipient delivery.
7. Add negative tests for impersonation, unknown keys, changed fingerprints, replay, tampering, downgrade, malformed frames, reconnect, and key rotation.
8. Only then begin voice media transport over the same authenticated secure-session abstraction.

## Release rule

Until the live handshake, authenticated transport, and physical-device tests pass, keep the in-app warning that messages are not end-to-end encrypted. Do not claim secure messaging, working mesh relay, or production readiness based on unit tests or a successful build alone.
