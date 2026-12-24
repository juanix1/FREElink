# P2pKit 0.8.0-rc16 evaluation for FREElink

Status: **promising candidate; isolated consumer and network-compatibility proof still required**

Reviewed: 2026-12-23
Repository: https://github.com/p2pKit/P2pKit
Immutable release tag: https://github.com/p2pKit/P2pKit/releases/tag/v0.8.0-rc16
Maven Central: https://central.sonatype.com/artifact/io.github.p2pkit/p2p-core/0.8.0-rc16

## Findings

The published `0.8.0-rc16` release advertises Android API 24+ and JVM 17 support. Its authenticated protocol v2 uses `Noise_XX_25519_ChaChaPoly_SHA256`, persistent X25519 identities, authenticated sessions, bounded framing, keepalive, and outgoing-session reconnect.

The public Kotlin API supports:
- a persistent local peer identity and fingerprint;
- a pairing QR bound to the app ID;
- connecting with an expected out-of-band fingerprint;
- a fail-closed `RejectUnknown` default and exact `PinnedOnly` allowlists;
- observing incoming and active sessions;
- text and binary messages.

**Pairing detail:** a per-connect expected fingerprint authorizes the selected outgoing connection. It does not automatically authorize the remote identity on the other device's incoming connection. For ordinary two-way messaging, both devices must exchange and explicitly pin each other's full fingerprint. Configure `SecurityMode.AuthenticatedV2(PeerAuthorizationPolicy.PinnedOnly(...))` with the locally approved fingerprints. Do not use `AcceptAnyAuthenticatedSameApp` as a shortcut; an AppId is public and is not an authorization secret.

On Android, the host must call `P2pKitAndroid.initialize(applicationContext)` before constructing the kit. The SDK owns the secure identity store and uses Android Keystore-wrapped persistent identity storage. It does not silently fall back to plaintext when secure identity setup fails.

The published group changed at rc16 to `io.github.p2pkit`. All P2pKit modules in one app must use the same version. The Android LAN transport artifact is `io.github.p2pkit:p2p-transport-lan-android:0.8.0-rc16`.

## Important limits for FREElink

1. **Release maturity:** rc16 is still a release candidate. The project documents substantial automated and publication evidence, but explicitly says it is not an independent professional cryptographic audit or a complete physical-device qualification.
2. **Transport fit:** its bundled LAN transport is JmDNS/Bonjour discovery plus TCP over an already reachable local network. It does not provide internet signaling, NAT traversal, or relays. Guest/enterprise networks may block multicast or peer TCP. Its LAN transport has not been shown to attach to FREElink's existing Wi-Fi Direct group lifecycle.
3. **Possible Wi-Fi Direct adapter:** P2pKit exposes a custom transport SPI (`TransportFactory`, `DataTransport`, optional `DiscoveryTransport`, and `RawConnection`). This makes a dedicated Wi-Fi Direct provider technically plausible: FREElink could retain `WifiP2pManager` for group formation/discovery and expose the resulting TCP socket as an ordered raw byte stream, allowing P2pKit to perform its Noise handshake above it. This is not a drop-in wrapper: the provider must implement resource-safe lifecycle, bounded accept/connect queues, correct peer hints, untrusted discovery handling, and idempotent socket ownership. It must not add a second reader or inspect/alter Noise bytes. No such adapter is implemented or device-tested yet.
3. **Application policy:** authenticated device identity is not the same as a user's identity or application-level authorization. FREElink must still define who can relay messages, what destinations are allowed, and how end-recipient delivery receipts work.
4. **Toolchain mismatch:** FREElink currently uses Kotlin Android plugin 2.0.21 and AGP 8.7.3. P2pKit rc16 is built with Kotlin 2.4.20 and AGP 9.3.1. It is not a safe drop-in dependency upgrade. Do not upgrade the production app toolchain merely to try the candidate.
5. **Java interop:** P2pKit supports Kotlin on Android, not a complete Java-source SDK. FREElink is Kotlin, so this is not a blocker, but the integration boundary must remain Kotlin.
6. **Physical validation:** two-device Android testing is still required for Wi-Fi Direct reachability, first pairing, key persistence, reconnect, permission behavior, and message exchange. Three devices are needed to verify a real A→B→C relay.

## Decision

P2pKit rc16 is now the leading candidate for an isolated proof of concept because it supplies the missing authenticated Noise-based session and identity pinning without requiring FREElink to invent a handshake.

It is **not approved for production integration yet**. First build a separate consumer/compatibility proof that:
- resolves the immutable rc16 Maven artifacts and builds without changing FREElink's production toolchain;
- runs the documented Android API 26+ setup;
- verifies mutual QR/fingerprint pinning and fail-closed rejection of unknown or changed identities;
- tests two peers on a normal local Wi-Fi network;
- first tests whether the bundled LAN transport can use the Wi-Fi Direct group route; if not, evaluates a custom `DataTransport` adapter over the existing Wi-Fi Direct TCP socket;
- verifies that any custom adapter exposes an ordered raw byte stream, preserves the Noise handshake exclusively for P2pKit, and satisfies transport start/stop/close and bounded-buffer contracts;
- checks identity persistence and reconnect;
- records all untested physical-device cases explicitly.

If the library cannot operate over the Wi-Fi Direct network path required by FREElink, do not replace the existing transport with JmDNS by assumption. Evaluate an adapter or a different maintained secure-channel implementation only after documenting the compatibility gap.

## Required integration safeguards

- Do not add a plaintext fallback or accept an unknown peer just because it appeared in discovery.
- Pair by exchanging the full QR/fingerprint through a trusted channel, and pin each approved peer before accepting inbound or outgoing sessions.
- Keep discovery metadata untrusted until the authenticated handshake completes.
- Bind the authenticated P2pKit peer identity to FREElink's session registry; never use a display name or BLE/Wi-Fi Direct address as identity.
- Keep relay permissions, message IDs, deduplication, hop acknowledgements, final-recipient receipts, expiry, and durable retry in FREElink's application layer.
- Treat a successful local `send()` as a local transport write only, not proof of remote processing or final delivery.
- Keep voice media disabled until control signaling and media frames use the authenticated session and have their own reliability/congestion tests.

## Sources reviewed

- P2pKit source README and API: https://github.com/p2pKit/P2pKit
- P2pKit rc16 release record: https://github.com/p2pKit/P2pKit/blob/v0.8.0-rc16/docs/releases/0.8.0-rc16.md
- P2pKit security model: https://github.com/p2pKit/P2pKit/blob/v0.8.0-rc16/docs/security/model.md
- P2pKit compatibility policy: https://github.com/p2pKit/P2pKit/blob/v0.8.0-rc16/docs/compatibility.md
- FREElink build versions: `build.gradle.kts` and `gradle/libs.versions.toml`.
