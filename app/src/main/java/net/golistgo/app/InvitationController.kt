package net.golistgo.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal enum class InvitationAction {
    ACCEPT,
    DECLINE,
    BLOCK
}

internal enum class InvitationWorkspace {
    PENDING,
    BLOCKED
}

/**
 * Account-scoped recipient invitation state.
 *
 * All operations are called from the main coroutine context.
 * The mutex serialises network reads and mutations.
 */
internal class InvitationController(
    private val accountId: String?,
    private val repository: InvitationRepository,
    private val currentAccountId: () -> String?
) {
    private val mutex = Mutex()
    private var active = true

    var invitations by mutableStateOf<List<PendingInvitation>>(emptyList())
        private set

    var blockedSenders by mutableStateOf<List<BlockedSender>>(emptyList())
        private set

    var loadingInvitations by mutableStateOf(false)
        private set

    var invitationsLoaded by mutableStateOf(false)
        private set

    var loadingBlockedSenders by mutableStateOf(false)
        private set

    var blockedSendersLoaded by mutableStateOf(false)
        private set

    var busy by mutableStateOf(false)
        private set

    var invitationLoadError by mutableStateOf<FeedbackMessage?>(null)
        private set

    var invitationFeedback by mutableStateOf<FeedbackMessage?>(null)
        private set

    var blockedLoadError by mutableStateOf<FeedbackMessage?>(null)
        private set

    var blockedFeedback by mutableStateOf<FeedbackMessage?>(null)
        private set

    private fun current(): Boolean =
        active &&
            accountId != null &&
            currentAccountId() == accountId

    fun invalidate() {
        active = false
        invitations = emptyList()
        blockedSenders = emptyList()
        invitationsLoaded = false
        blockedSendersLoaded = false
        loadingInvitations = false
        loadingBlockedSenders = false
        busy = false
        invitationLoadError = null
        invitationFeedback = null
        blockedLoadError = null
        blockedFeedback = null
    }

    suspend fun refreshInvitations() = mutex.withLock {
        refreshInvitationsLocked()
    }

    private suspend fun refreshInvitationsLocked() {
        if (!current()) return

        loadingInvitations = true
        invitationLoadError = null

        try {
            val result = repository.loadPendingInvitations()
            if (current()) {
                invitations = result
                invitationsLoaded = true
            }
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            if (current()) {
                invitationsLoaded = false
                invitationLoadError = FeedbackMessage(
                    "Could not load invitations",
                    FeedbackSeverity.ERROR
                )
            }
        } finally {
            if (current()) loadingInvitations = false
        }
    }

    suspend fun refreshBlockedSenders() = mutex.withLock {
        refreshBlockedSendersLocked()
    }

    private suspend fun refreshBlockedSendersLocked() {
        if (!current()) return

        loadingBlockedSenders = true
        blockedLoadError = null

        try {
            val result = repository.loadBlockedSenders()
            if (current()) {
                blockedSenders = result
                blockedSendersLoaded = true
            }
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            if (current()) {
                blockedSendersLoaded = false
                blockedLoadError = FeedbackMessage(
                    "Could not load blocked senders",
                    FeedbackSeverity.ERROR
                )
            }
        } finally {
            if (current()) loadingBlockedSenders = false
        }
    }

    suspend fun act(
        invitationId: String,
        action: InvitationAction,
        reconcileLists: suspend (String?) -> Unit,
        processNotifications: suspend () -> Unit
    ): Boolean {
        if (!current() || busy || loadingInvitations) {
            return false
        }

        return mutex.withLock {
            if (!current() || busy || !invitationsLoaded) {
                return@withLock false
            }

            val invitation = invitations.firstOrNull {
                it.id == invitationId
            } ?: return@withLock false

            busy = true
            invitationFeedback = null

            var succeeded = false
            var acceptedListId: String? = null

            try {
                try {
                    when (action) {
                        InvitationAction.ACCEPT -> {
                            acceptedListId =
                                repository.acceptInvitation(invitationId)
                        }

                        InvitationAction.DECLINE -> {
                            repository.declineInvitation(invitationId)
                        }

                        InvitationAction.BLOCK -> {
                            repository.blockSender(invitationId)
                        }
                    }

                    succeeded = true

                    if (current()) {
                        invitations = invitations.filterNot {
                            it.id == invitationId ||
                                (
                                    action == InvitationAction.BLOCK &&
                                        it.invitedBy == invitation.invitedBy
                                )
                        }

                        invitationFeedback = FeedbackMessage(
                            when (action) {
                                InvitationAction.ACCEPT ->
                                    "Invitation accepted"

                                InvitationAction.DECLINE ->
                                    "Invitation declined"

                                InvitationAction.BLOCK ->
                                    "Sender blocked"
                            },
                            FeedbackSeverity.SUCCESS
                        )

                        if (action == InvitationAction.BLOCK) {
                            blockedSendersLoaded = false
                        }
                    }
                } catch (exception: CancellationException) {
                    throw exception
                } catch (exception: Exception) {
                    if (current()) {
                        invitationFeedback = FeedbackMessage(
                            when (action) {
                                InvitationAction.ACCEPT ->
                                    "Could not confirm invitation acceptance"

                                InvitationAction.DECLINE ->
                                    "Could not confirm invitation decline"

                                InvitationAction.BLOCK ->
                                    "Could not block sender"
                            },
                            FeedbackSeverity.ERROR
                        )
                    }
                }

                if (current() &&
                    action == InvitationAction.ACCEPT
                ) {
                    try {
                        reconcileLists(acceptedListId)
                    } catch (exception: CancellationException) {
                        throw exception
                    } catch (exception: Exception) {
                        if (current()) {
                            invitationFeedback = FeedbackMessage(
                                if (succeeded)
                                    "Invitation accepted, but could not refresh lists"
                                else
                                    "Could not verify invitation outcome",
                                if (succeeded)
                                    FeedbackSeverity.WARNING
                                else
                                    FeedbackSeverity.ERROR
                            )
                        }
                    }
                }

                if (current() && succeeded) {
                    try {
                        processNotifications()
                    } catch (exception: CancellationException) {
                        throw exception
                    } catch (exception: Exception) {
                        // The server mutation remains successful.
                    }
                }

                if (current()) refreshInvitationsLocked()

                succeeded && current()
            } finally {
                if (current()) busy = false
            }
        }
    }

    suspend fun unblock(senderId: String) {
        if (!current() || busy || loadingBlockedSenders) return

        mutex.withLock {
            if (!current() || busy || !blockedSendersLoaded ||
                blockedSenders.none { it.senderId == senderId }
            ) return@withLock

            busy = true
            blockedFeedback = null

            try {
                try {
                    repository.unblockSender(senderId)

                    if (current()) {
                        blockedSenders = blockedSenders.filterNot {
                            it.senderId == senderId
                        }

                        blockedFeedback = FeedbackMessage(
                            "Sender unblocked",
                            FeedbackSeverity.SUCCESS
                        )
                    }
                } catch (exception: CancellationException) {
                    throw exception
                } catch (exception: Exception) {
                    if (current()) {
                        blockedFeedback = FeedbackMessage(
                            "Could not confirm unblock outcome",
                            FeedbackSeverity.ERROR
                        )
                    }
                }

                if (current()) {
                    refreshBlockedSendersLocked()
                    refreshInvitationsLocked()
                }
            } finally {
                if (current()) busy = false
            }
        }
    }
}
