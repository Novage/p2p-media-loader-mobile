package com.novage.p2pml.engine

import kotlin.time.Duration

internal actual class EngineThread actual constructor(run: () -> Unit) {
    private val thread =
        Thread(null, run, "p2pml-engine", ENGINE_STACK_BYTES).apply {
            // Not inherited from the thread that creates the engine.
            priority = Thread.NORM_PRIORITY
            // An engine left open does not keep a JVM, such as the tests', alive.
            isDaemon = true
        }

    actual fun start() = thread.start()

    actual val isCurrent: Boolean
        get() = Thread.currentThread() === thread

    actual fun join(timeout: Duration): Boolean {
        thread.join(timeout.inWholeMilliseconds)
        return !thread.isAlive
    }
}
