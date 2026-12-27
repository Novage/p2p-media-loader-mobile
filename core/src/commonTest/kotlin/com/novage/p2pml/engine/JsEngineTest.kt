package com.novage.p2pml.engine

import com.novage.p2pml.core.ioDispatcher
import com.novage.p2pml.testing.TIMEOUT
import com.novage.p2pml.testing.currentThread
import com.novage.p2pml.testing.get
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

class JsEngineTest {
    // Written on the engine's thread, and read after it.
    private val lines = mutableListOf<Pair<JsLog.Level, String>>()
    private val engine = JsEngine(USER_AGENT) { level, message -> lines += level to message }

    @AfterTest
    fun closeEngine() {
        engine.close()
        assertTrue(engine.awaitClosed(TIMEOUT))
    }

    // Runs [block] as a task and returns its result, or throws what it threw.
    private fun <T> onEngine(block: () -> T): T {
        val result = CompletableDeferred<Result<T>>()
        assertTrue(engine.post { result.complete(runCatching(block)) })
        return result.get().getOrThrow()
    }

    @Test
    fun tasksRunInOrderOnOneThread() {
        val threads = mutableListOf<Any>()
        val order = mutableListOf<Int>()
        repeat(TASKS) { i ->
            engine.post {
                threads += currentThread()
                order += i
            }
        }
        onEngine {}
        assertEquals(List(TASKS) { it }, order)
        assertEquals(1, threads.toSet().size)
        assertTrue(threads.first() != currentThread())
    }

    @Test
    fun evaluateScriptGivesTheValue() {
        assertEquals("3", onEngine { engine.evaluateScript("1 + 2", "test.js") })
        // Characters outside the Basic Multilingual Plane too.
        assertEquals("😀 ok", onEngine { engine.evaluateScript("'😀' + ' ok'", "test.js") })
    }

    @Test
    fun aJsExceptionThrowsJsException() {
        val exception =
            assertFailsWith<JsException> {
                onEngine {
                    engine.evaluateScript(
                        "function fail() { throw new RangeError('too far'); }\nfail();",
                        "test.js",
                    )
                }
            }
        assertEquals("RangeError: too far", exception.message)
        assertContains(assertNotNull(exception.jsStack), "at fail (test.js:1")
        assertContains(exception.stackTraceToString(), "at fail (test.js:1")
    }

    @Test
    fun evaluateScriptOffTheEngineThreadThrows() {
        assertFailsWith<IllegalStateException> { engine.evaluateScript("1", "test.js") }
    }

    @Test
    fun promiseJobsRunAfterTheTask() {
        val inTask = onEngine {
            engine.evaluateScript(
                "globalThis.done = false; Promise.resolve().then(() => { done = true; }); done",
                "test.js",
            )
        }
        assertEquals("false", inTask)
        assertEquals("true", onEngine { engine.evaluateScript("done", "test.js") })
    }

    @Test
    fun anExceptionFromATaskIsLoggedAndTheNextTaskRuns() {
        engine.post { engine.evaluateScript("throw new Error('broken task')", "broken.js") }
        assertEquals("2", onEngine { engine.evaluateScript("1 + 1", "test.js") })
        val (level, message) = lines.single()
        assertEquals(JsLog.Level.ERROR, level)
        assertContains(message, "Uncaught exception in an engine task")
        assertContains(message, "Error: broken task")
        // The JS stack too.
        assertContains(message, "broken.js")
    }

    @Test
    fun aScriptAfterTheCloseThrowsJsEngineClosedExceptionThatIsNotLogged() {
        val thrown = CompletableDeferred<Throwable?>()
        engine.post {
            engine.close()
            thrown.complete(runCatching { engine.evaluateScript("1", "test.js") }.exceptionOrNull())
            // Uncaught here: not reported.
            engine.evaluateScript("1", "test.js")
        }
        assertIs<JsEngineClosedException>(thrown.get())
        assertTrue(engine.awaitClosed(TIMEOUT))
        assertEquals(emptyList(), lines)
    }

    @Test
    fun closeFromATaskDropsTheRestAndLaterPosts() {
        val ran = mutableListOf<Int>()
        engine.post {
            ran += 1
            engine.close()
            // Not caused by the close: still reported.
            error("after close")
        }
        engine.post { ran += 2 }
        assertTrue(engine.awaitClosed(TIMEOUT))
        assertEquals(listOf(1), ran)
        assertContains(lines.single().second, "after close")
        // closeEngine() closes it again, which does nothing.
        assertFalse(engine.post {})
    }

    // The engine is freed while others still call it: they get false, and never a freed engine.
    @Test
    fun callsFromOtherThreadsDuringACloseAreSafe() = runBlocking {
        repeat(ENGINES) {
            val engine = JsEngine(USER_AGENT)
            val callers =
                List(CALLERS) {
                    launch(ioDispatcher) {
                        do {
                            val isOpen = engine.post { engine.evaluateScript("1 + 1", "test.js") }
                        } while (isOpen)
                    }
                }
            assertTrue(engine.post {})
            engine.close()
            assertTrue(engine.awaitClosed(TIMEOUT))
            callers.joinAll()
        }
    }

    private companion object {
        const val USER_AGENT = "test-agent"
        const val TASKS = 100
        const val ENGINES = 30
        const val CALLERS = 4
    }
}
