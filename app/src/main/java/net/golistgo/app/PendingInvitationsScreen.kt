package net.golistgo.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun InvitationWorkspaceFrame(
    title: String,
    busy: Boolean,
    loading: Boolean,
    onRefresh: () -> Unit,
    onDone: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    BackHandler {
        if (!busy) onDone()
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f)
                )

                TextButton(
                    enabled = !busy && !loading,
                    onClick = onRefresh
                ) {
                    Text(if (loading) "Refreshing" else "Refresh")
                }

                TextButton(
                    enabled = !busy,
                    onClick = onDone
                ) {
                    Text("Done")
                }
            }

            HorizontalDivider()

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = content
            )
        }
    }
}

@Composable
internal fun PendingInvitationsScreen(
    controller: InvitationController,
    targetedInvitationId: String?,
    invitationLinkPresent: Boolean,
    onDismissTarget: () -> Unit,
    onSwitchAccount: () -> Unit,
    onRefresh: () -> Unit,
    onDone: () -> Unit,
    onAction: (PendingInvitation, InvitationAction) -> Unit,
    onBlockedSenders: () -> Unit
) {
    val invitations = controller.invitations

    val linkedInvitation = invitations.firstOrNull {
        it.id.equals(targetedInvitationId, ignoreCase = true)
    }

    val ordered = if (linkedInvitation != null) {
        listOf(linkedInvitation) +
            invitations.filterNot { it.id == linkedInvitation.id }
    } else {
        invitations
    }

    val canAct = controller.invitationsLoaded &&
        !controller.loadingInvitations &&
        !controller.busy

    var pendingBlock by remember(controller) {
        mutableStateOf<PendingInvitation?>(null)
    }

    pendingBlock?.let { invitation ->
        AlertDialog(
            onDismissRequest = { pendingBlock = null },
            title = { Text("Block sender") },
            text = {
                Text(
                    "Block future invitations from this sender and decline their pending invitations?"
                )
            },
            confirmButton = {
                TextButton(
                    enabled = canAct,
                    onClick = {
                        pendingBlock = null
                        onAction(invitation, InvitationAction.BLOCK)
                    }
                ) {
                    Text("Block sender")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { pendingBlock = null }
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    InvitationWorkspaceFrame(
        title = if (invitations.isEmpty()) {
            "Invitations"
        } else {
            "Invitations (${invitations.size})"
        },
        busy = controller.busy,
        loading = controller.loadingInvitations,
        onRefresh = onRefresh,
        onDone = onDone
    ) {
        if (invitationLinkPresent &&
            (
                targetedInvitationId == null ||
                    (
                        controller.invitationsLoaded &&
                            !controller.loadingInvitations &&
                            linkedInvitation == null
                    )
            )
        ) {
            Feedback(
                FeedbackMessage(
                    "This invitation is unavailable. It may have expired, been resolved, or belong to another email address.",
                    FeedbackSeverity.INFO
                )
            )

            Text(
                "To use another email address, sign out and sign in again.",
                style = MaterialTheme.typography.bodyMedium
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TextButton(
                    enabled = !controller.busy,
                    onClick = onSwitchAccount
                ) {
                    Text("Switch account")
                }

                TextButton(
                    enabled = !controller.busy,
                    onClick = onDismissTarget
                ) {
                    Text("Dismiss")
                }
            }
        }

        controller.invitationLoadError?.let {
            Feedback(it)
        }

        controller.invitationFeedback?.let {
            Feedback(it)
        }

        if (invitations.isEmpty() &&
            controller.invitationLoadError == null
        ) {
            Text(
                if (controller.loadingInvitations ||
                    !controller.invitationsLoaded
                ) {
                    "Loading invitations"
                } else {
                    "No pending invitations"
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        ordered.forEach { invitation ->
            OutlinedCard(
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (invitation.id == linkedInvitation?.id) {
                        Text(
                            "Selected invitation",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    Text(
                        invitation.listName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )

                    Text(
                        when (invitation.listKind) {
                            "SHOPPING" -> "Shopping list"
                            "TODO" -> "To-do list"
                            "DISCUSSION" -> "Discussion list"
                            else -> "List"
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    val senderName = invitation.inviterDisplayName
                        .takeUnless {
                            requiresDisplayName(it)
                        } ?: "a GoListGo user"

                    Text("Invited by $senderName")

                    invitation.inviterEmail
                        ?.takeUnless {
                            it == invitation.inviterDisplayName
                        }
                        ?.let {
                            Text(
                                it,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }

                    Text(
                        "Expires " +
                            formatInvitationDate(invitation.expiresAt),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Row(
                        horizontalArrangement =
                            Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            enabled = canAct,
                            onClick = {
                                onAction(
                                    invitation,
                                    InvitationAction.ACCEPT
                                )
                            }
                        ) {
                            Text("Accept")
                        }

                        OutlinedButton(
                            enabled = canAct,
                            onClick = {
                                onAction(
                                    invitation,
                                    InvitationAction.DECLINE
                                )
                            }
                        ) {
                            Text("Decline")
                        }
                    }

                    TextButton(
                        enabled = canAct,
                        onClick = { pendingBlock = invitation }
                    ) {
                        Text(
                            "Block sender",
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }

        TextButton(
            enabled = !controller.busy,
            onClick = onBlockedSenders
        ) {
            Text("Blocked senders")
        }
    }
}
