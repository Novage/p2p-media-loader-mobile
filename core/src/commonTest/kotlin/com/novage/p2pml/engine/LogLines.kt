package com.novage.p2pml.engine

import com.novage.p2pml.testing.TIMEOUT
import com.novage.p2pml.testing.TestQueue
import kotlin.time.Duration

/** The lines of an engine's log, for a test that waits for them. */
internal class LogLines : JsLog {
    private val lines = TestQueue<Pair<JsLog.Level, String>>()

    override fun write(level: JsLog.Level, message: String) {
        lines.put(level to message)
    }

    fun next(timeout: Duration = TIMEOUT): Pair<JsLog.Level, String> = lines.next(timeout)
}
