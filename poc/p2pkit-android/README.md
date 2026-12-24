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
- Lets the user validate and save the other device's exact pairing fingerprint.
- Recreates the kit with `PeerAuthorizationPolicy.PinnedOnly` so the exact peer
  is admitted on both incoming and outgoing connections.
- Connects using the expected fingerprint and sends/receives authenticated text.

Both devices must use the same app ID: `com.freelink.shared-poc`.

## Pairing procedure for two phones

1. Install this PoC on both phones and tap **Start identity and LAN discovery**.
2. Exchange each phone's full pairing QR through a trusted channel.
3. On each phone, enter the other phone's discovered peer ID and paste its QR.
4. Tap **Trust peer QR and connect** on both phones. The app validates the QR's
   app binding, stores the exact fingerprint after the user's explicit action,
   and restarts P2pKit with a `PinnedOnly` policy.
5. Send a test message after an authenticated session appears.

P2pKit defaults to `RejectUnknown`. A per-connect expected fingerprint pins
the outgoing connection; it does not by itself authorize an unpinned inbound
connection on the other phone. Both phones therefore need to trust the other's
fingerprint. The PoC does not use the explicitly risky
`AcceptAnyAuthenticatedSameApp` policy.

Never use discovery names, peer IDs, mDNS records, or Bluetooth/Wi-Fi addresses
as authentication identity.

## Build

The isolated build uses Gradle 9.7.0, AGP 9.3.1, Kotlin 2.4.20, JDK 17,
Android compile/target SDK 36, and minSdk 26. It does not upgrade the
production FREElink build.

The GitHub Actions workflow builds the debug APK and uploads it as the
`freelink-p2pkit-rc16-poc-debug` artifact for 14 days. Open the workflow run
in GitHub Actions and download that artifact when it is available. No
physical-device test is claimed by a successful build.

## Not yet proven

- Whether P2pKit's mDNS/TCP LAN transport works over Android Wi-Fi Direct groups
  on the target phones.
- Two-device QR pairing, Android Keystore identity persistence across process
  restarts, reconnect, OEM permission behavior, and real message delivery.
- Whether P2pKit can be safely integrated with FREElink's current Wi-Fi Direct
  discovery and relay lifecycle.

P2pKit rc16 is a release candidate, not an independently professionally
audited production dependency. This PoC is an evaluation only.
