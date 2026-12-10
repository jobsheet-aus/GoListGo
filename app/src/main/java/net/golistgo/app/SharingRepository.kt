package net.golistgo.app

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonIgnoreUnknownKeys
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant

data class SharedListMember(
    val userId: String,
    val displayName: String,
    val role: String,
    val email: String? = null
)

enum class InvitationEmailStatus {
    NOT_ATTEMPTED,
    ACCEPTED,
    UNCONFIRMED
}

data class SentInvitationSummary(
    val id: String,
    val invitedEmail: String,
    val expiresAt: String,
    val emailAttemptedAt: String? = null,
    val emailSentAt: String? = null
) {
    fun isExpired(now: Instant = Instant.now()): Boolean {
        return !Instant.parse(expiresAt).isAfter(now)
    }

    val emailStatus: InvitationEmailStatus
        get() {
            val attempted = emailAttemptedAt?.let(Instant::parse)
            val sent = emailSentAt?.let(Instant::parse)

            return when {
                sent != null &&
                    (attempted == null || !sent.isBefore(attempted)) ->
                    InvitationEmailStatus.ACCEPTED

                attempted != null ->
                    InvitationEmailStatus.UNCONFIRMED

                else ->
                    InvitationEmailStatus.NOT_ATTEMPTED
            }
        }
}

data class SharedListInfo(
    val members: List<SharedListMember>,
    val pendingInvitations: List<SentInvitationSummary>
)

@OptIn(ExperimentalSerializationApi::class)
@JsonIgnoreUnknownKeys
@Serializable
private data class SharedListMemberRow(
    @SerialName("list_id")
    val listId: String,

    @SerialName("user_id")
    val userId: String,

    val role: String,

    @SerialName("removed_at")
    val removedAt: String? = null
)

@OptIn(ExperimentalSerializationApi::class)
@JsonIgnoreUnknownKeys
@Serializable
private data class SentInvitationRow(
    val id: String,

    @SerialName("invited_email")
    val invitedEmail: String,

    @SerialName("expires_at")
    val expiresAt: String,

    @SerialName("email_attempted_at")
    val emailAttemptedAt: String? = null,

    @SerialName("email_sent_at")
    val emailSentAt: String? = null,

    @SerialName("created_at")
    val createdAt: String,

    @SerialName("accepted_at")
    val acceptedAt: String? = null,

    @SerialName("cancelled_at")
    val cancelledAt: String? = null
)

@OptIn(ExperimentalSerializationApi::class)
@JsonIgnoreUnknownKeys
@Serializable
private data class OwnerMemberEmailRow(
    @SerialName("user_id")
    val userId: String,

    val email: String?
)

@OptIn(ExperimentalSerializationApi::class)
@JsonIgnoreUnknownKeys
@Serializable
internal data class ListNotificationResult(
    val status: String,

    @SerialName("recipient_count")
    val recipientCount: Int
)

class SharingRepository(
    private val profileRepository: ProfileRepository,
    private val client: SupabaseClient = GoListGoSupabase.client
) {
    private fun requireCurrentAccount(accountId: String) {
        check(client.auth.currentSessionOrNull()?.user?.id == accountId) {
            "Account changed"
        }
    }

    internal suspend fun notifyListMembers(
        accountId: String,
        listId: String,
        requestId: String
    ): ListNotificationResult {
        requireCurrentAccount(accountId)

        val result = client.postgrest.rpc(
            function = "notify_list_members",
            parameters = buildJsonObject {
                put("target_account_id", accountId)
                put("target_list_id", listId)
                put("target_request_id", requestId)
            }
        ).decodeAs<ListNotificationResult>()

        requireCurrentAccount(accountId)

        return result
    }

    suspend fun cancelInvitation(
        listId: String,
        invitationId: String
    ) {
        client.postgrest.rpc(
            function = "cancel_list_invitation",
            parameters = buildJsonObject {
                put("target_list_id", listId)
                put("target_invitation_id", invitationId)
            }
        )
    }

    suspend fun removeMember(
        listId: String,
        userId: String
    ) {
        client.postgrest.rpc(
            function = "remove_list_member",
            parameters = buildJsonObject {
                put("target_list_id", listId)
                put("target_user_id", userId)
            }
        )
    }

    suspend fun loadSharedListInfo(
        listId: String
    ): SharedListInfo {
        val accountId =
            client.auth.currentSessionOrNull()?.user?.id
                ?: error("Not signed in")

        val memberRows = client
            .from("list_members")
            .select {
                filter {
                    eq("list_id", listId)
                }
            }
            .decodeList<SharedListMemberRow>()
            .filter { it.removedAt == null }

        requireCurrentAccount(accountId)

        val profiles = profileRepository.loadProfiles(
            memberRows.map { it.userId }.toSet()
        )

        requireCurrentAccount(accountId)

        val currentUserIsOwner = memberRows.any {
            it.userId == accountId && it.role == "owner"
        }

        val ownerMemberEmails =
            if (currentUserIsOwner) {
                client.postgrest
                    .rpc(
                        function = "get_owner_list_member_emails",
                        parameters = buildJsonObject {
                            put("target_list_id", listId)
                        }
                    )
                    .decodeList<OwnerMemberEmailRow>()
                    .associate { it.userId to it.email }
            } else {
                emptyMap()
            }

        requireCurrentAccount(accountId)

        val members = memberRows
            .map { member ->
                SharedListMember(
                    userId = member.userId,
                    displayName = profiles[member.userId]?.displayName
                        ?: "Unknown member",
                    role = member.role,
                    email = ownerMemberEmails[member.userId]
                )
            }
            .sortedWith(
                compareBy<SharedListMember> {
                    if (it.role == "owner") 0 else 1
                }.thenBy {
                    it.displayName.lowercase()
                }
            )

        val pendingInvitations =
            if (currentUserIsOwner) {
                client
                    .from("list_invitations")
                    .select {
                        filter {
                            eq("list_id", listId)
                        }
                    }
                    .decodeList<SentInvitationRow>()
                    .filter {
                        it.acceptedAt == null &&
                            it.cancelledAt == null
                    }
                    .sortedBy {
                        Instant.parse(it.createdAt)
                    }
                    .map {
                        SentInvitationSummary(
                            id = it.id,
                            invitedEmail = it.invitedEmail,
                            expiresAt = it.expiresAt,
                            emailAttemptedAt = it.emailAttemptedAt,
                            emailSentAt = it.emailSentAt
                        )
                    }
            } else {
                emptyList()
            }

        requireCurrentAccount(accountId)

        return SharedListInfo(
            members = members,
            pendingInvitations = pendingInvitations
        )
    }
}