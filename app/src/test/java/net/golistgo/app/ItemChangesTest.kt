package net.golistgo.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ItemChangesTest {
    private val item = ItemEntity(
        id = "item", listId = "list", description = "Milk", quantity = 3,
        completed = false, position = 7, createdAt = 100, updatedAt = 200,
        createdByUserId = "creator", updatedByUserId = "other"
    )

    @Test
    fun checkingPreservesConcurrentQuantityAndDescription() {
        val current = item.copy(description = "Oat milk", quantity = 5)
        val updated = ItemChanges(completed = true).applyTo(current, 300, "actor")
        assertEquals(current.copy(completed = true, updatedAt = 300, updatedByUserId = "actor"), updated)
    }

    @Test
    fun descriptionEditPreservesCompletionAndPosition() {
        val current = item.copy(completed = true, position = 10)
        val updated = ItemChanges(description = "Cream").applyTo(current, 300, "actor")
        assertEquals(current.copy(description = "Cream", updatedAt = 300, updatedByUserId = "actor"), updated)
    }

    @Test
    fun omittedQuantityAndExplicitNullAreDifferent() {
        assertEquals(item.quantity, ItemChanges(completed = true).applyTo(item, 300, "actor").quantity)
        assertNull(ItemChanges(quantityChanged = true).applyTo(item, 300, "actor").quantity)
        assertEquals(1, ItemChanges(quantityChanged = true, quantity = 1).applyTo(item, 300, "actor").quantity)
    }

    @Test
    fun pendingModificationContainsOnlyDeliberateChanges() {
        val changes = ItemChanges(completed = false)
        val queued = PendingItemOperationEntity.modification("actor", item, changes)
        assertEquals(PendingItemOperationEntity.UPDATE, queued.kind)
        assertEquals("actor", queued.accountId)
        assertEquals(item.id, queued.itemId)
        assertEquals(changes, queued.changes())
        assertNull(queued.description)
        assertNull(queued.position)
        assertFalse(queued.quantityChanged)
    }

    @Test
    fun additionRetainsOriginalPayloadAndDeletionUsesIdentity() {
        val added = PendingItemOperationEntity.addition("actor", item)
        assertEquals(PendingItemOperationEntity.ADD, added.kind)
        assertEquals(item.description, added.description)
        assertEquals(item.quantity, added.quantity)
        assertEquals(item.position, added.position)
        assertEquals(item.createdAt, added.createdAt)
        assertTrue(added.quantityChanged)
        val deleted = PendingItemOperationEntity.deletion("actor", item)
        assertEquals(PendingItemOperationEntity.DELETE, deleted.kind)
        assertEquals(item.id, deleted.itemId)
        assertTrue(deleted.changes().isEmpty())
    }

    @Test
    fun emptyChangesDoNotModifyItem() {
        assertTrue(ItemChanges().isEmpty())
        assertEquals(item, ItemChanges().applyTo(item, 300, "actor"))
    }
}
