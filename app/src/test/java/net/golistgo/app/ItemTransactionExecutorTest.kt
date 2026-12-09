package net.golistgo.app

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class ItemTransactionExecutorTest {

    private suspend fun withExecutor(
        action: suspend (ItemTransactionExecutor) -> Unit
    ) {
        val scope = CoroutineScope(
            SupervisorJob() + Dispatchers.Default
        )

        try {
            withTimeout(5_000) {
                action(ItemTransactionExecutor(scope))
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun transactionsExecuteInSubmissionOrder() = runBlocking {
        withExecutor { executor ->
            val release = CompletableDeferred<Unit>()
            val executed = mutableListOf<Int>()

            val first = executor.submit {
                release.await()
                executed.add(1)
            }

            val second = executor.submit {
                executed.add(2)
            }

            val third = executor.submit {
                executed.add(3)
            }

            release.complete(Unit)

            first.await()
            second.await()
            third.await()

            assertEquals(
                listOf(1, 2, 3),
                executed
            )
        }
    }

    @Test
    fun suspendedTransactionCannotBeOvertaken() = runBlocking {
        withExecutor { executor ->
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()

            val first = executor.submit {
                started.complete(Unit)
                release.await()
            }

            started.await()

            val second = executor.submit { 2 }

            assertFalse(second.isCompleted)

            release.complete(Unit)

            first.await()
            assertEquals(2, second.await())
        }
    }

    @Test
    fun failedTransactionDoesNotStopExecutor() = runBlocking {
        withExecutor { executor ->
            val failed = executor.submit<Int> {
                error("Expected transaction failure")
            }

            val subsequent = executor.submit { 42 }

            try {
                failed.await()
                fail("Expected transaction failure")
            } catch (exception: IllegalStateException) {
                assertEquals(
                    "Expected transaction failure",
                    exception.message
                )
            }

            assertEquals(42, subsequent.await())
        }
    }

    @Test
    fun callerCancellationDoesNotCancelAcceptedTransaction() =
        runBlocking {
            withExecutor { executor ->
                val release = CompletableDeferred<Unit>()
                val started = CompletableDeferred<Unit>()
                val completed = CompletableDeferred<Unit>()

                val transaction = executor.submit {
                    started.complete(Unit)
                    release.await()
                    completed.complete(Unit)
                }

                started.await()

                val caller = launch {
                    transaction.await()
                }

                caller.cancelAndJoin()

                release.complete(Unit)

                transaction.await()
                completed.await()

                assertTrue(completed.isCompleted)
                assertFalse(transaction.isCancelled)
            }
        }

    @Test
    fun transactionResultIsReturnedToCaller() = runBlocking {
        withExecutor { executor ->
            val result = executor.submit {
                listOf("first", "second")
            }

            assertEquals(
                listOf("first", "second"),
                result.await()
            )
        }
    }

    @Test
    fun barrierWaitsForPreviouslySubmittedTransactions() =
        runBlocking {
            withExecutor { executor ->
                val release = CompletableDeferred<Unit>()

                val first = executor.submit {
                    release.await()
                }

                val barrier = executor.barrier()

                assertFalse(barrier.isCompleted)

                release.complete(Unit)

                barrier.await()

                assertTrue(first.isCompleted)
            }
        }

    @Test
    fun barrierDoesNotWaitForSubsequentTransactions() =
        runBlocking {
            withExecutor { executor ->
                val release = CompletableDeferred<Unit>()

                val barrier = executor.barrier()

                val subsequent = executor.submit {
                    release.await()
                }

                barrier.await()

                assertFalse(subsequent.isCompleted)

                release.complete(Unit)
                subsequent.await()
            }
        }

    @Test
    fun subsequentTransactionsRemainAvailableAfterFailure() =
        runBlocking {
            withExecutor { executor ->
                val failed = executor.submit<Unit> {
                    throw IllegalArgumentException("Invalid mutation")
                }

                try {
                    failed.await()
                    fail("Expected failure")
                } catch (_: IllegalArgumentException) {
                    // Expected.
                }

                executor.barrier().await()

                assertEquals(
                    "available",
                    executor.submit { "available" }.await()
                )
            }
        }
}
