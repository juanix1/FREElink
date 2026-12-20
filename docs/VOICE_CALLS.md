# FREElink voice calls

Status: **audio and protocol foundations only; no network call is implemented**

## Implemented foundations

- A deterministic call lifecycle model covers outgoing/incoming ringing, accept, active, reject, hang-up, remote hang-up, failure, and reset.
- A low-latency Android PCM engine captures and plays 16 kHz mono, 16-bit audio in 20 ms frames (640 bytes per frame).
- Playback buffering is bounded to ten frames; old queued audio is dropped under congestion rather than allowing latency to grow without limit.
- A versioned media-frame codec validates call IDs, sequence numbers, exact PCM frame size, malformed lengths, and trailing bytes.
- A versioned call-control frame codec defines invite, accept, reject, cancel, hang-up, and busy signals with strict call-ID validation.
- A sequence guard rejects duplicate and out-of-order frames for an ordered stream.
- The manifest declares microphone permission. The calling UI must request RECORD_AUDIO at runtime only after the user initiates a call.

The media-frame codec is **not encryption or authentication**. Its output must not be sent over the current plaintext TCP message transport.

## Not implemented

- Wiring call-control frames to a live authenticated peer session and enforcing state-machine transitions on received signals.
- A live encrypted media channel that uses the media-frame codec, per-direction keys, and replay protection.
- Congestion control, jitter buffering, packet-loss concealment, and adaptive bitrate.
- A microphone permission flow, call screen, mute/speaker controls, call timer, and foreground call service.
- Call teardown integrated with Wi-Fi Direct disconnect, peer loss, and app lifecycle.
- Physical-device voice quality, echo, latency, and battery tests.

## Required architecture before enabling calls

1. Complete authenticated peer identity and encrypted transport first. Never stream microphone audio through the current plaintext TCP message protocol.
2. Add a dedicated call-control protocol bound to the authenticated peer session. Every call event must include a random call ID and be rejected when it refers to a stale or different call.
3. Carry audio frames in a separate bounded media channel. Preserve the 20 ms frame boundary and authenticate/encrypt each packet with per-direction keys and monotonically increasing sequence numbers.
4. Add a small jitter buffer and explicit packet-loss handling. Do not let delayed audio accumulate indefinitely.
5. Use Android's voice-communication audio source and audio attributes, and verify routing, echo cancellation, microphone focus, and speaker/earpiece behavior on supported devices.
6. Keep the call alive with a user-visible foreground service while active, with explicit stop and disconnect behavior. Do not claim calls survive force-stop or OEM battery restrictions.
7. Test with at least two compatible phones, then test calls while screen-off, during Wi-Fi Direct reconnects, with radio interruption, and with permission revocation.

## Network and range constraints

Voice calls require a live low-latency route between the two endpoints. A future multi-hop relay cannot simply forward delayed text-style queue entries and still provide a usable call. Voice over a multi-hop route needs a separate latency budget and may be unavailable when links are unstable. No internet, carrier airtime, or mobile data is required only when the participating phones can establish and maintain the local wireless route.
