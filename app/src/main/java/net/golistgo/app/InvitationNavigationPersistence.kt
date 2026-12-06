package net.golistgo.app

import android.os.Bundle

/**
 * Android saved-instance-state representation of invitation navigation.
 *
 * Only navigation metadata is saved. Account data and invitations
 * are reloaded through their authoritative repositories.
 */
internal fun saveInvitationNavigation(
    state: InvitationNavigationState
): Bundle = Bundle().apply {
    putString("account_id", state.accountId)
    putString("workspace", state.workspace?.name)
    putString("target_id", state.targetedInvitationId)
    putBoolean("has_email_link", state.emailLink != null)
    putString("email_link_id", state.emailLink?.id)
    putLong("generation", state.generation)
}

internal fun restoreInvitationNavigation(
    bundle: Bundle?
): InvitationNavigationState {
    if (bundle == null) return InvitationNavigationState()

    val workspace = InvitationWorkspace.entries.firstOrNull {
        it.name == bundle.getString("workspace")
    }

    return InvitationNavigationState(
        accountId = bundle.getString("account_id"),
        workspace = workspace,
        targetedInvitationId = normaliseInvitationId(
            bundle.getString("target_id")
        ),
        emailLink = if (bundle.getBoolean("has_email_link")) {
            InvitationLink(
                normaliseInvitationId(
                    bundle.getString("email_link_id")
                )
            )
        } else {
            null
        },
        generation = bundle.getLong("generation")
    )
}

internal fun saveNotificationRoute(
    route: SharingNotificationRoute?
): Bundle? = route?.let {
    Bundle().apply {
        putString("event_type", it.eventType)
        putString("recipient_id", it.recipientUserId)
        putString("list_id", it.listId)
        putString("invitation_id", it.invitationId)
    }
}

internal fun restoreNotificationRoute(
    bundle: Bundle?
): SharingNotificationRoute? {
    if (bundle == null) return null

    return SharingNotificationRoute(
        eventType = bundle.getString("event_type") ?: return null,
        recipientUserId =
            bundle.getString("recipient_id") ?: return null,
        listId = bundle.getString("list_id") ?: return null,
        invitationId = bundle.getString("invitation_id")
    )
}
