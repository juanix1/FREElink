# FREElink

FREElink is an Android-first research project exploring nearby-device communication without mobile data or continuous internet access.

## Current development build

**Version 0.4.0 — experimental Wi-Fi Direct direct messaging**

The current `main` branch includes:

- Bluetooth LE advertise/scan and Wi-Fi Direct peer discovery.
- A Wi-Fi Direct connection controller and bounded length-prefixed TCP transport.
- An experimental direct text chat screen with local message history.
- SQLite message storage with Android Keystore AES-GCM encryption at rest. Android backup is disabled because the encryption key is device-bound.
- Store-and-forward routing policy plus a version-2 SQLite queue for durable per-peer relay attempts, persisted decremented hop counts, and retry deadlines.
- A relay dispatch coordinator that hands due relay attempts to a registry of authenticated peer sessions, records local transport queueing separately from next-hop acknowledgement, and schedules retry when the intended peer is unavailable. This is a tested integration boundary; it is not yet wired to the live TCP connection lifecycle.
- Android Keystore signing-key and ECDH key-agreement primitives that are not yet integrated into an authenticated live transport.

## Security and delivery limitations

This build does **not** yet authenticate remote peers or encrypt messages in transit/end-to-end. Do not send sensitive or private information through it. A successful socket write is not proof of final delivery; the app should only mark a message delivered after receiving a recipient acknowledgement.

The current TCP transport supports one connected peer at a time. The peer-session registry and relay dispatcher are unit-tested abstractions, but live TCP sessions are not yet registered through a verified authentication handshake. Persistent per-peer relay attempts, hop decrements, and bounded visited-device paths are stored locally. Live multi-peer forwarding, authenticated relay receipts, and end-to-end acknowledgement across multiple hops are not implemented.

See [docs/SECURITY.md](docs/SECURITY.md) for the current security boundary and [docs/SECURE_TRANSPORT_IMPLEMENTATION_DECISION.md](docs/SECURE_TRANSPORT_IMPLEMENTATION_DECISION.md) for the secure transport decision record.

## Stage 9 release readiness

FREElink is **not production-ready**. The exact remaining engineering and verification gates for stages 4–9 are tracked in [docs/STAGE_9_RELEASE_GATE.md](docs/STAGE_9_RELEASE_GATE.md). Use [docs/DEVICE_TEST_REPORT_TEMPLATE.md](docs/DEVICE_TEST_REPORT_TEMPLATE.md) to record evidence from real Android phones. Do not mark a stage complete based only on a successful compile or emulator run.

## Development-only direct messaging test

This test requires **two compatible Android phones**. It is a development test, not a security or release certification.

1. Install the same development build on both phones.
2. Turn on Wi-Fi and Bluetooth on both phones. Mobile data and internet access are not required for Wi-Fi Direct, but the required radios must be enabled.
3. Open FREElink on both phones, grant the requested nearby-device permissions, and keep both apps in the foreground.
4. Tap **Find nearby devices** on both phones.
5. On either phone, select the other device under **Connect to a Wi-Fi Direct peer**.
6. Wait for the connection status to show that the message channel is connected.
7. Send a short, non-sensitive test message in each direction.

Wi-Fi Direct results may include devices that do not have FREElink installed. BLE discovery is not yet used to authenticate or establish the data channel. Discovery and connection behaviour varies by phone manufacturer and Android version.

## Development milestones

1. Android application foundation.
2. Nearby-device discovery using Bluetooth LE and Wi-Fi Direct.
3. Experimental direct text chat over Wi-Fi Direct.
4. Authenticated peer identity and end-to-end encryption.
5. Reliable store-and-forward relay across multiple devices.
6. Delivery/retry semantics, background behaviour, and battery resilience.
7. Voice communication over an authenticated encrypted channel.
8. Multi-device, performance, battery and compatibility validation.
9. Release candidate, privacy/security review, signing and installation validation.

## Important technical reality

FREElink cannot provide unlimited range without infrastructure. Messages can travel only through compatible participating devices within wireless range. Bluetooth and Wi-Fi Direct have hardware, operating-system, range, and background-execution limitations. Multi-hop relay requires at least three compatible physical Android devices for meaningful testing.

Android does not permit ordinary apps to silently enable Wi-Fi or Bluetooth on modern Android versions. Users may need to enable those radios in system settings.

## Build

Open this repository in Android Studio, sync Gradle, then run the **app** configuration on a compatible Android device.

- Android Studio with Android SDK Platform 35
- JDK 17

## Project structure

- `app/` — Android application
- `docs/` — architecture, security, and development notes
- `.github/workflows/` — automated Android build checks

## Release status

**Experimental development build — not production-ready.** Release is blocked by authenticated/encrypted live transport, live multi-peer relay, reliable end-to-end delivery, completed voice transport, CI verification on the current head, and physical-device testing. Do not treat unit tests or a successful compile as proof that offline phone-to-phone communication works on real devices.
