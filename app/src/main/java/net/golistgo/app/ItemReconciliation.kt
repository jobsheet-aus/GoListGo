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
    pendingOperations: List<PendingItemOperationEntity>
): List<ItemEntity> {
    require(remoteItems.all { it.listId == listId }) {
        "Remote snapshot contains unrelated items"
    }

    val effective = remoteItems
        .associateBy { it.id }
        .toMutableMap()

    val operations = pendingOperations
        .filter {
            it.listId == listId &&
                it.accountId == accountId
        }
        .sortedBy { it.sequence }

    for (operation in operations) {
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

    return effective.values.sortedWith(
        compareBy<ItemEntity> { it.completed }
            .thenBy { it.position }
            .thenBy { it.createdAt }
            .thenBy { it.id }
    )
}

/**
 * Preserve unresolved local ordering without replacing
 * authoritative item contents or completion states.
 */
internal fun preservePendingReorderPositions(
    reconciledItems: List<ItemEntity>,
    localItems: List<ItemEntity>
): List<ItemEntity> {
    val localById = localItems.associateBy { it.id }

    return reconciledItems.map { item ->
        val local = localById[item.id]

        if (
            item.deletedAt == null &&
            local != null &&
            local.deletedAt == null &&
            item.completed == local.completed
        ) {
            item.copy(position = local.position)
        } else {
            item
        }
    }
}
