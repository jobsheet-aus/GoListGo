package net.golistgo.app

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable
internal data class ItemOperationResponse(
    val status: String
)

internal enum class ItemOperationOutcome {
    APPLIED,
    ALREADY_APPLIED,
    OBSOLETE,
    UNCONFIRMED;

    val acknowledged: Boolean
        get() = this != UNCONFIRMED

    companion object {
        fun fromStatus(status: String): ItemOperationOutcome =
            when (status) {
                "applied" -> APPLIED
                "already_applied" -> ALREADY_APPLIED
                "obsolete" -> OBSOLETE
                else -> UNCONFIRMED
            }
    }
}

/**
 * Serialises only the original persisted user intent.
 *
 * Payloads must remain unchanged across retries.
 */
internal fun itemOperationPayload(
    operation: PendingItemOperationEntity
): JsonObject = buildJsonObject {
    when (operation.kind) {
        PendingItemOperationEntity.ADD -> {
            put(
                "description",
                checkNotNull(operation.description)
            )

            put(
                "quantity",
                operation.quantity?.let { JsonPrimitive(it) }
                    ?: JsonNull
            )

            put(
                "completed",
                checkNotNull(operation.completed)
            )

            put(
                "position",
                checkNotNull(operation.position)
            )
        }

        PendingItemOperationEntity.UPDATE -> {
            operation.description?.let {
                put("description", it)
            }

            if (operation.quantityChanged) {
                put(
                    "quantity",
                    operation.quantity?.let { JsonPrimitive(it) }
                        ?: JsonNull
                )
            }

            operation.completed?.let {
                put("completed", it)
            }

            check(!operation.changes().isEmpty()) {
                "Empty item modification"
            }
        }

        PendingItemOperationEntity.UNDO_COMPLETION -> {
            val originalId =
                checkNotNull(operation.originalOperationId) {
                    "Missing original completion operation"
                }

            check(originalId.isNotBlank()) {
                "Missing original completion operation"
            }

            put("original_operation_id", originalId)
        }

        PendingItemOperationEntity.DELETE -> Unit

        else -> error("Unknown item operation kind")
    }
}
