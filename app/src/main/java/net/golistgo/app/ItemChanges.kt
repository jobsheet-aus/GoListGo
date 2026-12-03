package net.golistgo.app

/** Only fields deliberately changed by the user. Null quantity can be explicit. */
data class ItemChanges(
    val description: String? = null,
    val quantityChanged: Boolean = false,
    val quantity: Int? = null,
    val completed: Boolean? = null
) {
    fun isEmpty(): Boolean =
        description == null && !quantityChanged && completed == null

    fun applyTo(item: ItemEntity, updatedAt: Long, actorId: String?): ItemEntity {
        if (isEmpty()) return item
        return item.copy(
            description = description ?: item.description,
            quantity = if (quantityChanged) quantity else item.quantity,
            completed = completed ?: item.completed,
            updatedAt = updatedAt,
            updatedByUserId = actorId
        )
    }
}
