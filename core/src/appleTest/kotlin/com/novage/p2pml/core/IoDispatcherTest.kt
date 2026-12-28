package com.novage.p2pml.core

import com.novage.p2pml.testing.TestQueue
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

class IoDispatcherTest {
    private val release = CompletableDeferred<Unit>()
    private val started = TestQueue<Unit>()

    private fun block(dispatcher: CoroutineDispatcher, tasks: Int) {
        repeat(tasks) {
            CoroutineScope(dispatcher).launch {
                started.put(Unit)
                // Blocks the thread.
                runBlocking { release.await() }
            }
        }
    }

    @Test
    fun theAppCannotUseUpItsThreads() {
        try {
            // More than the threads that the system gives to its global queues: 64, or 5 for each
            // core. The rest waits.
            block(Dispatchers.Default, GLOBAL_TASKS)
            var threads = 0
            while (started.nextOrNull(300.milliseconds) != null) threads++
            assertTrue(threads in 1..<GLOBAL_TASKS, "$threads")

            // One view does not take the threads of another one.
            block(ioDispatcher.limitedParallelism(VIEW), VIEW)
            block(ioDispatcher.limitedParallelism(1), 1)
            repeat(VIEW + 1) { started.next() }
        } finally {
            release.complete(Unit)
        }
    }

    private companion object {
        const val GLOBAL_TASKS = 400
        const val VIEW = 64
    }
}
