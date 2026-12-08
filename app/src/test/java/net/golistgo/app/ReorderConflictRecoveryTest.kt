package net.golistgo.app

import org.junit.Assert.*
import org.junit.Test

class ReorderConflictRecoveryTest {

    private fun operation(
        sequence: Long,
        listId: String = "list",
        type: String = "REORDER",
        state: String = "CONFLICT",
        accountId: String = "account"
    ) = OnlineOperationReference(
        operationId = "operation-$sequence",
        accountId = accountId,
        listId = listId,
        deliverySequence = sequence,
        operationType = type,
        state = state
    )

    private fun recover(
        vararg operations: OnlineOperationReference
    ): List<Long> =
        recoverableReorderConflicts(
            "account",
            operations.toList()
        ).map { it.deliverySequence }

    @Test
    fun rejectedHeadReorderIsRecoverable() {
        assertEquals(
            listOf(1L),
            recover(operation(1))
        )
    }

    @Test
    fun pendingReorderIsNeverDiscarded() {
        assertTrue(
            recover(
                operation(1, state = "PENDING")
            ).isEmpty()
        )
    }

    @Test
    fun retryableReorderIsNeverDiscarded() {
        assertTrue(
            recover(
                operation(1, state = "RETRY")
            ).isEmpty()
        )
    }

    @Test
    fun ordinaryItemOperationIsNeverDiscarded() {
        assertTrue(
            recover(
                operation(
                    1,
                    type = "ITEM",
                    state = "PENDING"
                )
            ).isEmpty()
        )
    }

    @Test
    fun earlierItemOperationPreventsPrematureRecovery() {
        assertTrue(
            recover(
                operation(2),
                operation(
                    1,
                    type = "ITEM",
                    state = "PENDING"
                )
            ).isEmpty()
        )
    }

    @Test
    fun earlierRetryableReorderPreventsRecovery() {
        assertTrue(
            recover(
                operation(2),
                operation(1, state = "RETRY")
            ).isEmpty()
        )
    }

    @Test
    fun onlyFirstRejectedReorderPerListIsSelected() {
        assertEquals(
            listOf(1L),
            recover(
                operation(3),
                operation(1),
                operation(2)
            )
        )
    }

    @Test
    fun independentListsCanRecoverTogether() {
        assertEquals(
            listOf(1L, 3L),
            recover(
                operation(1),
                operation(
                    2,
                    type = "ITEM",
                    state = "PENDING"
                ),
                operation(
                    3,
                    listId = "other"
                )
            )
        )
    }

    @Test
    fun foreignAccountConflictIsNeverSelected() {
        assertTrue(
            recover(
                operation(
                    1,
                    accountId = "foreign"
                )
            ).isEmpty()
        )
    }

    @Test
    fun foreignAccountCannotBlockCurrentAccountRecovery() {
        assertEquals(
            listOf(2L),
            recover(
                operation(
                    1,
                    state = "PENDING",
                    accountId = "foreign"
                ),
                operation(2)
            )
        )
    }

    @Test
    fun emptyQueueRequiresNoRecovery() {
        assertTrue(recover().isEmpty())
    }
}
