# FREElink P2pKit Android PoC

This is a separate Android consumer app for evaluating the immutable P2pKit
`0.8.0-rc16` release. It is intentionally not included in the production
`:app` Gradle build and does not change FREElink's existing transport.

## What it checks

- Resolves the published Android LAN transport artifact from Maven Central.
- Compiles against P2pKit's Kotlin API with the release's Kotlin/AGP toolchain.
- Initializes P2pKit's persistent Android secure identity.
- Starts authenticated LAN discovery and advertising.
- Displays the local peer ID, fingerprint, and pairing QR.
- Connects only when the user supplies a discovered peer ID and a valid
  out-of-band pairing QR for the same app ID.
- Sends and receives text through an authenticated P2pKit session.

Both devices must use the same app ID: `com.freelink.shared-poc`. Exchange
pairing QR values through a trusted channel; do not use discovery names or
Bluetooth/Wi-Fi addresses as identity.

## Build

The isolated build uses Gradle 9.7.0, AGP 9.3.1, Kotlin 2.4.20, JDK 17,
Android compile/target SDK 36, and minSdk 26. It does not upgrade the
production FREElink build.

The GitHub Actions workflow builds the debug APK. No physical-device test is
claimed by a successful build.

## Not yet proven

- Whether P2pKit's mDNS/TCP LAN transport works over Android Wi-Fi Direct groups
  on the target phones.
- Two-device pairing, key persistence after reinstall/process restart, reconnect,
  OEM permission behavior, and real message delivery.
- Whether P2pKit can be safely integrated with FREElink's current Wi-Fi Direct
  discovery and relay lifecycle.

P2pKit rc16 is a release candidate, not an independently professionally
audited production dependency. This PoC is an evaluation only.
