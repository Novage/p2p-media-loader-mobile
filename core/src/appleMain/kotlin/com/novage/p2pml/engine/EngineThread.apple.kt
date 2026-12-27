package com.novage.p2pml.engine

import kotlin.time.Duration
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.convert
import platform.Foundation.NSThread
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.dispatch_semaphore_create
import platform.darwin.dispatch_semaphore_signal
import platform.darwin.dispatch_semaphore_t
import platform.darwin.dispatch_semaphore_wait
import platform.darwin.dispatch_time

@OptIn(ExperimentalForeignApi::class)
internal actual class EngineThread actual constructor(run: () -> Unit) {
    private val ended = dispatch_semaphore_create(0)
    private val thread = newThread(Task(run), ended)

    init {
        thread.name = "p2pml-engine"
        thread.stackSize = ENGINE_STACK_BYTES.convert()
    }

    actual fun start() = thread.start()

    actual val isCurrent: Boolean
        get() = thread.isEqual(NSThread.currentThread)

    actual fun join(timeout: Duration): Boolean {
        val limit = dispatch_time(DISPATCH_TIME_NOW, timeout.inWholeNanoseconds)
        val isOver = dispatch_semaphore_wait(ended, limit) == 0L
        // For the next caller.
        if (isOver) dispatch_semaphore_signal(ended)
        return isOver
    }
}

// The thread's block is an object of Apple's: with [run] itself in it, the engine and its thread
// would hold each other, and no garbage collector sees that.
private class Task(var run: (() -> Unit)?)

// Not in the class: the block must not hold it.
@OptIn(ExperimentalForeignApi::class)
private fun newThread(task: Task, ended: dispatch_semaphore_t) = NSThread {
    task.run?.invoke()
    task.run = null
    dispatch_semaphore_signal(ended)
}
