package com.novage.p2pml.engine

import com.novage.p2pml.testing.TIMEOUT
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// The globals through JNI and cinterop: their rules are tested in native/test/engine_test.c.
class JsGlobalsTest {
    private val lines = LogLines()
    private val engine = JsEngine("test-agent", lines)

    @AfterTest
    fun closeEngine() {
        engine.close()
        assertTrue(engine.awaitClosed(TIMEOUT))
    }

    private fun evaluate(code: String) {
        assertTrue(engine.post { engine.evaluateScript(code, "test.js") })
    }

    @Test
    fun consoleWritesEachLineAtItsLevel() {
        evaluate(
            "console.debug('d'); console.log('l'); console.info('i'); console.warn('w');" +
                "console.error('e', '\\u{1F600}');"
        )
        val expected =
            listOf(
                JsLog.Level.DEBUG to "d",
                JsLog.Level.INFO to "l",
                JsLog.Level.INFO to "i",
                JsLog.Level.WARN to "w",
                JsLog.Level.ERROR to "e 😀",
            )
        assertEquals(expected, List(expected.size) { lines.next() })
    }

    @Test
    fun anExceptionFromATimerIsReported() {
        evaluate("setTimeout(function late() { throw new Error('in a timer'); }, 10)")
        val (level, message) = lines.next()
        assertEquals(JsLog.Level.ERROR, level)
        assertContains(message, "Uncaught Error: in a timer\n    at late (test.js:1")
    }
}
