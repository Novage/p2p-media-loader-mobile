package com.novage.p2pml.core

import com.novage.p2pml.engine.JsEngine
import com.novage.p2pml.engine.get
import com.novage.p2pml.engine.nativeOrNull
import com.novage.p2pml.testing.TIMEOUT
import com.novage.p2pml.testing.TestQueue
import com.novage.p2pml.testing.TestServer
import java.lang.reflect.Proxy
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

// The core and what only Java has: interrupts, functions that give null, and a library that is
// missing. The rest is in CoreTest.
class CoreJvmTest {
    // The segment never comes.
    private val server = TestServer { awaitCancellation() }
    private val lines = TestQueue<String>()
    private var engine: JsEngine? = null

    // As a Java function that returns null.
    private val javaLike =
        Proxy.newProxyInstance(
            SwarmIdFunction::class.java.classLoader,
            arrayOf(SwarmIdFunction::class.java),
        ) { proxy, method, args ->
            when (method.name) {
                "swarmId" -> null
                "equals" -> proxy === args?.get(0)
                "hashCode" -> System.identityHashCode(proxy)
                else -> "a Java-like SwarmIdFunction"
            }
        } as SwarmIdFunction

    private val core by lazy {
        Core(config) {
            JsEngine("test-agent") { _, message -> lines.put(message) }.also { engine = it }
        }
    }
    private val config =
        CoreConfig().apply {
            httpDownloadTimeWindow = 0.0
            p2pDownloadTimeWindow = 0.0
            announceTrackers = emptyList()
            swarmId = "swarm"
        }

    @AfterTest
    fun stop() {
        core.close()
        assertTrue(assertNotNull(engine).awaitClosed(TIMEOUT))
        server.close()
        assertEquals(emptyList(), lines.all(), "no engine line")
    }

    private fun giveManifests() = runBlocking {
        core.processManifest(server.url("/master.m3u8"), data = MASTER)
        core.processManifest(server.url("/media.m3u8"), data = MEDIA)
    }

    @Test
    fun aSwarmIdFunctionFromJavaThatGivesNullSaysSo() {
        config.swarmId = null
        config.swarmIdFunction = javaLike
        val errors = TestQueue<StreamRegistrationErrorDetails>()
        core.addEventListener(CoreEvent.OnStreamRegistrationError) { errors.put(it) }
        giveManifests()
        assertEquals("swarmIdFunction gave null", errors.next().error.message)
    }

    // As a player's load ends: the interrupt cancels the coroutine of runBlocking.
    @Test
    fun anInterruptedWaitAbortsTheLoad() {
        core
        // A line for each abort that reaches the JS core.
        assertNotNull(engine).post {
            assertNotNull(engine)
                .evaluateScript(
                    "import('p2p-media-loader-core').then(({ Core }) => {" +
                        " const abort = Core.prototype.abortSegmentLoading;" +
                        " Core.prototype.abortSegmentLoading = function (...args) {" +
                        " console.log('abort ' + args[0]); return abort.apply(this, args); }; })",
                    "patch.js",
                )
        }
        giveManifests()
        val result = CompletableDeferred<Result<SegmentResponse>>()
        val loader = thread {
            result.complete(
                runCatching { runBlocking { core.loadSegment(server.url("/seg0.ts")) } }
            )
        }
        runBlocking { withTimeout(TIMEOUT) { server.awaitRequest("/seg0.ts") } }
        loader.interrupt()
        assertIs<InterruptedException>(result.get().exceptionOrNull())
        assertEquals("abort ${server.url("/seg0.ts")}", lines.next())
    }

    @Test
    fun aCloseDoesNotInterruptARunningListener() {
        val running = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val interrupted = CompletableDeferred<Boolean>()
        core.addEventListener(CoreEvent.OnStreamAdded) {
            running.complete(Unit)
            interrupted.complete(
                runCatching { release.get() }.exceptionOrNull() is InterruptedException
            )
        }
        giveManifests()
        running.get()
        core.close()
        release.complete(Unit)
        assertEquals(false, interrupted.get())
    }

    @Test
    fun aMissingLibraryGivesNoEngine() {
        assertNull(nativeOrNull { throw UnsatisfiedLinkError("no libp2pml") })
    }

    private companion object {
        const val MASTER = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1280000\nmedia.m3u8\n"
        const val MEDIA =
            "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:4\n#EXT-X-MEDIA-SEQUENCE:0\n" +
                "#EXTINF:4.0,\nseg0.ts\n#EXT-X-ENDLIST\n"
    }
}
