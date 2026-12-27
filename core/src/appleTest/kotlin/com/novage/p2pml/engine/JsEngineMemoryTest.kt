package com.novage.p2pml.engine

import com.novage.p2pml.testing.TIMEOUT
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.ref.WeakReference
import kotlin.native.runtime.GC
import kotlin.native.runtime.NativeRuntimeApi
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Kotlin's garbage collector does not see a cycle that goes through an object of Apple's, such as
// the engine's thread.
@OptIn(ExperimentalNativeApi::class, NativeRuntimeApi::class)
class JsEngineMemoryTest {
    // Its own function: no local variable of the test holds the engine.
    private fun closedEngine(): WeakReference<JsEngine> {
        val engine = JsEngine("test-agent")
        assertTrue(engine.post { engine.evaluateScript("1 + 1", "test.js") })
        engine.close()
        assertTrue(engine.awaitClosed(TIMEOUT))
        return WeakReference(engine)
    }

    @Test
    fun aClosedEngineIsFreed() {
        val engine = closedEngine()
        GC.collect()
        assertNull(engine.value)
    }
}
