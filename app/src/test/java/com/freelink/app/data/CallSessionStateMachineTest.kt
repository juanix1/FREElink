package com.freelink.app.data

import org.junit.Assert.*
import org.junit.Test

class CallSessionStateMachineTest {
    @Test
    fun outgoingCallCanBecomeActiveAndEnd() {
        val calls = CallSessionStateMachine()
        assertTrue(calls.startOutgoing("call-1", "peer-1"))
        assertTrue(calls.onConnected(1_000L))
        val active = calls.state as CallSessionStateMachine.State.Active
        assertEquals("peer-1", active.peerId)
        assertEquals(1_000L, active.connectedAtMillis)
        assertTrue(calls.hangUp())
        assertEquals(
            CallSessionStateMachine.State.Ended(
                "call-1",
                CallSessionStateMachine.EndReason.LOCAL_HANGUP
            ),
            calls.state
        )
    }

    @Test
    fun incomingCallMustBeAcceptedBeforeConnection() {
        val calls = CallSessionStateMachine()
        assertTrue(calls.receiveInvite("call-2", "peer-2"))
        assertFalse(calls.onConnected(2_000L))
        assertTrue(calls.acceptIncoming())
        assertTrue(calls.onConnected(2_000L))
        assertTrue(calls.onRemoteHangUp("call-2"))
        assertEquals(
            CallSessionStateMachine.State.Ended(
                "call-2",
                CallSessionStateMachine.EndReason.REMOTE_HANGUP
            ),
            calls.state
        )
    }

    @Test
    fun rejectsBusyCallAndWrongCallEvents() {
        val calls = CallSessionStateMachine()
        assertTrue(calls.startOutgoing("call-3", "peer-3"))
        assertFalse(calls.receiveInvite("call-4", "peer-4"))
        assertFalse(calls.onRemoteHangUp("other-call"))
        assertFalse(calls.onFailure("other-call", "failed"))
        assertTrue(calls.hangUp())
    }

    @Test
    fun rejectAndFailureCanBeReset() {
        val calls = CallSessionStateMachine()
        assertTrue(calls.receiveInvite("call-5", "peer-5"))
        assertTrue(calls.rejectIncoming())
        assertTrue(calls.reset())
        assertTrue(calls.startOutgoing("call-6", "peer-6"))
        assertTrue(calls.onFailure("call-6", "network unavailable"))
        assertTrue(calls.reset())
        assertEquals(CallSessionStateMachine.State.Idle, calls.state)
    }

    @Test
    fun validatesCallAndPeerIdentifiers() {
        val calls = CallSessionStateMachine()
        assertThrows(IllegalArgumentException::class.java) {
            calls.startOutgoing("", "peer")
        }
        assertThrows(IllegalArgumentException::class.java) {
            calls.startOutgoing("call", "bad\npeer")
        }
    }

    @Test
    fun terminalStateIsRequiredBeforeReset() {
        val calls = CallSessionStateMachine()
        assertFalse(calls.reset())
        assertTrue(calls.startOutgoing("call-7", "peer-7"))
        assertFalse(calls.reset())
    }
}
