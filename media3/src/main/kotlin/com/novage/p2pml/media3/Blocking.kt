package com.novage.p2pml.media3

import java.io.InterruptedIOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking

/**
 * Waits for [call] of the core on this thread, as Media3's loads and the hand-over need. An
 * interrupt, with which Media3 cancels a load, cancels the call.
 *
 * @throws InterruptedIOException when the thread is interrupted, whose interrupt stays set.
 */
internal fun <T> blocking(call: suspend CoroutineScope.() -> T): T =
    try {
        runBlocking(block = call)
    } catch (interrupted: InterruptedException) {
        Thread.currentThread().interrupt()
        throw InterruptedIOException().apply { initCause(interrupted) }
    }
