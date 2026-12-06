package net.golistgo.app

data class ItemPositionChange(
    val itemId: String,
    val completed: Boolean,
    val position: Int
) {
    fun applyTo(
        current: ItemEntity,
        updatedAt: Long,
        accountId: String?
    ): ItemEntity {
        require(current.id == itemId)

        if (
            current.deletedAt != null ||
            current.completed != completed ||
            current.position == position
        ) {
            return current
        }

        return current.copy(
            position = position,
            updatedAt = updatedAt,
            updatedByUserId = accountId
        )
    }
}
