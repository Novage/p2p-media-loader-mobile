package com.novage.p2pml.testing

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/** How long a test waits for what must come. */
val TIMEOUT: Duration = 10.seconds

/** Waits for the value on the test's thread. */
fun <T> Deferred<T>.get(): T = runBlocking { withTimeout(TIMEOUT) { await() } }

/** Values that come from other threads, in order, for a test that waits for them on its own. */
class TestQueue<T> {
    private val values = Channel<T>(Channel.UNLIMITED)

    /** Always true: the queue has no limit. */
    fun put(value: T): Boolean = values.trySend(value).isSuccess

    /** Fails after [timeout]. */
    fun next(timeout: Duration = TIMEOUT): T = runBlocking {
        withTimeout(timeout) { values.receive() }
    }

    /** Null when nothing comes within [wait]. */
    fun nextOrNull(wait: Duration): T? = runBlocking {
        withTimeoutOrNull(wait) { values.receive() }
    }

    /** What came until now, without a wait. */
    fun all(): List<T> = buildList {
        while (true) {
            val result = values.tryReceive()
            // Not getOrNull(): a value can be null.
            if (!result.isSuccess) break
            add(result.getOrThrow())
        }
    }
}
