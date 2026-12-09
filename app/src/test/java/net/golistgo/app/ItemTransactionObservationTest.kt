package net.golistgo.app

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class ItemTransactionObservationTest {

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
    fun initialStateIsIdle() = runBlocking {
        withExecutor { executor ->
            val state = executor.state.value

            assertTrue(state.idle)
            assertEquals(0L, state.submitted)
            assertEquals(0L, state.completed)
        }
    }

    @Test
    fun submissionImmediatelyInvalidatesPublication() =
        runBlocking {
            withExecutor { executor ->
                val initial = executor.state.value
                val release = CompletableDeferred<Unit>()

                val transaction = executor.submit {
                    release.await()
                }

                val outstanding = executor.state.value

                assertEquals(1L, outstanding.submitted)
                assertFalse(outstanding.idle)
                assertFalse(
                    initial.permitsPublication(outstanding)
                )

                release.complete(Unit)
                transaction.await()
            }
        }

    @Test
    fun completedTransactionRemainsObservable() =
        runBlocking {
            withExecutor { executor ->
                executor.submit { 42 }.await()

                // A replacement observer can obtain
                // the latest state immediately.
                val state = executor.state.first()

                assertTrue(state.idle)
                assertEquals(1L, state.submitted)
                assertEquals(1L, state.completed)
            }
        }

    @Test
    fun completedMutationInvalidatesEarlierRead() =
        runBlocking {
            withExecutor { executor ->
                val initial = executor.state.value

                executor.submit { Unit }.await()

                assertFalse(
                    initial.permitsPublication(
                        executor.state.value
                    )
                )
            }
        }

    @Test
    fun unchangedIdleStatePermitsPublication() {
        val state = ItemTransactionState(
            submitted = 7,
            completed = 7
        )

        assertTrue(
            state.permitsPublication(state.copy())
        )
    }

    @Test
    fun outstandingTransactionsPreventPublication() {
        val state = ItemTransactionState(
            submitted = 7,
            completed = 6
        )

        assertFalse(
            state.permitsPublication(state.copy())
        )
    }

    @Test
    fun failedTransactionStillCompletesObservation() =
        runBlocking {
            withExecutor { executor ->
                val transaction = executor.submit<Unit> {
                    error("Expected failure")
                }

                try {
                    transaction.await()
                    fail("Expected transaction failure")
                } catch (_: IllegalStateException) {
                    // Expected.
                }

                val state = executor.state.value

                assertTrue(state.idle)
                assertEquals(1L, state.completed)
            }
        }

    @Test
    fun completionOfEarlierWriteDoesNotIndicateIdle() =
        runBlocking {
            withExecutor { executor ->
                val firstRelease =
                    CompletableDeferred<Unit>()

                val secondRelease =
                    CompletableDeferred<Unit>()

                val first = executor.submit {
                    firstRelease.await()
                }

                val second = executor.submit {
                    secondRelease.await()
                }

                firstRelease.complete(Unit)
                first.await()

                val state = executor.state.value

                assertEquals(2L, state.submitted)
                assertEquals(1L, state.completed)
                assertFalse(state.idle)

                secondRelease.complete(Unit)
                second.await()

                assertTrue(executor.state.value.idle)
            }
        }

    @Test
    fun barriersDoNotGenerateMutationSignals() =
        runBlocking {
            withExecutor { executor ->
                val initial = executor.state.value

                executor.barrier().await()
                executor.barrier().await()

                assertEquals(
                    initial,
                    executor.state.value
                )
            }
        }

    @Test
    fun barrierPreservesOrderingWithoutInvalidation() =
        runBlocking {
            withExecutor { executor ->
                val release = CompletableDeferred<Unit>()

                val transaction = executor.submit {
                    release.await()
                }

                val barrier = executor.barrier()

                assertFalse(barrier.isCompleted)

                release.complete(Unit)

                barrier.await()

                assertTrue(transaction.isCompleted)
                assertEquals(
                    ItemTransactionState(
                        submitted = 1,
                        completed = 1
                    ),
                    executor.state.value
                )
            }
        }
}
