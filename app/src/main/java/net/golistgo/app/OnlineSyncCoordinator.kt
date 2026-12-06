package net.golistgo.app

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Owns automatic delivery of durable online mutations.
 *
 * Requests are conflated: multiple local changes do not
 * create multiple independent network delivery workers.
 *
 * The caller owns the coroutine lifecycle. Room retains
 * all unacknowledged operations across cancellation,
 * process death and Activity recreation.
 */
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

    suspend fun run(
        accountId: String,
        publishChanges: suspend () -> Unit
    ) {
        var retryDelay = INITIAL_RETRY_DELAY

        val refreshCandidates = mutableSetOf<String>()

        while (
            currentCoroutineContext().isActive &&
            accountAvailable(accountId)
        ) {
            var retryRequired = false
            var changed = false

            try {
                val acknowledgedLists =
                    itemSender.drainPendingOperations(accountId)

                refreshCandidates.addAll(acknowledgedLists)

                if (!accountAvailable(accountId)) {
                    return
                }

                val blockedReorderLists =
                    dao.loadConflictReorderListIds(accountId)
                        .toSet()

                val sendableReorders =
                    dao.loadSendableReorders(accountId)
                        .filterNot {
                            it.listId in blockedReorderLists
                        }

                if (sendableReorders.isNotEmpty()) {
                    reorderCoordinator.drainPendingReorders(
                        accountId
                    )

                    changed = true
                }

                if (!accountAvailable(accountId)) {
                    return
                }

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
                        changed = true
                        continue
                    }

                    try {
                        listSyncRepository.refreshList(
                            listId = listId,
                            dao = dao,
                            accountId = accountId
                        )

                        refreshCandidates.remove(listId)
                        changed = true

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
                    changed &&
                    accountAvailable(accountId)
                ) {
                    publishChanges()
                }

                val remainingItems =
                    dao.loadPendingItemOperations(accountId)

                val conflicts =
                    dao.loadConflictReorderListIds(accountId)
                        .toSet()

                val remainingReorders =
                    dao.loadSendableReorders(accountId)
                        .any {
                            it.listId !in conflicts
                        }

                retryRequired =
                    retryRequired ||
                    remainingItems.isNotEmpty() ||
                    remainingReorders ||
                    refreshCandidates.isNotEmpty()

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
