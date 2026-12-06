package net.golistgo.app

import org.junit.Assert.*
import org.junit.Test

class SharingWorkflowTest {

    private val accountA = "account-a"
    private val accountB = "account-b"

    private fun emptyInfo() =
        SharedListInfo(emptyList(), emptyList())

    private fun prepareManagement(
        controller: SharingController,
        accountId: String = accountA
    ) {
        controller.open("online", false, accountId)

        val operation =
            requireNotNull(controller.beginLoad(accountId))

        controller.loaded(operation, emptyInfo())
        controller.finishLoad(operation)
    }

    @Test
    fun cancelDoesNotAuthoriseUpload() {
        val controller = SharingController()

        controller.open("local", true, accountA)

        assertEquals(
            SharingPhase.CONFIRMING,
            controller.phase
        )

        controller.close()

        assertNull(controller.listId)
        assertNull(controller.beginUpload(accountA))
    }

    @Test
    fun authContinuationIsLimitedToSelectedList() {
        val controller = SharingController()

        controller.open("local", true, null)
        assertTrue(controller.awaitAuthentication())

        val workspace = controller.workspaceIdentity

        controller.updateAccount(accountA)

        assertSame(workspace, controller.workspaceIdentity)
        assertEquals(accountA, controller.accountId)

        val operation =
            requireNotNull(controller.beginUpload(accountA))

        assertNull(controller.beginUpload(accountA))

        controller.open("other", true, accountA)
        controller.close()

        assertEquals("local", controller.listId)
        assertTrue(controller.converted(operation))

        assertEquals(
            SharingPhase.MANAGING,
            controller.phase
        )

        controller.close()

        assertEquals(SharingPhase.IDLE, controller.phase)
    }

    @Test
    fun failureCanBeRetriedWithoutInvitingAnyone() {
        val controller = SharingController()

        controller.open("local", true, accountA)

        val operation =
            requireNotNull(controller.beginUpload(accountA))

        controller.failConversion(operation, "Offline")

        assertEquals(SharingPhase.FAILED, controller.phase)
        assertNotNull(controller.beginUpload(accountA))
        assertEquals("", controller.invitationEmail)
    }

    @Test
    fun accessManagementPreventsChangingSharingTarget() {
        val controller = SharingController()

        prepareManagement(controller)

        val operation =
            requireNotNull(controller.beginMutation(accountA))

        assertTrue(controller.busy)

        controller.open("other", false, accountA)

        assertEquals("online", controller.listId)

        controller.finishMutation(operation)

        assertFalse(controller.busy)
        assertTrue(controller.sharedListInfoLoading)

        controller.open("other", false, accountA)

        assertEquals("other", controller.listId)
    }

    @Test
    fun existingOnlineListSkipsConversion() {
        val controller = SharingController()

        controller.open("online", false, accountA)

        assertEquals(
            SharingPhase.MANAGING,
            controller.phase
        )

        assertNull(controller.beginUpload(accountA))
    }

    @Test
    fun onlineWorkspaceRequiresAnAccount() {
        val controller = SharingController()

        controller.open("online", false, null)

        assertNull(controller.listId)
        assertEquals(SharingPhase.IDLE, controller.phase)
    }

    @Test
    fun accountChangeClearsOnlineWorkspace() {
        val controller = SharingController()

        prepareManagement(controller)
        controller.invitationEmail = "example@example.com"

        controller.updateAccount(accountB)

        assertNull(controller.listId)
        assertNull(controller.sharedListInfo)
        assertNull(controller.workspaceIdentity)
        assertEquals("", controller.invitationEmail)
        assertFalse(controller.busy)
    }

    @Test
    fun oldLoadCannotPopulateReopenedList() {
        val controller = SharingController()

        controller.open("online", false, accountA)

        val old =
            requireNotNull(controller.beginLoad(accountA))

        controller.close()
        controller.open("online", false, accountA)

        val current =
            requireNotNull(controller.beginLoad(accountA))

        controller.loaded(old, emptyInfo())
        controller.loadFailed(old, "Old error")
        controller.finishLoad(old)

        assertNull(controller.sharedListInfo)
        assertNull(controller.sharedListInfoError)
        assertTrue(controller.sharedListInfoLoading)

        controller.loaded(current, emptyInfo())
        controller.finishLoad(current)

        assertNotNull(controller.sharedListInfo)
        assertFalse(controller.sharedListInfoLoading)
    }

    @Test
    fun olderLoadCannotClearNewerLoadingState() {
        val controller = SharingController()

        controller.open("online", false, accountA)

        val old =
            requireNotNull(controller.beginLoad(accountA))

        val current =
            requireNotNull(controller.beginLoad(accountA))

        controller.finishLoad(old)

        assertTrue(controller.sharedListInfoLoading)

        controller.finishLoad(current)

        assertFalse(controller.sharedListInfoLoading)
    }

    @Test
    fun oldMutationCannotCompleteNewAccountOperation() {
        val controller = SharingController()

        prepareManagement(controller)

        val old =
            requireNotNull(controller.beginMutation(accountA))

        controller.updateAccount(accountB)
        prepareManagement(controller, accountB)

        val current =
            requireNotNull(controller.beginMutation(accountB))

        controller.invitationEmail = "new@example.com"

        controller.mutationFeedback(
            old,
            FeedbackMessage(
                "Old result",
                FeedbackSeverity.SUCCESS
            ),
            clearEmail = true
        )

        controller.finishMutation(old)

        assertTrue(controller.busy)
        assertNull(controller.sharingFeedback)
        assertEquals(
            "new@example.com",
            controller.invitationEmail
        )

        controller.finishMutation(current)

        assertFalse(controller.busy)
    }

    @Test
    fun mutationRequiresFreshSharingInformation() {
        val controller = SharingController()

        prepareManagement(controller)

        val operation =
            requireNotNull(controller.beginMutation(accountA))

        controller.finishMutation(operation)

        assertNull(controller.beginMutation(accountA))

        val refresh =
            requireNotNull(controller.beginLoad(accountA))

        controller.loaded(refresh, emptyInfo())
        controller.finishLoad(refresh)

        assertNotNull(controller.beginMutation(accountA))
    }

    @Test
    fun oldConversionCannotCompleteNewConversion() {
        val controller = SharingController()

        controller.open("local", true, accountA)

        val old =
            requireNotNull(controller.beginUpload(accountA))

        controller.updateAccount(accountB)
        controller.open("local", true, accountB)

        val current =
            requireNotNull(controller.beginUpload(accountB))

        assertFalse(controller.converted(old))

        controller.failConversion(old, "Old failure")

        assertEquals(
            SharingPhase.UPLOADING,
            controller.phase
        )

        assertTrue(controller.busy)
        assertTrue(controller.converted(current))
    }

    @Test
    fun cancelledAuthenticationCannotResumeReopenedList() {
        val controller = SharingController()

        controller.open("local", true, accountA)
        controller.awaitAuthentication()

        val old = controller.workspaceIdentity

        controller.close()
        controller.open("local", true, accountA)
        controller.awaitAuthentication()

        assertFalse(
            controller.isWorkspace(old, accountA)
        )

        controller.failAuthentication(
            old,
            accountA,
            "Old failure"
        )

        assertEquals(
            SharingPhase.AUTHENTICATING,
            controller.phase
        )

        assertNull(controller.error)
    }

    @Test
    fun accountSwitchInvalidatesAuthenticatedContinuation() {
        val controller = SharingController()

        controller.open("local", true, accountA)
        controller.awaitAuthentication()

        controller.updateAccount(accountB)

        assertNull(controller.listId)
        assertEquals(SharingPhase.IDLE, controller.phase)
    }

    @Test
    fun invalidatedWorkspaceRejectsOutstandingOperations() {
        val controller = SharingController()

        prepareManagement(controller)

        val operation =
            requireNotNull(controller.beginMutation(accountA))

        controller.invalidate()
        controller.finishMutation(operation)

        assertNull(controller.listId)
        assertNull(controller.sharedListInfo)
        assertFalse(controller.busy)
        assertFalse(controller.sharedListInfoLoading)
    }

    @Test
    fun mutationCompletionExplicitlyRequestsRefresh() {
        val controller = SharingController()

        prepareManagement(controller)

        val generation = controller.sharingReloadGeneration

        val operation =
            requireNotNull(controller.beginMutation(accountA))

        controller.finishMutation(operation)

        assertEquals(
            generation + 1,
            controller.sharingReloadGeneration
        )

        assertTrue(controller.sharedListInfoLoading)

        // Repeated completion must not request another refresh.
        controller.finishMutation(operation)

        assertEquals(
            generation + 1,
            controller.sharingReloadGeneration
        )
    }

    @Test
    fun obsoleteMutationCannotRequestRefresh() {
        val controller = SharingController()

        prepareManagement(controller)

        val old =
            requireNotNull(controller.beginMutation(accountA))

        controller.updateAccount(accountB)
        prepareManagement(controller, accountB)

        val generation = controller.sharingReloadGeneration

        controller.finishMutation(old)

        assertEquals(
            generation,
            controller.sharingReloadGeneration
        )

        assertFalse(controller.sharedListInfoLoading)
    }
}
