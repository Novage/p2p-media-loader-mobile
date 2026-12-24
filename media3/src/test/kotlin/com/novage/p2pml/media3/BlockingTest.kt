package com.novage.p2pml.media3

import java.io.InterruptedIOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.suspendCancellableCoroutine

class BlockingTest {
    @Test
    fun theCallsValueAndItsExceptionComeThrough() {
        assertEquals(1, blocking { 1 })
        assertFailsWith<IllegalStateException> { blocking { error("failed") } }
    }

    @Test
    fun anInterruptCancelsTheCallAndStaysSet() {
        val waiting = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        // The flag is read on the loader thread: it is gone once that thread ends.
        val outcome = CompletableFuture<Pair<Throwable?, Boolean>>()
        val loader = thread {
            val result = runCatching {
                blocking {
                    suspendCancellableCoroutine<Unit> { call ->
                        call.invokeOnCancellation { cancelled.countDown() }
                        waiting.countDown()
                    }
                }
            }
            outcome.complete(result.exceptionOrNull() to Thread.currentThread().isInterrupted)
        }
        assertTrue(waiting.await(TIMEOUT_SECONDS, TimeUnit.SECONDS), "the call waits")
        loader.interrupt()
        val (failure, interrupted) = outcome.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        assertIs<InterruptedIOException>(failure)
        assertTrue(interrupted, "the interrupt stays")
        assertTrue(cancelled.await(TIMEOUT_SECONDS, TimeUnit.SECONDS), "the call is cancelled")
    }

    private companion object {
        const val TIMEOUT_SECONDS = 10L
    }
}
