# FREElink

FREElink is an Android-first research project exploring nearby-device communication without mobile data or continuous internet access.

## Current development build

**Version 0.4.0 — experimental Wi-Fi Direct direct messaging**

The feature branch now contains:
- Bluetooth LE advertise/scan and Wi-Fi Direct peer discovery.
- A Wi-Fi Direct connection controller and bounded length-prefixed TCP transport with a dedicated bounded writer queue so socket writes do not block the UI.
- An experimental direct text chat screen with local message history.
- SQLite message storage with Android Keystore AES-GCM encryption at rest; Android backup is disabled because the encryption key is device-bound.
- Initial store-and-forward routing models, ingress-aware next-hop selection policy, and unit tests. This is not yet an active mesh relay.
- Android Keystore signing-key and ECDH key-agreement primitives.

See [docs/SECURITY.md](docs/SECURITY.md) for the current security boundary, known threats, and security release gates. The [secure transport decision record](docs/SECURE_TRANSPORT_DECISION.md) explains why no cryptographic handshake library has been integrated yet and lists the requirements for selecting one.

The direct messaging path is still experimental. It does not yet authenticate remote peers, encrypt messages end-to-end, or implement complete multi-hop forwarding. Do not send sensitive or private information through this build. A successful socket write is not proof of final delivery; the app displays an acknowledgement state only when the connected peer responds.

## Development-only direct messaging test

- Install the same feature-branch build on two compatible Android phones.
- Turn on Wi-Fi and Bluetooth on both phones. Mobile data and internet access are not required for Wi-Fi Direct.
- Open FREElink on both phones, grant the requested nearby-device permissions, and keep both apps in the foreground.
- Tap **Find nearby devices** on both phones.
- On either phone, select the other device under **Connect to a Wi-Fi Direct peer**.
- Wait for the connection status to show that the message channel is connected.
- Send a short non-sensitive test message in each direction.

Wi-Fi Direct results may include devices that do not have FREElink installed. BLE discovery is not yet used to authenticate or establish the data channel. Discovery and connection behaviour varies by phone manufacturer and Android version.

## Development milestones

1. Android application foundation.
2. Nearby-device discovery using Bluetooth LE and Wi-Fi Direct.
3. Experimental direct offline text messaging.
4. Authenticated peer identity and end-to-end encryption.
5. Reliable store-and-forward relay across multiple devices.
6. Delivery/retry semantics, background behaviour, and battery resilience.
7. Investigate voice communication and cross-platform support.

## Important technical reality

FREElink cannot provide unlimited range without infrastructure. Messages can travel only through compatible participating devices within wireless range. Bluetooth and Wi-Fi Direct have hardware, operating-system, range, and background-execution limitations. Multi-hop relay requires at least three physical Android devices for meaningful testing.

Android does not permit ordinary apps to silently enable Wi-Fi or Bluetooth on modern Android versions. Users may need to enable those radios in system settings.

## Build

Open this repository in Android Studio, sync Gradle, then run the **app** configuration on a compatible Android device.

- Android Studio with Android SDK Platform 35
- JDK 17

## Project structure

- `app/` — Android application
- `docs/` — architecture and development notes

## Release status

**Not production-ready.** The feature branch requires a successful CI build, security protocol integration/review, and physical-device testing before release. The existing `main` branch remains the earlier discovery prototype.
