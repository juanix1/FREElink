# FREElink — Architecture

## Product goal

Explore phone-to-phone communication when normal internet access is unavailable. The first supported platform is Android.

## Current implementation: Bluetooth LE discovery prototype

The app now requests the Bluetooth permissions required by the Android version, advertises a shared FREElink service UUID, and scans for nearby phones advertising that UUID. Discovery runs while the app is open in the foreground.

This is discovery only. It does not yet create a connected data channel, exchange messages, or relay traffic. Real-device validation is still pending.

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
- [x] Add the first Bluetooth LE advertise-and-scan implementation.
- [ ] Verify the updated discovery build in Android Studio.
- [ ] Test discovery between two physical Android phones.
- [ ] Implement a direct two-device text exchange.
- [ ] Add encrypted message envelopes and acknowledgements.
- [ ] Add multi-hop store-and-forward routing.
- [ ] Test range, battery use, reconnection, and background restrictions.

## Design constraints

- A mesh cannot extend beyond the range of participating relay devices.
- Android background execution and wireless permissions vary by OS version and manufacturer.
- Bluetooth LE advertising and scanning support differ between phone models; some devices may restrict either capability.
- iOS interoperability requires a separate feasibility track; Android-specific Wi-Fi Direct is not a universal cross-platform transport.
- The prototype must clearly distinguish a real connection from a simulated or unavailable feature.
