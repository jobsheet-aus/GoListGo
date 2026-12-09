package net.golistgo.app

/**
 * The authoritative persistence entry point for ordinary
 * local and online item mutations.
 *
 * Network delivery is deliberately independent of local
 * persistence and must never delay a local transaction.
 */
internal class ItemPersistence(
    private val dao: GoListGoDao,
    private val authRepository: AuthRepository,
    private val store: GoListGoStore
) {
    private fun requireAccount(accountId: String?): String {
        val account = checkNotNull(accountId) {
            "Online item operation requires an account"
        }

        check(authRepository.currentUserId() == account) {
            "Account changed before item persistence"
        }

        check(account !in store.loadPendingDeletedAccounts()) {
            "Account deletion cleanup is pending"
        }

        return account
    }

    suspend fun add(
        list: ListEntity,
        item: ItemEntity,
        accountId: String?
    ) {
        require(item.listId == list.id)

        if (list.onlineState == "LOCAL") {
            dao.saveLocalItemAddition(item)
        } else {
            val account = requireAccount(accountId)

            dao.saveOnlineItemAddition(
                account,
                item.copy(
                    createdByUserId = account,
                    updatedByUserId = account
                )
            )
        }
    }

    suspend fun update(
        list: ListEntity,
        itemId: String,
        changes: ItemChanges,
        updatedAt: Long,
        accountId: String?
    ): ItemEntity? {
        if (list.onlineState == "LOCAL") {
            return dao.saveLocalItemChanges(
                list.id,
                itemId,
                changes,
                updatedAt
            )
        }

        return dao.saveOnlineItemChanges(
            requireAccount(accountId),
            list.id,
            itemId,
            changes,
            updatedAt
        )
    }

    suspend fun delete(
        list: ListEntity,
        itemId: String,
        updatedAt: Long,
        accountId: String?
    ) {
        if (list.onlineState == "LOCAL") {
            dao.saveLocalItemDeletion(list.id, itemId)
        } else {
            dao.saveOnlineItemDeletion(
                requireAccount(accountId),
                list.id,
                itemId,
                updatedAt
            )
        }
    }

    suspend fun setBulkCompletion(
        list: ListEntity,
        itemIds: List<String>,
        completed: Boolean,
        updatedAt: Long,
        accountId: String?,
        expectedUpdatedAt: Long? = null
    ): List<ItemEntity> {
        val account =
            if (list.onlineState == "LOCAL") {
                null
            } else {
                requireAccount(accountId)
            }

        return dao.saveBulkCompletion(
            listId = list.id,
            accountId = account,
            itemIds = itemIds,
            completed = completed,
            updatedAt = updatedAt,
            expectedUpdatedAt = expectedUpdatedAt
        )
    }

    suspend fun reorder(
        list: ListEntity,
        positions: List<ItemPositionChange>,
        updatedAt: Long,
        accountId: String?,
        operation: PendingReorderEntity?
    ) {
        require(positions.isNotEmpty())

        if (list.onlineState == "LOCAL") {
            dao.saveLocalReorder(
                list.id,
                positions,
                updatedAt
            )
        } else {
            val account = requireAccount(accountId)
            val queued = checkNotNull(operation)

            require(queued.accountId == account)
            require(queued.listId == list.id)

            dao.saveReorderAndEnqueue(
                positions,
                queued
            )
        }
    }
}
