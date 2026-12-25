package com.novage.p2pml.player

import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.Continuation
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

// Where a caller goes on, and when its cancel counts. The test's thread is the engine's: it gives
// the answers. CoreTest has the calls of the real engine.
@Suppress("InjectDispatcher") // The tests are about Unconfined and IO themselves.
class CoreSessionTest {
    private val session = CoreSession(port = { _, _, _, _, _ -> })
    private val answer = Answer.Value("true")

    // Runs its tasks only when the test says so.
    private class Queue : CoroutineDispatcher() {
        private val tasks = ArrayDeque<Runnable>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            tasks += block
        }

        fun run() {
            while (tasks.isNotEmpty()) tasks.removeFirst().run()
        }
    }

    @Test
    fun aCallerWithNoDispatcherLeavesTheEngineThread() {
        val thread = CompletableFuture<Thread>()
        val call: suspend () -> Unit = {
            session.call("loadable", emptyList())
            thread.complete(Thread.currentThread())
        }
        call.startCoroutine(Continuation(EmptyCoroutineContext) {})
        session.answer(FIRST_CALL, answer)
        assertNotSame(Thread.currentThread(), thread.get(WAIT_SECONDS, TimeUnit.SECONDS))
    }

    @Test
    fun anUnconfinedCallerLeavesTheEngineThread() {
        val thread = CompletableFuture<Thread>()
        CoroutineScope(Dispatchers.Unconfined).launch {
            session.call("loadable", emptyList())
            thread.complete(Thread.currentThread())
        }
        session.answer(FIRST_CALL, answer)
        assertNotSame(Thread.currentThread(), thread.get(WAIT_SECONDS, TimeUnit.SECONDS))
    }

    @Test
    fun anAnswerNeedsNoThreadOfTheAppsDispatchersIo() {
        // The size of Dispatchers.IO.
        val size = maxOf(IO_THREADS, Runtime.getRuntime().availableProcessors())
        val busy = CountDownLatch(size)
        val release = CountDownLatch(1)
        repeat(size) {
            CoroutineScope(Dispatchers.IO).launch {
                busy.countDown()
                release.await()
            }
        }
        try {
            assertTrue(busy.await(WAIT_SECONDS, TimeUnit.SECONDS))
            val done = CompletableFuture<Unit>()
            CoroutineScope(Dispatchers.Unconfined).launch {
                session.call("loadable", emptyList())
                done.complete(Unit)
            }
            session.answer(FIRST_CALL, answer)
            done.get(WAIT_SECONDS, TimeUnit.SECONDS)
        } finally {
            release.countDown()
        }
    }

    @Test
    fun aCancelAfterTheAnswerSendsNoAbort() {
        val queue = Queue()
        var aborted = false
        val load =
            CoroutineScope(queue).launch {
                session.call("load", emptyList(), onCancel = { aborted = true })
            }
        queue.run()
        session.answer(FIRST_CALL, answer)
        load.cancel()
        queue.run()
        assertTrue(load.isCompleted)
        assertFalse(aborted, "the next load of the segment would be aborted")
    }

    @Test
    fun aCancelOfAnOpenCallSendsOneAbort() {
        val queue = Queue()
        var aborts = 0
        val load =
            CoroutineScope(queue).launch {
                session.call("load", emptyList(), onCancel = { aborts++ })
            }
        queue.run()
        load.cancel()
        // The answer to the abort: the call is gone.
        session.answer(FIRST_CALL, answer)
        queue.run()
        assertTrue(load.isCompleted)
        assertEquals(1, aborts)
    }

    @Test
    fun aCancelWhileTheAnswerLeavesTheEngineThreadSendsNoAbort() {
        var aborted = false
        val load =
            CoroutineScope(Dispatchers.Unconfined).launch {
                session.call("load", emptyList(), onCancel = { aborted = true })
            }
        session.answer(FIRST_CALL, answer)
        load.cancel()
        runBlocking { joinAll(load) }
        assertFalse(aborted)
    }

    private companion object {
        const val FIRST_CALL = 1
        const val WAIT_SECONDS = 10L
        const val IO_THREADS = 64
    }
}
