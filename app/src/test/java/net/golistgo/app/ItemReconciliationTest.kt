package net.golistgo.app

import org.junit.Assert.*
import org.junit.Test

class ItemReconciliationTest {

    private val accountId = "account"
    private val listId = "list"

    private val remote = ItemEntity(
        id = "milk",
        listId = listId,
        description = "Milk",
        quantity = 3,
        completed = false,
        position = 10,
        createdAt = 100,
        updatedAt = 200,
        createdByUserId = "creator",
        updatedByUserId = "other"
    )

    private fun reconcile(
        remoteItems: List<ItemEntity> = listOf(remote),
        pending: List<PendingItemOperationEntity> =
            emptyList(),
        reorders: List<PendingReorderEntity> =
            emptyList()
    ): List<ItemEntity> =
        reconcileOnlineItems(
            listId,
            accountId,
            remoteItems,
            pending,
            reorders
        )

    private fun modification(
        changes: ItemChanges,
        sequence: Long = 1,
        item: ItemEntity = remote
    ): PendingItemOperationEntity =
        PendingItemOperationEntity.modification(
            accountId,
            item.copy(updatedAt = 300),
            changes
        ).copy(sequence = sequence, deliverySequence = sequence)

    @Test
    fun serverContentsAreAuthoritativeWithoutPendingOperations() {
        assertEquals(
            listOf(remote),
            reconcile()
        )
    }

    @Test
    fun pendingCompletionPreservesRemoteDescriptionAndQuantity() {
        val changedRemote = remote.copy(
            description = "Oat milk",
            quantity = 7
        )

        val result = reconcile(
            remoteItems = listOf(changedRemote),
            pending = listOf(
                modification(ItemChanges(completed = true))
            )
        ).single()

        assertEquals("Oat milk", result.description)
        assertEquals(7, result.quantity)
        assertTrue(result.completed)
    }

    @Test
    fun pendingDescriptionPreservesRemoteCompletionAndPosition() {
        val changedRemote = remote.copy(
            completed = true,
            position = 90
        )

        val result = reconcile(
            remoteItems = listOf(changedRemote),
            pending = listOf(
                modification(
                    ItemChanges(description = "Cream")
                )
            )
        ).single()

        assertEquals("Cream", result.description)
        assertTrue(result.completed)
        assertEquals(90, result.position)
    }

    @Test
    fun explicitQuantityClearingSurvivesRemoteRefresh() {
        val result = reconcile(
            pending = listOf(
                modification(
                    ItemChanges(quantityChanged = true)
                )
            )
        ).single()

        assertNull(result.quantity)
    }

    @Test
    fun pendingIntentDoesNotDependOnDeviceClock() {
        val changedRemote = remote.copy(
            updatedAt = Long.MAX_VALUE,
            quantity = 9
        )

        val result = reconcile(
            remoteItems = listOf(changedRemote),
            pending = listOf(
                modification(
                    ItemChanges(description = "Bread")
                )
            )
        ).single()

        assertEquals("Bread", result.description)
        assertEquals(9, result.quantity)
    }

    @Test
    fun pendingOperationsReplayInDeliverySequence() {
        val first = modification(
            ItemChanges(description = "Bread"),
            sequence = 1
        )

        val second = modification(
            ItemChanges(description = "Wholemeal bread"),
            sequence = 2
        )

        val result = reconcile(
            pending = listOf(second, first)
        ).single()

        assertEquals("Wholemeal bread", result.description)
    }

    @Test
    fun offlineAdditionRemainsVisible() {
        val added = remote.copy(id = "offline")

        val operation =
            PendingItemOperationEntity.addition(
                accountId,
                added
            )

        val result = reconcile(
            pending = listOf(operation)
        )

        assertEquals(
            setOf("milk", "offline"),
            result.map { it.id }.toSet()
        )
    }

    @Test
    fun additionAlreadyPresentRemainsAuthoritative() {
        val operation =
            PendingItemOperationEntity.addition(
                accountId,
                remote
            )

        val changedRemote = remote.copy(
            description = "Modified online",
            quantity = 8
        )

        val result = reconcile(
            remoteItems = listOf(changedRemote),
            pending = listOf(operation)
        )

        assertEquals(listOf(changedRemote), result)
    }

    @Test
    fun offlineAdditionAndSubsequentModificationAreReplayed() {
        val addition =
            PendingItemOperationEntity.addition(
                accountId,
                remote
            ).copy(sequence = 1, deliverySequence = 1)

        val update = modification(
            ItemChanges(description = "Changed offline"),
            sequence = 2
        )

        val result = reconcile(
            remoteItems = emptyList(),
            pending = listOf(addition, update)
        ).single()

        assertEquals("Changed offline", result.description)
    }

    @Test
    fun remoteTombstonePreventsDelayedModification() {
        val deleted = remote.copy(deletedAt = 400)

        val result = reconcile(
            remoteItems = listOf(deleted),
            pending = listOf(
                modification(
                    ItemChanges(description = "Delayed")
                )
            )
        )

        assertEquals(listOf(deleted), result)
    }

    @Test
    fun remoteTombstonePreventsRepeatedAddition() {
        val deleted = remote.copy(deletedAt = 400)

        val operation =
            PendingItemOperationEntity.addition(
                accountId,
                remote
            )

        assertEquals(
            listOf(deleted),
            reconcile(
                remoteItems = listOf(deleted),
                pending = listOf(operation)
            )
        )
    }

    @Test
    fun missingRemoteItemIsNotRecreatedByModification() {
        assertTrue(
            reconcile(
                remoteItems = emptyList(),
                pending = listOf(
                    modification(
                        ItemChanges(description = "Delayed")
                    )
                )
            ).isEmpty()
        )
    }

    @Test
    fun pendingDeletionProducesTombstone() {
        val deletion =
            PendingItemOperationEntity.deletion(
                accountId,
                remote.copy(updatedAt = 300)
            )

        val result = reconcile(
            pending = listOf(deletion)
        ).single()

        assertEquals(300L, result.deletedAt)
    }

    @Test
    fun modificationCannotResurrectPendingDeletion() {
        val deletion =
            PendingItemOperationEntity.deletion(
                accountId,
                remote.copy(updatedAt = 300)
            ).copy(sequence = 1, deliverySequence = 1)

        val update = modification(
            ItemChanges(description = "Delayed"),
            sequence = 2
        )

        val result = reconcile(
            pending = listOf(deletion, update)
        ).single()

        assertNotNull(result.deletedAt)
        assertEquals(remote.description, result.description)
    }

    @Test
    fun operationsFromAnotherAccountAreExcluded() {
        val foreignOperation = modification(
            ItemChanges(description = "Foreign")
        ).copy(accountId = "another-account")

        assertEquals(
            listOf(remote),
            reconcile(pending = listOf(foreignOperation))
        )
    }

    @Test
    fun operationsForAnotherListAreExcluded() {
        val foreignOperation = modification(
            ItemChanges(description = "Foreign")
        ).copy(listId = "another-list")

        assertEquals(
            listOf(remote),
            reconcile(pending = listOf(foreignOperation))
        )
    }

    @Test
    fun acknowledgedOperationNoLongerOverridesServer() {
        val pending = modification(
            ItemChanges(description = "Offline edit")
        )

        assertEquals(
            "Offline edit",
            reconcile(
                pending = listOf(pending)
            ).single().description
        )

        val authoritative = remote.copy(
            description = "Subsequent online edit"
        )

        assertEquals(
            listOf(authoritative),
            reconcile(
                remoteItems = listOf(authoritative)
            )
        )
    }

    @Test
    fun unrelatedRemoteAdditionsRemainVisible() {
        val added = remote.copy(
            id = "bread",
            description = "Bread"
        )

        val result = reconcile(
            remoteItems = listOf(remote, added),
            pending = listOf(
                modification(ItemChanges(completed = true))
            )
        )

        assertEquals(2, result.size)
        assertEquals(added, result.first())
        assertTrue(result.last().completed)
    }

    @Test(expected = IllegalArgumentException::class)
    fun unrelatedRemoteItemsAreRejected() {
        reconcile(
            remoteItems = listOf(
                remote.copy(listId = "foreign-list")
            )
        )
    }



    private val bread = remote.copy(
        id = "bread",
        description = "Bread",
        position = 20
    )

    private val cheese = remote.copy(
        id = "cheese",
        description = "Cheese",
        position = 30
    )

    private fun move(
        sequence: Long = 1,
        moved: String = "milk",
        before: String? = "bread",
        after: String? = "cheese",
        state: String = "PENDING",
        completed: Boolean = false
    ) = PendingReorderEntity(
        operationId = "reorder-$sequence",
        accountId = accountId,
        listId = listId,
        expectedRevision = null,
        movedItemId = moved,
        movedCompleted = completed,
        beforeItemId = before,
        afterItemId = after,
        baseOrderJson = "[]",
        targetOrderJson = "[]",
        createdAt = 300L,
        state = state,
        deliverySequence = sequence
    )

    @Test
    fun pendingMovePreservesAuthoritativeItemContents() {
        val authoritative = remote.copy(
            description = "Oat milk",
            quantity = 9,
            updatedAt = 500
        )

        val result = reconcile(
            remoteItems = listOf(
                authoritative,
                bread,
                cheese
            ),
            reorders = listOf(move())
        )

        assertEquals(
            listOf("bread", "milk", "cheese"),
            result.map { it.id }
        )

        assertEquals(
            authoritative.copy(position = 20),
            result.first { it.id == "milk" }
        )
    }

    @Test
    fun rejectedMoveDoesNotAffectOrdering() {
        val canonical = listOf(remote, bread, cheese)

        assertEquals(
            canonical,
            reconcile(
                remoteItems = canonical,
                reorders = listOf(
                    move(state = "CONFLICT")
                )
            )
        )
    }

    @Test
    fun retryableMoveRetainsOptimisticOrdering() {
        val result = reconcile(
            remoteItems = listOf(remote, bread, cheese),
            reorders = listOf(
                move(state = "RETRY")
            )
        )

        assertEquals(
            listOf("bread", "milk", "cheese"),
            result.map { it.id }
        )
    }

    @Test
    fun rejectedMoveIsNotReplayedBeforeLaterMove() {
        val result = reconcile(
            remoteItems = listOf(remote, bread, cheese),
            reorders = listOf(
                move(
                    sequence = 1,
                    state = "CONFLICT"
                ),
                move(
                    sequence = 2,
                    moved = "cheese",
                    before = null,
                    after = "milk"
                )
            )
        )

        assertEquals(
            listOf("cheese", "milk", "bread"),
            result.map { it.id }
        )
    }

    @Test
    fun pendingMovePreservesRemoteAdditions() {
        val added = remote.copy(
            id = "new",
            position = 15
        )

        val result = reconcile(
            remoteItems = listOf(
                remote,
                bread,
                cheese,
                added
            ),
            reorders = listOf(move())
        )

        assertEquals(
            listOf("new", "bread", "milk", "cheese"),
            result.map { it.id }
        )
    }

    @Test
    fun pendingMoveCannotResurrectRemoteDeletion() {
        val deleted = remote.copy(deletedAt = 500)

        val canonical = listOf(
            deleted,
            bread,
            cheese
        )

        assertEquals(
            canonical,
            reconcile(
                remoteItems = canonical,
                reorders = listOf(move())
            )
        )
    }

    @Test
    fun remoteCompletionChangeInvalidatesPendingMove() {
        val completed = remote.copy(
            completed = true
        )

        val canonical = listOf(
            bread,
            cheese,
            completed
        )

        assertEquals(
            canonical,
            reconcile(
                remoteItems = canonical,
                reorders = listOf(move())
            )
        )
    }

    @Test
    fun reorderDoesNotModifyOtherCompletionGroup() {
        val checked = remote.copy(
            id = "checked",
            completed = true,
            position = 90
        )

        val result = reconcile(
            remoteItems = listOf(
                remote,
                bread,
                cheese,
                checked
            ),
            reorders = listOf(move())
        )

        assertEquals(
            checked,
            result.first { it.id == "checked" }
        )
    }

    @Test
    fun foreignAccountReorderIsExcluded() {
        val canonical = listOf(remote, bread, cheese)

        assertEquals(
            canonical,
            reconcile(
                remoteItems = canonical,
                reorders = listOf(
                    move().copy(accountId = "foreign")
                )
            )
        )
    }

    @Test
    fun foreignListReorderIsExcluded() {
        val canonical = listOf(remote, bread, cheese)

        assertEquals(
            canonical,
            reconcile(
                remoteItems = canonical,
                reorders = listOf(
                    move().copy(listId = "foreign")
                )
            )
        )
    }

    @Test
    fun additionIsReplayedBeforeSubsequentMove() {
        val addition =
            PendingItemOperationEntity.addition(
                accountId,
                cheese
            ).copy(
                sequence = 1,
                deliverySequence = 1
            )

        val result = reconcile(
            remoteItems = listOf(remote, bread),
            pending = listOf(addition),
            reorders = listOf(
                move(
                    sequence = 2,
                    moved = "cheese",
                    before = null,
                    after = "milk"
                )
            )
        )

        assertEquals(
            listOf("cheese", "milk", "bread"),
            result.map { it.id }
        )
    }

    @Test
    fun laterCompletionPreservesEarlierMovePosition() {
        val completion = modification(
            ItemChanges(completed = true),
            sequence = 2
        )

        val result = reconcile(
            remoteItems = listOf(remote, bread, cheese),
            pending = listOf(completion),
            reorders = listOf(move(sequence = 1))
        )

        val completed =
            result.first { it.id == "milk" }

        assertTrue(completed.completed)
        assertEquals(20, completed.position)
    }

    @Test
    fun earlierCompletionPreventsInvalidSubsequentMove() {
        val completion = modification(
            ItemChanges(completed = true),
            sequence = 1
        )

        val result = reconcile(
            remoteItems = listOf(remote, bread, cheese),
            pending = listOf(completion),
            reorders = listOf(move(sequence = 2))
        )

        val completed =
            result.first { it.id == "milk" }

        assertTrue(completed.completed)
        assertEquals(10, completed.position)
    }

    @Test
    fun laterDeletionPreservesRemainingItems() {
        val deletion =
            PendingItemOperationEntity.deletion(
                accountId,
                remote
            ).copy(
                sequence = 2,
                deliverySequence = 2
            )

        val result = reconcile(
            remoteItems = listOf(remote, bread, cheese),
            pending = listOf(deletion),
            reorders = listOf(move(sequence = 1))
        )

        assertNotNull(
            result.first { it.id == "milk" }.deletedAt
        )

        assertEquals(
            listOf("bread", "cheese"),
            result.filter {
                it.deletedAt == null
            }.map { it.id }
        )
    }

    @Test
    fun movesReplayInPersistentSequenceNotInputOrder() {
        val result = reconcile(
            remoteItems = listOf(remote, bread, cheese),
            reorders = listOf(
                move(
                    sequence = 2,
                    moved = "cheese",
                    before = null,
                    after = "bread"
                ),
                move(sequence = 1)
            )
        )

        assertEquals(
            listOf("cheese", "bread", "milk"),
            result.map { it.id }
        )
    }

    @Test
    fun missingReorderAnchorsPreserveAuthoritativeOrder() {
        val canonical = listOf(remote, bread, cheese)

        assertEquals(
            canonical,
            reconcile(
                remoteItems = canonical,
                reorders = listOf(
                    move(
                        before = "missing-before",
                        after = "missing-after"
                    )
                )
            )
        )
    }

    @Test
    fun alreadySatisfiedMovePreservesCanonicalPositions() {
        val canonical = listOf(
            bread.copy(position = 100),
            remote.copy(position = 200),
            cheese.copy(position = 300)
        )

        assertEquals(
            canonical,
            reconcile(
                remoteItems = canonical,
                reorders = listOf(move())
            )
        )
    }

    private fun pendingUndo(
        sequence: Long = 2
    ) = PendingItemOperationEntity.completionUndo(
        accountId = accountId,
        item = remote,
        originalOperationId = "original-completion",
        completed = true,
        updatedAt = 400
    ).copy(
        deliverySequence = sequence
    )

    @Test
    fun pendingUndoPreservesUnrelatedRemoteContents() {
        val authoritative = remote.copy(
            completed = false,
            description = "Updated online",
            quantity = 9
        )

        val result = reconcile(
            remoteItems = listOf(authoritative),
            pending = listOf(pendingUndo())
        ).single()

        assertTrue(result.completed)
        assertEquals("Updated online", result.description)
        assertEquals(9, result.quantity)
    }

    @Test
    fun pendingUndoCannotResurrectDeletedItem() {
        val deleted = remote.copy(deletedAt = 500)

        assertEquals(
            listOf(deleted),
            reconcile(
                remoteItems = listOf(deleted),
                pending = listOf(pendingUndo())
            )
        )
    }

    @Test
    fun pendingUndoCannotRecreateMissingItem() {
        assertTrue(
            reconcile(
                remoteItems = emptyList(),
                pending = listOf(pendingUndo())
            ).isEmpty()
        )
    }

    @Test
    fun pendingUndoFollowsOriginalCompletionOperation() {
        val original = modification(
            ItemChanges(completed = false),
            sequence = 1
        ).copy(
            operationId = "original-completion"
        )

        val result = reconcile(
            remoteItems = listOf(
                remote.copy(completed = true)
            ),
            pending = listOf(
                pendingUndo(),
                original
            )
        ).single()

        assertTrue(result.completed)
    }

    @Test
    fun laterCompletionIntentTakesPrecedenceOverUndo() {
        val result = reconcile(
            pending = listOf(
                modification(
                    ItemChanges(completed = false),
                    sequence = 3
                ),
                pendingUndo(sequence = 2)
            )
        ).single()

        assertFalse(result.completed)
    }

    @Test
    fun rejectedUndoNoLongerOverridesAuthoritativeState() {
        val authoritative = remote.copy(
            completed = false,
            updatedAt = 500
        )

        assertTrue(
            reconcile(
                remoteItems = listOf(authoritative),
                pending = listOf(pendingUndo())
            ).single().completed
        )

        assertEquals(
            listOf(authoritative),
            reconcile(
                remoteItems = listOf(authoritative)
            )
        )
    }

    @Test
    fun foreignAccountUndoDoesNotAffectLocalPresentation() {
        assertEquals(
            listOf(remote),
            reconcile(
                pending = listOf(
                    pendingUndo().copy(
                        accountId = "foreign"
                    )
                )
            )
        )
    }

    private fun accountView(
        account: String,
        snapshot: List<ItemEntity>,
        operations: List<PendingItemOperationEntity>,
        reorders: List<PendingReorderEntity> = emptyList()
    ): List<ItemEntity> =
        reconcileOnlineItems(
            listId = listId,
            accountId = account,
            remoteItems = snapshot,
            pendingOperations = operations,
            pendingReorders = reorders
        ).filter { it.deletedAt == null }

    @Test
    fun switchingAccountsIsolatesOfflineAddition() {
        val snapshot = listOf(remote)
        val addition =
            PendingItemOperationEntity.addition(
                accountId,
                bread
            )

        val operations = listOf(addition)

        val owner = accountView(
            accountId, snapshot, operations
        )

        val other = accountView(
            "another-account", snapshot, operations
        )

        assertEquals(
            setOf("milk", "bread"),
            owner.map { it.id }.toSet()
        )

        assertEquals(snapshot, other)

        assertEquals(
            owner,
            accountView(accountId, snapshot, operations)
        )
    }

    @Test
    fun accountsHaveIndependentPendingFieldChanges() {
        val snapshot = listOf(remote)

        val ownerEdit = modification(
            ItemChanges(description = "Owner draft"),
            sequence = 1
        )

        val memberEdit = modification(
            ItemChanges(
                quantityChanged = true,
                quantity = 12
            ),
            sequence = 2
        ).copy(accountId = "member")

        val operations = listOf(ownerEdit, memberEdit)

        val owner = accountView(
            accountId, snapshot, operations
        ).single()

        val member = accountView(
            "member", snapshot, operations
        ).single()

        assertEquals("Owner draft", owner.description)
        assertEquals(remote.quantity, owner.quantity)

        assertEquals(remote.description, member.description)
        assertEquals(12, member.quantity)

        assertEquals(
            snapshot,
            accountView("third-account", snapshot, operations)
        )
    }

    @Test
    fun pendingDeletionDoesNotHideItemFromAnotherAccount() {
        val snapshot = listOf(remote)

        val operations = listOf(
            PendingItemOperationEntity.deletion(
                accountId,
                remote.copy(updatedAt = 300)
            )
        )

        assertTrue(
            accountView(
                accountId, snapshot, operations
            ).isEmpty()
        )

        assertEquals(
            snapshot,
            accountView(
                "another-account", snapshot, operations
            )
        )
    }

    @Test
    fun switchingAccountsDoesNotSharePendingReorder() {
        val snapshot = listOf(remote, bread, cheese)
        val reorders = listOf(move())

        val owner = accountView(
            accountId, snapshot, emptyList(), reorders
        )

        assertEquals(
            listOf("bread", "milk", "cheese"),
            owner.map { it.id }
        )

        assertEquals(
            snapshot,
            accountView(
                "another-account",
                snapshot,
                emptyList(),
                reorders
            )
        )

        assertEquals(
            owner,
            accountView(
                accountId,
                snapshot,
                emptyList(),
                reorders
            )
        )
    }

    @Test
    fun pendingUndoRemainsPrivateToOriginatingAccount() {
        val snapshot = listOf(remote)
        val operations = listOf(pendingUndo())

        assertTrue(
            accountView(
                accountId, snapshot, operations
            ).single().completed
        )

        assertFalse(
            accountView(
                "another-account", snapshot, operations
            ).single().completed
        )
    }

    @Test
    fun acknowledgedAdditionRemainsVisibleAcrossCacheTransition() {
        val operation =
            PendingItemOperationEntity.addition(
                accountId,
                bread
            )

        val before = accountView(
            accountId,
            listOf(remote),
            listOf(operation)
        )

        val authoritative = listOf(
            remote,
            bread.copy(updatedAt = 900)
        )

        val retrying = accountView(
            accountId,
            authoritative,
            listOf(operation)
        )

        val committed = accountView(
            accountId,
            authoritative,
            emptyList()
        )

        assertEquals(
            before.map { it.id },
            committed.map { it.id }
        )

        assertEquals(authoritative, retrying)
        assertEquals(authoritative, committed)
    }

    @Test
    fun acknowledgementPreservesLaterPendingIntent() {
        val first = modification(
            ItemChanges(description = "First edit"),
            sequence = 1
        )

        val second = modification(
            ItemChanges(description = "Second edit"),
            sequence = 2
        )

        val before = accountView(
            accountId,
            listOf(remote),
            listOf(first, second)
        ).single()

        val snapshot = listOf(
            remote.copy(
                description = "First edit",
                updatedAt = 500
            )
        )

        val after = accountView(
            accountId,
            snapshot,
            listOf(second)
        ).single()

        assertEquals("Second edit", before.description)
        assertEquals(before.description, after.description)

        assertEquals(
            "First edit",
            accountView(
                "another-account",
                snapshot,
                listOf(second)
            ).single().description
        )
    }

    @Test
    fun acknowledgedDeletionDoesNotReappear() {
        val operation =
            PendingItemOperationEntity.deletion(
                accountId,
                remote.copy(updatedAt = 300)
            )

        val before = accountView(
            accountId,
            listOf(remote),
            listOf(operation)
        )

        val snapshot = listOf(
            remote.copy(deletedAt = 500)
        )

        val after = accountView(
            accountId,
            snapshot,
            emptyList()
        )

        assertTrue(before.isEmpty())
        assertTrue(after.isEmpty())
    }

    @Test
    fun acknowledgedReorderRetainsAuthoritativeOrder() {
        val snapshot = listOf(remote, bread, cheese)

        val before = accountView(
            accountId,
            snapshot,
            emptyList(),
            listOf(move())
        )

        val authoritative = listOf(
            bread.copy(position = 10),
            remote.copy(position = 20),
            cheese.copy(position = 30)
        )

        val after = accountView(
            accountId,
            authoritative,
            emptyList()
        )

        assertEquals(
            before.map { it.id },
            after.map { it.id }
        )

        assertEquals(authoritative, after)
    }

    @Test
    fun reconciliationNeverMutatesAuthoritativeInput() {
        val snapshot = mutableListOf(remote, bread, cheese)
        val original = snapshot.toList()

        accountView(
            accountId,
            snapshot,
            listOf(
                modification(
                    ItemChanges(description = "Private edit")
                )
            ),
            listOf(move(sequence = 2))
        )

        assertEquals(original, snapshot)
    }
}
