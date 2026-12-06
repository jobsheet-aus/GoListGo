package net.golistgo.app

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Delivers persisted item operations without reconstructing
 * their contents from mutable presentation state.
 *
 * Only explicit backend acknowledgement removes an operation.
 */
internal class ItemOperationSender(
    private val dao: GoListGoDao,
    private val listSyncRepository: ListSyncRepository,
    private val authRepository: AuthRepository,
    private val store: GoListGoStore,
    private val clientInstanceId: String
) {
    private fun accountAvailable(accountId: String): Boolean =
        authRepository.currentUserId() == accountId &&
            accountId !in store.loadPendingDeletedAccounts()

    /**
     * Returns lists requiring authoritative reconciliation.
     *
     * Failure blocks subsequent delivery for the affected
     * list without preventing independent lists from syncing.
     */
    suspend fun drainPendingOperations(
        accountId: String
    ): Set<String> = sendMutex.withLock {
        val refreshCandidates = mutableSetOf<String>()
        val blockedLists = mutableSetOf<String>()

        if (!accountAvailable(accountId)) {
            return@withLock refreshCandidates
        }

        val operations =
            dao.loadPendingItemOperations(accountId)

        for (operation in operations) {
            if (!accountAvailable(accountId)) {
                break
            }

            if (operation.listId in blockedLists) {
                continue
            }

            if (
                dao.loadListAccountState(
                    operation.listId,
                    accountId
                ) == null
            ) {
                blockedLists.add(operation.listId)
                continue
            }

            try {
                if (!accountAvailable(accountId)) {
                    break
                }

                val outcome =
                    listSyncRepository.applyItemOperation(
                        operation = operation,
                        originClientId = clientInstanceId
                    )

                if (!accountAvailable(accountId)) {
                    break
                }

                if (!outcome.acknowledged) {
                    blockedLists.add(operation.listId)
                    continue
                }

                dao.acknowledgeItemOperation(
                    accountId = accountId,
                    sequence = operation.sequence
                )

                refreshCandidates.add(operation.listId)

            } catch (exception: CancellationException) {
                throw exception

            } catch (exception: Exception) {
                blockedLists.add(operation.listId)

                Log.w(
                    "GoListGoSync",
                    "Item delivery failed: " +
                        exception::class.simpleName
                )
            }
        }

        refreshCandidates.toSet()
    }

    companion object {
        // Serialise delivery across Activity recreation.
        private val sendMutex = Mutex()
    }
}
