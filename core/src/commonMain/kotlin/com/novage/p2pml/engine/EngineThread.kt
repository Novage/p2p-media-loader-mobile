package com.novage.p2pml.engine

import kotlin.time.Duration

/** A thread for [run], with a stack of [ENGINE_STACK_BYTES]. */
internal expect class EngineThread(run: () -> Unit) {
    /**
     * When the system has no thread to give, it throws an `OutOfMemoryError` on Android. Apple's
     * threads do not report it, and [run] never runs: an app is then at some 2000 threads.
     */
    fun start()

    /** Whether the caller is on this thread. */
    val isCurrent: Boolean

    /** Waits until [run] has ended; false when it still runs after [timeout]. */
    fun join(timeout: Duration): Boolean
}

// QuickJS stops JS at 1 MiB of stack (its default); the rest is for native frames.
internal const val ENGINE_STACK_BYTES = 2L * 1024 * 1024
