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
            emptyList()
    ): List<ItemEntity> =
        reconcileOnlineItems(
            listId,
            accountId,
            remoteItems,
            pending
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
        ).copy(sequence = sequence)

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
            ).copy(sequence = 1)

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
            ).copy(sequence = 1)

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


    @Test
    fun pendingReorderPreservesPositionButAcceptsRemoteContents() {
        val local = remote.copy(position = 80)

        val authoritative = remote.copy(
            description = "Updated online",
            quantity = 9,
            position = 20
        )

        val result = preservePendingReorderPositions(
            listOf(authoritative),
            listOf(local)
        ).single()

        assertEquals(
            authoritative.copy(position = 80),
            result
        )
    }

    @Test
    fun pendingReorderDoesNotOverrideRemoteDeletion() {
        val deleted = remote.copy(
            deletedAt = 500,
            position = 20
        )

        assertEquals(
            listOf(deleted),
            preservePendingReorderPositions(
                listOf(deleted),
                listOf(remote.copy(position = 80))
            )
        )
    }

    @Test
    fun remoteCompletionChangeRetainsAuthoritativePosition() {
        val authoritative = remote.copy(
            completed = true,
            position = 20
        )

        assertEquals(
            listOf(authoritative),
            preservePendingReorderPositions(
                listOf(authoritative),
                listOf(remote.copy(position = 80))
            )
        )
    }

    @Test
    fun pendingReorderDoesNotHideNewRemoteItems() {
        val added = remote.copy(
            id = "new",
            position = 30
        )

        val result = preservePendingReorderPositions(
            listOf(remote, added),
            listOf(remote.copy(position = 80))
        )

        assertEquals(2, result.size)
        assertEquals(80, result.first().position)
        assertEquals(added, result.last())
    }

}
