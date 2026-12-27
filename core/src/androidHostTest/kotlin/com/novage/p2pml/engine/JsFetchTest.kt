package com.novage.p2pml.engine

import com.novage.p2pml.testing.TIMEOUT
import com.novage.p2pml.testing.TestServer
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// fetch end to end: the engine, the JNI glue, HttpBridge and a real local server. The core
// downloads the playlists and a segment through it. The rules of fetch are tested in
// native/test/js/fetch_test.js.
class JsFetchTest {
    private val server = TestServer {
        when (request.path) {
            "/master.m3u8" -> respond(MASTER)
            "/media.m3u8" -> respond(MEDIA)
            "/many" -> respond(headers = List(MANY_HEADERS) { "X-Header-$it" to "$it" })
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

    @Test
    fun theCoreLoadsASegmentThroughFetch() {
        val master = server.url("/master.m3u8")
        engine.post {
            engine.evaluateScript(
                """
                import("p2p-media-loader-core").then(async (core) => {
                  const c = new core.Core({ manifestParsers: [core.hlsManifestParser] });
                  try {
                    for (const url of ["$master", "${server.url("/media.m3u8")}"]) {
                      const response = await fetch(url);
                      c.processManifest({ url: response.url, data: await response.text() });
                    }
                    c.updatePlayback({ bufferAhead: 0, rate: 1 });
                    const loaded = await c.loadSegment("${server.url("/seg0.ts")}");
                    console.log("loaded " + loaded.data.byteLength);
                  } finally {
                    c.destroy();
                  }
                }).catch((error) => console.error("failed: " + error));
                """
                    .trimIndent(),
                "fetch.js",
            )
        }
        val (level, message) = lines.next()
        assertEquals(JsLog.Level.INFO to "loaded $SEGMENT_BYTES", level to message)
        assertEquals("test-agent", server.requests.first().headers["User-Agent"])
    }

    // More headers than the 512 local references that Android 7 allows a JNI call: jni.c copies
    // each header string and frees its reference at once. The JVM does not enforce that limit, so
    // this checks that the copies are right; the limit itself is checked by reading jni.c.
    @Test
    fun aResponseWithManyHeadersArrives() {
        engine.post {
            engine.evaluateScript(
                "fetch('${server.url("/many")}').then((response) => " +
                    "console.log('headers ' + [...response.headers.keys()].length + ' ' + " +
                    "response.headers.get('x-header-${MANY_HEADERS - 1}')))",
                "many.js",
            )
        }
        val (_, message) = lines.next()
        // And Content-Length.
        assertEquals("headers ${MANY_HEADERS + 1} ${MANY_HEADERS - 1}", message)
    }

    private companion object {
        const val MANY_HEADERS = 600
        const val SEGMENT_BYTES = 300 * 1024
        const val NOT_FOUND = 404
        const val MASTER = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1280000\nmedia.m3u8\n"
        const val MEDIA =
            "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:4\n#EXT-X-MEDIA-SEQUENCE:0\n" +
                "#EXTINF:4.0,\nseg0.ts\n#EXTINF:4.0,\nseg1.ts\n#EXT-X-ENDLIST\n"
    }
}
