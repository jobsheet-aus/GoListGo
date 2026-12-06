package net.golistgo.app

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.OtpType
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.builtin.OTP
import io.github.jan.supabase.auth.status.SessionStatus
import io.github.jan.supabase.functions.functions
import io.github.jan.supabase.exceptions.RestException
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

data class AuthState(
    val userId: String? = null,
    val email: String? = null,
    val initialized: Boolean = false
) {
    val isSignedIn: Boolean
        get() = userId != null
}

class AuthRepository(
    private val client: SupabaseClient = GoListGoSupabase.client
) {
    val authState: Flow<AuthState> =
        client.auth.sessionStatus.map { status ->
            if (status is SessionStatus.Initializing) {
                AuthState()
            } else {
                currentAuthState(initialized = true)
            }
        }

    fun currentAuthState(
        initialized: Boolean = true
    ): AuthState {
        val session = client.auth.currentSessionOrNull()

        return AuthState(
            userId = session?.user?.id,
            email = session?.user?.email,
            initialized = initialized
        )
    }

    suspend fun requestEmailOtp(email: String) {
        client.auth.signInWith(OTP) {
            this.email = email.trim()
        }
    }

    suspend fun verifyEmailOtp(
        email: String,
        code: String
    ) {
        client.auth.verifyEmailOtp(
            type = OtpType.Email.EMAIL,
            email = email.trim(),
            token = code.trim()
        )
    }

    suspend fun awaitSessionInitialization() {
        client.auth.sessionStatus.first { status ->
            status !is SessionStatus.Initializing
        }
    }

    fun currentUserId(): String? {
        return currentAuthState().userId
    }

    fun currentUserEmail(): String? {
        return currentAuthState().email
    }

    internal suspend fun deleteOnlineAccount(
        accountId: String
    ): AccountDeletionResult {
        val session = checkNotNull(
            client.auth.currentSessionOrNull()
        )

        check(session.user?.id == accountId) {
            "Account changed before deletion"
        }

        return try {
            val response = client.functions.invoke(
                function = "delete-account",
                headers = Headers.build {
                    append(
                        HttpHeaders.Authorization,
                        "Bearer ${session.accessToken}"
                    )
                }
            )

            interpretAccountDeletionResponse(
                successful = response.status.value in 200..299,
                responseBody = response.bodyAsText()
            )
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: RestException) {
            interpretAccountDeletionResponse(
                successful = false,
                responseBody = exception.error
            )
        } catch (_: Exception) {
            AccountDeletionResult.UNCONFIRMED
        }
    }

    suspend fun signOut() {
        try {
            client.auth.signOut()
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: Exception) {
            client.auth.clearSession()
        }
    }

    internal suspend fun clearDeletedAccountSession(
        accountId: String
    ) {
        if (currentUserId() == accountId) {
            client.auth.clearSession()
        }

        check(currentUserId() != accountId) {
            "Deleted account session remains active"
        }
    }
}
