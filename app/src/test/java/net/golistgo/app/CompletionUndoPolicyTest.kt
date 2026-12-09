package net.golistgo.app

import org.junit.Assert.*
import org.junit.Test

class CompletionUndoPolicyTest {

    private fun operation(
        id: String,
        sequence: Long,
        kind: String = PendingItemOperationEntity.UPDATE,
        completed: Boolean? = null,
        description: String? = null
    ) = PendingItemOperationEntity(
        operationId = id,
        accountId = "account",
        listId = "list",
        itemId = "item",
        kind = kind,
        updatedAt = 100,
        completed = completed,
        description = description,
        deliverySequence = sequence
    )

    private val original =
        operation(
            id = "original",
            sequence = 10,
            completed = false
        )

    private fun blocked(
        vararg operations: PendingItemOperationEntity
    ): Boolean =
        hasInterveningCompletionOperation(
            "original",
            operations.toList()
        )

    @Test
    fun acknowledgedOriginalDoesNotPreventUndo() {
        assertFalse(blocked())
    }

    @Test
    fun outstandingOriginalDoesNotPreventUndo() {
        assertFalse(blocked(original))
    }

    @Test
    fun earlierCompletionDoesNotPreventUndo() {
        assertFalse(
            blocked(
                original,
                operation(
                    "earlier",
                    5,
                    completed = true
                )
            )
        )
    }

    @Test
    fun laterCompletionPreventsUndo() {
        assertTrue(
            blocked(
                original,
                operation(
                    "later",
                    20,
                    completed = true
                )
            )
        )
    }

    @Test
    fun laterSameValueCompletionPreventsUndo() {
        assertTrue(
            blocked(
                original,
                operation(
                    "later",
                    20,
                    completed = false
                )
            )
        )
    }

    @Test
    fun laterDescriptionChangeDoesNotPreventUndo() {
        assertFalse(
            blocked(
                original,
                operation(
                    "description",
                    20,
                    description = "Updated"
                )
            )
        )
    }

    @Test
    fun laterQuantityChangeDoesNotPreventUndo() {
        assertFalse(
            blocked(
                original,
                operation("quantity", 20).copy(
                    quantityChanged = true,
                    quantity = 8
                )
            )
        )
    }

    @Test
    fun laterDeletionPreventsUndo() {
        assertTrue(
            blocked(
                original,
                operation(
                    "deleted",
                    20,
                    kind = PendingItemOperationEntity.DELETE
                )
            )
        )
    }

    @Test
    fun existingConditionalUndoPreventsDuplicateUndo() {
        assertTrue(
            blocked(
                original,
                operation(
                    "undo",
                    20,
                    kind =
                        PendingItemOperationEntity.UNDO_COMPLETION
                )
            )
        )
    }

    @Test
    fun acknowledgedOriginalWithNewCompletionPreventsUndo() {
        assertTrue(
            blocked(
                operation(
                    "later",
                    20,
                    completed = true
                )
            )
        )
    }

    @Test
    fun acknowledgedOriginalWithDescriptionChangeAllowsUndo() {
        assertFalse(
            blocked(
                operation(
                    "description",
                    20,
                    description = "Updated"
                )
            )
        )
    }

    @Test
    fun eligibilityDoesNotDependOnInputOrder() {
        assertTrue(
            blocked(
                operation(
                    "later",
                    20,
                    completed = true
                ),
                original
            )
        )
    }

    @Test
    fun eligibilityDoesNotDependOnDeviceTimestamp() {
        assertTrue(
            blocked(
                original.copy(
                    updatedAt = Long.MAX_VALUE
                ),
                operation(
                    "later",
                    20,
                    completed = true
                ).copy(updatedAt = 1)
            )
        )
    }
}
