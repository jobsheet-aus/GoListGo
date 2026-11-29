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
        dao: GoListGoDao
    ): List<ListEntity> {
        requireSignedIn()

        val accountId =
            checkNotNull(
                client.auth.currentSessionOrNull()?.user?.id
            ) {
                "Not signed in"
            }

        val discoveredLists =
            client.postgrest
                .rpc(
                    function = "get_my_online_lists"
                )
                .decodeAs<List<OnlineListDiscovery>>()

        dao.deleteListAccountsForAccount(accountId)

        discoveredLists.forEach { discovered ->
            val onlineState =
                when (discovered.role) {
                    "owner" -> "ONLINE_OWNER"
                    "member" -> "ONLINE_MEMBER"
                    else -> error(
                        "Unknown online list role: ${discovered.role}"
                    )
                }

            val remoteCreatedAt =
                Instant.parse(discovered.createdAt).toEpochMilli()
            val remoteUpdatedAt =
                Instant.parse(discovered.updatedAt).toEpochMilli()

            val localList = dao.loadList(discovered.id)
            // A matching local UUID may be an interrupted legacy upload or an
            // unacknowledged atomic conversion. Only explicit verified conversion
            // may establish ownership of that local copy.
            if (localList?.onlineState == "LOCAL") return@forEach

            if (localList == null) {
                dao.insertList(
                    ListEntity(
                        id = discovered.id,
                        name = discovered.name,
                        kind = discovered.kind,
                        position = discovered.position,
                        createdAt = remoteCreatedAt,
                        updatedAt = remoteUpdatedAt,
                        onlineState = onlineState
                    )
                )
            } else {
                val remoteMetadataIsNewer =
                    remoteUpdatedAt > localList.updatedAt

                val updatedList =
                    localList.copy(
                        name =
                            if (remoteMetadataIsNewer) {
                                discovered.name
                            } else {
                                localList.name
                            },
                        kind =
                            if (remoteMetadataIsNewer) {
                                discovered.kind
                            } else {
                                localList.kind
                            },
                        position = discovered.position,
                        updatedAt =
                            maxOf(
                                localList.updatedAt,
                                remoteUpdatedAt
                            ),
                        onlineState = onlineState
                    )

                if (updatedList != localList) {
                    dao.updateList(updatedList)
                }
            }

            dao.upsertListAccount(
                listId = discovered.id,
                accountId = accountId,
                onlineState = onlineState
            )
        }

        discoveredLists.forEach { discovered ->
            if (dao.loadList(discovered.id)?.onlineState == "LOCAL") return@forEach
            refreshList(
                listId = discovered.id,
                dao = dao
            )
        }

        return dao.loadVisibleLists(accountId)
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
        dao: GoListGoDao
    ): ListSyncSnapshot {
        val snapshot = loadSnapshot(listId)

        check(snapshot.state == "active") {
            "List is no longer active"
        }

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

        val accountId =
            client.auth.currentSessionOrNull()?.user?.id

        val hasUnresolvedReorder =
            accountId != null &&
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

        return snapshot
    }

    private fun requireSignedIn() {
        check(client.auth.currentSessionOrNull() != null) {
            "Not signed in"
        }
    }
}
