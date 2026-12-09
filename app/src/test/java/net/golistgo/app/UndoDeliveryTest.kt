package net.golistgo.app

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class UndoDeliveryTest {

    private fun operation(
        kind: String =
            PendingItemOperationEntity.UNDO_COMPLETION
    ) = PendingItemOperationEntity(
        accountId = "account",
        listId = "list",
        itemId = "item",
        kind = kind,
        updatedAt = 100,
        originalOperationId = "original"
    )

    private fun reference(
        sequence: Long,
        listId: String = "list"
    ) = OnlineOperationReference(
        operationId = "operation-$sequence",
        accountId = "account",
        listId = listId,
        deliverySequence = sequence,
        operationType = "ITEM",
        state = "PENDING"
    )

    @Test
    fun obsoleteUndoProducesRejectionOutcome() {
        assertEquals(
            OperationDeliveryOutcome.UNDO_REJECTED,
            acknowledgedItemDeliveryOutcome(
                operation(),
                ItemOperationOutcome.OBSOLETE
            )
        )
    }

    @Test
    fun appliedUndoIsNormallyAcknowledged() {
        assertEquals(
            OperationDeliveryOutcome.ACKNOWLEDGED,
            acknowledgedItemDeliveryOutcome(
                operation(),
                ItemOperationOutcome.APPLIED
            )
        )
    }

    @Test
    fun repeatedAppliedUndoIsNormallyAcknowledged() {
        assertEquals(
            OperationDeliveryOutcome.ACKNOWLEDGED,
            acknowledgedItemDeliveryOutcome(
                operation(),
                ItemOperationOutcome.ALREADY_APPLIED
            )
        )
    }

    @Test
    fun obsoleteOrdinaryUpdateDoesNotProduceUndoWarning() {
        assertEquals(
            OperationDeliveryOutcome.ACKNOWLEDGED,
            acknowledgedItemDeliveryOutcome(
                operation(
                    PendingItemOperationEntity.UPDATE
                ),
                ItemOperationOutcome.OBSOLETE
            )
        )
    }

    @Test(expected = IllegalStateException::class)
    fun unconfirmedUndoCannotBeAcknowledged() {
        acknowledgedItemDeliveryOutcome(
            operation(),
            ItemOperationOutcome.UNCONFIRMED
        )
    }

    @Test
    fun rejectedUndoDoesNotBlockLaterOperations() =
        runBlocking {
            val delivered = mutableListOf<Long>()

            val result = deliverOnlineQueue(
                accountId = "account",
                operations = listOf(
                    reference(1),
                    reference(2)
                ),
                accountAvailable = { true },
                deliver = {
                    delivered.add(it.deliverySequence)

                    if (it.deliverySequence == 1L) {
                        OperationDeliveryOutcome.UNDO_REJECTED
                    } else {
                        OperationDeliveryOutcome.ACKNOWLEDGED
                    }
                }
            )

            assertEquals(listOf(1L, 2L), delivered)
            assertEquals(
                setOf("list"),
                result.acknowledgedLists
            )
            assertEquals(
                setOf("list"),
                result.rejectedUndoLists
            )
            assertFalse(result.retryRequired)
        }

    @Test
    fun multipleRejectedUndosOnSameListAreConsolidated() =
        runBlocking {
            val result = deliverOnlineQueue(
                accountId = "account",
                operations = listOf(
                    reference(1),
                    reference(2),
                    reference(3)
                ),
                accountAvailable = { true },
                deliver = {
                    OperationDeliveryOutcome.UNDO_REJECTED
                }
            )

            assertEquals(
                setOf("list"),
                result.rejectedUndoLists
            )
            assertFalse(result.retryRequired)
        }

    @Test
    fun rejectedUndoListsRemainIndependentlyIdentifiable() =
        runBlocking {
            val result = deliverOnlineQueue(
                accountId = "account",
                operations = listOf(
                    reference(1, "first"),
                    reference(2, "second")
                ),
                accountAvailable = { true },
                deliver = {
                    OperationDeliveryOutcome.UNDO_REJECTED
                }
            )

            assertEquals(
                setOf("first", "second"),
                result.rejectedUndoLists
            )
        }

    @Test
    fun retryableUndoDoesNotProduceRejectionFeedback() =
        runBlocking {
            val result = deliverOnlineQueue(
                accountId = "account",
                operations = listOf(reference(1)),
                accountAvailable = { true },
                deliver = {
                    OperationDeliveryOutcome.RETRY
                }
            )

            assertTrue(result.retryRequired)
            assertTrue(result.rejectedUndoLists.isEmpty())
            assertTrue(result.acknowledgedLists.isEmpty())
        }
}
