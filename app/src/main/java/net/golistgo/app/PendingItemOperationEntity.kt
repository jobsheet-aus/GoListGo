package net.golistgo.app

import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.PrimaryKey
import androidx.room3.ColumnInfo
import java.util.UUID

/** Durable user intent, ordered by SQLite rather than the device clock. */
@Entity(
    tableName = "pending_item_operations",
    foreignKeys = [
        ForeignKey(
            entity = ListEntity::class,
            parentColumns = ["id"],
            childColumns = ["listId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index("listId"),
        Index(value = ["operationId"], unique = true),
        Index(value = ["accountId", "listId", "sequence"]),
        Index(value = ["accountId", "listId", "deliverySequence"])
    ]
)
data class PendingItemOperationEntity(
    @PrimaryKey(autoGenerate = true) val sequence: Long = 0,
    val accountId: String,
    val listId: String,
    val itemId: String,
    val kind: String,
    val updatedAt: Long,
    val description: String? = null,
    val quantityChanged: Boolean = false,
    val quantity: Int? = null,
    val completed: Boolean? = null,
    val position: Int? = null,
    val createdAt: Long? = null,
    @ColumnInfo(defaultValue = "''")
    val operationId: String = UUID.randomUUID().toString(),
    @ColumnInfo(defaultValue = "0")
    val deliverySequence: Long = 0,
    val originalOperationId: String? = null
) {
    fun changes(): ItemChanges = ItemChanges(
        description = description,
        quantityChanged = quantityChanged,
        quantity = quantity,
        completed = completed
    )

    companion object {
        const val ADD = "ADD"
        const val UPDATE = "UPDATE"
        const val DELETE = "DELETE"
        const val UNDO_COMPLETION = "UNDO_COMPLETION"

        fun completionUndo(
            accountId: String,
            item: ItemEntity,
            originalOperationId: String,
            completed: Boolean,
            updatedAt: Long
        ) = PendingItemOperationEntity(
            accountId = accountId,
            listId = item.listId,
            itemId = item.id,
            kind = UNDO_COMPLETION,
            updatedAt = updatedAt,
            completed = completed,
            originalOperationId = originalOperationId
        )

        fun addition(accountId: String, item: ItemEntity) = PendingItemOperationEntity(
            accountId = accountId,
            listId = item.listId,
            itemId = item.id,
            kind = ADD,
            updatedAt = item.updatedAt,
            description = item.description,
            quantityChanged = true,
            quantity = item.quantity,
            completed = item.completed,
            position = item.position,
            createdAt = item.createdAt
        )

        fun modification(accountId: String, item: ItemEntity, changes: ItemChanges) =
            PendingItemOperationEntity(
                accountId = accountId,
                listId = item.listId,
                itemId = item.id,
                kind = UPDATE,
                updatedAt = item.updatedAt,
                description = changes.description,
                quantityChanged = changes.quantityChanged,
                quantity = changes.quantity,
                completed = changes.completed
            )

        fun deletion(accountId: String, item: ItemEntity) = PendingItemOperationEntity(
            accountId = accountId,
            listId = item.listId,
            itemId = item.id,
            kind = DELETE,
            updatedAt = item.updatedAt
        )
    }
}
