package net.golistgo.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException

internal enum class ProfileStatus {
    INITIALISING,
    SIGNED_OUT,
    LOADING,
    REQUIRED,
    READY,
    ERROR
}

internal data class ProfileState(
    val accountId: String? = null,
    val status: ProfileStatus = ProfileStatus.INITIALISING,
    val profile: Profile? = null,
    val saving: Boolean = false,
    val error: String? = null
)

/**
 * Authoritative account-scoped profile state.
 *
 * Authentication and profile readiness are separate.
 * All state transitions occur on the main thread.
 */
internal class ProfileController(
    private val loadProfile: suspend (String) -> Profile?,
    private val saveDisplayName: suspend (String, String) -> Profile,
    private val currentAccountId: () -> String?
) {
    var state by mutableStateOf(ProfileState())
        private set

    private var activeOperation: Any? = null

    private fun current(
        accountId: String,
        operation: Any
    ): Boolean =
        activeOperation === operation &&
            state.accountId == accountId &&
            currentAccountId() == accountId

    fun isReady(accountId: String?): Boolean =
        accountId != null &&
            state.accountId == accountId &&
            currentAccountId() == accountId &&
            state.status == ProfileStatus.READY

    fun updateAccount(accountId: String?) {
        if (state.accountId == accountId &&
            state.status != ProfileStatus.INITIALISING
        ) return

        activeOperation = null

        state = ProfileState(
            accountId = accountId,
            status = if (accountId == null) {
                ProfileStatus.SIGNED_OUT
            } else {
                ProfileStatus.LOADING
            }
        )
    }

    fun invalidate() {
        activeOperation = null
        state = ProfileState()
    }

    private fun resolvedState(
        accountId: String,
        profile: Profile?
    ): ProfileState {
        check(profile == null || profile.userId == accountId)

        return ProfileState(
            accountId = accountId,
            profile = profile,
            status = if (
                requiresDisplayName(profile?.displayName)
            ) {
                ProfileStatus.REQUIRED
            } else {
                ProfileStatus.READY
            }
        )
    }

    suspend fun refresh(
        accountId: String
    ) {
        if (state.accountId != accountId ||
            currentAccountId() != accountId ||
            activeOperation != null
        ) return

        val operation = Any()
        activeOperation = operation

        state = state.copy(
            status = ProfileStatus.LOADING,
            error = null
        )

        try {
            val result = loadProfile(accountId)

            if (current(accountId, operation)) {
                state = resolvedState(accountId, result)
            }
        } catch (exception: CancellationException) {
            if (current(accountId, operation)) {
                state = ProfileState(
                    accountId = accountId,
                    status = ProfileStatus.ERROR,
                    error = "Profile loading interrupted"
                )
            }

            throw exception
        } catch (exception: Exception) {
            if (current(accountId, operation)) {
                state = ProfileState(
                    accountId = accountId,
                    status = ProfileStatus.ERROR,
                    error = "Could not load online account details"
                )
            }
        } finally {
            if (activeOperation === operation) {
                activeOperation = null
            }
        }
    }

    suspend fun save(
        accountId: String,
        requestedName: String
    ): Boolean {
        val name = requestedName.trim()

        if (state.accountId != accountId ||
            currentAccountId() != accountId ||
            activeOperation != null ||
            state.status !in setOf(
                ProfileStatus.REQUIRED,
                ProfileStatus.READY
            ) ||
            requiresDisplayName(name)
        ) return false

        val operation = Any()
        activeOperation = operation

        state = state.copy(
            saving = true,
            error = null
        )

        try {
            val result = saveDisplayName(accountId, name)

            if (!current(accountId, operation)) {
                return false
            }

            val resolved = resolvedState(accountId, result)

            check(resolved.status == ProfileStatus.READY)

            state = resolved

            return true
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            if (current(accountId, operation)) {
                state = state.copy(
                    error = "Could not save display name"
                )
            }

            return false
        } finally {
            if (activeOperation === operation) {
                activeOperation = null
                state = state.copy(saving = false)
            }
        }
    }
}
