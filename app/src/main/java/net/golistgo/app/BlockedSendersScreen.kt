package net.golistgo.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun BlockedSendersScreen(
    controller: InvitationController,
    onRefresh: () -> Unit,
    onDone: () -> Unit,
    onUnblock: (String) -> Unit
) {
    val canAct = controller.blockedSendersLoaded &&
        !controller.loadingBlockedSenders &&
        !controller.busy

    InvitationWorkspaceFrame(
        title = "Blocked senders",
        busy = controller.busy,
        loading = controller.loadingBlockedSenders,
        onRefresh = onRefresh,
        onDone = onDone
    ) {
        Text(
            "Blocked senders cannot invite you to share lists. Unblocking allows future invitations.",
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        controller.blockedLoadError?.let {
            Feedback(it)
        }

        controller.blockedFeedback?.let {
            Feedback(it)
        }

        if (controller.blockedSenders.isEmpty() &&
            controller.blockedLoadError == null
        ) {
            Text(
                if (controller.loadingBlockedSenders ||
                    !controller.blockedSendersLoaded
                ) {
                    "Loading blocked senders"
                } else {
                    "No blocked senders"
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        controller.blockedSenders.forEach { sender ->
            OutlinedCard(
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            sender.senderDisplayName
                                ?: sender.senderEmail
                                ?: "Unknown sender",
                            fontWeight = FontWeight.Medium
                        )

                        sender.senderEmail
                            ?.takeIf {
                                sender.senderDisplayName != null &&
                                    it != sender.senderDisplayName
                            }
                            ?.let {
                                Text(
                                    it,
                                    style = MaterialTheme
                                        .typography.bodySmall
                                )
                            }
                    }

                    TextButton(
                        enabled = canAct,
                        onClick = {
                            onUnblock(sender.senderId)
                        }
                    ) {
                        Text("Unblock")
                    }
                }
            }
        }
    }
}
