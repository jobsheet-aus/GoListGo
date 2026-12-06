package net.golistgo.app

import androidx.room3.Entity
import androidx.room3.PrimaryKey

@Entity(tableName = "operation_sequence")
data class OperationSequenceEntity(
    @PrimaryKey
    val id: Int = 1,
    val lastSequence: Long = 0
)

/**
 * Read-only projection over the two durable operation tables.
 */
data class OnlineOperationReference(
    val operationId: String,
    val accountId: String,
    val listId: String,
    val deliverySequence: Long,
    val operationType: String,
    val state: String
)
