# P2pKit 0.8.0-rc16 evaluation for FREElink

Status: **P2pKit PoC and encrypted direct-message bridge build/tests pass; physical compatibility and multi-hop relay remain unverified**

Reviewed: 2026-12-24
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
2. **Transport fit and manual-IP path:** the bundled LAN transport uses JmDNS/Bonjour discovery plus TCP over an already reachable local network. It does not provide internet signaling, NAT traversal, or relays. Guest/enterprise networks may block multicast or peer TCP. The optional Android provisioning sidecar also exposes `getManualConnectionInfo()` (local interface addresses plus the LAN TCP port) and `createManualPeer(host, port, expectedFingerprint)`. This allows a caller to bypass mDNS discovery and attempt a fingerprint-pinned TCP connection to a numeric endpoint. The current PoC uses Android `WifiP2pManager` for offline group formation/discovery and this manual-IP API for P2pKit sessions. Whether the LAN TCP listener can bind/reach the Wi-Fi Direct group interface is still a physical-device question.
3. **Possible custom Wi-Fi Direct adapter:** P2pKit exposes a custom transport SPI (`TransportFactory`, `DataTransport`, optional `DiscoveryTransport`, and `RawConnection`). If the bundled LAN transport cannot use the Wi-Fi Direct route, FREElink could retain `WifiP2pManager` for group formation/discovery and expose its TCP socket as an ordered raw byte stream, allowing P2pKit to perform its Noise handshake above it. This is not a drop-in wrapper: the provider must implement resource-safe lifecycle, bounded accept/connect queues, correct peer hints, untrusted discovery handling, and idempotent socket ownership. It must not add a second reader or inspect/alter Noise bytes. No such adapter is implemented or device-tested yet.
4. **Application policy:** authenticated device identity is not the same as a user's identity or application-level authorization. FREElink must still define who can relay messages, what destinations are allowed, and how end-recipient delivery receipts work.
5. **Toolchain mismatch:** FREElink currently uses Kotlin Android plugin 2.0.21 and AGP 8.7.3. P2pKit rc16 is built with Kotlin 2.4.20 and AGP 9.3.1. It is not a safe drop-in dependency upgrade. Do not upgrade the production app toolchain merely to try the candidate.
6. **Java interop:** P2pKit supports Kotlin on Android, not a complete Java-source SDK. FREElink is Kotlin, so this is not a blocker, but the integration boundary must remain Kotlin.
7. **Physical validation:** two-device Android testing is still required for Wi-Fi Direct reachability, first pairing, key persistence, reconnect, permission behavior, and message exchange. Three devices are needed to verify a real A→B→C relay.

## PoC status (2026-12-24)

- PR #8 added an isolated P2pKit Android consumer and its dedicated Gradle 9.7 / AGP 9.3.1 / Kotlin 2.4.20 build. The published rc16 dependency resolved and the debug APK compiled.
- PR #10 added Android Wi-Fi Direct group controls, the P2pKit Android manual-IP sidecar, mutual QR/fingerprint pinning, and manual endpoint connection. Its dedicated P2pKit build and the existing FREElink Android build/unit tests passed.
- PR #12 added the versioned FREElink message-envelope bridge and its codec tests.
- PR #14 replaced the PoC-only envelope copy with FREElink's actual production `MessageEnvelope`, `MessageStore`, `LocalVault`, and `PeerSessionRegistry` sources. Direct messages are persisted in the encrypted SQLite inbox/outbox; the receiver sends an authenticated final-recipient receipt only after the database insert completes. The receipt is bound to the authenticated peer and the message's intended recipient. Unacknowledged sends return to the outbox when the session closes.
- The production app no longer treats acknowledgements from the legacy unauthenticated TCP path as proof of delivery.
- The debug APK is uploaded as the `freelink-p2pkit-rc16-poc-debug` artifact on [GitHub Actions run #51513464665](https://github.com/juanix1/FREElink/actions/runs/51513464665). The artifact is retained for 14 days.
- These are compile/test results only. The P2pKit bridge currently handles direct messages; it is not yet connected to the production `StoreAndForwardRouter` or `RelayDispatchCoordinator`. No two-phone Wi-Fi Direct connection, reconnect, or three-phone mesh relay has been physically verified.

## Decision

P2pKit rc16 is the leading candidate for an isolated proof of concept because it supplies the missing authenticated Noise-based session and identity pinning without requiring FREElink to invent a handshake.

It is **not approved for production integration yet**. The consumer and manual-IP Wi-Fi Direct PoC now compile, but physical compatibility remains unverified. The next physical test must establish a Wi-Fi Direct group on two Android phones, verify the group-owner IP is present in `getManualConnectionInfo()`, and exchange messages using `createManualPeer(host, port, expectedFingerprint)`. It must also verify that each side rejects an unpinned or changed identity.

If the bundled LAN TCP transport cannot use the Wi-Fi Direct interface, evaluate the documented custom `DataTransport` adapter. Do not replace the production transport or upgrade its toolchain until the physical test and security review pass.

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
- P2pKit custom transport SPI: https://github.com/p2pKit/P2pKit/blob/v0.8.0-rc16/docs/guides/custom-transports.md
- P2pKit Android provisioning API: https://github.com/p2pKit/P2pKit/blob/v0.8.0-rc16/library/p2p-network-provisioning-android/src/androidMain/kotlin/dev/p2pkit/provisioning/android/AndroidDsl.kt
- FREElink build versions: `build.gradle.kts` and `gradle/libs.versions.toml`.
