package net.golistgo.app

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class OnlineQueueDeliveryTest {

    private fun operation(
        sequence: Long,
        listId: String = "list",
        type: String = "ITEM",
        state: String = "PENDING",
        accountId: String = "account"
    ) = OnlineOperationReference(
        operationId = "operation-$sequence",
        accountId = accountId,
        listId = listId,
        deliverySequence = sequence,
        operationType = type,
        state = state
    )

    @Test
    fun interleavedOperationsFollowPersistentSequence() =
        runBlocking {
            val delivered = mutableListOf<Long>()

            val result = deliverOnlineQueue(
                accountId = "account",
                operations = listOf(
                    operation(3),
                    operation(1),
                    operation(4, type = "REORDER"),
                    operation(2, type = "REORDER")
                ),
                accountAvailable = { true }
            ) {
                delivered.add(it.deliverySequence)
                OperationDeliveryOutcome.ACKNOWLEDGED
            }

            assertEquals(
                listOf(1L, 2L, 3L, 4L),
                delivered
            )

            assertEquals(
                setOf("list"),
                result.acknowledgedLists
            )

            assertFalse(result.retryRequired)
        }

    @Test
    fun failedItemBlocksLaterReorderOnSameList() =
        runBlocking {
            val delivered = mutableListOf<Long>()

            val result = deliverOnlineQueue(
                "account",
                listOf(
                    operation(1),
                    operation(2, type = "REORDER"),
                    operation(3, listId = "other")
                ),
                { true }
            ) {
                delivered.add(it.deliverySequence)

                if (it.deliverySequence == 1L) {
                    OperationDeliveryOutcome.RETRY
                } else {
                    OperationDeliveryOutcome.ACKNOWLEDGED
                }
            }

            assertEquals(listOf(1L, 3L), delivered)
            assertEquals(setOf("other"), result.acknowledgedLists)
            assertTrue(result.retryRequired)
        }

    @Test
    fun failedReorderBlocksLaterItemOnSameList() =
        runBlocking {
            val delivered = mutableListOf<Long>()

            val result = deliverOnlineQueue(
                "account",
                listOf(
                    operation(1, type = "REORDER"),
                    operation(2),
                    operation(3, listId = "other")
                ),
                { true }
            ) {
                delivered.add(it.deliverySequence)

                if (it.deliverySequence == 1L) {
                    OperationDeliveryOutcome.RETRY
                } else {
                    OperationDeliveryOutcome.ACKNOWLEDGED
                }
            }

            assertEquals(listOf(1L, 3L), delivered)
            assertTrue(result.retryRequired)
        }

    @Test
    fun existingConflictBlocksOnlyItsOwnList() =
        runBlocking {
            val delivered = mutableListOf<Long>()

            val result = deliverOnlineQueue(
                "account",
                listOf(
                    operation(
                        1,
                        type = "REORDER",
                        state = "CONFLICT"
                    ),
                    operation(2),
                    operation(3, listId = "other")
                ),
                { true }
            ) {
                delivered.add(it.deliverySequence)
                OperationDeliveryOutcome.ACKNOWLEDGED
            }

            assertEquals(listOf(3L), delivered)
            assertFalse(result.retryRequired)
        }

    @Test
    fun newConflictDoesNotCauseAutomaticRetryLoop() =
        runBlocking {
            val delivered = mutableListOf<Long>()

            val result = deliverOnlineQueue(
                "account",
                listOf(
                    operation(1, type = "REORDER"),
                    operation(2),
                    operation(3, listId = "other")
                ),
                { true }
            ) {
                delivered.add(it.deliverySequence)

                if (it.deliverySequence == 1L) {
                    OperationDeliveryOutcome.CONFLICT
                } else {
                    OperationDeliveryOutcome.ACKNOWLEDGED
                }
            }

            assertEquals(listOf(1L, 3L), delivered)
            assertFalse(result.retryRequired)
        }

    @Test
    fun earlierOperationsCanProgressBeforeLaterConflict() =
        runBlocking {
            val delivered = mutableListOf<Long>()

            deliverOnlineQueue(
                "account",
                listOf(
                    operation(1),
                    operation(
                        2,
                        type = "REORDER",
                        state = "CONFLICT"
                    ),
                    operation(3)
                ),
                { true }
            ) {
                delivered.add(it.deliverySequence)
                OperationDeliveryOutcome.ACKNOWLEDGED
            }

            assertEquals(listOf(1L), delivered)
        }

    @Test
    fun accountTransitionStopsFurtherDelivery() =
        runBlocking {
            val delivered = mutableListOf<Long>()
            var available = true

            deliverOnlineQueue(
                "account",
                listOf(
                    operation(1),
                    operation(2)
                ),
                { available }
            ) {
                delivered.add(it.deliverySequence)
                available = false
                OperationDeliveryOutcome.ACKNOWLEDGED
            }

            assertEquals(listOf(1L), delivered)
        }

    @Test
    fun emptyQueueDoesNotRequestRetries() =
        runBlocking {
            val result = deliverOnlineQueue(
                "account",
                emptyList(),
                { true }
            ) {
                error("Unexpected delivery")
            }

            assertTrue(result.acknowledgedLists.isEmpty())
            assertFalse(result.retryRequired)
        }

    @Test(expected = IllegalArgumentException::class)
    fun foreignAccountOperationIsRejected() {
        runBlocking {
            deliverOnlineQueue(
                "account",
                listOf(
                    operation(
                        1,
                        accountId = "foreign"
                    )
                ),
                { true }
            ) {
                error("Foreign operation was delivered")
            }
        }
    }

    @Test
    fun acknowledgedChangesAreRetainedWhenLaterDeliveryFails() =
        runBlocking {
            val result = deliverOnlineQueue(
                "account",
                listOf(
                    operation(1),
                    operation(2),
                    operation(3)
                ),
                { true }
            ) {
                if (it.deliverySequence == 1L) {
                    OperationDeliveryOutcome.ACKNOWLEDGED
                } else {
                    OperationDeliveryOutcome.RETRY
                }
            }

            assertEquals(
                setOf("list"),
                result.acknowledgedLists
            )

            assertTrue(result.retryRequired)
        }
}
