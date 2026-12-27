package com.novage.p2pml.http

import com.novage.p2pml.testing.TIMEOUT
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** Stands in for the engine thread: it runs one task at a time, in order. */
internal class EventThread {
    @Suppress("InjectDispatcher") // Not the test's thread, which waits.
    private val scope = CoroutineScope(Dispatchers.Default.limitedParallelism(1))

    fun execute(task: () -> Unit) {
        scope.launch { task() }
    }

    /** Runs [task] and waits for it. */
    fun run(task: () -> Unit) = runBlocking {
        withTimeout(TIMEOUT) { scope.async { task() }.await() }
    }

    fun close() = scope.cancel()
}
