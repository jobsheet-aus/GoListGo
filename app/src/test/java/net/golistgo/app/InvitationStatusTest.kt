package net.golistgo.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class InvitationStatusTest {

    private val invitation = SentInvitationSummary(
        id = "invitation",
        invitedEmail = "recipient@example.com",
        expiresAt = "2026-12-12T10:00:00Z"
    )

    @Test
    fun invitationRemainsActiveBeforeExpiry() {
        assertFalse(
            invitation.isExpired(
                Instant.parse("2026-12-12T09:59:59Z")
            )
        )
    }

    @Test
    fun invitationExpiresAtExactBoundary() {
        assertTrue(
            invitation.isExpired(
                Instant.parse("2026-12-12T10:00:00Z")
            )
        )
    }

    @Test
    fun invitationRemainsExpiredAfterBoundary() {
        assertTrue(
            invitation.isExpired(
                Instant.parse("2026-12-13T10:00:00Z")
            )
        )
    }

    @Test
    fun emailHasNotBeenAttempted() {
        assertEquals(
            InvitationEmailStatus.NOT_ATTEMPTED,
            invitation.emailStatus
        )
    }

    @Test
    fun attemptedEmailWithoutSuccessIsUnconfirmed() {
        val result = invitation.copy(
            emailAttemptedAt = "2026-12-05T10:00:00Z"
        )

        assertEquals(
            InvitationEmailStatus.UNCONFIRMED,
            result.emailStatus
        )
    }

    @Test
    fun successfulEmailIsAccepted() {
        val result = invitation.copy(
            emailAttemptedAt = "2026-12-05T10:00:00Z",
            emailSentAt = "2026-12-05T10:00:01Z"
        )

        assertEquals(
            InvitationEmailStatus.ACCEPTED,
            result.emailStatus
        )
    }

    @Test
    fun laterUnconfirmedResendSupersedesEarlierSuccess() {
        val result = invitation.copy(
            emailAttemptedAt = "2026-12-05T11:00:00Z",
            emailSentAt = "2026-12-05T10:00:01Z"
        )

        assertEquals(
            InvitationEmailStatus.UNCONFIRMED,
            result.emailStatus
        )
    }

    @Test
    fun equalAttemptAndSuccessTimestampsAreAccepted() {
        val result = invitation.copy(
            emailAttemptedAt = "2026-12-05T10:00:00Z",
            emailSentAt = "2026-12-05T10:00:00Z"
        )

        assertEquals(
            InvitationEmailStatus.ACCEPTED,
            result.emailStatus
        )
    }

    @Test
    fun equivalentTimezoneOffsetsCompareCorrectly() {
        val result = invitation.copy(
            emailAttemptedAt = "2026-12-05T10:00:00Z",
            emailSentAt = "2026-12-05T20:30:00+10:30"
        )

        assertEquals(
            InvitationEmailStatus.ACCEPTED,
            result.emailStatus
        )
    }
}