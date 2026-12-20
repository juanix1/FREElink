# FREElink Android MVP — delivery plan

## Goal

Deliver an Android-first, internet-independent communication MVP that can be tested on real Android phones. The app must clearly distinguish discovery, connection, message delivery, and relay. A successful local build is not evidence that radio communication works on physical devices.

## MVP scope

1. **Nearby discovery**
   - BLE advertises a FREElink service identity and scans for the same service.
   - Wi-Fi Direct discovers candidate peers.
   - Candidate peers are not trusted until an app-level handshake succeeds.
2. **Direct connection and text messaging**
   - Establish a supported local transport between two Android devices.
   - Exchange versioned protocol messages with connection timeouts and bounded payload sizes.
   - Show connection state and message send/receive state in the UI.
3. **Identity and security**
   - Generate a per-install identity key pair and keep private key material in Android Keystore where supported.
   - Authenticate peers and encrypt message payloads with reviewed platform cryptography.
   - Do not invent a custom cryptographic algorithm.
4. **Local persistence**
   - Persist conversations, messages, peer identities, message IDs, expiry, hop count, and delivery state.
   - Survive process restarts without silently losing queued messages.
5. **Store-and-forward relay**
   - Relay only authenticated, unexpired, unseen messages.
   - Deduplicate by globally unique message ID.
   - Enforce a finite hop limit and storage quota.
   - Never claim delivery to the final recipient until an end-to-end acknowledgement is received.
6. **Reliability and privacy**
   - Handle permission denial, radio-off state, connection loss, retries, duplicate packets, and malformed input.
   - Provide controls to delete local conversations and queued messages.
   - Avoid collecting location or contacts unless a separately justified feature requires it.

## Explicitly outside this MVP

- Voice/video calls.
- iOS interoperability.
- Guaranteed background delivery on every Android manufacturer.
- Unlimited range or communication without participating relay devices.
- Production security certification or a claim that the system is audited.

These require separate designs and broader device testing.

## Verification gates

- [ ] GitHub Actions compiles the debug app on every push and pull request.
- [ ] Install and launch on the user's HONOR phone.
- [ ] Two-device discovery test with both apps foregrounded.
- [ ] Direct text send/receive in airplane mode with Wi-Fi and Bluetooth enabled as required by the selected local transport.
- [ ] Verify no message is falsely marked delivered when the recipient is offline.
- [ ] Three-device relay test with sender and recipient outside direct range of one another.
- [ ] Restart test: queued messages and conversations persist.
- [ ] Security tests: unknown peer, replayed message, malformed payload, expired message, and exhausted hop limit.
- [ ] Battery, thermal, reconnection, and manufacturer-specific behavior checks.

## Release rule

Do not call the MVP complete until the build checks pass and the physical-device verification gates have been exercised. Emulator tests and a single-phone installation cannot prove phone-to-phone offline communication or multi-hop relay.
