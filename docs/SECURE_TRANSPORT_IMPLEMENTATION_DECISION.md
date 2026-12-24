# Secure transport implementation decision

Status: **P2pKit PoC and encrypted direct-message bridge build/tests pass; multi-hop and physical compatibility pending; production protocol not approved**

Last reviewed: 2026-12-24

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

P2pKit publishes an immutable Maven Central release candidate under `io.github.p2pkit`. It advertises Android API 24+, JVM 17, persistent X25519 identities, Noise_XX_25519_ChaChaPoly_SHA256 authenticated sessions, pairing QR/fingerprint pinning, bounded framing, and a Kotlin API.

The isolated consumer build compiles without changing FREElink's production toolchain. The current PoC uses the Android provisioning sidecar's manual-IP API with the bundled LAN TCP transport, while Android `WifiP2pManager` handles offline group formation and peer discovery. This bypasses mDNS for the connection attempt but does **not** prove that the TCP listener is reachable over Wi-Fi Direct on target OEM devices.

Important limits: rc16 remains a release candidate and is not an independent professional cryptographic audit or complete physical-device qualification. P2pKit does not supply application-level relay authorization or end-recipient delivery semantics.

There is a toolchain mismatch: FREElink currently uses Kotlin Android plugin 2.0.21 and AGP 8.7.3, while P2pKit rc16 source uses Kotlin 2.4.20 and AGP 9.3.1. Do not upgrade the production app just to test the candidate.

Detailed findings, the PoC build result, and physical acceptance criteria are in [P2pKit 0.8.0-rc16 evaluation](P2PKIT_RC16_EVALUATION.md).

Reference: https://github.com/p2pKit/P2pKit

## Decision

Do not implement a custom cryptographic handshake and do not add a release-candidate dependency to the production app solely because its feature list matches the project.

The isolated consumer and manual-IP Wi-Fi Direct PoC compile, and the PoC unit tests plus the production Android build/unit tests pass. PR #14 now reuses FREElink's production SQLite `MessageStore`, `LocalVault`, `MessageEnvelope`, and `PeerSessionRegistry` for direct messages. The receiver persists a message before sending an authenticated final-recipient receipt, and the sender only marks it delivered when the receipt comes from the message's intended peer. The production app also ignores delivery acknowledgements from its legacy unauthenticated TCP path. However, the P2pKit bridge is still direct-message only; it is not connected to `StoreAndForwardRouter` or `RelayDispatchCoordinator`, and it has no active-session receipt timeout/retry. This is not a physical-device result. Before production integration, two Android phones must form a Wi-Fi Direct group, exchange and mutually pin QR fingerprints, verify the group-owner IP/port from the manual provisioning API, establish an authenticated session, exchange messages, and verify key persistence/reconnect. A third phone is still required for A→B→C relay verification.

If the bundled LAN transport cannot use the Wi-Fi Direct route, evaluate a maintained custom P2pKit `DataTransport` adapter over the existing Wi-Fi Direct TCP socket. Do not write a bespoke handshake, enable an accept-any policy, or fall back to plaintext.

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
