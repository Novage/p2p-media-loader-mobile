package com.novage.p2pml.engine

import com.novage.p2pml.testing.TIMEOUT
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// Only on the JVM: on Apple platforms an uncaught Error ends the process of the test.
class JsEngineErrorTest {
    @Test
    fun anErrorFromATaskEndsTheEngine() {
        val engine = JsEngine("test-agent")
        val ran = mutableListOf<Int>()
        // The thread's default handler prints this Error.
        engine.post { throw AssertionError("an expected Error from a test") }
        engine.post { ran += 2 }
        assertTrue(engine.awaitClosed(TIMEOUT))
        assertEquals(emptyList(), ran)
        assertFalse(engine.post {})
    }
}
