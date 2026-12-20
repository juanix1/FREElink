# FREElink — Architecture

## Product goal

Explore phone-to-phone communication when normal internet access is unavailable. The first supported platform is Android.

## Current implementation: nearby wireless discovery

The app requests runtime permissions for Bluetooth LE and Wi-Fi Direct, advertises and scans for a shared FREElink Bluetooth service UUID, and starts Android Wi-Fi Direct peer discovery. The UI lists discovered peers while the app is open in the foreground.

Bluetooth results are filtered to the FREElink service UUID. Wi-Fi Direct peer discovery may return any nearby Wi-Fi P2P device; it does not prove that the other device has FREElink installed. This milestone does not establish a data channel, exchange messages, or relay traffic. Real-device validation is pending.

## Transport foundation under development

The feature branch now contains a bounded, length-prefixed TCP transport for a Wi-Fi Direct group and a session controller that can request a Wi-Fi Direct connection and start the TCP host/client side. These components are not yet wired into the app screen or exercised between physical phones. They do not authenticate peers or encrypt data in transit. Do not use them for trusted/private communication until the identity handshake and end-to-end encryption are implemented and reviewed.

## Device identity foundation under development

The feature branch includes Android Keystore P-256 signing and ECDH key-pair primitives plus an RFC 5869 HKDF-SHA256 implementation with a published test vector and an AES-256-GCM session-payload cipher with message-ID authenticated data and tamper-detection tests. The signing key fingerprint can be shown for out-of-band peer verification; the ECDH helper and HKDF session-key derivation must only be used after a reviewed authenticated handshake and transcript-bound context derivation. These primitives are not yet integrated into the TCP protocol, peer trust store, or message encryption. Until that work is complete, direct transport is experimental and must not carry sensitive content.

## Planned layers

1. **Transport adapters** — Bluetooth Low Energy discovery and connection; Wi-Fi Direct for higher-throughput peer links where supported.
2. **Peer identity** — stable app-level public-key identity, independent of device names.
3. **Message envelope** — message ID, sender, recipient, creation time, expiry, hop limit, payload, and signature.
4. **Secure session** — authenticated key agreement and end-to-end encrypted message payloads.
5. **Store-and-forward router** — deduplicate message IDs, retain eligible messages, decrement hop limits, and forward to peers.
6. **Local persistence** — Room database for conversations, messages, peers, and delivery state.
7. **User interface** — nearby peers, conversations, connection status, and relay status.

## Development sequence

- [x] Create native Android project and starter interface.
- [x] Confirm starter project builds in Android Studio on the user's computer.
- [x] Add Android Bluetooth permission declarations and runtime permission handling.
- [x] Add Bluetooth LE advertise-and-scan implementation.
- [x] Add Wi-Fi Direct permission declarations and peer discovery.
- [ ] Verify the combined Bluetooth + Wi-Fi Direct build in Android Studio.
- [ ] Test discovery between two physical Android phones.
- [ ] Wire Wi-Fi Direct connection selection and TCP transport into the app UI.
- [ ] Implement a direct two-device text exchange with recipient identity and acknowledgements.
- [ ] Add encrypted message envelopes and acknowledgements.
- [ ] Add multi-hop store-and-forward routing.
- [ ] Test range, battery use, reconnection, and background restrictions.

## Design constraints

- A mesh cannot extend beyond the range of participating relay devices.
- Android background execution and wireless permissions vary by OS version and manufacturer.
- Bluetooth LE advertising/scanning and Wi-Fi Direct availability differ between phone models.
- Wi-Fi Direct discovery can reveal non-FREElink peers; an app-level identity handshake is required before treating a peer as a FREElink node.
- Android does not allow an ordinary app to silently enable Wi-Fi or Bluetooth on modern Android versions.
- iOS interoperability requires a separate feasibility track; Android-specific Wi-Fi Direct is not a universal cross-platform transport.
- The prototype must clearly distinguish discovery from a real connection.
