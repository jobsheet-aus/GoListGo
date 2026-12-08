package net.golistgo.app

import android.util.Log
import kotlinx.coroutines.CancellationException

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
 * Delivers one persistent reorder operation.
 *
 * Queue selection and synchronisation locking belong
 * exclusively to OnlineSyncCoordinator.
 */
internal class ReorderCoordinator(
    private val dao: GoListGoDao,
    private val listSyncRepository: ListSyncRepository,
    private val authRepository: AuthRepository,
    private val clientInstanceId: String
) {
    suspend fun deliver(
        queued: PendingReorderEntity,
        accountAvailable: () -> Boolean
    ): OperationDeliveryOutcome {
        val accountId = queued.accountId

        suspend fun available(): Boolean =
            accountAvailable() &&
                authRepository.currentUserId() == accountId &&
                dao.loadListAccountState(
                    queued.listId,
                    accountId
                ) != null &&
                accountAvailable()

        suspend fun record(
            state: String
        ): OperationDeliveryOutcome {
            if (!available()) {
                return OperationDeliveryOutcome.RETRY
            }

            dao.recordReorderAttempt(
                operationId = queued.operationId,
                accountId = accountId,
                state = state,
                attemptAt = System.currentTimeMillis()
            )

            return if (state == "CONFLICT") {
                OperationDeliveryOutcome.CONFLICT
            } else {
                OperationDeliveryOutcome.RETRY
            }
        }

        suspend fun acknowledge(): OperationDeliveryOutcome {
            if (!available()) {
                return OperationDeliveryOutcome.RETRY
            }

            dao.deleteAcknowledgedReorder(
                operationId = queued.operationId,
                accountId = accountId
            )

            return OperationDeliveryOutcome.ACKNOWLEDGED
        }

        suspend fun send(
            revision: Long,
            order: List<String>
        ): ApplyOnlineReorderResult =
            listSyncRepository.applyOnlineReorder(
                listId = queued.listId,
                operationId = queued.operationId,
                expectedRevision = revision,
                targetOrder = order,
                movedItemId = queued.movedItemId,
                originClientId = clientInstanceId
            )

        if (!available()) {
            return OperationDeliveryOutcome.RETRY
        }

        if (queued.state == "CONFLICT") {
            return OperationDeliveryOutcome.CONFLICT
        }

        try {
            var revision = queued.expectedRevision

            if (revision == null) {
                val serverState =
                    listSyncRepository.getListOrderState(
                        queued.listId
                    )

                if (!available()) {
                    return OperationDeliveryOutcome.RETRY
                }

                val serverOrder =
                    serverState.items.map { it.id }

                val baseOrder =
                    decodeReorderIds(queued.baseOrderJson)

                // Without a previously bound revision,
                // a changed base cannot be safely interpreted.
                if (serverOrder != baseOrder) {
                    return record("CONFLICT")
                }

                revision = serverState.revision

                dao.bindReorderRevision(
                    operationId = queued.operationId,
                    accountId = accountId,
                    revision = revision
                )
            }

            if (!available()) {
                return OperationDeliveryOutcome.RETRY
            }

            val result = send(
                revision,
                decodeReorderIds(queued.targetOrderJson)
            )

            if (!available()) {
                return OperationDeliveryOutcome.RETRY
            }

            when (result.status) {
                "applied", "already_applied" -> {
                    return acknowledge()
                }

                "conflict" -> {
                    val conflictRevision = result.revision

                    val rebasedTarget =
                        if (
                            result.historyComplete &&
                            !result.sameItemMoved &&
                            conflictRevision != null &&
                            result.items.isNotEmpty()
                        ) {
                            rebaseReorderTarget(
                                queued,
                                result.items
                            )
                        } else {
                            null
                        }

                    if (
                        rebasedTarget == null ||
                        conflictRevision == null
                    ) {
                        return record("CONFLICT")
                    }

                    if (!available()) {
                        return OperationDeliveryOutcome.RETRY
                    }

                    // Persist the revised request before
                    // retrying the same operation identity.
                    dao.rebasePendingReorder(
                        operationId = queued.operationId,
                        accountId = accountId,
                        revision = conflictRevision,
                        targetOrderJson =
                            encodeReorderIds(rebasedTarget)
                    )

                    if (!available()) {
                        return OperationDeliveryOutcome.RETRY
                    }

                    val retryResult = send(
                        conflictRevision,
                        rebasedTarget
                    )

                    if (!available()) {
                        return OperationDeliveryOutcome.RETRY
                    }

                    return when (retryResult.status) {
                        "applied", "already_applied" ->
                            acknowledge()

                        "conflict" ->
                            record("CONFLICT")

                        else ->
                            record("RETRY")
                    }
                }

                else -> return record("RETRY")
            }

        } catch (exception: CancellationException) {
            throw exception

        } catch (exception: Exception) {
            Log.w(
                "GoListGoSync",
                "Reorder delivery failed: " +
                    exception::class.simpleName
            )

            return record("RETRY")
        }
    }
}
