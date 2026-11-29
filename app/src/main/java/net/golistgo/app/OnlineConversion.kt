package net.golistgo.app

import java.time.Instant

internal class OnlineConversionConflict : IllegalStateException(
    "The online and local copies differ. Your local list has been kept unchanged"
)

internal fun verifyOnlineConversion(
    local: ListEntity,
    items: List<ItemEntity>,
    accountId: String,
    snapshot: ListSyncSnapshot
): List<ItemEntity> {
    val remote = checkNotNull(snapshot.list)
    val membership = checkNotNull(snapshot.membership)
    check(snapshot.conversionCreated != null && snapshot.state == "active")
    check(remote.id == local.id && remote.ownerId == accountId)
    check(membership.userId == accountId && membership.role == "owner" && membership.removedAt == null)
    val expected = items.associateBy { it.id }
    val actual = snapshot.items.associateBy { it.id }
    if (remote.name != local.name.trim() || remote.kind != local.kind ||
        Instant.parse(remote.createdAt).toEpochMilli() != local.createdAt ||
        Instant.parse(remote.updatedAt).toEpochMilli() != local.updatedAt ||
        expected.size != items.size || actual.size != snapshot.items.size ||
        expected.keys != actual.keys) throw OnlineConversionConflict()
    return items.map { item ->
        val server = actual.getValue(item.id)
        if (server.listId != local.id || server.deletedAt != null ||
            server.description != item.description || server.quantity != item.quantity ||
            server.completed != item.completed || server.position != item.position ||
            Instant.parse(server.createdAt).toEpochMilli() != item.createdAt ||
            Instant.parse(server.updatedAt).toEpochMilli() != item.updatedAt) {
            throw OnlineConversionConflict()
        }
        item.copy(createdByUserId = server.createdByUserId, updatedByUserId = server.updatedByUserId)
    }
}
