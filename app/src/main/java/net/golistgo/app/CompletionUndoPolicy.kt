package net.golistgo.app

/**
 * Protect newer outstanding local completion intent.
 *
 * The backend independently determines whether the
 * original completion revision remains authoritative.
 */
internal fun hasInterveningCompletionOperation(
    originalOperationId: String,
    operations: List<PendingItemOperationEntity>
): Boolean {
    val original =
        operations.firstOrNull {
            it.operationId == originalOperationId
        }

    return operations.any { operation ->
        operation.operationId != originalOperationId &&
            (
                original == null ||
                    operation.deliverySequence >
                        original.deliverySequence
            ) &&
            (
                operation.kind ==
                    PendingItemOperationEntity.DELETE ||
                operation.kind ==
                    PendingItemOperationEntity.UNDO_COMPLETION ||
                operation.completed != null
            )
    }
}
