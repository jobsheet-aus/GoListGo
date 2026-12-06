package net.golistgo.app

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class ItemOperationProtocolTest {

    private fun operation(
        kind: String
    ) = PendingItemOperationEntity(
        accountId = "account",
        listId = "list",
        itemId = "item",
        kind = kind,
        updatedAt = 100
    )

    @Test
    fun additionIncludesOriginalContents() {
        val queued = operation(
            PendingItemOperationEntity.ADD
        ).copy(
            description = "Milk",
            quantity = 2,
            completed = false,
            position = 10
        )

        val payload = itemOperationPayload(queued)

        assertEquals(
            setOf(
                "description",
                "quantity",
                "completed",
                "position"
            ),
            payload.keys
        )

        assertEquals(JsonPrimitive("Milk"), payload["description"])
        assertEquals(JsonPrimitive(2), payload["quantity"])
        assertEquals(JsonPrimitive(false), payload["completed"])
        assertEquals(JsonPrimitive(10), payload["position"])
    }

    @Test
    fun additionPreservesNullQuantity() {
        val queued = operation(
            PendingItemOperationEntity.ADD
        ).copy(
            description = "Task",
            completed = false,
            position = 10
        )

        assertEquals(
            JsonNull,
            itemOperationPayload(queued)["quantity"]
        )
    }

    @Test
    fun completionUpdateContainsOnlyCompletion() {
        val queued = operation(
            PendingItemOperationEntity.UPDATE
        ).copy(completed = false)

        val payload = itemOperationPayload(queued)

        assertEquals(setOf("completed"), payload.keys)
        assertEquals(JsonPrimitive(false), payload["completed"])
    }

    @Test
    fun descriptionUpdateDoesNotOverwriteQuantity() {
        val queued = operation(
            PendingItemOperationEntity.UPDATE
        ).copy(description = "Bread")

        val payload = itemOperationPayload(queued)

        assertEquals(setOf("description"), payload.keys)
        assertEquals(JsonPrimitive("Bread"), payload["description"])
    }

    @Test
    fun explicitQuantityClearingIsPreserved() {
        val queued = operation(
            PendingItemOperationEntity.UPDATE
        ).copy(
            quantityChanged = true,
            quantity = null
        )

        val payload = itemOperationPayload(queued)

        assertEquals(setOf("quantity"), payload.keys)
        assertEquals(JsonNull, payload["quantity"])
    }

    @Test
    fun quantityModificationPreservesValue() {
        val queued = operation(
            PendingItemOperationEntity.UPDATE
        ).copy(
            quantityChanged = true,
            quantity = 4
        )

        assertEquals(
            JsonPrimitive(4),
            itemOperationPayload(queued)["quantity"]
        )
    }

    @Test
    fun deletionHasNoMutableItemFields() {
        val queued = operation(
            PendingItemOperationEntity.DELETE
        )

        assertTrue(itemOperationPayload(queued).isEmpty())
    }

    @Test
    fun retriesProduceIdenticalPayloads() {
        val queued = operation(
            PendingItemOperationEntity.UPDATE
        ).copy(
            description = "Changed",
            completed = true
        )

        assertEquals(
            itemOperationPayload(queued),
            itemOperationPayload(queued)
        )
    }

    @Test
    fun successfulOutcomesAreAcknowledged() {
        for (
            status in listOf(
                "applied",
                "already_applied",
                "obsolete"
            )
        ) {
            assertTrue(
                ItemOperationOutcome
                    .fromStatus(status)
                    .acknowledged
            )
        }
    }

    @Test
    fun unknownOutcomesAreNotAcknowledged() {
        for (
            status in listOf(
                "",
                "error",
                "conflict",
                "unknown"
            )
        ) {
            assertFalse(
                ItemOperationOutcome
                    .fromStatus(status)
                    .acknowledged
            )
        }
    }

    @Test(expected = IllegalStateException::class)
    fun emptyModificationIsRejected() {
        itemOperationPayload(
            operation(PendingItemOperationEntity.UPDATE)
        )
    }

    @Test(expected = IllegalStateException::class)
    fun unsupportedOperationIsRejected() {
        itemOperationPayload(operation("UNKNOWN"))
    }
}
