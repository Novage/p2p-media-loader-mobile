package com.novage.p2pml.engine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlinx.coroutines.Runnable

// The rule of the bindings (jni.c, NativeEngine.apple.kt) that an exception of Kotlin never passes
// through C: it would skip what C has to free. The test's thread is the engine's.
class NativeEngineTest {
    private val engine = NativeEngine.create("test-agent".encodeToByteArray())
    private val cancelled = mutableListOf<Int>()

    private fun run(log: LogSink) {
        val http =
            object : HttpSink {
                override fun start(
                    id: Int,
                    method: String,
                    url: String,
                    headers: Array<String>,
                ) = error("the HTTP sink")

                override fun cancel(id: Int) {
                    cancelled += id
                }
            }
        try {
            NativeEngine.run(engine, log, http, NoSink, NoSink)
        } finally {
            assertFalse(NativeEngine.post(engine, Runnable {}), "The engine is not closed")
            NativeEngine.free(engine)
        }
    }

    private fun post(code: String) =
        NativeEngine.post(
            engine,
            Runnable { NativeEngine.evaluateScript(engine, code.encodeToByteArray(), "test.js") },
        )

    @Test
    fun anExceptionOfTheLogEndsTheEngineAndComesFromRun() {
        val lines = mutableListOf<String>()
        post("console.log('one'); console.log('two');")
        post("console.log('three')")
        val thrown =
            assertFailsWith<IllegalStateException> {
                run { _, message ->
                    lines += message
                    error("the log")
                }
            }
        assertEquals("the log", thrown.message)
        assertEquals(listOf("one"), lines)
    }

    // An event with no function for it throws in JS, and the log gets that.
    @Test
    fun anExceptionDuringAPlayerEventGoesToTheTask() {
        var inTask: Throwable? = null
        NativeEngine.post(
            engine,
            Runnable {
                inTask =
                    runCatching {
                        NativeEngine.playerEvent(engine, "unknown", 1, emptyArray(), null)
                    }
                        .exceptionOrNull()
            },
        )
        run { _, _ -> error("the log") }
        assertEquals("the log", inTask?.message)
    }

    @Test
    fun anExceptionOfTheHttpClientEndsTheEngineAndComesFromRun() {
        post("fetch('https://example.com/')")
        val thrown = assertFailsWith<IllegalStateException> { run { _, _ -> } }
        assertEquals("the HTTP sink", thrown.message)
        // The engine cancels its open requests when it ends, but no sink is called any more.
        assertEquals(emptyList(), cancelled)
    }

    private object NoSink : WsSink, PlayerSink {
        override fun open(id: Int, url: String, protocols: Array<String>) = Unit

        override fun send(id: Int, binary: Boolean, bytes: ByteArray) = Unit

        override fun close(id: Int, code: Int, reason: ByteArray) = Unit

        override fun cancel(id: Int) = Unit

        override fun value(id: Int, json: ByteArray) = Unit

        override fun segment(id: Int, bytes: ByteArray, bandwidth: Double, main: Boolean) = Unit

        override fun fail(id: Int, type: ByteArray, message: ByteArray) = Unit

        override fun coreEvent(name: ByteArray, json: ByteArray) = Unit

        override fun call(function: Int, json: ByteArray): ByteArray? = null

        override fun callAsync(function: Int, id: Int, json: ByteArray, bytes: ByteArray?) = Unit
    }
}
