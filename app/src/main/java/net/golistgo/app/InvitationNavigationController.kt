
package net.golistgo.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal data class InvitationNavigationState(
    val accountId: String? = null,
    val workspace: InvitationWorkspace? = null,
    val targetedInvitationId: String? = null,
    val emailLink: InvitationLink? = null,
    val generation: Long = 0
) {
    val targetId: String?
        get() = if (emailLink != null) {
            emailLink.id
        } else {
            targetedInvitationId
        }

    val hasTarget: Boolean
        get() = emailLink != null || targetedInvitationId != null
}

/**
 * Authoritative recipient invitation navigation.
 *
 * Incoming email links are independent of authentication.
 * Account-specific workspaces and notification targets are not.
 *
 * All state transitions occur on the main thread.
 */
internal class InvitationNavigationController(
    initialState: InvitationNavigationState =
        InvitationNavigationState()
) {
    var state by mutableStateOf(initialState)
        private set

    fun receiveEmailLink(link: InvitationLink) {
        state = state.copy(
            workspace = InvitationWorkspace.PENDING,
            targetedInvitationId = null,
            emailLink = link,
            generation = state.generation + 1
        )
    }

    fun updateAccount(accountId: String?) {
        if (state.accountId == accountId) return

        state = state.copy(
            accountId = accountId,
            workspace = if (state.emailLink != null) {
                InvitationWorkspace.PENDING
            } else {
                null
            },
            targetedInvitationId = null,
            generation = state.generation + 1
        )
    }

    fun receiveNotification(
        recipientAccountId: String,
        invitationId: String
    ): Boolean {
        if (state.accountId != recipientAccountId) {
            return false
        }

        val target = normaliseInvitationId(invitationId)
            ?: return false

        state = state.copy(
            workspace = InvitationWorkspace.PENDING,
            targetedInvitationId = target,
            emailLink = null,
            generation = state.generation + 1
        )

        return true
    }

    fun openWorkspace(
        workspace: InvitationWorkspace
    ) {
        if (state.accountId == null) return
        if (state.workspace == workspace) return

        state = state.copy(
            workspace = workspace,
            generation = state.generation + 1
        )
    }

    fun dismissTarget(
        expectedGeneration: Long = state.generation
    ): Boolean {
        if (state.generation != expectedGeneration) {
            return false
        }

        state = state.copy(
            targetedInvitationId = null,
            emailLink = null,
            generation = state.generation + 1
        )

        return true
    }

    fun closeWorkspace() {
        state = state.copy(
            workspace = null,
            targetedInvitationId = null,
            emailLink = null,
            generation = state.generation + 1
        )
    }

    fun completeTarget(
        expectedGeneration: Long,
        expectedAccountId: String?
    ): Boolean {
        if (expectedAccountId == null ||
            state.accountId != expectedAccountId ||
            !state.hasTarget
        ) {
            return false
        }

        return dismissTarget(expectedGeneration)
    }
}
