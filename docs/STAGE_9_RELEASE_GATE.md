# FREElink Stage 9 — Release Readiness Gate

**Status: NOT RELEASE READY — experimental Android development build (0.4.0).**

This document is the single release gate for stages 1–9. A checkbox may only be marked complete when its evidence is linked in the repository or recorded from a real device. A successful compile is necessary, but it is not proof of radio connectivity, security, delivery, relay, or call quality.

## Stage status

| Stage | Deliverable | Current evidence | Status |
|---|---|---|---|
| 1 | Android project foundation | Kotlin/Compose app, Gradle build, Android manifest | Foundation present |
| 2 | Nearby discovery | BLE scan/advertise and Wi-Fi Direct discovery code | Implemented in code; device validation pending |
| 3 | Direct offline text messaging | Wi-Fi Direct + length-prefixed TCP + local SQLite inbox/outbox | Experimental; device validation pending |
| 4 | Authenticated secure connections | Keystore identity and trust-store primitives; secure-frame codec | Not integrated into live transport |
| 5 | Multi-hop store-and-forward | Live P2pKit PoC bridge connects the router, durable queue, authenticated peer sessions, per-hop receipts and reverse-path final receipts | Code integrated; three-phone device validation pending |
| 6 | Delivery and background reliability | Message IDs, ACK handling, retry schedule and persistence foundations | End-to-end relay/background delivery incomplete |
| 7 | Voice communication | Direct one-to-one call controller, P2pKit encrypted binary control/media transport and PCM audio engine in the isolated PoC | Code integrated; two-phone audio validation, production integration and multi-hop voice pending |
| 8 | Performance and physical validation | Unit tests and CI workflow exist | Two-/three-phone, battery and thermal evidence missing |
| 9 | Release-ready Android app | Release build, security, privacy, compatibility, device and regression gates | Blocked by stages 4–8 |

## Stage 4 — secure transport

- [ ] Select a maintained, version-pinned protocol/library after source, API, license, Android compatibility and security review.
- [ ] Implement a real authenticated handshake; do not treat the secure-frame codec as a handshake.
- [ ] Bind ephemeral key exchange to the authenticated identity and full handshake transcript.
- [ ] Require explicit first-contact fingerprint confirmation; reject unknown peers until confirmed.
- [ ] Detect and block identity-key changes until the user explicitly confirms the new fingerprint.
- [ ] Derive independent directional session keys; enforce protocol version, frame-size limits and replay protection.
- [ ] Integrate encryption/authentication into the live socket path with no plaintext fallback.
- [ ] Add negative tests for tampering, replay, wrong identity, downgrade, malformed frames and disconnect during handshake.
- [ ] Confirm Android API 26–35 compatibility. Current ECDH key-generation code explicitly requires Android 12+, so API 26–30 support needs a reviewed solution or a raised minimum SDK.

**Release blocker:** current live TCP transport is not authenticated or encrypted in transit. Do not send sensitive messages.

## Stage 5 — live multi-hop relay

- [ ] Support multiple concurrent authenticated peer sessions.
- [ ] Connect the durable relay queue to real send/receive sessions.
- [ ] Accept only authenticated, unexpired, unseen messages.
- [ ] Deduplicate by message ID and enforce TTL, hop limit, route-loop prevention and storage quotas.
- [ ] Persist each next-hop attempt before sending.
- [ ] Distinguish next-hop acceptance from final-recipient delivery.
- [ ] Propagate end-to-end delivery acknowledgements back to the original sender.
- [ ] Test A→B→C with A and C unable to connect directly; repeat after app/process restart.

**Release blocker:** live relay code is integrated in the isolated P2pKit PoC, but three-phone physical verification, durable reverse-receipt recovery, and production transport integration remain outstanding.

## Stage 6 — reliability and background behaviour

- [ ] Add bounded reconnect/backoff and idempotent retry handling.
- [ ] Recover queued messages after force-stop, process death, reboot and temporary radio loss.
- [ ] Define foreground-service/notification behaviour and Android background restrictions before enabling background relay.
- [ ] Add per-message states: queued, next-hop accepted, delivered, expired and failed.
- [ ] Ensure no socket write is presented as recipient delivery.
- [ ] Test duplicate, delayed, reordered, expired and permanently undeliverable messages.
- [ ] Enforce queue/storage limits and provide a clear delete-data control.

## Stage 7 — voice calls

The isolated P2pKit PoC now includes direct one-to-one call invitation, accept/reject, busy, cancel, hang-up, 30-second ringing timeout, mute/unmute, PCM capture/playback, sequence validation and a bounded encrypted binary media queue.

- [ ] Run the documented two-phone call test in docs/VOICE_CALL_IMPLEMENTATION.md.
- [ ] Test microphone permission denial and permission revocation during a call.
- [ ] Add call recovery after session loss and background incoming-call notifications/foreground-service handling.
- [ ] Add jitter buffering, packet-loss handling, congestion control, Opus or another efficient codec, and audio-focus management.
- [ ] Test echo, latency, packet loss, Bluetooth headsets, speaker routing, battery and thermal load.
- [ ] Integrate the secure call runtime into the production FREElink app rather than only the isolated PoC.
- [ ] Implement and test end-to-end encrypted real-time media forwarding across multiple mesh hops before claiming multi-hop voice.

**Release blocker:** direct call code is integrated in the isolated PoC, but physical two-phone audio validation, production-app integration, call recovery/background behaviour and multi-hop voice remain incomplete.

## Stage 8 — physical device and performance validation

Record the exact phone model, Android version, build SHA, test date, radio settings and outcome for each run.

- [ ] Two-phone discovery and pairing, both apps foregrounded.
- [ ] Direct text in both directions with mobile data and internet unavailable.
- [ ] Unknown peer rejected; approved fingerprint connects; changed fingerprint is blocked.
- [ ] Tampered and replayed frames rejected.
- [ ] Disconnect during send; reconnect and verify no false delivery or message loss.
- [ ] Three-phone A→B→C relay with A and C outside direct range.
- [ ] Relay queue survives process death and resumes without duplicate final delivery.
- [ ] Wi-Fi Direct group-owner and client roles both tested.
- [ ] BLE/Wi-Fi coexistence and Android permission-denial flows tested.
- [ ] 30-minute idle discovery, sustained messaging and voice-call battery/thermal checks.
- [ ] Repeat on more than one Android manufacturer and Android API level.

Template: see `docs/DEVICE_TEST_REPORT_TEMPLATE.md`.

## Stage 9 — release candidate

- [ ] All previous stage blockers closed with evidence.
- [ ] Debug and release builds compile; all unit and instrumentation tests pass.
- [ ] Dependency/license review and dependency vulnerability scan completed.
- [ ] Security review completed; no plaintext fallback or unreviewed cryptography.
- [ ] App permissions are minimal and explained in-app.
- [ ] Privacy policy and data-retention/deletion behaviour documented.
- [ ] Crash handling, accessibility, small-screen layout and lifecycle tested.
- [ ] Version name/code, signing configuration and reproducible release notes prepared.
- [ ] Release APK/AAB installed and smoke-tested on the supported device matrix.
- [ ] Rollback and support process documented.

## Non-negotiable product claims

FREElink can communicate only when compatible participating devices have a usable local wireless path. It cannot promise unlimited range or communication when no relay device is nearby. “Offline” means no mobile-data/internet dependency for the tested local path; Wi-Fi and/or Bluetooth radios still need to be enabled. Do not market the app as secure, mesh-capable, background-reliable or voice-ready until the corresponding gates above pass.
