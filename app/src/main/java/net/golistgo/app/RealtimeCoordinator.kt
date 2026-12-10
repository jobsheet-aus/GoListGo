package net.golistgo.app

import android.util.Log
import io.github.jan.supabase.realtime.RealtimeChannel
import io.github.jan.supabase.realtime.broadcastFlow
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.realtime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
private data class RealtimeListChangedPayload(
    @SerialName("list_id")
    val listId: String,

    @SerialName("origin_client_id")
    val originClientId: String? = null
)

/**
 * Owns realtime subscriptions and event processing.
 *
 * Subscription lifetimes are controlled by the calling
 * application coroutine. Visible-list publication remains
 * the responsibility of ListWorkspace.
 */
internal class RealtimeCoordinator(
    private val dao: GoListGoDao,
    private val authRepository: AuthRepository,
    private val listSyncRepository: ListSyncRepository,
    private val listWorkspace: ListWorkspace,
    private val clientInstanceId: String
) {
    suspend fun observeAccount(
        accountId: String,
        reconcileAccountAccess: suspend (String) -> Unit
    ): Unit = coroutineScope {
        if (authRepository.currentUserId() != accountId) {
            return@coroutineScope
        }

        val client = GoListGoSupabase.client
        val channel = client.channel("jsimplelist:account:$accountId") { isPrivate = true }
        val requests = Channel<Unit>(Channel.CONFLATED)

        var changeCollector: Job? = null
        var statusCollector: Job? = null

        try {
            client.realtime.setAuth()
            val changes = channel.broadcastFlow<JsonObject>(
                event = "access_changed"
            )

            changeCollector = launch {
                changes.collect {
                    requests.trySend(Unit)
                }
            }

            statusCollector = launch {
                channel.status.collect { status ->
                    if (status == RealtimeChannel.Status.SUBSCRIBED) {
                        requests.trySend(Unit)
                    }
                }
            }
            channel.subscribe(blockUntilSubscribed = false)
            for (request in requests) {
                if (authRepository.currentUserId() != accountId) break
                reconcileAccountAccess(accountId)
            }
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            Log.w("GoListGoSync", "Account subscription failed", exception)
        } finally {
            withContext(NonCancellable) {
                changeCollector?.cancel()
                statusCollector?.cancel()

                requests.close()

                changeCollector?.cancelAndJoin()
                statusCollector?.cancelAndJoin()

                removeSubscription(channel)
            }
        }
    }

    suspend fun observeList(
        listId: String,
        accountId: String,
        rebuildVisibleLists: suspend (String) -> Unit,
        reconcileAccountAccess: suspend (String) -> Unit
    ) {
        if (authRepository.currentUserId() != accountId) {
            return
        }

        val client = GoListGoSupabase.client

        val channel =
            client.channel(
                "jsimplelist:list:$listId"
            ) {
                isPrivate = true
            }

        try {
            client.realtime.setAuth()

            val changes =
                channel.broadcastFlow<RealtimeListChangedPayload>(
                    event = "list_changed"
                )

            channel.subscribe(
                blockUntilSubscribed = false
            )

            changes.collect { payload ->
                if (authRepository.currentUserId() != accountId) {
                    return@collect
                }

                if (payload.listId != listId) {
                    return@collect
                }

                if (payload.originClientId == clientInstanceId) {
                    Log.d(
                        "GoListGoSync",
                        "Ignoring own realtime change list=$listId"
                    )
                    return@collect
                }

                Log.i(
                    "GoListGoSync",
                    "Realtime change received list=$listId origin=${payload.originClientId}"
                )

                try {
                    val snapshot =
                        listSyncRepository.refreshList(
                            listId = listId,
                            dao = dao,
                            accountId = accountId
                        )
                    if (authRepository.currentUserId() != accountId) return@collect
                    if (snapshot.state != "active") {
                        rebuildVisibleLists(accountId)
                    } else {
                        val transactionState =
                            ApplicationItemTransactions
                                .executor.state.value

                        val refreshedList = dao.loadList(listId)
                        val refreshedItems =
                            dao.loadAvailableItems(
                                listId,
                                accountId
                            )
                        if (authRepository.currentUserId() != accountId ||
                            dao.loadListAccountState(listId, accountId) == null) return@collect
                        if (refreshedList != null) {
                            listWorkspace.publishRefreshedList(
                                accountId,
                                refreshedList,
                                refreshedItems,
                                transactionState
                            )
                        }
                    }
                } catch (exception: CancellationException) {
                    throw exception
                } catch (exception: Exception) {
                    reconcileAccountAccess(accountId)
                    Log.e(
                        "GoListGoSync",
                        "Realtime refresh failed list=$listId",
                        exception
                    )
                }
            }
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            Log.e(
                "GoListGoSync",
                "Realtime subscription failed list=$listId",
                exception
            )
        } finally {
            withContext(NonCancellable) {
                removeSubscription(channel)
            }
        }
    }

    private suspend fun removeSubscription(
        channel: RealtimeChannel
    ) {
        try {
            GoListGoSupabase.client.realtime.removeChannel(channel)
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            Log.w(
                "GoListGoSync",
                "Realtime subscription cleanup failed",
                exception
            )
        }
    }
}
