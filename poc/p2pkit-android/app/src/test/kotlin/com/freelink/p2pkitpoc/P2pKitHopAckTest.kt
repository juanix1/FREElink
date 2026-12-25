package com.freelink.p2pkitpoc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class P2pKitHopAckTest {
    @Test
    fun finalReceiptCanTravelBackOneAuthenticatedHopAtATime() {
        val atRelay = P2pKitHopAck(
            messageId = "message-1",
            fromPeerId = "phone-c",
            toPeerId = "phone-b",
            finalRecipientAccepted = true,
            receivedAtMillis = 100L,
            routePath = listOf("phone-a", "phone-b", "phone-c"),
            finalRecipientId = "phone-c"
        )

        assertEquals(1, atRelay.validateReverseRoute("phone-c", "phone-b"))

        val forwarded = atRelay.copy(
            fromPeerId = "phone-b",
            toPeerId = "phone-a",
            receivedAtMillis = 200L
        )
        assertEquals(0, forwarded.validateReverseRoute("phone-b", "phone-a"))
        assertEquals("phone-c", forwarded.finalRecipientId)
    }

    @Test
    fun acknowledgementRoundTripsItsRouteAndFinalRecipient() {
        val ack = P2pKitHopAck(
            messageId = "message-2",
            fromPeerId = "phone-c",
            toPeerId = "phone-b",
            finalRecipientAccepted = true,
            receivedAtMillis = 300L,
            routePath = listOf("phone-a", "phone-b", "phone-c"),
            finalRecipientId = "phone-c"
        )

        val decoded = P2pKitHopAck.fromJson(ack.toJson())
        assertEquals(ack, decoded)
    }

    @Test
    fun hopReceiptDoesNotClaimFinalDelivery() {
        val ack = P2pKitHopAck(
            messageId = "message-3",
            fromPeerId = "phone-b",
            toPeerId = "phone-a",
            finalRecipientAccepted = false,
            receivedAtMillis = 400L,
            routePath = listOf("phone-a", "phone-b")
        )

        assertNull(ack.finalRecipientId)
        assertFalse(ack.finalRecipientAccepted)
        assertEquals(0, ack.validateReverseRoute("phone-b", "phone-a"))
    }

    @Test
    fun rejectsReceiptFromPeerThatIsNotNextDownstreamHop() {
        val ack = P2pKitHopAck(
            messageId = "message-4",
            fromPeerId = "phone-c",
            toPeerId = "phone-b",
            finalRecipientAccepted = true,
            receivedAtMillis = 500L,
            routePath = listOf("phone-a", "phone-b", "phone-c"),
            finalRecipientId = "phone-c"
        )

        assertThrows(IllegalArgumentException::class.java) {
            ack.validateReverseRoute("unrelated-phone", "phone-b")
        }
    }

    @Test
    fun rejectsFinalRecipientThatDoesNotMatchRouteEnd() {
        assertThrows(IllegalArgumentException::class.java) {
            P2pKitHopAck(
                messageId = "message-5",
                fromPeerId = "phone-c",
                toPeerId = "phone-b",
                finalRecipientAccepted = true,
                receivedAtMillis = 600L,
                routePath = listOf("phone-a", "phone-b", "phone-c"),
                finalRecipientId = "phone-d"
            )
        }
    }

    @Test
    fun routeValidationReturnsFalseForNonOriginRelay() {
        val ack = P2pKitHopAck(
            messageId = "message-6",
            fromPeerId = "phone-c",
            toPeerId = "phone-b",
            finalRecipientAccepted = true,
            receivedAtMillis = 700L,
            routePath = listOf("phone-a", "phone-b", "phone-c"),
            finalRecipientId = "phone-c"
        )
        assertTrue(ack.validateReverseRoute("phone-c", "phone-b") > 0)
    }
}
