package net.golistgo.app

/** Receipt for an item changed by a bulk completion action. */
data class BulkCompletionChange(
    val itemId: String,
    val previousCompleted: Boolean,
    val updatedAt: Long,
    val originalOperationId: String?
)
