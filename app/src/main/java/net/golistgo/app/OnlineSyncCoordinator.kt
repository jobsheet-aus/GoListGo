package net.golistgo.app

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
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

            val acknowledged =
                mutableListOf<OnlineOperationReference>()

            val delivery = deliverOnlineQueue(
                accountId = accountId,
                operations =
                    dao.loadOnlineOperationQueue(accountId),
                accountAvailable = {
                    accountAvailable(accountId)
                },
                deliver = { reference ->
                    val outcome =
                        deliverReference(reference)

                    if (
                        outcome ==
                            OperationDeliveryOutcome.ACKNOWLEDGED ||
                        outcome ==
                            OperationDeliveryOutcome.UNDO_REJECTED
                    ) {
                        acknowledged.add(reference)
                    }

                    outcome
                }
            )

            val reconciledLists = mutableSetOf<String>()
            val rejectedUndoLists = mutableSetOf<String>()

            var retryRequired = delivery.retryRequired

            for (
                (listId, operations) in
                    acknowledged.groupBy { it.listId }
            ) {
                if (!accountAvailable(accountId)) {
                    retryRequired = true
                    break
                }

                try {
                    if (
                        dao.loadListAccountState(
                            listId,
                            accountId
                        ) == null
                    ) {
                        // Access withdrawal independently
                        // removes this account's queue.
                        reconciledLists.add(listId)
                        continue
                    }

                    val snapshot =
                        listSyncRepository
                            .refreshListWithinBoundary(
                                listId = listId,
                                dao = dao,
                                accountId = accountId,
                                acknowledgedOperations =
                                    operations
                            )

                    reconciledLists.add(listId)

                    if (
                        snapshot.state == "active" &&
                        listId in delivery.rejectedUndoLists
                    ) {
                        rejectedUndoLists.add(listId)
                    }

                } catch (
                    exception: CancellationException
                ) {
                    throw exception

                } catch (exception: Exception) {
                    // Keep acknowledged operations durable
                    // until reconciliation can commit.
                    // Server idempotency permits safe retry.
                    retryRequired = true

                    Log.w(
                        "GoListGoSync",
                        "Acknowledgement reconciliation failed " +
                            "list=$listId",
                        exception
                    )
                }
            }

            QueueDeliveryResult(
                acknowledgedLists = reconciledLists,
                retryRequired = retryRequired,
                rejectedUndoLists = rejectedUndoLists
            )
        }

    /**
     * Wait for the target list's outstanding operations
     * to be delivered and reconciled by the existing worker.
     *
     * A notification must not overtake local changes.
     */
    suspend fun awaitListSynchronisation(
        accountId: String,
        listId: String
    ): Boolean {
        if (!accountAvailable(accountId)) return false

        return withTimeoutOrNull(
            NOTIFICATION_SYNC_TIMEOUT
        ) {
            ApplicationItemTransactions.executor
                .barrier()
                .await()

            request(accountId)

            while (accountAvailable(accountId)) {
                val ready =
                    OnlineSyncBoundary.mutex.withLock {
                        accountAvailable(accountId) &&
                            dao.loadListAccountState(
                                listId,
                                accountId
                            ) != null &&
                            dao.loadOnlineOperationQueue(
                                accountId
                            ).none {
                                it.listId == listId
                            }
                    }

                if (ready) {
                    return@withTimeoutOrNull true
                }

                delay(250)
            }

            false
        } ?: false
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

                listSyncRepository.refreshListWithinBoundary(
                    listId = operation.listId,
                    dao = dao,
                    accountId = accountId,
                    acknowledgedOperations =
                        listOf(operation)
                )

                recoveredLists.add(operation.listId)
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

        var undoWarningPending = false

        while (
            currentCoroutineContext().isActive &&
            accountAvailable(accountId)
        ) {
            var retryRequired = false

            try {
                val delivery = deliverPending(accountId)

                if (
                    delivery.acknowledgedLists.isNotEmpty()
                ) {
                    publicationPending = true
                }

                if (
                    delivery.rejectedUndoLists.isNotEmpty()
                ) {
                    undoWarningPending = true
                }

                retryRequired = delivery.retryRequired

                val recoveredLists =
                    recoverRejectedReorders(accountId)

                if (recoveredLists.isNotEmpty()) {
                    publicationPending = true

                    if (accountAvailable(accountId)) {
                        request(accountId)
                        onReorderRejected()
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
        private const val NOTIFICATION_SYNC_TIMEOUT = 30_000L

        private const val INITIAL_RETRY_DELAY = 2_000L
        private const val MAX_RETRY_DELAY = 60_000L
    }
}
