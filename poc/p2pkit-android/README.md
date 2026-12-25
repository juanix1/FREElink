# FREElink P2pKit Android PoC

This separate Android consumer app evaluates the immutable P2pKit
`0.8.0-rc16` release over an Android Wi-Fi Direct group. It is not part of
FREElink's production `:app` module and does not change the production
transport.

## What this PoC checks

- Android Wi-Fi Direct group creation, peer discovery, and joining.
- P2pKit's published Android LAN TCP transport and Android manual-IP
  provisioning sidecar.
- Persistent local secure identity and pairing QR.
- Mutual, explicit QR/fingerprint pinning with `PinnedOnly`; unknown peers
  remain rejected.
- Manual endpoint registration with the exact expected peer fingerprint.
- Reuse of FREElink's actual production `MessageEnvelope`, `MessageStore`,
  `LocalVault`, and `PeerSessionRegistry` source files in this isolated app.
- Direct messages persisted to SQLite with bodies encrypted at rest.
- Application-level immediate-peer identity binding against the authenticated
  P2pKit session.
- An authenticated final-recipient receipt sent only after the receiver's
  SQLite insert completes; duplicate message IDs are acknowledged again.
- Live store-and-forward routing through multiple authenticated sessions,
  with per-hop acceptance receipts and reverse-path final-recipient receipts.
- A maintenance loop that re-evaluates stored messages when another peer joins
  and retries relay attempts after bounded acknowledgement timeouts.

The app starts P2pKit's TCP data transport but does not start P2pKit mDNS
advertising/discovery. Android Wi-Fi Direct discovers and joins the group;
P2pKit's `getManualConnectionInfo()` supplies the local TCP port and interface
addresses, and `createManualPeer(host, port, expectedFingerprint)` registers
the remote endpoint. This tests whether the LAN TCP transport can use the
Wi-Fi Direct interface without relying on multicast discovery.

## Two-phone direct-message procedure (physical test still pending)

Both phones need Wi-Fi Direct support and this PoC installed. Use the same app
ID: `com.freelink.p2pkitpoc`.

1. On phone A, tap **Create Wi-Fi Direct group (host)**.
2. On phone B, tap **Discover Wi-Fi Direct peers**, copy phone A's device MAC
   from the peer list, enter it, and tap **Join selected Wi-Fi Direct peer**.
3. Once the group is connected, tap **Start secure P2pKit listener** on both
   phones. The app displays each local fingerprint and pairing QR.
4. Exchange the full pairing QR values through a trusted channel. On each
   phone, paste the other phone's QR and tap **Trust peer QR**. Both sides must
   pin the other's fingerprint before an inbound session is accepted.
5. On the group-owner phone A, tap **Refresh local manual endpoint**. Share
   the displayed **group owner IP:TCP port** and phone A's pairing QR with
   phone B.
6. On phone B, enter phone A's IP and port, paste phone A's QR, and tap
   **Connect to trusted group owner**. Phone A should receive the authenticated
   incoming session.
7. Exchange test messages. The sender should see the message enter its
   encrypted outbox, the receiver should see it in the encrypted inbox, and
   the sender should receive a final-recipient receipt after the receiver's
   database commit. A local `send()` success alone is not delivery evidence.

## Three-phone relay procedure (physical test still pending)

1. Pair and connect phones A and B using the procedure above.
2. Pair and connect phones B and C using the same trusted-fingerprint process.
3. Ensure A and C cannot establish a direct session with one another.
4. Send a message from A addressed to C.
5. Verify B stores the message and sends only a next-hop acceptance receipt to A.
6. Verify B forwards the message to C over its separate authenticated session.
7. Verify C stores the message and returns a final-recipient receipt through B to A.
8. Confirm A marks the message delivered only after the final receipt returns.
9. Repeat with B temporarily disconnected from C, then reconnect C and verify
   the stored relay attempt is retried without duplicate final delivery.

The app requests `NEARBY_WIFI_DEVICES` on Android 13+ or
`ACCESS_FINE_LOCATION` on earlier Android versions because the OS requires
these permissions for Wi-Fi Direct discovery. The app does not use location
data; on older Android versions the system may also require Location services
to be enabled for peer discovery.

## Build and APK

The isolated build uses Gradle 9.7.0, AGP 9.3.1, Kotlin 2.4.20, JDK 17,
Android compile/target SDK 36, and minSdk 26. It does not upgrade the
production FREElink build.

GitHub Actions builds the debug APK and uploads it as
`freelink-p2pkit-rc16-poc-debug` for 14 days. Open the workflow run in GitHub
Actions and download that artifact. A successful compile and unit tests are not a physical
device test or a security audit.

## Known unverified items

- Whether Android exposes the Wi-Fi Direct group interface in
  `getManualConnectionInfo()` on the target OEM devices.
- Whether the LAN TCP listener binds/reaches the group-owner address over
  Wi-Fi Direct on Android 8+.
- Pairing, reconnect, identity persistence across process restarts, and
  actual message exchange on two phones.
- Three-phone A→B→C forwarding with A and C unable to connect directly.
- Reverse-path final-receipt forwarding when a previous-hop session is absent;
  receipts currently forward only over a live authenticated session.
- Durable replay of final receipts after process death or disconnection.
- Background delivery, Android foreground-service policy, and voice transport.

If the built-in LAN transport cannot use the Wi-Fi Direct route, the next
fallback is a dedicated P2pKit `DataTransport` adapter over FREElink's
existing Wi-Fi Direct TCP socket. That adapter is not implemented yet.

P2pKit rc16 remains a release candidate, not an independently professionally
audited production dependency. This PoC is evaluation only.
