# FREElink — Architecture

## Product goal

FREElink explores phone-to-phone communication when normal internet access is unavailable. Android is the first target platform. Communication depends on compatible participating devices and their available local radios; there is no unlimited-range or infrastructure-free guarantee.

## Current implementation on `main`

The current `main` branch contains the experimental Android direct-messaging baseline:

- Bluetooth LE advertise/scan and Wi-Fi Direct peer discovery.
- Wi-Fi Direct group formation and a length-prefixed TCP message channel.
- A direct text-chat UI, message history, local outbox persistence, and direct-link acknowledgement handling.
- SQLite message metadata and Android Keystore-backed AES-GCM encryption of message bodies at rest.
- Versioned message envelopes, bounded frames, UTF-8 validation, expiry and hop-limit checks.
- Initial relay-routing policy, store-and-forward model tests, and a thread-safe authenticated-peer session registry foundation.
- Android Keystore P-256 signing/ECDH primitives, HKDF-SHA256, and an AES-GCM session-cipher helper.

These are development foundations, not a completed secure mesh implementation.

## Current network and delivery limitations

The live TCP transport still accepts one connected peer at a time. A thread-safe `PeerSessionRegistry` foundation now supports registering authenticated peer sessions, routing only to an explicitly selected peer, and ignoring stale disconnects; it is not yet wired into TCP or the UI. It has no authenticated application handshake and does not encrypt or authenticate message or acknowledgement frames. The app currently uses a placeholder direct recipient ID rather than an identity verified during a peer handshake.

A successful socket write is not final-recipient delivery. The direct chat path waits for an acknowledgement, but the acknowledgement itself is currently unauthenticated. Do not use this build for sensitive or confidential communication.

Bluetooth and Wi-Fi Direct discovery are separate. Wi-Fi Direct may discover devices that do not have FREElink installed. Discovery does not establish app identity or trust.

## Security architecture boundary

Device identity, ECDH, HKDF, session-cipher primitives, and a persistent peer-key trust store exist in the repository, but none are integrated into the live TCP protocol. The trust store requires an authenticated handshake caller and explicit UI confirmation before it can establish trust. No custom handshake should be introduced. Before integration, select a maintained, reviewed protocol implementation compatible with the supported Android API range, define the exact handshake and trust model, and test it against official vectors and negative cases.

See [SECURITY.md](SECURITY.md) for the current threat boundary and release gates, and [SECURE_TRANSPORT_DECISION.md](SECURE_TRANSPORT_DECISION.md) for the recorded library evaluation and selection requirements.

## Store-and-forward status

The repository contains a message envelope, local persistence, expiry/deduplication logic, and a next-hop selection policy. Version-2 SQLite migration persists per-peer relay attempts, decremented hop counts, attempt counts, retry deadlines, and immediate-hop acceptance state. Version 3 persists a bounded visited-device path in each message and the relay queue uses it to avoid routing back through devices already on that path. This is loop suppression, not authenticated routing: path entries are currently unauthenticated message metadata and can be forged. The router exposes methods to enqueue and recover due relay attempts. These APIs are not yet connected to live TCP peer sessions, and the current wire protocol has no authenticated relay-receipt frame or end-to-end acknowledgement correlation. Therefore, FREElink still does not provide working multi-hop relay.

## Planned layers

1. **Discovery adapters** — BLE and Wi-Fi Direct identify nearby radio candidates.
2. **Authenticated peer identity** — exchange identity keys, verify a fresh handshake transcript, support explicit fingerprint confirmation, and persist peer trust.
3. **Secure session transport** — derive directional session keys from an authenticated ephemeral key exchange; protect every message and control frame; reject replay and plaintext downgrade.
4. **Message protocol** — bind sender, recipient, message ID, expiry, hop count, and protocol version to authenticated message content.
5. **Direct delivery** — make message/ACK state transitions durable and correlate acknowledgements to the authenticated peer and message.
6. **Store-and-forward relay** — persist ingress and forwarding state, retry safely, decrement hop limits durably, and distinguish relay receipt from final delivery.
7. **User experience and reliability** — peer trust UI, connection lifecycle, offline queue, permissions, background constraints, and clear delivery states.
8. **Future exploration** — voice communication and cross-platform support require separate feasibility and architecture work.

## Development sequence

- [x] Native Android application foundation.
- [x] BLE advertise-and-scan implementation.
- [x] Wi-Fi Direct permission handling and peer discovery.
- [x] Wi-Fi Direct connection selection and experimental TCP messaging.
- [x] Local message history, outbox persistence, and direct-link ACK handling.
- [x] Encrypted local message storage and cryptographic helper tests.
- [x] Initial relay-routing policy and model tests.
- [ ] Verify current `main` build and unit tests in GitHub Actions.
- [ ] Select and review a maintained authenticated-transport protocol/library.
- [ ] Implement explicit peer trust and authenticated key exchange.
- [ ] Integrate authenticated encryption for every live TCP frame.
- [ ] Add replay protection, handshake downgrade rejection, and key lifecycle handling.
- [ ] Integrate `PeerSessionRegistry` with authenticated live TCP sessions and implement multi-peer transport.
- [x] Add durable per-peer forwarding-attempt storage, retry deadlines, and persisted hop decrements.
- [x] Persist bounded visited-device paths and exclude visited peers during route selection.
- [ ] Integrate durable relay attempts with authenticated live TCP peer sessions and acknowledgement correlation.
- [ ] Integrate the router with authenticated live peer sessions.
- [ ] Complete two-device direct messaging and three-device relay tests.
- [ ] Validate restart recovery, reconnection, battery use, and Android background restrictions.

## Platform constraints

- A mesh cannot extend beyond the range of participating relay devices.
- Android background execution, nearby-device permissions, and radio behavior vary by OS version and manufacturer.
- Bluetooth LE discovery does not itself provide a high-throughput message channel.
- Wi-Fi Direct is a group-based Android transport, not a general arbitrary multi-hop mesh.
- Android does not allow ordinary apps to silently enable Wi-Fi or Bluetooth on modern Android versions.
- iOS interoperability requires a separate feasibility track; Android Wi-Fi Direct is not a universal cross-platform transport.
