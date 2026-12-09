package net.golistgo.app

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Executes local item transactions in submission order.
 *
 * The caller's lifecycle does not own an accepted transaction.
 * Network delivery and UI publication remain separate.
 */
internal data class ItemTransactionState(
    val submitted: Long = 0,
    val completed: Long = 0
) {
    val idle: Boolean
        get() = submitted == completed

    fun permitsPublication(
        current: ItemTransactionState
    ): Boolean =
        idle &&
            current.idle &&
            submitted == current.submitted
}

internal class ItemTransactionExecutor(
    scope: CoroutineScope
) {
    private val transactions =
        Channel<suspend () -> Unit>(Channel.UNLIMITED)

    private val stateLock = Any()

    private val mutableState =
        MutableStateFlow(ItemTransactionState())

    val state = mutableState.asStateFlow()

    private fun recordCompletion() {
        synchronized(stateLock) {
            val current = mutableState.value

            mutableState.value = current.copy(
                completed = current.completed + 1
            )
        }
    }

    init {
        scope.launch {
            for (transaction in transactions) {
                transaction()
            }
        }
    }

    fun <T> submit(
        transaction: suspend () -> T
    ): Deferred<T> =
        synchronized(stateLock) {
            val result = CompletableDeferred<T>()

            val current = mutableState.value

            mutableState.value = current.copy(
                submitted = current.submitted + 1
            )

            val submitted = transactions.trySend {
                try {
                    val value = transaction()

                    recordCompletion()

                    result.complete(value)
                } catch (exception: Exception) {
                    recordCompletion()

                    result.completeExceptionally(exception)
                }
            }

            if (submitted.isFailure) {
                recordCompletion()

                result.completeExceptionally(
                    IllegalStateException(
                        "Item transaction executor unavailable"
                    )
                )
            }

            result
        }

    fun barrier(): Deferred<Unit> =
        synchronized(stateLock) {
            val result = CompletableDeferred<Unit>()

            val submitted = transactions.trySend {
                result.complete(Unit)
            }

            if (submitted.isFailure) {
                result.completeExceptionally(
                    IllegalStateException(
                        "Item transaction executor unavailable"
                    )
                )
            }

            result
        }
}

/**
 * One executor for the lifetime of the application process.
 */
internal object ApplicationItemTransactions {
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO
    )

    val executor = ItemTransactionExecutor(scope)
}
