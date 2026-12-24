package com.freelink.p2pkitpoc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class P2pKitHopAckTest {
    @Test
    fun jsonRoundTripPreservesReceiptFields() {
        val ack = P2pKitHopAck(
            messageId = "message-123",
            fromPeerId = "peer-b",
            toPeerId = "peer-a",
            finalRecipientAccepted = true,
            receivedAtMillis = System.currentTimeMillis()
        )

        assertEquals(ack, P2pKitHopAck.fromJson(ack.toJson()))
    }

    @Test
    fun receiptMustMatchAuthenticatedPeerAndLocalDevice() {
        val ack = P2pKitHopAck(
            messageId = "message-123",
            fromPeerId = "peer-b",
            toPeerId = "peer-a",
            finalRecipientAccepted = true,
            receivedAtMillis = System.currentTimeMillis()
        )

        assertThrows(IllegalArgumentException::class.java) {
            ack.validateSession("attacker", "peer-a")
        }
        assertThrows(IllegalArgumentException::class.java) {
            ack.validateSession("peer-b", "another-device")
        }
        ack.validateSession("peer-b", "peer-a")
    }

    @Test
    fun unsupportedControlVersionIsRejected() {
        val ack = P2pKitHopAck(
            messageId = "message-123",
            fromPeerId = "peer-b",
            toPeerId = "peer-a",
            finalRecipientAccepted = false,
            receivedAtMillis = System.currentTimeMillis()
        )
        val changed = ack.toJson().replace("\"v\":1", "\"v\":9")

        assertThrows(IllegalArgumentException::class.java) {
            P2pKitHopAck.fromJson(changed)
        }
    }
}
