
package net.golistgo.app

import org.junit.Assert.*
import org.junit.Test

class InvitationNavigationControllerTest {

    private val firstId =
        "10000000-0000-4000-8000-000000000001"

    private val secondId =
        "10000000-0000-4000-8000-000000000002"

    private val accountA = "account-a"
    private val accountB = "account-b"

    @Test
    fun emailLinkSurvivesAuthentication() {
        val navigation = InvitationNavigationController()

        navigation.receiveEmailLink(InvitationLink(firstId))
        navigation.updateAccount(accountA)

        assertEquals(firstId, navigation.state.targetId)
        assertEquals(accountA, navigation.state.accountId)
        assertEquals(
            InvitationWorkspace.PENDING,
            navigation.state.workspace
        )
    }

    @Test
    fun emailLinkSurvivesAccountSwitch() {
        val navigation = InvitationNavigationController()

        navigation.updateAccount(accountA)
        navigation.receiveEmailLink(InvitationLink(firstId))
        navigation.updateAccount(null)
        navigation.updateAccount(accountB)

        assertEquals(firstId, navigation.state.targetId)
        assertEquals(accountB, navigation.state.accountId)
        assertTrue(navigation.state.hasTarget)
    }

    @Test
    fun malformedEmailLinkRemainsDistinguishable() {
        val navigation = InvitationNavigationController()

        navigation.receiveEmailLink(InvitationLink(null))

        assertTrue(navigation.state.hasTarget)
        assertNull(navigation.state.targetId)
    }

    @Test
    fun notificationForAnotherAccountIsIgnored() {
        val navigation = InvitationNavigationController()

        navigation.updateAccount(accountA)
        val before = navigation.state

        assertFalse(
            navigation.receiveNotification(accountB, firstId)
        )

        assertEquals(before, navigation.state)
    }

    @Test
    fun notificationTargetDoesNotSurviveAccountSwitch() {
        val navigation = InvitationNavigationController()

        navigation.updateAccount(accountA)

        assertTrue(
            navigation.receiveNotification(accountA, firstId)
        )

        navigation.updateAccount(accountB)

        assertFalse(navigation.state.hasTarget)
        assertNull(navigation.state.workspace)
    }

    @Test
    fun earlierOperationCannotDismissNewEmailLink() {
        val navigation = InvitationNavigationController()

        navigation.updateAccount(accountA)
        navigation.receiveEmailLink(InvitationLink(firstId))

        val original = navigation.state

        navigation.receiveEmailLink(InvitationLink(secondId))

        assertFalse(
            navigation.completeTarget(
                original.generation,
                accountA
            )
        )

        assertEquals(secondId, navigation.state.targetId)
    }

    @Test
    fun repeatedLinkIsASeparateNavigationEvent() {
        val navigation = InvitationNavigationController()

        navigation.updateAccount(accountA)
        navigation.receiveEmailLink(InvitationLink(firstId))

        val original = navigation.state

        navigation.receiveEmailLink(InvitationLink(firstId))

        assertFalse(
            navigation.completeTarget(
                original.generation,
                accountA
            )
        )

        assertTrue(navigation.state.hasTarget)
    }

    @Test
    fun currentOperationCanDismissItsTarget() {
        val navigation = InvitationNavigationController()

        navigation.updateAccount(accountA)
        navigation.receiveEmailLink(InvitationLink(firstId))

        assertTrue(
            navigation.completeTarget(
                navigation.state.generation,
                accountA
            )
        )

        assertFalse(navigation.state.hasTarget)
        assertEquals(
            InvitationWorkspace.PENDING,
            navigation.state.workspace
        )
    }

    @Test
    fun operationFromPreviousAccountCannotDismissTarget() {
        val navigation = InvitationNavigationController()

        navigation.updateAccount(accountA)
        navigation.receiveEmailLink(InvitationLink(firstId))
        navigation.updateAccount(accountB)

        assertFalse(
            navigation.completeTarget(
                navigation.state.generation,
                accountA
            )
        )

        assertTrue(navigation.state.hasTarget)
    }

    @Test
    fun navigationStateCanBeRestored() {
        val navigation = InvitationNavigationController()

        navigation.updateAccount(accountA)
        navigation.receiveEmailLink(InvitationLink(firstId))
        navigation.openWorkspace(InvitationWorkspace.BLOCKED)

        val restored = InvitationNavigationController(
            navigation.state.copy()
        )

        assertEquals(navigation.state, restored.state)

        restored.updateAccount(accountA)

        assertEquals(navigation.state, restored.state)
    }

    @Test
    fun closingWorkspaceClearsNavigationTarget() {
        val navigation = InvitationNavigationController()

        navigation.updateAccount(accountA)
        navigation.receiveEmailLink(InvitationLink(firstId))
        navigation.closeWorkspace()

        assertNull(navigation.state.workspace)
        assertFalse(navigation.state.hasTarget)
        assertNull(navigation.state.targetId)
    }

    @Test
    fun unchangedAccountDoesNotInvalidateOperation() {
        val navigation = InvitationNavigationController()

        navigation.updateAccount(accountA)
        navigation.receiveEmailLink(InvitationLink(firstId))

        val before = navigation.state

        navigation.updateAccount(accountA)

        assertEquals(before, navigation.state)
    }
}
