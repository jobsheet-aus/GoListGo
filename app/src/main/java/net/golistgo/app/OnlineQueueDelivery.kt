package net.golistgo.app

internal enum class OperationDeliveryOutcome {
    ACKNOWLEDGED,
    RETRY,
    CONFLICT
}

internal data class QueueDeliveryResult(
    val acknowledgedLists: Set<String>,
    val retryRequired: Boolean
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
        retryRequired = retryRequired
    )
}
