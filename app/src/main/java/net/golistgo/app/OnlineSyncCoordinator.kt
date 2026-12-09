package net.golistgo.app

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

internal class OnlineSyncCoordinator(
    private val dao: GoListGoDao,
    private val itemSender: ItemOperationSender,
    private val reorderCoordinator: ReorderCoordinator,
    private val listSyncRepository: ListSyncRepository,
    private val authRepository: AuthRepository,
    private val store: GoListGoStore
) {
    private val requests = Channel<Unit>(Channel.CONFLATED)

    private fun accountAvailable(accountId: String): Boolean =
        authRepository.currentUserId() == accountId &&
            accountId !in store.loadPendingDeletedAccounts()

    fun request(accountId: String?) {
        if (
            accountId != null &&
            accountAvailable(accountId)
        ) {
            requests.trySend(Unit)
        }
    }

    /**
     * Queue selection and delivery share the same boundary
     * as authoritative snapshot retrieval.
     *
     * Individual senders do not acquire this mutex.
     */
    private suspend fun deliverPending(
        accountId: String
    ): QueueDeliveryResult =
        OnlineSyncBoundary.mutex.withLock {
            if (!accountAvailable(accountId)) {
                return@withLock QueueDeliveryResult(
                    emptySet(),
                    false
                )
            }

            deliverOnlineQueue(
                accountId = accountId,
                operations =
                    dao.loadOnlineOperationQueue(accountId),
                accountAvailable = {
                    accountAvailable(accountId)
                },
                deliver = { reference ->
                    deliverReference(reference)
                }
            )
        }

    private suspend fun deliverReference(
        reference: OnlineOperationReference
    ): OperationDeliveryOutcome {
        val accountId = reference.accountId

        if (!accountAvailable(accountId)) {
            return OperationDeliveryOutcome.RETRY
        }

        try {
            return when (reference.operationType) {
                "ITEM" -> {
                    val operation =
                        dao.loadPendingItemOperation(
                            accountId,
                            reference.operationId
                        ) ?: return OperationDeliveryOutcome.RETRY

                    check(operation.listId == reference.listId)

                    itemSender.deliver(operation)
                }

                "REORDER" -> {
                    val operation =
                        dao.loadPendingReorder(
                            accountId,
                            reference.operationId
                        ) ?: return OperationDeliveryOutcome.RETRY

                    check(operation.listId == reference.listId)

                    reorderCoordinator.deliver(operation) {
                        accountAvailable(accountId)
                    }
                }

                else -> error("Unknown online operation type")
            }

        } catch (exception: CancellationException) {
            throw exception

        } catch (exception: Exception) {
            Log.w(
                "GoListGoSync",
                "Operation delivery failed " +
                    "list=${reference.listId} " +
                    "type=${reference.operationType}",
                exception
            )

            return OperationDeliveryOutcome.RETRY
        }
    }

    private suspend fun recoverRejectedReorders(
        accountId: String
    ): Set<String> =
        OnlineSyncBoundary.mutex.withLock {
            val recoveredLists = mutableSetOf<String>()

            if (!accountAvailable(accountId)) {
                return@withLock recoveredLists
            }

            val recoverable =
                recoverableReorderConflicts(
                    accountId,
                    dao.loadOnlineOperationQueue(accountId)
                )

            for (operation in recoverable) {
                if (!accountAvailable(accountId)) break

                if (
                    dao.loadListAccountState(
                        operation.listId,
                        accountId
                    ) == null
                ) {
                    continue
                }

                if (!accountAvailable(accountId)) break

                val removed =
                    dao.discardConflictedReorder(
                        accountId = accountId,
                        listId = operation.listId,
                        operationId = operation.operationId
                    )

                if (removed > 0) {
                    recoveredLists.add(operation.listId)
                }
            }

            recoveredLists.toSet()
        }

    suspend fun run(
        accountId: String,
        onReorderRejected: () -> Unit,
        onUndoRejected: () -> Unit,
        publishChanges: suspend () -> Unit
    ) {
        var retryDelay = INITIAL_RETRY_DELAY
        var publicationPending = false

        val refreshCandidates = mutableSetOf<String>()
        val rejectedUndoLists = mutableSetOf<String>()
        var undoWarningPending = false

        while (
            currentCoroutineContext().isActive &&
            accountAvailable(accountId)
        ) {
            var retryRequired = false

            try {
                val delivery = deliverPending(accountId)

                refreshCandidates.addAll(
                    delivery.acknowledgedLists
                )

                rejectedUndoLists.addAll(
                    delivery.rejectedUndoLists
                )

                retryRequired = delivery.retryRequired

                val recoveredLists =
                    recoverRejectedReorders(accountId)

                if (recoveredLists.isNotEmpty()) {
                    refreshCandidates.addAll(recoveredLists)

                    if (accountAvailable(accountId)) {
                        request(accountId)
                        onReorderRejected()
                    }
                }

                // Refresh outside the delivery lock.
                // refreshList acquires the same boundary itself.

                for (listId in refreshCandidates.toList()) {
                    if (!accountAvailable(accountId)) {
                        return
                    }

                    if (
                        dao.loadListAccountState(
                            listId,
                            accountId
                        ) == null
                    ) {
                        refreshCandidates.remove(listId)
                        rejectedUndoLists.remove(listId)
                        publicationPending = true
                        continue
                    }

                    try {
                        listSyncRepository.refreshList(
                            listId = listId,
                            dao = dao,
                            accountId = accountId
                        )

                        refreshCandidates.remove(listId)

                        if (
                            rejectedUndoLists.remove(listId) &&
                            dao.loadListAccountState(
                                listId,
                                accountId
                            ) != null
                        ) {
                            undoWarningPending = true
                        }

                        publicationPending = true

                    } catch (exception: CancellationException) {
                        throw exception

                    } catch (exception: Exception) {
                        retryRequired = true

                        Log.w(
                            "GoListGoSync",
                            "Post-delivery refresh failed " +
                                "list=$listId",
                            exception
                        )
                    }
                }

                if (
                    publicationPending &&
                    accountAvailable(accountId)
                ) {
                    publishChanges()
                    publicationPending = false

                    if (
                        undoWarningPending &&
                        accountAvailable(accountId)
                    ) {
                        undoWarningPending = false
                        onUndoRejected()
                    }
                }

                retryRequired =
                    retryRequired ||
                    refreshCandidates.isNotEmpty() ||
                    publicationPending

            } catch (exception: CancellationException) {
                throw exception

            } catch (exception: Exception) {
                retryRequired = true

                Log.w(
                    "GoListGoSync",
                    "Online synchronisation cycle failed",
                    exception
                )
            }

            if (!accountAvailable(accountId)) {
                return
            }

            if (retryRequired) {
                val requested = withTimeoutOrNull(
                    retryDelay
                ) {
                    requests.receive()
                    true
                } ?: false

                retryDelay =
                    if (requested) {
                        INITIAL_RETRY_DELAY
                    } else {
                        (retryDelay * 2)
                            .coerceAtMost(MAX_RETRY_DELAY)
                    }
            } else {
                retryDelay = INITIAL_RETRY_DELAY
                requests.receive()
            }
        }
    }

    companion object {
        private const val INITIAL_RETRY_DELAY = 2_000L
        private const val MAX_RETRY_DELAY = 60_000L
    }
}
