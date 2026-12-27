@file:OptIn(ExperimentalForeignApi::class)

package com.novage.p2pml.engine

import com.novage.p2pml.core.libraryUserAgent
import com.novage.p2pml.testing.NodePeerScripts
import com.novage.p2pml.testing.TIMEOUT
import com.novage.p2pml.testing.TestQueue
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.toKString
import platform.posix.getenv

// NodePeerDeviceTest for the Mac: its core and a Node peer (tools/node-peer) in one test swarm
// exchange segments of a public live stream. It does nothing without the environment variable
// P2PML_SWARM, the ID that the Node peer gets with --swarm. P2PML_MINUTES is optional.
class NodePeerTest {
    @Test
    fun theMacAndTheNodePeerExchangeSegments() {
        val swarm = getenv("P2PML_SWARM")?.toKString().orEmpty()
        if (swarm.isEmpty()) return
        val minutes = (getenv("P2PML_MINUTES")?.toKString()?.toInt() ?: DEFAULT_MINUTES).minutes
        val lines = TestQueue<String>()
        val engine =
            JsEngine(libraryUserAgent()) { _, message ->
                println(message)
                lines.put(message)
            }
        try {
            val script = NodePeerScripts.driver(swarm, STREAM, minutes.inWholeSeconds)
            assertTrue(engine.post { engine.evaluateScript(script, "node-peer.js") })
            // The driver's timer starts after the playlist fetches, which can take a minute.
            val end = TimeSource.Monotonic.markNow() + minutes + 2.minutes
            val line =
                assertNotNull(
                    generateSequence { lines.nextOrNull(-end.elapsedNow()) }
                        .firstOrNull { it.startsWith("summary ") || it.startsWith("failed: ") },
                    "no summary",
                )
            for (count in listOf("p2p", "uploaded")) {
                assertTrue(
                    Regex("summary .*\\b$count [1-9]").containsMatchIn(line),
                    "$count: $line",
                )
            }
        } finally {
            engine.close()
            assertTrue(engine.awaitClosed(TIMEOUT))
        }
    }

    private companion object {
        const val DEFAULT_MINUTES = 4
        const val STREAM = "https://live.novage.workers.dev/bbb/live.m3u8"
    }
}
