package net.golistgo.app

internal enum class OperationDeliveryOutcome {
    ACKNOWLEDGED,
    UNDO_REJECTED,
    RETRY,
    CONFLICT
}

internal data class QueueDeliveryResult(
    val acknowledgedLists: Set<String>,
    val retryRequired: Boolean,
    val rejectedUndoLists: Set<String> = emptySet()
)

/**
 * Deliver operations in their common persistent sequence.
 *
 * An unresolved operation prevents subsequent operations
 * on the same list from overtaking it.
 *
 * Other lists remain independently deliverable.
 */
internal suspend fun deliverOnlineQueue(
    accountId: String,
    operations: List<OnlineOperationReference>,
    accountAvailable: () -> Boolean,
    deliver: suspend (
        OnlineOperationReference
    ) -> OperationDeliveryOutcome
): QueueDeliveryResult {
    val blockedLists = mutableSetOf<String>()
    val acknowledgedLists = mutableSetOf<String>()
    val rejectedUndoLists = mutableSetOf<String>()

    var retryRequired = false

    for (
        operation in operations.sortedBy {
            it.deliverySequence
        }
    ) {
        if (!accountAvailable()) break

        require(operation.accountId == accountId)

        if (operation.listId in blockedLists) {
            continue
        }

        if (operation.state == "CONFLICT") {
            blockedLists.add(operation.listId)
            continue
        }

        when (deliver(operation)) {
            OperationDeliveryOutcome.ACKNOWLEDGED -> {
                acknowledgedLists.add(operation.listId)
            }

            OperationDeliveryOutcome.UNDO_REJECTED -> {
                acknowledgedLists.add(operation.listId)
                rejectedUndoLists.add(operation.listId)
            }

            OperationDeliveryOutcome.RETRY -> {
                blockedLists.add(operation.listId)
                retryRequired = true
            }

            OperationDeliveryOutcome.CONFLICT -> {
                blockedLists.add(operation.listId)
            }
        }
    }

    return QueueDeliveryResult(
        acknowledgedLists = acknowledgedLists.toSet(),
        retryRequired = retryRequired,
        rejectedUndoLists = rejectedUndoLists.toSet()
    )
}

/**
 * Only a definitively rejected reorder at the head of
 * its list's outstanding queue is eligible for removal.
 */
internal fun recoverableReorderConflicts(
    accountId: String,
    operations: List<OnlineOperationReference>
): List<OnlineOperationReference> {
    return operations
        .filter { it.accountId == accountId }
        .sortedBy { it.deliverySequence }
        .distinctBy { it.listId }
        .filter {
            it.operationType == "REORDER" &&
                it.state == "CONFLICT"
        }
}
