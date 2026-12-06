package net.golistgo.app

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Coordinates authenticated account infrastructure.
 *
 * Authentication determines account availability.
 * Profile readiness is a separate application concern.
 */
internal class AccountCoordinator(
    private val dao: GoListGoDao,
    private val authRepository: AuthRepository,
    private val pushDeviceRepository: PushDeviceRepository,
    private val store: GoListGoStore,
    private val clientInstanceId: String
) {
    private val deletionRecoveryMutex = Mutex()

    suspend fun initialiseAccount(
        accountId: String?,
        restoreSignedOutWorkspace: suspend () -> Unit,
        prepareAccountTransition: (String?) -> Unit,
        rebuildVisibleLists: suspend (String) -> Unit,
        reconcileAccountAccess: suspend (String) -> Unit,
        offerNotificationPermission: () -> Unit
    ): Unit = coroutineScope {
        if (authRepository.currentUserId() != accountId) {
            return@coroutineScope
        }

        prepareAccountTransition(accountId)

        recoverDeletedAccounts()

        if (authRepository.currentUserId() != accountId) {
            return@coroutineScope
        }

        if (
            accountId != null &&
            accountId in store.loadPendingDeletedAccounts()
        ) {
            store.saveActivePushUserId(null)
            return@coroutineScope
        }

        store.saveActivePushUserId(accountId)

        if (accountId == null) {
            try {
                restoreSignedOutWorkspace()
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                Log.w(
                    "GoListGoSync",
                    "Local workspace restoration failed: " +
                        exception::class.simpleName
                )
            }

            return@coroutineScope
        }

        launch {
            try {
                if (authRepository.currentUserId() != accountId) {
                    return@launch
                }

                pushDeviceRepository.requestFirebaseRegistration()

                if (authRepository.currentUserId() != accountId) {
                    return@launch
                }

                pushDeviceRepository.registerStoredDevice(
                    store = store,
                    clientInstanceId = clientInstanceId
                )

                if (authRepository.currentUserId() == accountId) {
                    offerNotificationPermission()
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                Log.w(
                    "GoListGoPush",
                    "Push-device initialisation failed",
                    exception
                )
            }
        }

        launch {
            try {
                if (authRepository.currentUserId() != accountId) {
                    return@launch
                }

                rebuildVisibleLists(accountId)

                if (authRepository.currentUserId() != accountId) {
                    return@launch
                }

                reconcileAccountAccess(accountId)
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                Log.w(
                    "GoListGoSync",
                    "Account workspace initialisation failed",
                    exception
                )
            }
        }
    }

    /**
     * Ends the initiating account's session without deleting
     * cached lists or pending offline operations.
     */
    suspend fun signOut(accountId: String) {
        check(authRepository.currentUserId() == accountId) {
            "Account changed before sign-out"
        }

        try {
            pushDeviceRepository.unregister(clientInstanceId)
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            // A network failure must not prevent local sign-out.
            Log.w(
                "GoListGoPush",
                "Push-device unregister failed",
                exception
            )
        }

        check(authRepository.currentUserId() == accountId) {
            "Account changed during sign-out"
        }

        authRepository.signOut()

        check(authRepository.currentUserId() == null) {
            "Authentication session remains active"
        }

        store.saveActivePushUserId(null)
    }

    data class DeletionOutcome(
        val result: AccountDeletionResult,
        val localCleanupComplete: Boolean = true,
        val sessionCleanupComplete: Boolean = true,
        val recoveryPersisted: Boolean = true
    )

    /**
     * Permanently removes the initiating online account.
     *
     * Local cleanup is restricted to that account's
     * associations and pending operations.
     */
    suspend fun deleteAccount(
        accountId: String
    ): DeletionOutcome {
        check(authRepository.currentUserId() == accountId) {
            "Account changed before deletion"
        }

        val result =
            authRepository.deleteOnlineAccount(accountId)

        if (result != AccountDeletionResult.DELETED) {
            return DeletionOutcome(result)
        }

        // Remote deletion has been confirmed.
        // Retain recovery instructions until cleanup succeeds.
        return withContext(NonCancellable) {
            deletionRecoveryMutex.withLock {
                val recoveryPersisted =
                    withContext(Dispatchers.IO) {
                        store.markPendingDeletedAccount(
                            accountId
                        )
                    }

                if (!recoveryPersisted) {
                    Log.w(
                        "GoListGoAuth",
                        "Could not persist deletion recovery marker"
                    )
                }

                val cleanup = cleanDeletedAccount(accountId)

                DeletionOutcome(
                    result = result,
                    localCleanupComplete =
                        cleanup.localComplete,
                    sessionCleanupComplete =
                        cleanup.sessionComplete,
                    recoveryPersisted =
                        recoveryPersisted
                )
            }
        }
    }

    private data class CleanupResult(
        val localComplete: Boolean,
        val sessionComplete: Boolean
    )

    private suspend fun cleanDeletedAccount(
        accountId: String
    ): CleanupResult {
        var localComplete = false
        var sessionComplete = false

        try {
            authRepository.clearDeletedAccountSession(
                accountId
            )

            if (authRepository.currentUserId() == null) {
                store.saveActivePushUserId(null)
            }

            sessionComplete = true
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            Log.w(
                "GoListGoAuth",
                "Deleted account session cleanup failed: " +
                    exception::class.simpleName
            )
        }

        try {
            dao.deleteListAccountsForAccount(accountId)
            localComplete = true
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            Log.w(
                "GoListGoAuth",
                "Deleted account local cleanup failed: " +
                    exception::class.simpleName
            )
        }

        if (localComplete && sessionComplete) {
            val markerCleared = withContext(Dispatchers.IO) {
                store.clearPendingDeletedAccount(accountId)
            }

            if (!markerCleared) {
                Log.w(
                    "GoListGoAuth",
                    "Could not clear deletion recovery marker"
                )
            }
        }

        return CleanupResult(
            localComplete,
            sessionComplete
        )
    }

    suspend fun recoverDeletedAccounts() {
        deletionRecoveryMutex.withLock {
            for (accountId in store.loadPendingDeletedAccounts()) {
                cleanDeletedAccount(accountId)
            }
        }
    }
}
