package com.novage.p2pml.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

// The settings and the results across the bridge's JSON (native/src/polyfills/player.js).
class JsonTest {
    @Test
    fun aNumberOfJsIsReadInEachOfItsForms() {
        val json = jsonObjectOf("""{"a":4,"b":4.0,"c":1e21,"d":4.7,"e":"4","f":null}""")
        assertEquals(4L, json.long("a"))
        assertEquals(4L, json.long("b"), "a whole number with a point")
        assertEquals(1e21, json.numberOrNull("c"), "the exponent of a large one")
        assertEquals(4L, json.long("d"))
        assertEquals(null, json.numberOrNull("e"), "a text is not a number")
        assertEquals(null, json.numberOrNull("f"))
        assertEquals(null, json.numberOrNull("none"))
    }

    @Test
    fun aTimeThatIsNotANumberInJsIsNaN() {
        // JSON.stringify gives null for NaN.
        val manifest =
            jsonObjectOf(
                    """
                    |{"streams":[{"key":"k","type":"main","isLive":true,"start":null,"end":null,
                    |"segmentCount":3.0}],"liveDelay":null}
                    """
                        .trimMargin()
                )
                .toProcessedManifest()
        val stream = manifest.streams.single()
        assertTrue(stream.start.isNaN() && stream.end.isNaN(), "$stream")
        assertEquals(3, stream.segmentCount)
        assertEquals(null, stream.declaredWindow)
        assertEquals(null, manifest.liveDelay)
    }

    @Test
    fun aSettingThatIsNotFiniteIsRefused() {
        for (value in listOf(Double.NaN, Double.POSITIVE_INFINITY)) {
            val config = DynamicCoreConfig().apply { segmentMemoryStorageLimit = value }
            assertFailsWith<IllegalArgumentException> { config.toJson(FunctionTable()) }
            val stream =
                DynamicCoreConfig().apply {
                    mainStream = DynamicStreamConfig().apply { p2pDownloadTimeWindow = value }
                }
            assertFailsWith<IllegalArgumentException> { stream.toJson(FunctionTable()) }
        }
    }

    @Test
    fun aMemoryLimitOfZeroIsNotSet() {
        val config = CoreConfig().apply { segmentMemoryStorageLimit = 0.0 }
        assertEquals(emptySet(), config.toJson(FunctionTable()).keys)
        val change = DynamicCoreConfig().apply { segmentMemoryStorageLimit = 0.0 }
        assertEquals(emptySet(), change.toJson(FunctionTable()).keys)
    }

    @Test
    fun theSettingsComeBackFromTheirJson() {
        val filter = SegmentFilter { true }
        val config =
            CoreConfig().apply {
                segmentMemoryStorageLimit = 64.5
                swarmId = "a\"b\u2028"
                announceTrackers = listOf("wss://t")
                rtcConfig = RtcConfig(listOf(IceServer(listOf("stun:s"), "user", null)))
                secondaryStream =
                    StreamConfig().apply {
                        isP2PDisabled = true
                        httpErrorRetries = 5
                        segmentFilter = filter
                    }
            }
        val functions = FunctionTable()
        // As text, as it goes to JS.
        val json = jsonObjectOf(config.toJson(functions).toString()).inConfigShape()
        val read = CoreConfig().readFrom(json, functions)
        assertEquals(64.5, read.segmentMemoryStorageLimit)
        assertEquals(null, read.swarmId, "no stream setting at the top")
        for (stream in listOf(read.mainStream, read.secondaryStream)) {
            assertEquals("a\"b\u2028", stream?.swarmId)
            assertEquals(listOf("wss://t"), stream?.announceTrackers)
            val server = stream?.rtcConfig?.iceServers?.single()
            assertEquals(listOf("stun:s"), server?.urls)
            assertEquals("user" to null, server?.username to server?.credential)
        }
        assertEquals(null, read.mainStream?.isP2PDisabled)
        assertEquals(true, read.secondaryStream?.isP2PDisabled)
        assertEquals(5, read.secondaryStream?.httpErrorRetries)
        assertSame(filter, read.secondaryStream?.segmentFilter)
    }
}
