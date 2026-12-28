package com.novage.p2pml.core

import kotlin.coroutines.CoroutineContext
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import platform.darwin.dispatch_async
import platform.darwin.dispatch_queue_create
import platform.darwin.dispatch_queue_t

/**
 * Not `Dispatchers.IO`: on Apple platforms, each of its threads wakes 10 to 20 times a second for
 * as long as the app runs, also with nothing to do.
 */
internal actual val ioDispatcher: CoroutineDispatcher = SerialQueues

/**
 * Runs each task on a serial queue that has no other task. The system gives such a queue a thread
 * also when the app blocks all threads of the global queues, which `Dispatchers.Default` uses.
 */
private object SerialQueues : CoroutineDispatcher() {
    private val lock = SynchronizedObject()
    // Under the lock.
    private val idle = ArrayDeque<dispatch_queue_t>()

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        val queue =
            synchronized(lock) { idle.removeLastOrNull() } ?: dispatch_queue_create("p2pml", null)
        dispatch_async(queue) {
            block.run()
            synchronized(lock) { idle.addLast(queue) }
        }
    }
}
