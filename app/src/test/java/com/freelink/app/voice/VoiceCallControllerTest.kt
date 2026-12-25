package com.freelink.app.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCallControllerTest {
    private class FakeTransport(
        override var isAuthenticatedAndEncrypted: Boolean = true
    ) : SecureVoiceCallTransport {
        val controls = mutableListOf<VoiceCallControlFrame>()
        val media = mutableListOf<ByteArray>()
        override fun sendControl(frame: VoiceCallControlFrame) { controls += frame }
        override fun sendMedia(encodedFrame: ByteArray) { media += encodedFrame }
    }

    private class FakeAudio : VoiceAudioSession {
        var starts = 0
        var stops = 0
        var closes = 0
        var failStart = false
        val played = mutableListOf<ByteArray>()
        override fun start() { starts++; if (failStart) error("audio unavailable") }
        override fun stop() { stops++ }
        override fun playFrame(pcm16Mono16Khz: ByteArray): Boolean {
            played += pcm16Mono16Khz.copyOf()
            return true
        }
        override fun close() { closes++ }
    }

    private class FakeListener : VoiceCallController.Listener {
        val snapshots = mutableListOf<VoiceCallSnapshot>()
        val errors = mutableListOf<String>()
        override fun onCallChanged(snapshot: VoiceCallSnapshot) { snapshots += snapshot }
        override fun onCallError(message: String) { errors += message }
    }

    private fun controller(secure: Boolean = true): Triple<VoiceCallController, FakeTransport, FakeAudio> {
        val transport = FakeTransport(secure)
        val audio = FakeAudio()
        return Triple(VoiceCallController(transport, audio, FakeListener()), transport, audio)
    }

    @Test
    fun outgoingCallConnectsOnlyAfterMatchingPeerAccepts() {
        val (controller, transport, audio) = controller()
        val callId = controller.startOutgoing("peer-b")

        assertEquals(VoiceCallState.OUTGOING_RINGING, controller.currentCall().state)
        assertEquals(VoiceCallControlFrame.Type.INVITE, transport.controls.single().type)
        assertTrue(controller.onRemoteControl("peer-b", VoiceCallControlFrame(VoiceCallControlFrame.Type.ACCEPT, callId)))
        assertEquals(VoiceCallState.CONNECTED, controller.currentCall().state)
        assertEquals(1, audio.starts)
        assertFalse(controller.onRemoteControl("peer-c", VoiceCallControlFrame(VoiceCallControlFrame.Type.HANG_UP, callId)))
        assertTrue(controller.hangUp())
        assertEquals(VoiceCallState.ENDED, controller.currentCall().state)
        assertEquals(1, audio.stops)
    }

    @Test
    fun incomingCallMustBeAcceptedAndCanBeRejected() {
        val (controller, transport, audio) = controller()
        val invite = VoiceCallControlFrame(VoiceCallControlFrame.Type.INVITE, "call-123")

        assertTrue(controller.onRemoteControl("peer-a", invite))
        assertEquals(VoiceCallState.INCOMING_RINGING, controller.currentCall().state)
        assertTrue(controller.acceptIncoming())
        assertEquals(VoiceCallControlFrame.Type.ACCEPT, transport.controls.last().type)
        assertEquals(VoiceCallState.CONNECTED, controller.currentCall().state)
        assertEquals(1, audio.starts)
    }

    @Test
    fun incomingCallCanBeRejectedWithoutStartingAudio() {
        val (controller, transport, audio) = controller()
        assertTrue(controller.onRemoteControl("peer-a", VoiceCallControlFrame(VoiceCallControlFrame.Type.INVITE, "call-456")))
        assertTrue(controller.rejectIncoming())
        assertEquals(VoiceCallControlFrame.Type.REJECT, transport.controls.last().type)
        assertEquals(VoiceCallState.ENDED, controller.currentCall().state)
        assertEquals(0, audio.starts)
    }

    @Test
    fun mediaIsBoundToCallPeerSequenceAndMuteState() {
        val (controller, transport, audio) = controller()
        val callId = controller.startOutgoing("peer-b")
        controller.onRemoteControl("peer-b", VoiceCallControlFrame(VoiceCallControlFrame.Type.ACCEPT, callId))
        val pcm = ByteArray(VoiceMediaFrame.PCM_FRAME_BYTES) { 7 }

        controller.onCapturedAudio(pcm)
        assertEquals(1, transport.media.size)
        assertTrue(controller.setMuted(true))
        controller.onCapturedAudio(pcm)
        assertEquals(1, transport.media.size)

        val incoming = VoiceMediaFrame(callId, 1, pcm).encode()
        assertFalse(controller.onRemoteMedia("peer-c", incoming))
        assertTrue(controller.onRemoteMedia("peer-b", incoming))
        assertEquals(1, audio.played.size)
        assertFalse(controller.onRemoteMedia("peer-b", incoming))
    }

    @Test
    fun insecureTransportCannotStartOrReceiveCalls() {
        val (controller, _, _) = controller(secure = false)
        try {
            controller.startOutgoing("peer-b")
            throw AssertionError("Expected secure transport guard")
        } catch (expected: IllegalStateException) {
            assertNotNull(expected.message)
        }
        assertFalse(controller.onRemoteControl("peer-a", VoiceCallControlFrame(VoiceCallControlFrame.Type.INVITE, "call-789")))
        assertEquals(VoiceCallState.IDLE, controller.currentCall().state)
    }


    @Test
    fun binaryInviteIsDecodedAndAudioFailureRejectsCall() {
        val (controller, transport, audio) = controller()
        audio.failStart = true
        val invite = VoiceCallControlFrame(VoiceCallControlFrame.Type.INVITE, "call-audio-fail")
        assertTrue(controller.onRemoteFrame("peer-a", invite.encode()))
        assertFalse(controller.acceptIncoming())
        assertEquals(VoiceCallControlFrame.Type.REJECT, transport.controls.last().type)
        assertEquals(VoiceCallState.FAILED, controller.currentCall().state)
    }

    @Test
    fun secondIncomingCallGetsBusyWhileOneIsActive() {
        val (controller, transport, _) = controller()
        assertTrue(controller.onRemoteControl("peer-a", VoiceCallControlFrame(VoiceCallControlFrame.Type.INVITE, "call-a")))
        assertFalse(controller.onRemoteControl("peer-c", VoiceCallControlFrame(VoiceCallControlFrame.Type.INVITE, "call-c")))
        assertEquals(VoiceCallControlFrame.Type.BUSY, transport.controls.single().type)
        assertEquals(VoiceCallState.INCOMING_RINGING, controller.currentCall().state)
    }
}
