package net.golistgo.app

import android.util.Log

/**
 * Persists item changes locally before attempting online
 * synchronisation.
 */
internal class ItemPersistence(
    private val dao: GoListGoDao,
    private val listSyncRepository: ListSyncRepository,
    private val clientInstanceId: String
) {

    suspend fun persistItemUpdate(
        list: ListEntity,
        item: ItemEntity
    ) {
        dao.updateItem(item)

        if (list.onlineState != "LOCAL") {
            try {
                listSyncRepository.upsertItem(
                    item = item,
                    originClientId = clientInstanceId
                )
            } catch (exception: Exception) {
                Log.e(
                    "GoListGoSync",
                    "Item push failed after update id=${item.id} list=${list.id}: ${exception::class.simpleName}"
                )
            }
        }
    }
}
