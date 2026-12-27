package com.novage.p2pml.engine

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** The thread of the caller, to compare. */
internal expect fun currentThread(): Any

internal val TIMEOUT: Duration = 10.seconds

/** The lines of an engine's log, for a test that waits for them. */
internal class LogLines : JsLog {
    private val lines = Channel<Pair<JsLog.Level, String>>(Channel.UNLIMITED)

    override fun write(level: JsLog.Level, message: String) {
        lines.trySend(level to message)
    }

    fun next(timeout: Duration = TIMEOUT): Pair<JsLog.Level, String> = runBlocking {
        withTimeout(timeout) { lines.receive() }
    }
}

/** Waits for the value on the test's thread. */
internal fun <T> CompletableDeferred<T>.get(): T = runBlocking { withTimeout(TIMEOUT) { await() } }
