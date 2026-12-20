package com.freelink.app.data

/**
 * Deterministic call lifecycle model, independent of Android audio and signaling APIs.
 *
 * This is the state/validation layer only. It does not open a microphone, play audio,
 * signal a remote peer, or claim that a call is connected.
 */
class CallSessionStateMachine {
    sealed class State {
        data object Idle : State()
        data class OutgoingRinging(val callId: String, val peerId: String) : State()
        data class IncomingRinging(val callId: String, val peerId: String) : State()
        data class Connecting(val callId: String, val peerId: String) : State()
        data class Active(val callId: String, val peerId: String, val connectedAtMillis: Long) : State()
        data class Ended(val callId: String, val reason: EndReason) : State()
        data class Failed(val callId: String, val reason: String) : State()
    }

    enum class EndReason { LOCAL_HANGUP, REMOTE_HANGUP, REJECTED, CANCELLED }

    @Volatile
    var state: State = State.Idle
        private set

    @Synchronized
    fun startOutgoing(callId: String, peerId: String): Boolean {
        if (state !is State.Idle && state !is State.Ended && state !is State.Failed) return false
        validate(callId, peerId)
        state = State.OutgoingRinging(callId, peerId)
        return true
    }

    @Synchronized
    fun receiveInvite(callId: String, peerId: String): Boolean {
        if (state !is State.Idle && state !is State.Ended && state !is State.Failed) return false
        validate(callId, peerId)
        state = State.IncomingRinging(callId, peerId)
        return true
    }

    @Synchronized
    fun acceptIncoming(): Boolean {
        val current = state as? State.IncomingRinging ?: return false
        state = State.Connecting(current.callId, current.peerId)
        return true
    }

    @Synchronized
    fun onConnected(nowMillis: Long = System.currentTimeMillis()): Boolean {
        val (callId, peerId) = when (val value = state) {
            is State.Connecting -> value.callId to value.peerId
            is State.OutgoingRinging -> value.callId to value.peerId
            else -> return false
        }
        require(nowMillis > 0) { "Connection timestamp must be positive" }
        state = State.Active(callId, peerId, nowMillis)
        return true
    }

    @Synchronized
    fun rejectIncoming(): Boolean {
        val current = state as? State.IncomingRinging ?: return false
        state = State.Ended(current.callId, EndReason.REJECTED)
        return true
    }

    @Synchronized
    fun hangUp(): Boolean {
        val current = state
        val callId = when (current) {
            is State.OutgoingRinging -> current.callId
            is State.IncomingRinging -> current.callId
            is State.Connecting -> current.callId
            is State.Active -> current.callId
            else -> return false
        }
        state = State.Ended(callId, EndReason.LOCAL_HANGUP)
        return true
    }

    @Synchronized
    fun onRemoteHangUp(callId: String): Boolean {
        val currentId = activeCallId() ?: return false
        if (currentId != callId) return false
        state = State.Ended(callId, EndReason.REMOTE_HANGUP)
        return true
    }

    @Synchronized
    fun onFailure(callId: String, reason: String): Boolean {
        val currentId = activeCallId() ?: return false
        if (currentId != callId) return false
        state = State.Failed(callId, reason.take(MAX_FAILURE_REASON_LENGTH).ifBlank { "Call failed" })
        return true
    }

    @Synchronized
    fun reset(): Boolean {
        if (state !is State.Ended && state !is State.Failed) return false
        state = State.Idle
        return true
    }

    private fun activeCallId(): String? = when (val current = state) {
        is State.OutgoingRinging -> current.callId
        is State.IncomingRinging -> current.callId
        is State.Connecting -> current.callId
        is State.Active -> current.callId
        else -> null
    }

    private fun validate(callId: String, peerId: String) {
        require(callId.isNotBlank() && callId.length <= MAX_CALL_ID_LENGTH &&
            !callId.any { it.isISOControl() }) { "Invalid call ID" }
        require(peerId.isNotBlank() && peerId.length <= MessageEnvelope.MAX_IDENTITY_LENGTH &&
            !peerId.any { it.isISOControl() }) { "Invalid peer ID" }
    }

    companion object {
        private const val MAX_CALL_ID_LENGTH = 64
        private const val MAX_FAILURE_REASON_LENGTH = 160
    }
}
