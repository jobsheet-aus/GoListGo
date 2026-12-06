
package net.golistgo.app

import org.junit.Assert.assertEquals
import org.junit.Test

class AccountDeletionResultTest {

    @Test
    fun acceptsExplicitSuccessfulDeletion() {
        assertEquals(
            AccountDeletionResult.DELETED,
            interpretAccountDeletionResponse(
                true,
                """{"deleted":true}"""
            )
        )
    }

    @Test
    fun rejectsExplicitFalseDeletion() {
        assertEquals(
            AccountDeletionResult.UNCONFIRMED,
            interpretAccountDeletionResponse(
                true,
                """{"deleted":false}"""
            )
        )
    }

    @Test
    fun rejectsStringInsteadOfBoolean() {
        assertEquals(
            AccountDeletionResult.UNCONFIRMED,
            interpretAccountDeletionResponse(
                true,
                """{"deleted":"true"}"""
            )
        )
    }

    @Test
    fun rejectsMissingDeletionConfirmation() {
        assertEquals(
            AccountDeletionResult.UNCONFIRMED,
            interpretAccountDeletionResponse(
                true,
                """{}"""
            )
        )
    }

    @Test
    fun rejectsMalformedResponse() {
        assertEquals(
            AccountDeletionResult.UNCONFIRMED,
            interpretAccountDeletionResponse(
                true,
                "invalid response"
            )
        )
    }

    @Test
    fun rejectsUnexpectedResponseType() {
        assertEquals(
            AccountDeletionResult.UNCONFIRMED,
            interpretAccountDeletionResponse(
                true,
                """[{"deleted":true}]"""
            )
        )
    }

    @Test
    fun rejectsEmptyResponse() {
        assertEquals(
            AccountDeletionResult.UNCONFIRMED,
            interpretAccountDeletionResponse(true, "")
        )
    }

    @Test
    fun recognisesIncompleteAccountRemoval() {
        assertEquals(
            AccountDeletionResult.ACCOUNT_REMOVAL_INCOMPLETE,
            interpretAccountDeletionResponse(
                false,
                """{"code":"ACCOUNT_REMOVAL_INCOMPLETE"}"""
            )
        )
    }

    @Test
    fun recognisesUnconfirmedCleanup() {
        assertEquals(
            AccountDeletionResult.UNCONFIRMED,
            interpretAccountDeletionResponse(
                false,
                """{"code":"CLEANUP_FAILED"}"""
            )
        )
    }

    @Test
    fun recognisesUnconfirmedDeletion() {
        assertEquals(
            AccountDeletionResult.UNCONFIRMED,
            interpretAccountDeletionResponse(
                false,
                """{"code":"DELETION_UNCONFIRMED"}"""
            )
        )
    }

    @Test
    fun rejectsUnknownErrorCode() {
        assertEquals(
            AccountDeletionResult.UNCONFIRMED,
            interpretAccountDeletionResponse(
                false,
                """{"code":"UNKNOWN_ERROR"}"""
            )
        )
    }

    @Test
    fun unsuccessfulHttpResponseCannotConfirmDeletion() {
        assertEquals(
            AccountDeletionResult.UNCONFIRMED,
            interpretAccountDeletionResponse(
                false,
                """{"deleted":true}"""
            )
        )
    }
}
