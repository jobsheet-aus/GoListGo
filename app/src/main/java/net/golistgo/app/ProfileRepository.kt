package net.golistgo.app

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
@kotlinx.serialization.json.JsonIgnoreUnknownKeys
@Serializable
data class Profile(
    @SerialName("user_id")
    val userId: String,

    @SerialName("display_name")
    val displayName: String
)

@Serializable
private data class ProfileUpsert(
    @SerialName("user_id")
    val userId: String,

    @SerialName("display_name")
    val displayName: String
)

class ProfileRepository(
    private val client: SupabaseClient = GoListGoSupabase.client
) {
    suspend fun loadMyProfile(
        expectedAccountId: String =
            client.auth.currentSessionOrNull()?.user?.id
                ?: error("Not signed in")
    ): Profile? {
        requireCurrentAccount(expectedAccountId)

        val result = client
            .from("profiles")
            .select {
                filter {
                    eq("user_id", expectedAccountId)
                }
            }
            .decodeSingleOrNull<Profile>()

        requireCurrentAccount(expectedAccountId)

        return result
    }

    private fun requireCurrentAccount(accountId: String) {
        check(
            client.auth.currentSessionOrNull()?.user?.id == accountId
        ) {
            "Account changed"
        }
    }

    suspend fun loadProfiles(userIds: Set<String>): Map<String, Profile> {
        if (userIds.isEmpty()) {
            return emptyMap()
        }

        return client
            .from("profiles")
            .select {
                filter {
                    isIn(
                        "user_id",
                        userIds.toList()
                    )
                }
            }
            .decodeList<Profile>()
            .associateBy { profile ->
                profile.userId
            }
    }

    suspend fun saveMyDisplayName(
        displayName: String,
        expectedAccountId: String =
            client.auth.currentSessionOrNull()?.user?.id
                ?: error("Not signed in")
    ): Profile {
        requireCurrentAccount(expectedAccountId)

        val trimmedName = displayName.trim()

        require(!requiresDisplayName(trimmedName)) {
            "Invalid display name"
        }

        val result = client
            .from("profiles")
            .upsert(
                ProfileUpsert(
                    userId = expectedAccountId,
                    displayName = trimmedName
                )
            ) {
                onConflict = "user_id"
                select()
            }
            .decodeSingle<Profile>()

        requireCurrentAccount(expectedAccountId)

        return result
    }
}
