package com.novage.p2pml.engine

import com.novage.p2pml.testing.TIMEOUT
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

// WebRTC end to end: the engine, its binding of libdatachannel in the native library, and two peer
// connections in one engine that move 4 MiB over the loopback. The rules of the polyfill are
// tested in native/test/js/webrtc_test.js.
class JsWebRtcTest {
    private val lines = LogLines()
    private val engine = JsEngine("test-agent", lines)

    @AfterTest
    fun stop() {
        engine.close()
        assertTrue(engine.awaitClosed(TIMEOUT))
    }

    @Test
    fun twoPeersMoveFourMebibytes() {
        engine.post { engine.evaluateScript(WebRtcScripts.TRANSFER, "webrtc.js") }
        val (_, line) = lines.next(30.seconds)
        assertTrue(line.startsWith("webrtc: ${WebRtcScripts.BYTES} bytes at "), line)
    }
}
