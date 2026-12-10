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
            onlineState,
            snapshotVerified
        )
        VALUES (
            :listId,
            :accountId,
            :onlineState,
            COALESCE(
                (
                    SELECT snapshotVerified
                    FROM list_accounts
                    WHERE listId = :listId
                      AND accountId = :accountId
                ),
                0
            )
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
        SELECT snapshotVerified
        FROM list_accounts
        WHERE listId = :listId
          AND accountId = :accountId
        LIMIT 1
        """
    )
    suspend fun loadSnapshotVerification(
        listId: String,
        accountId: String
    ): Boolean?

    @Query(
        """
        UPDATE list_accounts
        SET snapshotVerified = 1
        WHERE listId = :listId
          AND accountId = :accountId
        """
    )
    suspend fun markSnapshotVerified(
        listId: String,
        accountId: String
    ): Int

    @Query(
        """
        DELETE FROM list_accounts
        WHERE accountId = :accountId
        """
    )
    suspend fun deleteAccountAssociations(accountId: String)

    @Query("DELETE FROM pending_reorders WHERE accountId = :accountId")
    suspend fun discardAccountReorders(accountId: String)

    @Query("DELETE FROM pending_item_operations WHERE accountId = :accountId")
    suspend fun discardAccountItemOperations(accountId: String)

    @Transaction
    suspend fun deleteListAccountsForAccount(accountId: String) {
        deleteAccountAssociations(accountId)
        discardAccountReorders(accountId)
        discardAccountItemOperations(accountId)
    }

    @Query("DELETE FROM list_accounts WHERE accountId = :accountId AND listId = :listId")
    suspend fun deleteListAccount(accountId: String, listId: String)

    @Query("DELETE FROM pending_reorders WHERE accountId = :accountId AND listId = :listId")
    suspend fun discardListReorders(accountId: String, listId: String)

    @Query("DELETE FROM pending_item_operations WHERE accountId = :accountId AND listId = :listId")
    suspend fun discardListItemOperations(accountId: String, listId: String)

    @Transaction
    suspend fun withdrawListAccess(accountId: String, listId: String) {
        deleteListAccount(accountId, listId)
        discardListReorders(accountId, listId)
        discardListItemOperations(accountId, listId)
    }

    @Transaction
    suspend fun reconcileOnlineMemberships(
        accountId: String,
        discovered: List<ListEntity>,
        previouslyAssociatedIds: Set<String>
    ) {
        val accessibleIds = discovered.map { it.id }.toSet()
        for (listId in previouslyAssociatedIds - accessibleIds) {
            withdrawListAccess(accountId, listId)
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

    /**
     * Online item contents consist of a verified server
     * snapshot plus this account's outstanding intent.
     *
     * Legacy unverified cached rows must not be exposed.
     */
    @Transaction
    suspend fun loadEffectiveItems(
        listId: String,
        accountId: String?
    ): List<ItemEntity> {
        val list = loadList(listId)
            ?: return emptyList()

        if (list.onlineState == "LOCAL") {
            return loadItems(listId)
        }

        if (accountId == null) {
            return emptyList()
        }

        if (loadSnapshotVerification(listId, accountId) != true) {
            return emptyList()
        }

        return reconcileOnlineItems(
            listId = listId,
            accountId = accountId,
            remoteItems = loadAllItems(listId),
            pendingOperations = loadListItemOperations(
                accountId,
                listId
            ),
            pendingReorders = loadListReorders(
                listId,
                accountId
            )
        ).filter { it.deletedAt == null }
    }

    @Transaction
    suspend fun loadAvailableItems(
        listId: String,
        accountId: String?
    ): List<ItemEntity>? {
        val list = loadList(listId)
            ?: return null

        if (list.onlineState != "LOCAL") {
            if (
                accountId == null ||
                loadSnapshotVerification(
                    listId,
                    accountId
                ) != true
            ) {
                return null
            }
        }

        return loadEffectiveItems(
            listId,
            accountId
        )
    }

    @Transaction
    suspend fun loadEffectiveItem(
        listId: String,
        accountId: String?,
        itemId: String
    ): ItemEntity? =
        loadEffectiveItems(
            listId,
            accountId
        ).firstOrNull { it.id == itemId }

    suspend fun requireVerifiedSnapshot(
        listId: String,
        accountId: String
    ) {
        check(
            loadSnapshotVerification(listId, accountId) == true
        ) {
            "List contents require synchronisation"
        }
    }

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

    @Query("SELECT * FROM items WHERE id = :itemId AND listId = :listId LIMIT 1")
    suspend fun loadItem(listId: String, itemId: String): ItemEntity?

    @Transaction
    suspend fun saveLocalItemAddition(item: ItemEntity) {
        check(loadList(item.listId)?.onlineState == "LOCAL") {
            "List is no longer local"
        }

        require(item.deletedAt == null)
        insertItem(item)
    }

    @Transaction
    suspend fun saveLocalItemChanges(
        listId: String,
        itemId: String,
        changes: ItemChanges,
        updatedAt: Long
    ): ItemEntity? {
        check(loadList(listId)?.onlineState == "LOCAL") {
            "List is no longer local"
        }

        val current = loadItem(listId, itemId) ?: return null

        if (current.deletedAt != null) return null
        if (changes.isEmpty()) return current

        val updated = changes.applyTo(
            current,
            updatedAt,
            null
        )

        updateItem(updated)
        return updated
    }

    @Transaction
    suspend fun saveLocalItemDeletion(
        listId: String,
        itemId: String
    ) {
        check(loadList(listId)?.onlineState == "LOCAL") {
            "List is no longer local"
        }

        val current = loadItem(listId, itemId) ?: return

        deleteItem(current.id)
    }

    @Query(
        "INSERT OR IGNORE INTO operation_sequence " +
            "(id, lastSequence) VALUES (1, 0)"
    )
    suspend fun initialiseOperationSequence()

    @Query(
        "UPDATE operation_sequence " +
            "SET lastSequence = lastSequence + 1 WHERE id = 1"
    )
    suspend fun incrementOperationSequence()

    @Query(
        "SELECT lastSequence FROM operation_sequence WHERE id = 1"
    )
    suspend fun loadOperationSequence(): Long

    @Query(
        """
        SELECT
            operationId,
            accountId,
            listId,
            deliverySequence,
            'ITEM' AS operationType,
            'PENDING' AS state
        FROM pending_item_operations
        WHERE accountId = :accountId

        UNION ALL

        SELECT
            operationId,
            accountId,
            listId,
            deliverySequence,
            'REORDER' AS operationType,
            state
        FROM pending_reorders
        WHERE accountId = :accountId

        ORDER BY deliverySequence
        """
    )
    suspend fun loadOnlineOperationQueue(
        accountId: String
    ): List<OnlineOperationReference>

    @Query(
        "SELECT * FROM pending_item_operations " +
            "WHERE accountId = :accountId " +
            "AND operationId = :operationId LIMIT 1"
    )
    suspend fun loadPendingItemOperation(
        accountId: String,
        operationId: String
    ): PendingItemOperationEntity?

    @Query(
        "SELECT * FROM pending_reorders " +
            "WHERE accountId = :accountId " +
            "AND operationId = :operationId LIMIT 1"
    )
    suspend fun loadPendingReorder(
        accountId: String,
        operationId: String
    ): PendingReorderEntity?

    @Transaction
    suspend fun allocateOperationSequence(): Long {
        initialiseOperationSequence()
        incrementOperationSequence()
        return loadOperationSequence()
    }

    @Insert
    suspend fun insertSequencedItemOperation(
        operation: PendingItemOperationEntity
    )

    @Transaction
    suspend fun insertPendingItemOperation(
        operation: PendingItemOperationEntity
    ) {
        insertSequencedItemOperation(
            operation.copy(
                deliverySequence =
                    allocateOperationSequence()
            )
        )
    }

    @Query("SELECT * FROM pending_item_operations WHERE accountId = :accountId ORDER BY sequence")
    suspend fun loadPendingItemOperations(accountId: String): List<PendingItemOperationEntity>

    @Query("SELECT * FROM pending_item_operations WHERE accountId = :accountId AND listId = :listId ORDER BY sequence")
    suspend fun loadListItemOperations(accountId: String, listId: String): List<PendingItemOperationEntity>


    @Query(
        """
        DELETE FROM pending_item_operations
        WHERE accountId = :accountId
          AND listId = :listId
          AND operationId = :operationId
        """
    )
    suspend fun deleteAcknowledgedItemByIdentity(
        accountId: String,
        listId: String,
        operationId: String
    )

    @Query(
        """
        DELETE FROM pending_reorders
        WHERE accountId = :accountId
          AND listId = :listId
          AND operationId = :operationId
        """
    )
    suspend fun deleteAcknowledgedReorderByIdentity(
        accountId: String,
        listId: String,
        operationId: String
    )

    /** The local item and its pending operation commit together or not at all. */
    @Transaction
    suspend fun saveOnlineItemAddition(accountId: String, item: ItemEntity) {
        check(loadListAccountState(item.listId, accountId) != null) { "List access withdrawn" }
        require(item.deletedAt == null)
        requireVerifiedSnapshot(item.listId, accountId)

        check(
            loadEffectiveItem(
                item.listId,
                accountId,
                item.id
            ) == null
        ) {
            "Item already exists"
        }

        insertPendingItemOperation(PendingItemOperationEntity.addition(accountId, item))
    }

    /** Merge only user intent into the latest persisted row, never a stale UI copy. */
    @Transaction
    suspend fun saveOnlineItemChanges(
        accountId: String,
        listId: String,
        itemId: String,
        changes: ItemChanges,
        updatedAt: Long,
        operationId: String =
            java.util.UUID.randomUUID().toString()
    ): ItemEntity? {
        check(loadListAccountState(listId, accountId) != null) { "List access withdrawn" }
        requireVerifiedSnapshot(listId, accountId)

        val current =
            loadEffectiveItem(
                listId,
                accountId,
                itemId
            ) ?: return null
        if (current.deletedAt != null) return null
        if (changes.isEmpty()) return current
        val updated = changes.applyTo(current, updatedAt, accountId)
        insertPendingItemOperation(
            PendingItemOperationEntity
                .modification(accountId, updated, changes)
                .copy(operationId = operationId)
        )
        return updated
    }

    @Transaction
    suspend fun saveOnlineItemDeletion(
        accountId: String,
        listId: String,
        itemId: String,
        updatedAt: Long
    ): Boolean {
        check(loadListAccountState(listId, accountId) != null) { "List access withdrawn" }
        requireVerifiedSnapshot(listId, accountId)

        val current =
            loadEffectiveItem(
                listId,
                accountId,
                itemId
            ) ?: return false
        if (current.deletedAt != null) return false
        val deleted = current.copy(
            deletedAt = updatedAt,
            updatedAt = updatedAt,
            updatedByUserId = accountId
        )
        insertPendingItemOperation(PendingItemOperationEntity.deletion(accountId, deleted))
        return true
    }

    @Insert
    suspend fun insertSequencedReorder(
        operation: PendingReorderEntity
    )

    @Transaction
    suspend fun insertPendingReorder(
        operation: PendingReorderEntity
    ) {
        insertSequencedReorder(
            operation.copy(
                deliverySequence =
                    allocateOperationSequence()
            )
        )
    }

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

        check(
            markSnapshotVerified(
                online.id,
                accountId
            ) == 1
        )

        return online
    }

    @Transaction
    suspend fun saveBulkCompletion(
        listId: String,
        accountId: String?,
        itemIds: List<String>,
        completed: Boolean,
        updatedAt: Long,
        expectedUpdatedAt: Long? = null
    ): List<BulkCompletionChange> {
        if (accountId == null) {
            check(loadList(listId)?.onlineState == "LOCAL") {
                "List is no longer local"
            }
        } else {
            check(
                loadListAccountState(
                    listId,
                    accountId
                ) != null
            ) {
                "List access withdrawn"
            }
        }

        if (accountId != null) {
            requireVerifiedSnapshot(listId, accountId)
        }

        val effectiveById =
            loadEffectiveItems(listId, accountId)
                .associateBy { it.id }

        val changed = mutableListOf<BulkCompletionChange>()

        for (itemId in itemIds.distinct()) {
            val current =
                effectiveById[itemId] ?: continue

            if (
                current.deletedAt != null ||
                current.completed == completed
            ) {
                continue
            }

            if (
                expectedUpdatedAt != null &&
                current.updatedAt != expectedUpdatedAt
            ) {
                continue
            }

            val changes = ItemChanges(
                completed = completed
            )

            val originalOperationId =
                if (accountId == null) {
                    null
                } else {
                    java.util.UUID.randomUUID().toString()
                }

            val updated =
                if (accountId == null) {
                    saveLocalItemChanges(
                        listId,
                        itemId,
                        changes,
                        updatedAt
                    )
                } else {
                    saveOnlineItemChanges(
                        accountId,
                        listId,
                        itemId,
                        changes,
                        updatedAt,
                        checkNotNull(originalOperationId)
                    )
                }

            if (updated != null) {
                changed.add(
                    BulkCompletionChange(
                        itemId = updated.id,
                        previousCompleted = current.completed,
                        updatedAt = updated.updatedAt,
                        originalOperationId = originalOperationId
                    )
                )
            }
        }

        return changed
    }

    @Transaction
    suspend fun saveOnlineBulkCompletionUndo(
        accountId: String,
        listId: String,
        receipts: List<BulkCompletionChange>,
        updatedAt: Long
    ): Int {
        check(
            loadListAccountState(listId, accountId) != null
        ) {
            "List access withdrawn"
        }

        requireVerifiedSnapshot(listId, accountId)

        val effectiveById =
            loadEffectiveItems(listId, accountId)
                .associateBy { it.id }

        var queued = 0

        val outstandingByItem =
            loadListItemOperations(accountId, listId)
                .groupBy { it.itemId }

        for (receipt in receipts.distinctBy { it.itemId }) {
            val originalOperationId =
                checkNotNull(receipt.originalOperationId)

            require(originalOperationId.isNotBlank())

            val current =
                effectiveById[receipt.itemId]
                    ?: continue

            if (current.deletedAt != null) {
                continue
            }

            // Do not queue an undo over a newer,
            // outstanding completion change made locally.
            val interveningCompletion =
                hasInterveningCompletionOperation(
                    originalOperationId,
                    outstandingByItem[receipt.itemId]
                        ?: emptyList()
                )

            if (interveningCompletion) {
                continue
            }

            // The authoritative server may reject this
            // request after an intervening remote change.
            val operation =
                PendingItemOperationEntity.completionUndo(
                    accountId = accountId,
                    item = current,
                    originalOperationId = originalOperationId,
                    completed = receipt.previousCompleted,
                    updatedAt = updatedAt
                )

            insertPendingItemOperation(operation)

            queued++
        }

        return queued
    }

    suspend fun applyItemPositions(
        listId: String,
        positions: List<ItemPositionChange>,
        updatedAt: Long,
        accountId: String?
    ) {
        for (change in positions) {
            val current = loadItem(
                listId,
                change.itemId
            ) ?: continue

            val updated = change.applyTo(
                current,
                updatedAt,
                accountId
            )

            if (updated != current) {
                updateItem(updated)
            }
        }
    }

    @Transaction
    suspend fun saveLocalReorder(
        listId: String,
        positions: List<ItemPositionChange>,
        updatedAt: Long
    ) {
        check(loadList(listId)?.onlineState == "LOCAL") {
            "List is no longer local"
        }

        applyItemPositions(
            listId,
            positions,
            updatedAt,
            null
        )
    }

    /** Commit position changes and durable reorder intent together. */
    @Transaction
    suspend fun saveReorderAndEnqueue(
        positions: List<ItemPositionChange>,
        operation: PendingReorderEntity
    ) {
        require(positions.isNotEmpty())

        check(
            loadListAccountState(
                operation.listId,
                operation.accountId
            ) != null
        ) {
            "List access withdrawn"
        }

        requireVerifiedSnapshot(
            operation.listId,
            operation.accountId
        )

        val moved = checkNotNull(
            loadEffectiveItem(
                operation.listId,
                operation.accountId,
                operation.movedItemId
            )
        ) {
            "Moved item no longer exists"
        }

        check(
            moved.deletedAt == null &&
                moved.completed == operation.movedCompleted
        ) {
            "Moved item changed during reorder"
        }

        insertPendingReorder(operation)
    }

    @Query("DELETE FROM lists WHERE id = :listId")
    suspend fun deleteList(listId: String)

    @Query("DELETE FROM items WHERE id = :itemId")
    suspend fun deleteItem(itemId: String)

    /**
     * Commit authoritative shared state independently
     * of account-specific pending operations.
     */
    @Transaction
    suspend fun mergeRemoteItems(
        listId: String,
        accountId: String,
        remoteItems: List<ItemEntity>,
        acknowledgedOperations:
            List<OnlineOperationReference> = emptyList()
    ) {
        check(
            loadListAccountState(listId, accountId) != null
        ) {
            "List access withdrawn"
        }

        require(
            acknowledgedOperations.all {
                it.accountId == accountId &&
                    it.listId == listId &&
                    it.operationType in setOf("ITEM", "REORDER")
            }
        ) {
            "Acknowledgement belongs to another account or list"
        }

        require(remoteItems.all { it.listId == listId }) {
            "Remote snapshot contains unrelated items"
        }

        val remoteById =
            remoteItems.associateBy { it.id }

        require(remoteById.size == remoteItems.size) {
            "Remote snapshot contains duplicate items"
        }

        val cachedItems = loadAllItems(listId)
        val cachedById =
            cachedItems.associateBy { it.id }

        for (cached in cachedItems) {
            if (cached.id !in remoteById) {
                deleteItem(cached.id)
            }
        }

        val additions = remoteItems.filter {
            it.id !in cachedById
        }

        val modifications = remoteItems.filter {
            val previous = cachedById[it.id]
            previous != null && previous != it
        }

        if (additions.isNotEmpty()) {
            insertItems(additions)
        }

        if (modifications.isNotEmpty()) {
            updateItems(modifications)
        }

        check(
            markSnapshotVerified(
                listId,
                accountId
            ) == 1
        ) {
            "Could not verify authoritative snapshot"
        }

        // Snapshot persistence and acknowledgement
        // removal must commit together.
        for (
            operation in acknowledgedOperations
                .distinctBy { it.operationId }
        ) {
            when (operation.operationType) {
                "ITEM" ->
                    deleteAcknowledgedItemByIdentity(
                        accountId = accountId,
                        listId = listId,
                        operationId = operation.operationId
                    )

                "REORDER" ->
                    deleteAcknowledgedReorderByIdentity(
                        accountId = accountId,
                        listId = listId,
                        operationId = operation.operationId
                    )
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
