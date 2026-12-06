
package net.golistgo.app

import org.junit.Assert.*
import org.junit.Test

class EmailVerificationControllerTest {
    @Test fun restoresVerificationAfterRecreation() {
        var saved: String? = null
        val original = EmailVerificationController(saved) { saved = it }
        original.awaitCode(" person@example.com ")
        val restored = EmailVerificationController(saved) { saved = it }
        assertEquals("person@example.com", restored.pendingEmail)
    }

    @Test fun clearingVerificationRemovesPersistedTarget() {
        var saved: String? = "person@example.com"
        val controller = EmailVerificationController(saved) { saved = it }
        controller.clear()
        assertNull(saved)
        assertNull(EmailVerificationController(saved) { saved = it }.pendingEmail)
    }

    @Test fun changingTargetReplacesPreviousEmail() {
        var saved: String? = "first@example.com"
        val controller = EmailVerificationController(saved) { saved = it }
        controller.awaitCode("second@example.com")
        assertEquals("second@example.com", saved)
        assertEquals(saved, controller.pendingEmail)
    }

    @Test fun closingSharingDoesNotClearVerificationOrAuthoriseUpload() {
        val verification = EmailVerificationController(null) {}
        val sharing = SharingController()

        sharing.open(
            "local-list",
            local = true,
            accountId = null
        )

        assertTrue(sharing.awaitAuthentication())

        verification.awaitCode("person@example.com")
        sharing.close()

        assertEquals("person@example.com", verification.pendingEmail)
        assertNull(sharing.listId)
        assertNull(sharing.workspaceIdentity)

        sharing.updateAccount("authenticated-account")

        assertEquals("authenticated-account", sharing.accountId)
        assertEquals(SharingPhase.IDLE, sharing.phase)
        assertNull(sharing.listId)
        assertNull(sharing.beginUpload("authenticated-account"))
        assertFalse(sharing.busy)
    }
}
