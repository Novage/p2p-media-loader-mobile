package com.novage.p2pml.engine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.Runnable

// The rule of the bindings (jni.c, NativeEngine.apple.kt) that an exception of Kotlin never reaches
// C: there it would end the app. The test's thread is the engine's.
class NativeEngineTest {
    private val engine = NativeEngine.create("test-agent".encodeToByteArray())

    private fun run(log: LogSink) {
        val http =
            object : HttpSink {
                override fun start(
                    id: Int,
                    method: String,
                    url: String,
                    headers: Array<String>,
                ) = error("the HTTP sink")

                override fun cancel(id: Int) = Unit
            }
        try {
            NativeEngine.run(engine, log, http, NoSink, NoSink)
        } finally {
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
        // No sink is called after it.
        assertEquals(listOf("one"), lines)
    }

    @Test
    fun anExceptionOfTheHttpClientEndsTheEngineAndComesFromRun() {
        post("fetch('https://example.com/')")
        assertEquals(
            "the HTTP sink",
            assertFailsWith<IllegalStateException> { run { _, _ -> } }.message,
        )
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
