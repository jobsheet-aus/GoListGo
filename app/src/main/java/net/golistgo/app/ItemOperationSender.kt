package net.golistgo.app

internal class ItemOperationSender(
    private val dao: GoListGoDao,
    private val listSyncRepository: ListSyncRepository,
    private val authRepository: AuthRepository,
    private val store: GoListGoStore,
    private val clientInstanceId: String
) {
    private fun accountAvailable(accountId: String): Boolean =
        authRepository.currentUserId() == accountId &&
            accountId !in store.loadPendingDeletedAccounts()

    suspend fun deliver(
        operation: PendingItemOperationEntity
    ): OperationDeliveryOutcome {
        val accountId = operation.accountId

        if (
            !accountAvailable(accountId) ||
            dao.loadListAccountState(
                operation.listId,
                accountId
            ) == null
        ) {
            return OperationDeliveryOutcome.RETRY
        }

        if (!accountAvailable(accountId)) {
            return OperationDeliveryOutcome.RETRY
        }

        val outcome =
            listSyncRepository.applyItemOperation(
                operation = operation,
                originClientId = clientInstanceId
            )

        if (
            !accountAvailable(accountId) ||
            !outcome.acknowledged
        ) {
            return OperationDeliveryOutcome.RETRY
        }

        dao.acknowledgeItemOperation(
            accountId = accountId,
            sequence = operation.sequence
        )

        return acknowledgedItemDeliveryOutcome(
            operation,
            outcome
        )
    }
}

internal fun acknowledgedItemDeliveryOutcome(
    operation: PendingItemOperationEntity,
    outcome: ItemOperationOutcome
): OperationDeliveryOutcome {
    check(outcome.acknowledged)

    return if (
        operation.kind ==
            PendingItemOperationEntity.UNDO_COMPLETION &&
        outcome == ItemOperationOutcome.OBSOLETE
    ) {
        OperationDeliveryOutcome.UNDO_REJECTED
    } else {
        OperationDeliveryOutcome.ACKNOWLEDGED
    }
}
