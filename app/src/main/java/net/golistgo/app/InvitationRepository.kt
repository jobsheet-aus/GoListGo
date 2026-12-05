package net.golistgo.app

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.functions.functions
import io.github.jan.supabase.postgrest.postgrest
import io.ktor.client.call.body
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonIgnoreUnknownKeys
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@OptIn(ExperimentalSerializationApi::class)
@JsonIgnoreUnknownKeys
@Serializable
data class PendingInvitation(
    val id: String,

    @SerialName("list_id")
    val listId: String,

    @SerialName("invited_by")
    val invitedBy: String,

    val role: String = "member",

    @SerialName("list_name")
    val listName: String,

    @SerialName("list_kind")
    val listKind: String,

    @SerialName("inviter_display_name")
    val inviterDisplayName: String,

    @SerialName("inviter_email")
    val inviterEmail: String? = null,

    @SerialName("expires_at")
    val expiresAt: String
)

@OptIn(ExperimentalSerializationApi::class)
@JsonIgnoreUnknownKeys
@Serializable
data class InvitationDeliveryResult(
    val invitationId: String,
    val email: String,
    val listId: String,
    val expiresAt: String,
    val emailAccepted: Boolean,
    val emailStatusRecorded: Boolean,
    val pushTargets: Int,
    val pushSent: Int
)

@OptIn(ExperimentalSerializationApi::class)
@JsonIgnoreUnknownKeys
@Serializable
data class BlockedSender(
    @SerialName("sender_id")
    val senderId: String,

    @SerialName("sender_email")
    val senderEmail: String?,

    @SerialName("sender_display_name")
    val senderDisplayName: String?,

    @SerialName("created_at")
    val createdAt: String
)

class InvitationRepository(
    private val client: SupabaseClient = GoListGoSupabase.client
) {
    suspend fun sendInvitation(
        listId: String,
        email: String,
        resendInvitationId: String? = null
    ): InvitationDeliveryResult {
        return client.functions.invoke(
            function = "invite-list",
            body = buildJsonObject {
                put("listId", listId)
                put("email", email.trim())

                if (resendInvitationId != null) {
                    put("resendInvitationId", resendInvitationId)
                }
            }
        ).body<InvitationDeliveryResult>()
    }

    suspend fun loadPendingInvitations(): List<PendingInvitation> {
        return client.postgrest
            .rpc("get_my_pending_invitations")
            .decodeList<PendingInvitation>()
    }

    suspend fun acceptInvitation(
        invitationId: String
    ): String {
        return client.postgrest
            .rpc(
                function = "accept_list_invitation",
                parameters = buildJsonObject {
                    put("target_invitation_id", invitationId)
                }
            )
            .decodeAs<String>()
    }

    suspend fun declineInvitation(
        invitationId: String
    ): String {
        return client.postgrest
            .rpc(
                function = "decline_list_invitation",
                parameters = buildJsonObject {
                    put("target_invitation_id", invitationId)
                }
            )
            .decodeAs<String>()
    }

    suspend fun blockSender(invitationId: String) {
        client.postgrest.rpc(
            function = "block_invitation_sender",
            parameters = buildJsonObject {
                put("target_invitation_id", invitationId)
            }
        )
    }

    suspend fun loadBlockedSenders(): List<BlockedSender> {
        return client.postgrest
            .rpc("get_my_invitation_blocks")
            .decodeList<BlockedSender>()
    }

    suspend fun unblockSender(senderId: String) {
        client.postgrest.rpc(
            function = "unblock_invitation_sender",
            parameters = buildJsonObject {
                put("target_sender_id", senderId)
            }
        )
    }
}