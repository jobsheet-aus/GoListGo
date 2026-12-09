package net.golistgo.app

/**
 * Produces effective shared item state from an authoritative
 * server snapshot and outstanding local user intent.
 *
 * Server contents are authoritative except where a pending
 * operation deliberately modifies a particular field.
 *
 * Device timestamps do not determine conflict precedence.
 */
internal fun reconcileOnlineItems(
    listId: String,
    accountId: String,
    remoteItems: List<ItemEntity>,
    pendingOperations: List<PendingItemOperationEntity>,
    pendingReorders: List<PendingReorderEntity> = emptyList()
): List<ItemEntity> {
    require(remoteItems.all { it.listId == listId }) {
        "Remote snapshot contains unrelated items"
    }

    val effective = remoteItems
        .associateBy { it.id }
        .toMutableMap()

    fun applyItemOperation(
        operation: PendingItemOperationEntity
    ) {
        val current = effective[operation.itemId]

        when (operation.kind) {
            PendingItemOperationEntity.ADD -> {
                // An existing remote row may represent an
                // addition whose acknowledgement was lost.
                // Never overwrite its authoritative contents.
                if (current == null) {
                    effective[operation.itemId] =
                        ItemEntity(
                            id = operation.itemId,
                            listId = listId,
                            description = checkNotNull(
                                operation.description
                            ),
                            quantity = operation.quantity,
                            completed = checkNotNull(
                                operation.completed
                            ),
                            position = checkNotNull(
                                operation.position
                            ),
                            createdAt = checkNotNull(
                                operation.createdAt
                            ),
                            updatedAt = operation.updatedAt,
                            createdByUserId = accountId,
                            updatedByUserId = accountId
                        )
                }
            }

            PendingItemOperationEntity.UPDATE -> {
                // A missing or deleted remote item must
                // not be resurrected by a delayed edit.
                if (
                    current != null &&
                    current.deletedAt == null
                ) {
                    effective[operation.itemId] =
                        operation.changes().applyTo(
                            current,
                            operation.updatedAt,
                            accountId
                        )
                }
            }

            PendingItemOperationEntity.UNDO_COMPLETION -> {
                val restoredCompletion =
                    checkNotNull(operation.completed)

                check(
                    !operation.originalOperationId.isNullOrBlank()
                ) {
                    "Missing original completion operation"
                }

                if (
                    current != null &&
                    current.deletedAt == null &&
                    current.completed != restoredCompletion
                ) {
                    effective[operation.itemId] =
                        ItemChanges(
                            completed = restoredCompletion
                        ).applyTo(
                            current,
                            operation.updatedAt,
                            accountId
                        )
                }
            }

            PendingItemOperationEntity.DELETE -> {
                if (
                    current != null &&
                    current.deletedAt == null
                ) {
                    effective[operation.itemId] =
                        current.copy(
                            deletedAt = operation.updatedAt,
                            updatedAt = operation.updatedAt,
                            updatedByUserId = accountId
                        )
                }
            }

            else -> error("Unknown pending item operation")
        }
    }

    fun applyReorder(
        operation: PendingReorderEntity
    ) {
        val activeItems = effective.values
            .filter { it.deletedAt == null }
            .sortedWith(onlineItemOrder)

        val currentOrder =
            activeItems.map { it.id }

        val target = rebaseReorderTarget(
            operation,
            activeItems.map {
                OnlineOrderItem(
                    id = it.id,
                    completed = it.completed
                )
            }
        ) ?: return

        if (target == currentOrder) {
            return
        }

        val moved =
            effective[operation.movedItemId]
                ?: return

        // Normalise only the moved item's completion group.
        // Other item fields and attribution remain untouched.
        target.mapNotNull { effective[it] }
            .filter {
                it.deletedAt == null &&
                    it.completed == moved.completed
            }
            .forEachIndexed { index, item ->
                val position = (index + 1) * 10

                if (item.position != position) {
                    effective[item.id] =
                        item.copy(position = position)
                }
            }
    }

    // The sequence is allocated transactionally across
    // both persistent operation tables.
    //
    // Neither device timestamps nor cached item positions
    // determine replay order.

    val replayOperations =
        mutableListOf<Pair<Long, () -> Unit>>()

    pendingOperations
        .filter {
            it.accountId == accountId &&
                it.listId == listId
        }
        .forEach { operation ->
            replayOperations.add(
                operation.deliverySequence to {
                    applyItemOperation(operation)
                }
            )
        }

    pendingReorders
        .filter {
            it.accountId == accountId &&
                it.listId == listId &&
                it.state in setOf("PENDING", "RETRY")
        }
        .forEach { operation ->
            replayOperations.add(
                operation.deliverySequence to {
                    applyReorder(operation)
                }
            )
        }

    replayOperations
        .sortedBy { it.first }
        .forEach { (_, apply) ->
            apply()
        }

    return effective.values.sortedWith(onlineItemOrder)
}

private val onlineItemOrder =
    compareBy<ItemEntity> { it.completed }
        .thenBy { it.position }
        .thenBy { it.createdAt }
        .thenBy { it.id }
