package net.golistgo.app

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import androidx.room3.Transaction
import androidx.room3.Update

@Dao
interface GoListGoDao {
    @Query("SELECT COUNT(*) FROM lists")
    suspend fun countLists(): Int

    @Query("SELECT * FROM lists ORDER BY position, createdAt")
    suspend fun loadLists(): List<ListEntity>

    @Query(
        """
        SELECT
            lists.id,
            lists.name,
            lists.kind,
            lists.position,
            lists.createdAt,
            lists.updatedAt,
            CASE
                WHEN list_accounts.onlineState IS NOT NULL
                    THEN list_accounts.onlineState
                ELSE lists.onlineState
            END AS onlineState
        FROM lists
        LEFT JOIN list_accounts
            ON list_accounts.listId = lists.id
           AND list_accounts.accountId = :accountId
        WHERE (
            lists.onlineState = 'LOCAL'
            AND NOT EXISTS (
                SELECT 1
                FROM list_accounts AS any_account
                WHERE any_account.listId = lists.id
            )
        )
        OR list_accounts.accountId IS NOT NULL
        ORDER BY lists.position, lists.createdAt
        """
    )
    suspend fun loadVisibleLists(
        accountId: String?
    ): List<ListEntity>

    @Query(
        """
        INSERT OR REPLACE INTO list_accounts (
            listId,
            accountId,
            onlineState
        )
        VALUES (
            :listId,
            :accountId,
            :onlineState
        )
        """
    )
    suspend fun upsertListAccount(
        listId: String,
        accountId: String,
        onlineState: String
    )

    @Query(
        """
        SELECT onlineState
        FROM list_accounts
        WHERE listId = :listId
          AND accountId = :accountId
        LIMIT 1
        """
    )
    suspend fun loadListAccountState(
        listId: String,
        accountId: String
    ): String?

    @Query(
        """
        DELETE FROM list_accounts
        WHERE accountId = :accountId
        """
    )
    suspend fun deleteListAccountsForAccount(
        accountId: String
    )

    @Query("DELETE FROM list_accounts WHERE accountId = :accountId AND listId = :listId")
    suspend fun deleteListAccount(accountId: String, listId: String)

    @Query("DELETE FROM pending_reorders WHERE accountId = :accountId AND listId = :listId")
    suspend fun discardListReorders(accountId: String, listId: String)

    @Transaction
    suspend fun withdrawListAccess(accountId: String, listId: String) {
        deleteListAccount(accountId, listId)
        discardListReorders(accountId, listId)
    }

    @Transaction
    suspend fun reconcileOnlineMemberships(
        accountId: String,
        discovered: List<ListEntity>,
        previouslyAssociatedIds: Set<String>
    ) {
        val accessibleIds = discovered.map { it.id }.toSet()
        for (listId in previouslyAssociatedIds - accessibleIds) {
            deleteListAccount(accountId, listId)
            discardListReorders(accountId, listId)
        }
        for (remote in discovered) {
            val local = loadList(remote.id)
            // Only verified conversion may associate an existing local list.
            if (local?.onlineState == "LOCAL") continue
            if (local == null) {
                insertList(remote)
            } else {
                val newer = remote.updatedAt > local.updatedAt
                val updated = local.copy(
                    name = if (newer) remote.name else local.name,
                    kind = if (newer) remote.kind else local.kind,
                    position = remote.position,
                    updatedAt = maxOf(local.updatedAt, remote.updatedAt),
                    onlineState = remote.onlineState
                )
                if (updated != local) updateList(updated)
            }
            upsertListAccount(remote.id, accountId, remote.onlineState)
        }
    }

    @Query("SELECT listId FROM list_accounts WHERE accountId = :accountId")
    suspend fun loadAssociatedListIds(accountId: String): List<String>

    @Query("SELECT * FROM lists WHERE id = :listId LIMIT 1")
    suspend fun loadList(listId: String): ListEntity?

    @Query(
        """
        SELECT * FROM items
        WHERE listId = :listId
          AND deletedAt IS NULL
        ORDER BY completed, position, createdAt
        """
    )
    suspend fun loadItems(listId: String): List<ItemEntity>

    @Query(
        """
        SELECT * FROM items
        WHERE listId = :listId
        ORDER BY position, createdAt
        """
    )
    suspend fun loadAllItems(listId: String): List<ItemEntity>

    @Insert
    suspend fun insertList(list: ListEntity)

    @Insert
    suspend fun insertLists(lists: List<ListEntity>)

    @Insert
    suspend fun insertItem(item: ItemEntity)

    @Insert
    suspend fun insertItems(items: List<ItemEntity>)

    @Update
    suspend fun updateList(list: ListEntity)

    @Update
    suspend fun updateItem(item: ItemEntity)

    @Update
    suspend fun updateItems(items: List<ItemEntity>)

    @Insert
    suspend fun insertPendingReorder(operation: PendingReorderEntity)

    @Query(
        """
        SELECT * FROM pending_reorders
        WHERE accountId = :accountId
          AND state IN ('PENDING', 'RETRY')
        ORDER BY createdAt, operationId
        """
    )
    suspend fun loadSendableReorders(accountId: String): List<PendingReorderEntity>

    @Query(
        """
        SELECT * FROM pending_reorders
        WHERE listId = :listId
          AND accountId = :accountId
        ORDER BY createdAt, operationId
        """
    )
    suspend fun loadListReorders(
        listId: String,
        accountId: String
    ): List<PendingReorderEntity>

    @Query(
        """
        SELECT DISTINCT listId
        FROM pending_reorders
        WHERE accountId = :accountId
          AND state = 'CONFLICT'
        """
    )
    suspend fun loadConflictReorderListIds(
        accountId: String
    ): List<String>

    @Query(
        """
        UPDATE pending_reorders
        SET expectedRevision = :revision,
            targetOrderJson = :targetOrderJson,
            state = 'PENDING'
        WHERE operationId = :operationId
          AND accountId = :accountId
        """
    )
    suspend fun rebasePendingReorder(
        operationId: String,
        accountId: String,
        revision: Long,
        targetOrderJson: String
    )

    @Query(
        """
        UPDATE pending_reorders
        SET expectedRevision = :revision,
            state = 'PENDING'
        WHERE operationId = :operationId
          AND accountId = :accountId
        """
    )
    suspend fun bindReorderRevision(
        operationId: String,
        accountId: String,
        revision: Long
    )

    @Query(
        """
        UPDATE pending_reorders
        SET state = :state,
            attemptCount = attemptCount + 1,
            lastAttemptAt = :attemptAt
        WHERE operationId = :operationId
          AND accountId = :accountId
        """
    )
    suspend fun recordReorderAttempt(
        operationId: String,
        accountId: String,
        state: String,
        attemptAt: Long
    )

    @Query(
        """
        DELETE FROM pending_reorders
        WHERE operationId = :operationId
          AND accountId = :accountId
        """
    )
    suspend fun deleteAcknowledgedReorder(
        operationId: String,
        accountId: String
    )

    /** Commit ownership only while the original local contents are still intact. */
    @Transaction
    suspend fun completeOnlineConversion(
        original: ListEntity,
        originalItems: List<ItemEntity>,
        accountId: String,
        verifiedItems: List<ItemEntity>
    ): ListEntity {
        check(original.onlineState == "LOCAL")
        check(loadList(original.id) == original) { "Local list changed during conversion" }
        check(loadItems(original.id).toSet() == originalItems.toSet()) {
            "Local items changed during conversion"
        }
        check(verifiedItems.map { it.id }.toSet() == originalItems.map { it.id }.toSet())
        val online = original.copy(onlineState = "ONLINE_OWNER")
        if (verifiedItems.isNotEmpty()) updateItems(verifiedItems)
        updateList(online)
        upsertListAccount(online.id, accountId, "ONLINE_OWNER")
        return online
    }

    /** The user-visible order and durable operation must never be saved separately. */
    @Transaction
    suspend fun saveReorderAndEnqueue(
        changedItems: List<ItemEntity>,
        operation: PendingReorderEntity
    ) {
        require(changedItems.isNotEmpty())
        require(changedItems.all { it.listId == operation.listId })
        require(loadListAccountState(operation.listId, operation.accountId) != null)
        updateItems(changedItems)
        insertPendingReorder(operation)
    }

    @Query("DELETE FROM lists WHERE id = :listId")
    suspend fun deleteList(listId: String)

    @Query("DELETE FROM items WHERE id = :itemId")
    suspend fun deleteItem(itemId: String)

    @Transaction
    suspend fun mergeRemoteItems(
        listId: String,
        remoteItems: List<ItemEntity>
    ) {
        val localItems =
            loadAllItems(listId).associateBy { it.id }

        remoteItems.forEach { remoteItem ->
            val localItem = localItems[remoteItem.id]

            if (localItem == null) {
                insertItem(remoteItem)
            } else if (remoteItem.deletedAt != null) {
                if (localItem.deletedAt == null) {
                    updateItem(remoteItem)
                }
            } else if (
                localItem.deletedAt == null &&
                remoteItem.updatedAt > localItem.updatedAt
            ) {
                updateItem(remoteItem)
            }
        }
    }

    @Transaction
    suspend fun insertInitialDataIfEmpty(
        lists: List<ListEntity>,
        items: List<ItemEntity>
    ): Boolean {
        if (countLists() > 0) {
            return false
        }

        insertLists(lists)

        if (items.isNotEmpty()) {
            insertItems(items)
        }

        return true
    }
}