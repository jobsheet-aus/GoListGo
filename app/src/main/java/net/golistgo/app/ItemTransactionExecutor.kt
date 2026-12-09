package net.golistgo.app

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * Executes local item transactions in submission order.
 *
 * The caller's lifecycle does not own an accepted transaction.
 * Network delivery and UI publication remain separate.
 */
internal class ItemTransactionExecutor(
    scope: CoroutineScope
) {
    private val transactions =
        Channel<suspend () -> Unit>(Channel.UNLIMITED)

    init {
        scope.launch {
            for (transaction in transactions) {
                transaction()
            }
        }
    }

    fun <T> submit(
        transaction: suspend () -> T
    ): Deferred<T> {
        val result = CompletableDeferred<T>()

        val submitted = transactions.trySend {
            try {
                result.complete(transaction())
            } catch (exception: Exception) {
                result.completeExceptionally(exception)
            }
        }

        if (submitted.isFailure) {
            result.completeExceptionally(
                IllegalStateException(
                    "Item transaction executor unavailable"
                )
            )
        }

        return result
    }

    fun barrier(): Deferred<Unit> =
        submit { Unit }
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
