package net.golistgo.app

internal data class ItemEditBaseline(
    val description: String,
    val quantity: Int?
) {
    fun changes(
        description: String,
        quantity: Int?
    ): ItemChanges =
        ItemChanges(
            description = description.takeIf {
                it != this.description
            },
            quantityChanged = quantity != this.quantity,
            quantity = quantity
        )
}
