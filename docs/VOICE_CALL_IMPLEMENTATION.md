# FREElink voice-call implementation

## Scope of this stage

The first voice-call path is a **direct one-to-one call over an already connected, fingerprint-trusted P2pKit session**. It is currently exposed in the isolated Android P2pKit PoC, not the production app's legacy Wi-Fi Direct TCP message transport.

The implementation includes:

- A call state machine for outgoing ringing, incoming ringing, connected, ended and failed calls.
- INVITE, ACCEPT, REJECT, CANCEL, HANG_UP and BUSY control frames.
- 16 kHz mono PCM16 microphone capture and speaker playback in 20 ms frames.
- Call-ID, authenticated-peer and monotonically increasing media-sequence checks.
- Local mute/unmute, bounded audio buffering and stale-frame dropping.
- Binary call-control and media frames sent through P2pKit's authenticated encrypted session.

## Security boundary

The voice transport must only be created for a session admitted by the app's trusted fingerprint policy. The P2pKit adapter refuses to send if the caller has not asserted that the session passed this check. Do not connect voice media to TcpMessageTransport: that legacy channel does not authenticate peers or encrypt traffic.

The P2pKit adapter sends control frames through a bounded reliable queue and media frames through a small drop-oldest queue. Dropping old media is preferable to playing speech several seconds late.

## Current limitations

- No multi-hop voice relay. Messages can be stored and forwarded, but real-time microphone frames are not yet routed across intermediate phones.
- No background incoming-call notification or Android foreground-call service.
- No call recovery after session loss, adaptive bitrate, Opus codec, jitter buffer or network-quality controls yet. Calls that are not answered time out after 30 seconds.
- No physical two-phone audio test has been completed.
- The PoC's manual-IP/Wi-Fi Direct setup remains a test harness; this is not yet integrated into the production FREElink app UI or release build.
- The current PCM16 format uses approximately 256 kbit/s before transport overhead.

## Two-phone validation checklist

1. Install the same PoC build on two Android phones.
2. Form a Wi-Fi Direct group and start the secure P2pKit listener on both phones.
3. Exchange the full pairing QR through a trusted channel and pin the other phone's fingerprint.
4. Connect the phones using the host phone's manual IP and P2pKit port.
5. Grant microphone permission on both phones.
6. From phone A, tap **Call connected peer**. Phone B should show an incoming-call state.
7. On phone B, tap **Accept incoming call**. Confirm speech is audible in both directions.
8. Toggle mute on A and verify B no longer hears A; unmute and verify audio returns.
9. Verify reject, cancel and hang-up each end the call on both devices.
10. Disconnect the peer during a call and verify audio stops rather than continuing to capture or play indefinitely.

A green CI build only proves that the code compiles and JVM tests pass. It does not prove microphone permissions, audio routing, latency, echo behaviour or real radio connectivity on physical phones.
