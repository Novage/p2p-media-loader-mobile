package com.novage.p2pml.engine

import com.novage.p2pml.testing.TIMEOUT
import com.novage.p2pml.testing.TestQueue
import com.novage.p2pml.testing.TestServer
import com.novage.p2pml.testing.echo
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// WebSocket end to end: the engine, the JNI glue, WsBridge and a real local server, which is an
// echo server and a tracker. The rules of WebSocket are tested in native/test/js/websocket_test.js.
class JsWebSocketTest {
    // What the tracker gets.
    private val announces = TestQueue<String>()
    private val server = TestServer {
        when (request.path) {
            "/echo" -> webSocket { echo() }
            "/tracker" ->
                webSocket {
                    for (frame in incoming) if (frame is Frame.Text) announces.put(frame.readText())
                }
            "/master.m3u8" -> respond(MASTER)
            "/media.m3u8" -> respond(MEDIA)
            "/seg0.ts" -> respond(ByteArray(SEGMENT_BYTES))
            else -> respond(status = NOT_FOUND)
        }
    }
    private val lines = LogLines()
    private val engine = JsEngine("test-agent", lines)

    @AfterTest
    fun stop() {
        engine.close()
        assertTrue(engine.awaitClosed(TIMEOUT))
        server.close()
    }

    private fun wsUrl(path: String) = server.url(path, "ws")

    private fun nextLine() = lines.next().second

    @Test
    fun textAndBinaryGoBothWays() {
        engine.post {
            engine.evaluateScript(
                """
                const socket = new WebSocket("${wsUrl("/echo")}");
                socket.binaryType = "arraybuffer";
                socket.onopen = () => {
                  socket.send("h\u00e9 \u{1F600}");
                  socket.send(new Uint8Array([1, 2, 3]));
                };
                socket.onmessage = ({ data }) => {
                  if (typeof data === "string") console.log("text " + data);
                  else {
                    console.log("binary " + new Uint8Array(data).join());
                    socket.close(4000);
                  }
                };
                socket.onclose = (event) =>
                  console.log(`close ${'$'}{event.code} ${'$'}{event.reason} ${'$'}{event.wasClean}`);
                """
                    .trimIndent(),
                "echo.js",
            )
        }
        assertEquals("text h\u00e9 \uD83D\uDE00", nextLine())
        assertEquals("binary 1,2,3", nextLine())
        // An empty reason crosses JNI too.
        assertEquals("close 4000  true", nextLine())
        assertEquals("test-agent", server.requests.first().headers["User-Agent"])
    }

    // The core opens its tracker socket at the first segment request and announces the stream:
    // the engine's RTCPeerConnection turns its P2P on.
    @Test
    fun theCoreAnnouncesToItsTracker() {
        engine.post {
            engine.evaluateScript(
                """
                import("p2p-media-loader-core").then(async (core) => {
                  const c = new core.Core({
                    manifestParsers: [core.hlsManifestParser],
                    announceTrackers: ["${wsUrl("/tracker")}"],
                  });
                  // Before the first await, so that the test can destroy it after the announce.
                  globalThis.core = c;
                  for (const url of ["${server.url("/master.m3u8")}", "${server.url("/media.m3u8")}"]) {
                    const response = await fetch(url);
                    c.processManifest({ url: response.url, data: await response.text() });
                  }
                  c.updatePlayback({ bufferAhead: 0, rate: 1 });
                  await c.loadSegment("${server.url("/seg0.ts")}");
                }).catch((error) => console.error("failed: " + error));
                """
                    .trimIndent(),
                "core.js",
            )
        }
        // JSON.stringify's text, with no spaces.
        val announce = announces.next()
        assertTrue(announce.startsWith("{\"action\":\"announce\","), announce)
        assertTrue(announce.contains("\"event\":\"started\""), announce)
        assertTrue(Regex("\"info_hash\":\"[^\"]+\"").containsMatchIn(announce), announce)
        engine.post { engine.evaluateScript("globalThis.core.destroy()", "destroy.js") }
    }

    private companion object {
        const val SEGMENT_BYTES = 1024
        const val NOT_FOUND = 404
        const val MASTER = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1280000\nmedia.m3u8\n"
        const val MEDIA =
            "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:4\n#EXT-X-MEDIA-SEQUENCE:0\n" +
                "#EXTINF:4.0,\nseg0.ts\n#EXTINF:4.0,\nseg1.ts\n#EXT-X-ENDLIST\n"
    }
}
