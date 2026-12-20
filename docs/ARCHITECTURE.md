# FREElink — Architecture

## Product goal

Explore phone-to-phone communication when normal internet access is unavailable. The first supported platform is Android.

## Current implementation: discovery and experimental direct chat

The app requests runtime permissions for Bluetooth LE and Wi-Fi Direct, advertises and scans for the shared FREElink Bluetooth service UUID, and starts Android Wi-Fi Direct peer discovery. The foreground UI lists discovered peers and allows a selected Wi-Fi Direct peer to be connected for an experimental direct text chat.

Bluetooth discovery and Wi-Fi Direct discovery are separate mechanisms. Wi-Fi Direct peer discovery may return devices that do not have FREElink installed; discovery alone does not establish app identity. The direct TCP chat path is not yet authenticated or encrypted in transit. Real-device two-phone validation remains pending. Do not use it for confidential or sensitive content.

## Transport foundation under development

The feature branch contains a bounded, length-prefixed TCP transport for a Wi-Fi Direct group and a session controller that starts the TCP host/client side when a Wi-Fi Direct group forms. The current transport is a direct peer link and supports a limited client model; it is not a general mesh transport. Delivery acknowledgements are for the direct experimental path only. Connection reliability, background operation, and manufacturer-specific behavior require physical-device validation.

## Device identity foundation under development

The feature branch includes Android Keystore P-256 signing and ECDH key-pair primitives plus an RFC 5869 HKDF-SHA256 implementation with a published test vector and an AES-256-GCM session-payload cipher with message-ID authenticated data and tamper-detection tests. The signing key fingerprint can be shown for out-of-band peer verification; the ECDH helper and HKDF session-key derivation must only be used after a reviewed authenticated handshake and transcript-bound context derivation. These primitives are not yet integrated into the TCP protocol, peer trust store, or message encryption. Until that work is complete, direct transport is experimental and must not carry sensitive content.

## Planned layers

1. **Transport adapters** — Bluetooth LE is currently used for discovery; Wi-Fi Direct provides the experimental higher-throughput direct peer link.
2. **Peer identity** — Android Keystore P-256 signing and ECDH key primitives exist, but public keys are not exchanged, pinned, or verified by the live transport.
3. **Message envelope** — versioned message ID, sender, recipient, timestamps, expiry, hop limit, and text payload are implemented. Envelopes are not currently signed.
4. **Secure session** — HKDF-SHA256 and AES-256-GCM primitives are implemented and unit-tested, but no authenticated handshake or live end-to-end encryption is integrated.
5. **Store-and-forward router** — encrypted local message storage and a conservative next-hop selection policy exist. Durable ingress/egress tracking, persisted hop updates, retry/ack correlation, and live multi-hop forwarding are not implemented.
6. **Local persistence** — SQLite stores message metadata and encrypts message bodies at rest with Android Keystore-backed AES-GCM. Conversation and peer management remain limited.
7. **User interface** — nearby peers, experimental direct chat, message history, and basic delivery state are present; relay status is not yet a working feature.

## Development sequence

- [x] Create native Android project and starter interface.
- [x] Confirm starter project builds in Android Studio on the user's computer.
- [x] Add Android Bluetooth permission declarations and runtime permission handling.
- [x] Add Bluetooth LE advertise-and-scan implementation.
- [x] Add Wi-Fi Direct permission declarations and peer discovery.
- [ ] Verify the combined Bluetooth + Wi-Fi Direct build in Android Studio.
- [ ] Test discovery between two physical Android phones.
- [x] Wire Wi-Fi Direct connection selection and TCP transport into the experimental app UI.
- [x] Implement an experimental direct two-device text exchange and direct-link acknowledgements.
- [x] Add encrypted local message storage and cryptographic building blocks with unit tests.
- [ ] Implement and review authenticated peer identity exchange and end-to-end encryption in the live transport.
- [ ] Implement durable, retry-safe multi-hop store-and-forward forwarding and integrate it with live transports.
- [ ] Test two-device messaging and three-device relay on physical phones.
- [ ] Test range, battery use, reconnection, and background restrictions.

## Design constraints

- A mesh cannot extend beyond the range of participating relay devices.
- Android background execution and wireless permissions vary by OS version and manufacturer.
- Bluetooth LE advertising/scanning and Wi-Fi Direct availability differ between phone models.
- Wi-Fi Direct discovery can reveal non-FREElink peers; an app-level identity handshake is required before treating a peer as a FREElink node.
- Android does not allow an ordinary app to silently enable Wi-Fi or Bluetooth on modern Android versions.
- iOS interoperability requires a separate feasibility track; Android-specific Wi-Fi Direct is not a universal cross-platform transport.
- The prototype must clearly distinguish discovery from a real connection.
