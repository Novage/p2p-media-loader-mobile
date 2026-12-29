@file:OptIn(ExperimentalForeignApi::class)

package com.novage.p2pml.proxy

import com.novage.p2pml.core.Core
import com.novage.p2pml.core.CoreEvent
import com.novage.p2pml.testing.Exchange
import com.novage.p2pml.testing.TestServer
import kotlin.concurrent.Volatile
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.cinterop.ExperimentalForeignApi
import platform.AVFoundation.preferredForwardBufferDuration

class AVPlayerSteeringTest : AVPlayerTest() {
    // The master names the first two only.
    private val origins = List(3) { TestServer { answer() } }
    private val urls = origins.map { it.url("") }
    @Volatile private var steering = manifest("\"A\"")
    @Volatile private var last = ""

    private fun manifest(pathways: String, clones: String = "") =
        """{"VERSION":1,"TTL":1,"PATHWAY-PRIORITY":[$pathways],"PATHWAY-CLONES":[$clones]}"""

    private fun master() = buildString {
        append("#EXTM3U\n#EXT-X-CONTENT-STEERING:SERVER-URI=\"/steer\",PATHWAY-ID=\"A\"\n")
        for ((id, url) in listOf("A", "B").zip(urls)) {
            append("#EXT-X-STREAM-INF:BANDWIDTH=9000,CODECS=\"mp4a.40.2\",PATHWAY-ID=\"$id\"\n")
            append("$url/audio.m3u8\n")
        }
    }

    private suspend fun Exchange.answer() {
        val path = request.path
        when {
            path == "/master.m3u8" -> respond(master())
            path == "/steer" -> respond(steering)
            path == "/audio.m3u8" -> respond(playlist(0 until COUNT) + END)
            path.endsWith(".aac") -> respond(silence(path.drop(1).removeSuffix(".aac").toInt()))
            else -> respond(status = 404)
        }
    }

    @AfterTest
    fun closeOrigins() {
        origins.forEach { it.close() }
    }

    @Test
    fun aSteeringServerMovesThePlayerWithP2p() {
        // As on an iPhone: on macOS, the connections of AVPlayer are of this process.
        val check = SecretCheck { _, _, _ -> false }
        val config = testConfig()
        val engine = ProxyP2PEngine(ProxyP2PEngineConfig(config), Core(config), check)
        engine.addEventListener(CoreEvent.OnSegmentLoaded) { last = it.segment.url }
        val item = play(engine.openStream("${urls[0]}/master.m3u8", adapter).localUrl)
        // Else the player has the whole stream before it asks the steering server again.
        item.preferredForwardBufferDuration = 1.0
        waitUntil("the first server") {
            last.startsWith(urls[0]) && origins[0].requests.any { it.path == "/steer" }
        }
        steering = manifest("\"B\",\"A\"")
        waitUntil("the second server") { last.startsWith(urls[1]) }
        // A host that only the steering server names.
        val host = "\"HOST\":\"127.0.0.1:${origins[2].port}\""
        steering = manifest("\"C\",\"A\"", clone(host))
        waitUntil("the new host") { last.startsWith(urls[2]) }
        assertTrue(origins[2].requests.none { "p2pml" in it.target })
        engine.close()
    }

    private companion object {
        const val COUNT = 60
    }
}
