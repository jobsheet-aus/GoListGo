package net.golistgo.app

import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.put
import java.time.Instant
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Serializable
private data class OnlineItemInsert(
    val id: String,

    @SerialName("list_id")
    val listId: String,

    val description: String,
    val quantity: Int?,
    val completed: Boolean,
    val position: Int,

    @SerialName("created_at")
    val createdAt: String,

    @SerialName("updated_at")
    val updatedAt: String,

    @SerialName("deleted_at")
    val deletedAt: String? = null,

    @SerialName("origin_client_id")
    val originClientId: String? = null
)

@Serializable
private data class OnlineListDiscovery(
    val id: String,
    val name: String,
    val kind: String,
    val role: String,
    val position: Int,

    @SerialName("created_at")
    val createdAt: String,

    @SerialName("updated_at")
    val updatedAt: String
)

@Serializable
data class ListSyncSnapshot(
    val state: String,

    @SerialName("list_id")
    val listId: String? = null,

    val list: OnlineListSnapshot? = null,
    val membership: OnlineMembershipSnapshot? = null,
    val items: List<OnlineItemSnapshot> = emptyList(),

    @SerialName("deleted_at")
    val deletedAt: String? = null,

    @SerialName("removed_at")
    val removedAt: String? = null,

    @SerialName("conversion_created")
    val conversionCreated: Boolean? = null
)

@Serializable
data class OnlineListSnapshot(
    val id: String,

    @SerialName("owner_id")
    val ownerId: String,

    val name: String,
    val kind: String,

    @SerialName("created_at")
    val createdAt: String,

    @SerialName("updated_at")
    val updatedAt: String,

    @SerialName("deleted_at")
    val deletedAt: String? = null
)

@Serializable
data class OnlineMembershipSnapshot(
    @SerialName("user_id")
    val userId: String,

    val role: String,
    val position: Int? = null,

    @SerialName("joined_at")
    val joinedAt: String? = null,

    @SerialName("removed_at")
    val removedAt: String? = null,

    @SerialName("last_seen_at")
    val lastSeenAt: String? = null
)

@Serializable
data class OnlineItemSnapshot(
    val id: String,

    @SerialName("list_id")
    val listId: String,

    val description: String,
    val quantity: Int?,
    val completed: Boolean,
    val position: Int,

    @SerialName("created_at")
    val createdAt: String,

    @SerialName("updated_at")
    val updatedAt: String,

    @SerialName("deleted_at")
    val deletedAt: String? = null,

    @SerialName("created_by_user_id")
    val createdByUserId: String? = null,

    @SerialName("updated_by_user_id")
    val updatedByUserId: String? = null
)

@Serializable
data class OnlineOrderItem(
    val id: String,
    val completed: Boolean
)

@Serializable
data class ListOrderState(
    val revision: Long,
    val items: List<OnlineOrderItem> = emptyList()
)

@Serializable
data class ApplyOnlineReorderResult(
    val status: String,
    val revision: Long? = null,

    @SerialName("applied_revision")
    val appliedRevision: Long? = null,

    val reason: String? = null,

    @SerialName("same_item_moved")
    val sameItemMoved: Boolean = false,

    @SerialName("history_complete")
    val historyComplete: Boolean = false,

    val items: List<OnlineOrderItem> = emptyList()
)

class ListSyncRepository(
    private val client: SupabaseClient = GoListGoSupabase.client
) {
    private val discoveryMutex = Mutex()
    private val snapshotMutex = Mutex()

    suspend fun makeListOnline(
        list: ListEntity,
        items: List<ItemEntity>,
        originClientId: String,
        accountId: String
    ): ListSyncSnapshot {
        requireSignedIn()
        check(client.auth.currentSessionOrNull()?.user?.id == accountId)
        require(list.onlineState == "LOCAL")
        require(items.all { it.listId == list.id && it.deletedAt == null })
        val snapshot = client.postgrest.rpc(
            function = "create_online_list_atomic",
            parameters = buildJsonObject {
                put("target_list_id", list.id)
                put("target_name", list.name)
                put("target_kind", list.kind)
                put("target_position", list.position)
                put("target_created_at", Instant.ofEpochMilli(list.createdAt).toString())
                put("target_updated_at", Instant.ofEpochMilli(list.updatedAt).toString())
                put("target_origin_client_id", originClientId)
                put("target_items", buildJsonArray {
                    items.forEach { item ->
                        add(buildJsonObject {
                            put("id", item.id)
                            put("description", item.description)
                            put("quantity", item.quantity?.let { kotlinx.serialization.json.JsonPrimitive(it) } ?: JsonNull)
                            put("completed", item.completed)
                            put("position", item.position)
                            put("created_at", Instant.ofEpochMilli(item.createdAt).toString())
                            put("updated_at", Instant.ofEpochMilli(item.updatedAt).toString())
                        })
                    }
                })
            }
        ).decodeAs<ListSyncSnapshot>()
        check(client.auth.currentSessionOrNull()?.user?.id == accountId)
        return snapshot
    }

    suspend fun upsertItem(
        item: ItemEntity,
        originClientId: String
    ) {
        requireSignedIn()

        client
            .from("items")
            .upsert(
                OnlineItemInsert(
                    id = item.id,
                    listId = item.listId,
                    description = item.description,
                    quantity = item.quantity,
                    completed = item.completed,
                    position = item.position,
                    createdAt =
                        Instant.ofEpochMilli(item.createdAt).toString(),
                    updatedAt =
                        Instant.ofEpochMilli(item.updatedAt).toString(),
                    originClientId = originClientId
                )
            )
    }

    suspend fun getListOrderState(
        listId: String
    ): ListOrderState {
        requireSignedIn()

        return client.postgrest
            .rpc(
                function = "get_list_order_state",
                parameters = buildJsonObject {
                    put("target_list_id", listId)
                }
            )
            .decodeAs<ListOrderState>()
    }

    suspend fun applyOnlineReorder(
        listId: String,
        operationId: String,
        expectedRevision: Long,
        targetOrder: List<String>,
        movedItemId: String,
        originClientId: String
    ): ApplyOnlineReorderResult {
        requireSignedIn()

        return client.postgrest
            .rpc(
                function = "apply_online_reorder",
                parameters = buildJsonObject {
                    put("target_list_id", listId)
                    put("target_operation_id", operationId)
                    put("target_expected_revision", expectedRevision)
                    put(
                        "target_order",
                        kotlinx.serialization.json.buildJsonArray {
                            targetOrder.forEach { itemId ->
                                add(
                                    kotlinx.serialization.json.JsonPrimitive(
                                        itemId
                                    )
                                )
                            }
                        }
                    )
                    put(
                        "target_moved_item_id",
                        movedItemId
                    )
                    put(
                        "target_origin_client_id",
                        originClientId
                    )
                }
            )
            .decodeAs<ApplyOnlineReorderResult>()
    }

    suspend fun deleteOnlineItem(
        itemId: String,
        originClientId: String
    ) {
        requireSignedIn()

        client.postgrest.rpc(
            function = "delete_online_item",
            parameters = buildJsonObject {
                put("target_item_id", itemId)
                put("target_origin_client_id", originClientId)
            }
        )
    }

    suspend fun renameOnlineList(
        listId: String,
        name: String,
        originClientId: String
    ): Long {
        requireSignedIn()

        val updatedAt =
            client.postgrest
                .rpc(
                    function = "rename_online_list",
                    parameters = buildJsonObject {
                        put("target_list_id", listId)
                        put("target_name", name.trim())
                        put(
                            "target_origin_client_id",
                            originClientId
                        )
                    }
                )
                .decodeAs<String>()

        return Instant.parse(updatedAt).toEpochMilli()
    }

    suspend fun deleteOnlineList(
        listId: String,
        originClientId: String
    ) {
        requireSignedIn()

        client.postgrest.rpc(
            function = "delete_online_list",
            parameters = buildJsonObject {
                put("target_list_id", listId)
                put("target_origin_client_id", originClientId)
            }
        )
    }

    suspend fun leaveOnlineList(
        listId: String
    ) {
        requireSignedIn()

        client.postgrest.rpc(
            function = "leave_online_list",
            parameters = buildJsonObject {
                put("target_list_id", listId)
            }
        )
    }

    suspend fun discoverOnlineLists(
        dao: GoListGoDao,
        accountId: String = checkNotNull(client.auth.currentSessionOrNull()?.user?.id),
        onMembershipsReconciled: suspend () -> Unit = {}
    ): List<ListEntity> = discoveryMutex.withLock {
        val discovered = snapshotMutex.withLock {
            check(client.auth.currentSessionOrNull()?.user?.id == accountId)
            val previouslyAssociatedIds = dao.loadAssociatedListIds(accountId).toSet()
            val discovered = client.postgrest.rpc(function = "get_my_online_lists")
                .decodeAs<List<OnlineListDiscovery>>()
                .map { remote ->
                    ListEntity(
                        id = remote.id,
                        name = remote.name,
                        kind = remote.kind,
                        position = remote.position,
                        createdAt = Instant.parse(remote.createdAt).toEpochMilli(),
                        updatedAt = Instant.parse(remote.updatedAt).toEpochMilli(),
                        onlineState = when (remote.role) {
                            "owner" -> "ONLINE_OWNER"
                            "member" -> "ONLINE_MEMBER"
                            else -> error("Unknown online list role: ${remote.role}")
                        }
                    )
                }
            check(client.auth.currentSessionOrNull()?.user?.id == accountId)
            dao.reconcileOnlineMemberships(accountId, discovered, previouslyAssociatedIds)
            discovered
        }
        check(client.auth.currentSessionOrNull()?.user?.id == accountId)
        onMembershipsReconciled()

        for (remote in discovered) {
            check(client.auth.currentSessionOrNull()?.user?.id == accountId)
            if (dao.loadListAccountState(remote.id, accountId) == null) continue
            try {
                refreshList(remote.id, dao, accountId)
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                Log.w("GoListGoSync", "Content refresh failed list=${remote.id}", exception)
            }
        }
        check(client.auth.currentSessionOrNull()?.user?.id == accountId)
        dao.loadVisibleLists(accountId)
    }

    suspend fun loadSnapshot(listId: String): ListSyncSnapshot {
        requireSignedIn()

        return client.postgrest
            .rpc(
                function = "get_list_sync_snapshot",
                parameters = buildJsonObject {
                    put("target_list_id", listId)
                }
            )
            .decodeAs<ListSyncSnapshot>()
    }

    suspend fun refreshList(
        listId: String,
        dao: GoListGoDao,
        accountId: String = checkNotNull(client.auth.currentSessionOrNull()?.user?.id)
    ): ListSyncSnapshot = snapshotMutex.withLock {
        check(client.auth.currentSessionOrNull()?.user?.id == accountId)
        val snapshot = loadSnapshot(listId)
        check(client.auth.currentSessionOrNull()?.user?.id == accountId)
        check(dao.loadListAccountState(listId, accountId) != null)

        if (snapshot.state in setOf("removed", "deleted", "not_found")) {
            dao.withdrawListAccess(accountId, listId)
            return@withLock snapshot
        }
        check(snapshot.state == "active") { "Unexpected snapshot state: ${snapshot.state}" }

        val remoteList =
            checkNotNull(snapshot.list) {
                "Active snapshot is missing list"
            }

        val localList = dao.loadList(listId)
        val remoteUpdatedAt =
            Instant.parse(remoteList.updatedAt).toEpochMilli()

        if (
            localList != null &&
            remoteUpdatedAt > localList.updatedAt
        ) {
            dao.updateList(
                localList.copy(
                    name = remoteList.name,
                    kind = remoteList.kind,
                    updatedAt = remoteUpdatedAt
                )
            )
        }

        val remoteItems =
            snapshot.items.map { item ->
                ItemEntity(
                    id = item.id,
                    listId = item.listId,
                    description = item.description,
                    quantity = item.quantity,
                    completed = item.completed,
                    position = item.position,
                    createdAt =
                        Instant.parse(item.createdAt).toEpochMilli(),
                    updatedAt =
                        Instant.parse(item.updatedAt).toEpochMilli(),
                    deletedAt =
                        item.deletedAt?.let {
                            Instant.parse(it).toEpochMilli()
                        },
                    createdByUserId = item.createdByUserId,
                    updatedByUserId = item.updatedByUserId
                )
            }

        check(client.auth.currentSessionOrNull()?.user?.id == accountId)
        val hasUnresolvedReorder =
            dao.loadListReorders(
                    listId = listId,
                    accountId = accountId
                ).isNotEmpty()

        if (!hasUnresolvedReorder) {
            dao.mergeRemoteItems(
                listId = listId,
                remoteItems = remoteItems
            )
        }

        snapshot
    }


    internal suspend fun applyItemOperation(
        operation: PendingItemOperationEntity,
        originClientId: String
    ): ItemOperationOutcome {
        requireSignedIn()

        check(
            client.auth.currentSessionOrNull()?.user?.id ==
                operation.accountId
        ) {
            "Account changed before item delivery"
        }

        val result = client.postgrest.rpc(
            function = "apply_online_item_operation",
            parameters = buildJsonObject {
                put("target_operation_id", operation.operationId)
                put("target_account_id", operation.accountId)
                put("target_list_id", operation.listId)
                put("target_item_id", operation.itemId)
                put("target_kind", operation.kind)
                put("target_payload", itemOperationPayload(operation))
                put("target_origin_client_id", originClientId)
            }
        ).decodeAs<ItemOperationResponse>()

        return ItemOperationOutcome.fromStatus(result.status)
    }

    private fun requireSignedIn() {
        check(client.auth.currentSessionOrNull() != null) {
            "Not signed in"
        }
    }
}
