package net.golistgo.app

import org.junit.Assert.*
import org.junit.Test

class ItemPositionChangeTest {

    private val original = ItemEntity(
        id = "item",
        listId = "list",
        description = "Milk",
        quantity = 3,
        completed = false,
        position = 10,
        createdAt = 100,
        updatedAt = 200,
        createdByUserId = "creator",
        updatedByUserId = "previous"
    )

    private val change = ItemPositionChange(
        itemId = original.id,
        completed = false,
        position = 80
    )

    @Test
    fun reorderPreservesConcurrentDescriptionChange() {
        val current = original.copy(
            description = "Oat milk"
        )

        val updated = change.applyTo(
            current,
            300,
            "actor"
        )

        assertEquals(
            current.copy(
                position = 80,
                updatedAt = 300,
                updatedByUserId = "actor"
            ),
            updated
        )
    }

    @Test
    fun reorderPreservesConcurrentQuantityChange() {
        val current = original.copy(quantity = 9)

        assertEquals(
            9,
            change.applyTo(current, 300, "actor").quantity
        )
    }

    @Test
    fun reorderPreservesCreatorAttribution() {
        val updated = change.applyTo(
            original,
            300,
            "actor"
        )

        assertEquals("creator", updated.createdByUserId)
        assertEquals("actor", updated.updatedByUserId)
        assertEquals(100L, updated.createdAt)
    }

    @Test
    fun reorderDoesNotModifyDeletedItem() {
        val deleted = original.copy(
            deletedAt = 250
        )

        assertEquals(
            deleted,
            change.applyTo(deleted, 300, "actor")
        )
    }

    @Test
    fun reorderDoesNotMoveItemBetweenCompletionGroups() {
        val completed = original.copy(
            completed = true
        )

        assertEquals(
            completed,
            change.applyTo(completed, 300, "actor")
        )
    }

    @Test
    fun unchangedPositionPreservesModificationMetadata() {
        val current = original.copy(position = 80)

        assertEquals(
            current,
            change.applyTo(current, 300, "actor")
        )
    }

    @Test
    fun localReorderDoesNotAssignAccountAttribution() {
        val updated = change.applyTo(
            original,
            300,
            null
        )

        assertEquals(80, updated.position)
        assertNull(updated.updatedByUserId)
    }

    @Test(expected = IllegalArgumentException::class)
    fun reorderRejectsUnrelatedItem() {
        change.applyTo(
            original.copy(id = "another-item"),
            300,
            "actor"
        )
    }
}
