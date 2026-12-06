package net.golistgo.app

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.withLock

internal fun decodeReorderIds(json: String): List<String> {
    val array = org.json.JSONArray(json)

    return buildList {
        for (index in 0 until array.length()) {
            add(array.getString(index))
        }
    }
}

internal fun encodeReorderIds(ids: List<String>): String =
    org.json.JSONArray(ids).toString()

internal fun rebaseReorderTarget(
    queued: PendingReorderEntity,
    remoteItems: List<OnlineOrderItem>
): List<String>? {
    val moved =
        remoteItems.firstOrNull {
            it.id == queued.movedItemId
        } ?: return null

    val originalCompleted =
        queued.movedCompleted
            ?: return null

    if (moved.completed != originalCompleted) {
        return null
    }

    val remoteOrder =
        remoteItems.map { it.id }

    val remoteCompletedById =
        remoteItems.associate {
            it.id to it.completed
        }

    val withoutMoved =
        remoteOrder.filterNot {
            it == queued.movedItemId
        }.toMutableList()

    fun validAnchor(itemId: String?): String? {
        if (itemId == null) {
            return null
        }

        return itemId.takeIf {
            remoteCompletedById[it] ==
                moved.completed &&
                it in withoutMoved
        }
    }

    val before =
        validAnchor(queued.beforeItemId)

    val after =
        validAnchor(queued.afterItemId)

    val insertionIndex =
        when {
            // Original intent was the top edge of the
            // moved item's checked/unchecked group.
            queued.beforeItemId == null -> {
                withoutMoved.indexOfFirst {
                    remoteCompletedById[it] ==
                        moved.completed
                }.let { index ->
                    if (index >= 0) {
                        index
                    } else if (moved.completed) {
                        withoutMoved.size
                    } else {
                        withoutMoved.indexOfFirst {
                            remoteCompletedById[it] == true
                        }.let { checkedIndex ->
                            if (checkedIndex >= 0) {
                                checkedIndex
                            } else {
                                withoutMoved.size
                            }
                        }
                    }
                }
            }

            // Original intent was the bottom edge of the
            // moved item's checked/unchecked group.
            queued.afterItemId == null -> {
                val lastSameGroup =
                    withoutMoved.indexOfLast {
                        remoteCompletedById[it] ==
                            moved.completed
                    }

                if (lastSameGroup >= 0) {
                    lastSameGroup + 1
                } else if (moved.completed) {
                    withoutMoved.size
                } else {
                    withoutMoved.indexOfFirst {
                        remoteCompletedById[it] == true
                    }.let { checkedIndex ->
                        if (checkedIndex >= 0) {
                            checkedIndex
                        } else {
                            withoutMoved.size
                        }
                    }
                }
            }

            // Prefer the item that was immediately before
            // the moved item in the user's target order.
            before != null -> {
                withoutMoved.indexOf(before) + 1
            }

            // If that item was deleted remotely, the item
            // that followed the move still preserves intent.
            after != null -> {
                withoutMoved.indexOf(after)
            }

            else -> {
                return null
            }
        }

    if (insertionIndex !in 0..withoutMoved.size) {
        return null
    }

    withoutMoved.add(
        insertionIndex,
        queued.movedItemId
    )

    // Preserve the server's checked/unchecked partition.
    var seenCompleted = false

    withoutMoved.forEach { itemId ->
        val completed =
            remoteCompletedById[itemId]
                ?: return null

        if (completed) {
            seenCompleted = true
        } else if (seenCompleted) {
            return null
        }
    }

    return withoutMoved
}

/**
 * Serialises pending online reorder operations and
 * reconciles revision conflicts against server state.
 *
 * Pending operations remain persisted in Room until
 * acknowledged by the backend.
 */
internal class ReorderCoordinator(
    private val dao: GoListGoDao,
    private val listSyncRepository: ListSyncRepository,
    private val authRepository: AuthRepository,
    private val clientInstanceId: String
) {
    suspend fun drainPendingReorders(accountId: String) {
        val listsToRefresh =
            OnlineSyncBoundary.mutex.withLock {
            val blockedLists =
                dao.loadConflictReorderListIds(
                    accountId
                ).toMutableSet()

            val refreshCandidates =
                mutableSetOf<String>()

            dao.loadSendableReorders(accountId)
                .forEach { queued ->
                    if (authRepository.currentUserId() != accountId) {
                        return@withLock refreshCandidates
                    }
                    if (dao.loadListAccountState(queued.listId, accountId) == null) return@forEach
                    if (
                        dao.loadListItemOperations(
                            accountId,
                            queued.listId
                        ).isNotEmpty()
                    ) {
                        blockedLists.add(queued.listId)
                        return@forEach
                    }

                    if (queued.listId in blockedLists) {
                        return@forEach
                    }

                    try {
                        var expectedRevision =
                            queued.expectedRevision

                        if (expectedRevision == null) {
                            val serverState =
                                listSyncRepository
                                    .getListOrderState(
                                        queued.listId
                                    )

                            val serverOrder =
                                serverState.items.map {
                                    it.id
                                }

                            val baseOrder =
                                decodeReorderIds(
                                    queued.baseOrderJson
                                )

                            // There was no authoritative revision
                            // bound when this operation was created.
                            // If its base is already stale, we cannot
                            // prove whether this same item was moved.
                            if (serverOrder != baseOrder) {
                                dao.recordReorderAttempt(
                                    operationId =
                                        queued.operationId,
                                    accountId = accountId,
                                    state = "CONFLICT",
                                    attemptAt =
                                        System.currentTimeMillis()
                                )

                                blockedLists.add(
                                    queued.listId
                                )

                                return@forEach
                            }

                            expectedRevision =
                                serverState.revision

                            dao.bindReorderRevision(
                                operationId =
                                    queued.operationId,
                                accountId = accountId,
                                revision =
                                    expectedRevision
                            )
                        }

                        val targetOrder =
                            decodeReorderIds(
                                queued.targetOrderJson
                            )

                        if (authRepository.currentUserId() != accountId ||
                            dao.loadListAccountState(queued.listId, accountId) == null) return@forEach
                        val result =
                            listSyncRepository
                                .applyOnlineReorder(
                                    listId =
                                        queued.listId,
                                    operationId =
                                        queued.operationId,
                                    expectedRevision =
                                        expectedRevision,
                                    targetOrder =
                                        targetOrder,
                                    movedItemId =
                                        queued.movedItemId,
                                    originClientId =
                                        clientInstanceId
                                )

                        when (result.status) {
                            "applied",
                            "already_applied" -> {
                                dao.deleteAcknowledgedReorder(
                                    operationId =
                                        queued.operationId,
                                    accountId =
                                        accountId
                                )

                                refreshCandidates.add(
                                    queued.listId
                                )
                            }

                            "conflict" -> {
                                val conflictRevision =
                                    result.revision

                                val rebasedTarget =
                                    if (
                                        result.historyComplete &&
                                        !result.sameItemMoved &&
                                        conflictRevision != null &&
                                        result.items.isNotEmpty()
                                    ) {
                                        rebaseReorderTarget(
                                            queued =
                                                queued,
                                            remoteItems =
                                                result.items
                                        )
                                    } else {
                                        null
                                    }

                                val rebaseRevision =
                                    conflictRevision

                                if (
                                    rebasedTarget == null ||
                                    rebaseRevision == null
                                ) {
                                    dao.recordReorderAttempt(
                                        operationId =
                                            queued.operationId,
                                        accountId =
                                            accountId,
                                        state = "CONFLICT",
                                        attemptAt =
                                            System.currentTimeMillis()
                                    )

                                    blockedLists.add(
                                        queued.listId
                                    )

                                    return@forEach
                                }

                                // Persist the new revision and target
                                // before retrying. A process death after
                                // this point remains restart-safe.
                                dao.rebasePendingReorder(
                                    operationId =
                                        queued.operationId,
                                    accountId =
                                        accountId,
                                    revision =
                                        rebaseRevision,
                                    targetOrderJson =
                                        encodeReorderIds(
                                            rebasedTarget
                                        )
                                )

                                if (authRepository.currentUserId() != accountId ||
                                    dao.loadListAccountState(queued.listId, accountId) == null) return@forEach
                                val retryResult =
                                    listSyncRepository
                                        .applyOnlineReorder(
                                            listId =
                                                queued.listId,
                                            operationId =
                                                queued.operationId,
                                            expectedRevision =
                                                rebaseRevision,
                                            targetOrder =
                                                rebasedTarget,
                                            movedItemId =
                                                queued.movedItemId,
                                            originClientId =
                                                clientInstanceId
                                        )

                                when (retryResult.status) {
                                    "applied",
                                    "already_applied" -> {
                                        dao.deleteAcknowledgedReorder(
                                            operationId =
                                                queued.operationId,
                                            accountId =
                                                accountId
                                        )

                                        refreshCandidates.add(
                                            queued.listId
                                        )
                                    }

                                    else -> {
                                        // A second conflict means the
                                        // list changed again during the
                                        // rebase window. Do not guess.
                                        dao.recordReorderAttempt(
                                            operationId =
                                                queued.operationId,
                                            accountId =
                                                accountId,
                                            state = "CONFLICT",
                                            attemptAt =
                                                System.currentTimeMillis()
                                        )

                                        blockedLists.add(
                                            queued.listId
                                        )
                                    }
                                }
                            }

                            else -> {
                                dao.recordReorderAttempt(
                                    operationId =
                                        queued.operationId,
                                    accountId =
                                        accountId,
                                    state = "RETRY",
                                    attemptAt =
                                        System.currentTimeMillis()
                                )

                                blockedLists.add(
                                    queued.listId
                                )
                            }
                        }
                    } catch (
                        exception: CancellationException
                    ) {
                        throw exception
                    } catch (exception: Exception) {
                        Log.e(
                            "GoListGoSync",
                            "Reorder send failed operation=${queued.operationId} list=${queued.listId}: ${exception::class.simpleName}"
                        )

                        dao.recordReorderAttempt(
                            operationId =
                                queued.operationId,
                            accountId = accountId,
                            state = "RETRY",
                            attemptAt =
                                System.currentTimeMillis()
                        )

                        blockedLists.add(
                            queued.listId
                        )
                    }
                }

            refreshCandidates
        }

        // Refresh outside the shared synchronisation boundary.
        // refreshList acquires that boundary itself.

            // A remote refresh may have been deliberately
            // suppressed while an operation was unresolved.
            // Once the list's outbox is clear, merge the
            // authoritative server state.
            listsToRefresh.forEach { listId ->
                if (authRepository.currentUserId() != accountId) {
                    return
                }
                if (
                    dao.loadListReorders(
                        listId = listId,
                        accountId = accountId
                    ).isEmpty()
                ) {
                    try {
                        listSyncRepository.refreshList(
                            listId = listId,
                            dao = dao,
                            accountId = accountId
                        )
                    } catch (
                        exception: CancellationException
                    ) {
                        throw exception
                    } catch (exception: Exception) {
                        Log.w(
                            "GoListGoSync",
                            "Post-reorder refresh failed list=$listId",
                            exception
                        )
                    }
                }
            }
    }
}
