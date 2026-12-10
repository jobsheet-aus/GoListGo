package net.golistgo.app

import android.util.Log
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotStateList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Owns the application's visible lists and item collections.
 *
 * Room remains the authoritative persistent store.
 * Compose collections represent the currently visible workspace.
 *
 * Navigation is supplied by the application rather than owned
 * by this component.
 */
internal class ListWorkspace(
    private val dao: GoListGoDao,
    private val listSyncRepository: ListSyncRepository,
    private val authRepository: AuthRepository,
    private val store: GoListGoStore
) {
    private val mutableLists =
        mutableStateListOf<ListEntity>()

    private val mutableItemsByList =
        mutableStateMapOf<String, SnapshotStateList<ItemEntity>>()

    private val availableOnlineLists =
        mutableStateMapOf<String, Boolean>()

    fun contentsAvailable(list: ListEntity): Boolean =
        list.onlineState == "LOCAL" ||
            availableOnlineLists[list.id] == true

    val lists: List<ListEntity>
        get() = mutableLists

    val itemsByList: Map<String, SnapshotStateList<ItemEntity>>
        get() = mutableItemsByList

    val indexByListId by derivedStateOf {
        lists.withIndex().associate { (index, list) ->
            list.id to index
        }
    }

    var activeListRestored by mutableStateOf(false)
        private set

    var onlineDiscoveryGeneration by mutableStateOf(0)
        private set

    private val visibleListMutex = Mutex()

    private val itemTransactions =
        ApplicationItemTransactions.executor

    private var publishedAccountId: String? = null

    private fun permitsOnlineAccess(accountId: String?): Boolean =
        accountId == null ||
            accountId !in store.loadPendingDeletedAccounts()

    fun prepareAccountTransition(accountId: String?) {
        if (authRepository.currentUserId() != accountId) {
            return
        }

        if (publishedAccountId != accountId) {
            withdrawOnlineVisibility()
            publishedAccountId = accountId
        }
    }

    private data class LoadedLists(
        val lists: List<ListEntity>,
        val items: Map<String, List<ItemEntity>?>
    )

    private suspend fun loadVisibleLists(
        accountId: String?
    ): LoadedLists {
        val loadedLists = dao.loadVisibleLists(accountId)

        return LoadedLists(
            lists = loadedLists,
            items = loadedLists.associate { list ->
                list.id to dao.loadAvailableItems(
                    list.id,
                    accountId
                )
            }
        )
    }

    private fun publish(loaded: LoadedLists) {
        Snapshot.withMutableSnapshot {
            mutableLists.clear()
            mutableLists.addAll(loaded.lists)

            val visibleIds =
                loaded.lists.map { it.id }.toSet()

            mutableItemsByList.keys
                .filterNot { it in visibleIds }
                .forEach { mutableItemsByList.remove(it) }

            availableOnlineLists.clear()

            loaded.lists.forEach { list ->
                if (list.onlineState != "LOCAL") {
                    availableOnlineLists[list.id] =
                        loaded.items[list.id] != null
                }

                val collection =
                    mutableItemsByList.getOrPut(list.id) {
                        mutableStateListOf<ItemEntity>()
                    }

                val refreshed =
                    loaded.items[list.id].orEmpty()

                if (collection.toList() != refreshed) {
                    collection.clear()
                    collection.addAll(refreshed)
                }
            }
        }
    }

    private fun publishAndSelect(
        loaded: LoadedLists,
        selectedListId: String?,
        onSelectPage: (Int) -> Unit
    ) {
        val index = loaded.lists.indexOfFirst {
            it.id == selectedListId
        }.coerceAtLeast(0)

        publish(loaded)

        if (lists.isNotEmpty()) {
            onSelectPage(index)
        }
    }

    suspend fun restore(
        accountId: String?,
        onSelectPage: (Int) -> Unit
    ) {
        visibleListMutex.withLock {
            var restoringAccountId = accountId

            while (true) {
                val visibleAccountId =
                    restoringAccountId.takeIf {
                        permitsOnlineAccess(it)
                    }

                val transactionState =
                    itemTransactions.state.first {
                        it.idle
                    }

                val loaded =
                    loadVisibleLists(visibleAccountId)

                if (
                    !transactionState.permitsPublication(
                        itemTransactions.state.value
                    )
                ) {
                    continue
                }

                val currentAccountId =
                    authRepository.currentUserId()

                if (currentAccountId != restoringAccountId) {
                    restoringAccountId = currentAccountId
                    continue
                }

                if (
                    visibleAccountId != null &&
                    !permitsOnlineAccess(visibleAccountId)
                ) {
                    continue
                }

                publishAndSelect(
                    loaded,
                    store.loadLastActiveListId(),
                    onSelectPage
                )

                publishedAccountId = visibleAccountId
                activeListRestored = true
                break
            }
        }
    }

    suspend fun rebuildVisibleLists(
        accountId: String?,
        preservedListId: String? = null,
        currentPage: () -> Int,
        onSelectPage: (Int) -> Unit
    ) {
        visibleListMutex.withLock {
            if (authRepository.currentUserId() != accountId) {
                return@withLock
            }

            if (!permitsOnlineAccess(accountId)) {
                withdrawOnlineVisibility()
                return@withLock
            }

            val transactionState =
                itemTransactions.state.value

            if (!transactionState.idle) {
                return@withLock
            }

            val loaded = loadVisibleLists(accountId)

            if (
                !transactionState.permitsPublication(
                    itemTransactions.state.value
                )
            ) {
                return@withLock
            }

            if (authRepository.currentUserId() != accountId) {
                return@withLock
            }

            if (!permitsOnlineAccess(accountId)) {
                withdrawOnlineVisibility()
                return@withLock
            }

            val selection =
                lists.getOrNull(currentPage())?.id
                    ?: preservedListId

            publishAndSelect(
                loaded,
                selection,
                onSelectPage
            )

            publishedAccountId = accountId
        }
    }

    suspend fun refreshVisibleListSet(
        preservedListId: String?,
        currentPage: () -> Int,
        onSelectPage: (Int) -> Unit,
        accountId: String? = authRepository.currentUserId()
    ) {
        if (accountId == null ||
            authRepository.currentUserId() != accountId
        ) {
            return
        }

        if (!permitsOnlineAccess(accountId)) {
            withdrawOnlineVisibility()
            return
        }

        listSyncRepository.discoverOnlineLists(
            dao,
            accountId = accountId
        ) {
            rebuildVisibleLists(
                accountId,
                preservedListId,
                currentPage,
                onSelectPage
            )
        }

        rebuildVisibleLists(
            accountId,
            preservedListId,
            currentPage,
            onSelectPage
        )
    }

    suspend fun reconcileAccountAccess(
        accountId: String,
        currentPage: () -> Int,
        onSelectPage: (Int) -> Unit
    ) {
        if (authRepository.currentUserId() != accountId) {
            return
        }

        try {
            refreshVisibleListSet(
                store.loadLastActiveListId(),
                currentPage,
                onSelectPage,
                accountId
            )

            if (authRepository.currentUserId() == accountId) {
                onlineDiscoveryGeneration += 1
            }
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            Log.w(
                "GoListGoSync",
                "Account access reconciliation failed",
                exception
            )
        }
    }

    fun updateList(list: ListEntity) {
        val index = lists.indexOfFirst {
            it.id == list.id
        }

        if (index >= 0) {
            mutableLists[index] = list
        }
    }

    fun publishRefreshedList(
        accountId: String,
        refreshedList: ListEntity,
        refreshedItems: List<ItemEntity>?,
        transactionState: ItemTransactionState
    ) {
        if (authRepository.currentUserId() != accountId) {
            return
        }

        if (!permitsOnlineAccess(accountId)) {
            withdrawOnlineVisibility()
            return
        }

        if (
            !transactionState.permitsPublication(
                itemTransactions.state.value
            )
        ) {
            return
        }

        val index = lists.indexOfFirst {
            it.id == refreshedList.id
        }

        if (index < 0) return

        val existing = lists[index]

        if (existing.onlineState == "LOCAL") return

        Snapshot.withMutableSnapshot {
            mutableLists[index] = refreshedList.copy(
                onlineState = existing.onlineState
            )

            availableOnlineLists[refreshedList.id] =
                refreshedItems != null

            itemsByList[refreshedList.id]?.apply {
                clear()
                addAll(refreshedItems.orEmpty())
            }
        }
    }

    fun publishConvertedList(
        accountId: String,
        list: ListEntity,
        verifiedItems: List<ItemEntity>
    ) {
        check(authRepository.currentUserId() == accountId)
        check(permitsOnlineAccess(accountId)) {
            "Account deletion cleanup is pending"
        }

        val index = lists.indexOfFirst {
            it.id == list.id
        }

        check(index >= 0)

        Snapshot.withMutableSnapshot {
            mutableLists[index] = list

            availableOnlineLists[list.id] = true

            mutableItemsByList[list.id] =
                mutableStateListOf<ItemEntity>().apply {
                    addAll(verifiedItems)
                }
        }
    }

    fun addList(list: ListEntity): Int {
        val existingIndex = lists.indexOfFirst {
            it.id == list.id
        }

        if (existingIndex >= 0) return existingIndex

        Snapshot.withMutableSnapshot {
            mutableLists.add(list)

            mutableItemsByList[list.id] =
                mutableStateListOf<ItemEntity>()
        }

        return lists.lastIndex
    }

    fun removeList(
        listId: String,
        selectedListId: String?
    ): Int? {
        val deleteIndex = lists.indexOfFirst {
            it.id == listId
        }

        Snapshot.withMutableSnapshot {
            mutableItemsByList.remove(listId)
            availableOnlineLists.remove(listId)

            if (deleteIndex >= 0) {
                mutableLists.removeAt(deleteIndex)
            }
        }

        if (lists.isEmpty()) return null

        val preservedIndex =
            selectedListId?.let { indexByListId[it] }

        return preservedIndex
            ?: deleteIndex.coerceIn(0, lists.lastIndex)
    }

    suspend fun restoreSignedOutWorkspace(
        onSelectPage: (Int) -> Unit
    ) {
        if (authRepository.currentUserId() != null) {
            return
        }

        withdrawOnlineVisibility()

        visibleListMutex.withLock {
            if (authRepository.currentUserId() != null) {
                return@withLock
            }

            val transactionState =
                itemTransactions.state.first {
                    it.idle
                }

            val loaded = loadVisibleLists(null)

            if (
                !transactionState.permitsPublication(
                    itemTransactions.state.value
                )
            ) {
                return@withLock
            }

            if (authRepository.currentUserId() != null) {
                return@withLock
            }

            publishAndSelect(
                loaded,
                store.loadLastActiveListId(),
                onSelectPage
            )

            publishedAccountId = null
        }
    }


    fun withdrawOnlineVisibility() {
        // Remove account-specific data before performing
        // additional suspending database operations.
        Snapshot.withMutableSnapshot {
            val localLists = lists.filter {
                it.onlineState == "LOCAL"
            }

            val localIds = localLists.map {
                it.id
            }.toSet()

            mutableLists.clear()
            mutableLists.addAll(localLists)

            availableOnlineLists.clear()

            itemsByList.keys
                .filterNot { it in localIds }
                .forEach { mutableItemsByList.remove(it) }
        }
    }
}
