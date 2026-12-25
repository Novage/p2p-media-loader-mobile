package com.novage.p2pml.player

import com.novage.p2pml.core.ioDispatcher
import kotlin.concurrent.Volatile
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.resume
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.suspendCancellableCoroutine

/** The bridge's answer to a call. */
internal sealed interface Answer {
    /** The answer of a query, as JSON. */
    class Value(val json: String) : Answer

    /**
     * The whole segment of a load, the bandwidth (bits per second) the core measured, and whether
     * its stream is of the main type.
     */
    class Segment(val bytes: ByteArray, val bandwidth: Double, val main: Boolean) : Answer

    /** A failed load: the error's type, such as "failed" or "aborted", and its message. */
    class Failed(val type: String, val message: String) : Answer
}

/** The engine's side of the player bridge (native/src/polyfills/player.js). */
internal fun interface PlayerPort {
    /**
     * From any thread: gives event [name] of call [id] to the bridge later, on the engine thread,
     * with its [texts], null for none, and then [data] as bytes when it is not null. [notTaken]
     * runs when JS did not take it: there, or at once on this thread when the engine is closed.
     */
    fun send(
        name: String,
        id: Int,
        texts: List<String?>,
        data: ByteArray?,
        notTaken: () -> Unit,
    )
}

/**
 * The core in an engine, as the bridge gives its calls (specs/engine.md, "The player bridge"). Any
 * thread but the engine's for a call that has an answer ([onEngineThread]): there it would wait for
 * itself. A query and a load get one [Answer] each, which the caller waits for; a call that JS does
 * not take, an open call when the engine closes, and a call after it fail, so that no caller waits
 * for good.
 */
internal class CoreSession(
    private val port: PlayerPort,
    private val onEngineThread: () -> Boolean = { false },
) {
    // Guards the calls and their numbers.
    private val lock = SynchronizedObject()
    private var lastId = 0
    // The calls that have no answer yet.
    private val calls = HashMap<Int, CancellableContinuation<Answer>>()
    // Where a caller goes on whose context does not dispatch. Threads that the app cannot use up.
    private val offEngine = ioDispatcher.limitedParallelism(OFF_ENGINE_THREADS)

    /** An event with no answer. */
    fun send(name: String, texts: List<String?> = emptyList()) {
        port.send(name, 0, texts, null) {}
    }

    /**
     * Query [name] (such as `loadable` or `config`), with [data] as bytes after [texts] when it is
     * not null: its JSON, or null when it is JSON null or it failed (not taken, or the engine
     * closed).
     */
    suspend fun query(
        name: String,
        texts: List<String?> = emptyList(),
        data: ByteArray? = null,
    ): String? = (call(name, texts, data) as? Answer.Value)?.json?.takeIf { it != "null" }

    /**
     * Makes a call and waits for its answer. A cancel ends the wait: the call has no answer then,
     * and [onCancel] runs, on the thread that cancels.
     *
     * @throws IllegalStateException on the engine thread, such as from a function of the core's
     *   settings.
     */
    suspend fun call(
        name: String,
        texts: List<String?>,
        data: ByteArray? = null,
        onCancel: () -> Unit = {},
    ): Answer {
        check(!onEngineThread()) {
            "A call to the core cannot wait on the core's thread, such as in a function of its settings"
        }
        return suspendCancellableCoroutine { call ->
            val id = synchronized(lock) { (++lastId).also { calls[it] = call } }
            port.send(name, id, texts, data) { answer(id, closedFailure()) }
            // After the send: of a call that is cancelled already, what onCancel sends comes
            // second.
            // Not in a catch around the wait: a runBlocking that is interrupted can end before the
            // coroutine runs again.
            call.invokeOnCancellation {
                // Not for a call that has its answer, but whose caller did not run again yet: the
                // abort of a load would then reach the next load of the same segment.
                val open = synchronized(lock) { calls.remove(id) } != null
                if (open) onCancel()
            }
        }
    }

    /** Takes the core's event [name] with its JSON details, on the engine thread. */
    @Volatile var onEvent: (name: String, json: String) -> Unit = { _, _ -> }

    /**
     * Calls the platform's [function] with its argument as JSON, on the engine thread: the answer
     * as JSON, or null for none.
     */
    @Volatile var onCall: (function: Int, json: String) -> String? = { _, _ -> null }

    /**
     * Calls the platform's async [function] with its argument as JSON and its bytes, on the engine
     * thread, with no wait: [answerCall] answers call `id` later.
     */
    @Volatile
    var onCallAsync: (function: Int, id: Int, json: String, bytes: ByteArray?) -> Unit =
        { _, _, _, _ ->
        }

    /** Any thread: the answer of async call [id], as JSON. Nothing once the engine is closed. */
    fun answerCall(id: Int, json: String) {
        port.send("answer", id, listOf(json), null) {}
    }

    /** The bridge's answer to call [id], on the engine thread. */
    fun answer(id: Int, answer: Answer) {
        val call = synchronized(lock) { calls.remove(id) } ?: return
        val dispatcher = call.context[ContinuationInterceptor] as? CoroutineDispatcher
        if (dispatcher?.isDispatchNeeded(call.context) == true) {
            call.resume(answer)
        } else {
            // A caller with no dispatcher, or with Dispatchers.Unconfined, goes on where the answer
            // comes. On the engine thread, its next call would throw.
            offEngine.dispatch(call.context, Runnable { call.resume(answer) })
        }
    }

    /** After the engine closed: every open call fails. */
    fun engineClosed() {
        for (id in synchronized(lock) { calls.keys.toList() }) {
            answer(id, closedFailure())
        }
    }

    private fun closedFailure() = Answer.Failed("failed", "the engine did not take the call")

    private companion object {
        // The code of the callers runs there too, and can block.
        const val OFF_ENGINE_THREADS = 64
    }
}
