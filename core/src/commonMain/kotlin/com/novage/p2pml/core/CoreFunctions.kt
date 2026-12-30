package com.novage.p2pml.core

import kotlin.jvm.JvmOverloads
import kotlin.native.HiddenFromObjC
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * Gives each content its own name, for [StreamConfig.swarmIdFunction]. Use it when one engine plays
 * more than one content, such as a playlist:
 * ```kotlin
 * val config = CoreConfig().apply {
 *     swarmIdFunction = SwarmIdFunction { source ->
 *         // https://example.com/videos/1.m3u8 -> videos/1.m3u8
 *         source.manifestUrl.substringAfter("example.com/")
 *     }
 * }
 * ```
 *
 * **The function must be fast, and must not wait for the library.** It runs on the thread of the
 * core, which stops until the function returns. A call such as `getConfig` or `getStreams` throws
 * [IllegalStateException] there. If the function waits for such a call on another thread, P2P stops
 * for good.
 */
public fun interface SwarmIdFunction {
    /**
     * Gives the name of the content of [context]. It must be the same text for each viewer of the
     * content, also on iOS and on your web page, and another one for each other content.
     *
     * The library calls it once for each content that the player starts. If it throws or gives an
     * empty text, the content plays without P2P, and [CoreEvent.OnStreamRegistrationError] says
     * why.
     */
    public fun swarmId(context: SwarmIdContext): String
}

/**
 * Names the streams of a manifest, for [StreamConfig.streamIdBuilder]. The function must be fast
 * and must not wait for the library: see [SwarmIdFunction].
 */
public fun interface StreamIdBuilder {
    /**
     * Gives the name of the stream of [context], or null for the default
     * ([StreamIdBuilderContext.defaultStreamId]).
     *
     * The name must be the same for each viewer, and each stream of the content needs another one:
     * peers with the same name exchange their segments, and the library does not see a mistake. Do
     * not use a value that can change with each request, such as the bitrate or a signed URL.
     *
     * The library calls it once for each stream. If it throws or gives an empty text, the stream
     * plays without P2P, and [CoreEvent.OnStreamRegistrationError] says why.
     */
    public fun streamId(context: StreamIdBuilderContext): String?
}

/**
 * Keeps some segments off P2P, for [StreamConfig.segmentFilter], such as ads that a server puts
 * into the playlist for one viewer:
 * ```kotlin
 * val config = CoreConfig().apply {
 *     segmentFilter = SegmentFilter { segment -> "/ads/" !in segment.url }
 * }
 * ```
 *
 * The function must be fast and must not wait for the library: see [SwarmIdFunction]. The library
 * calls it for each segment, and in a live stream again at each update of the playlist.
 */
public fun interface SegmentFilter {
    /**
     * Gives true when the segment of [context] can use P2P. With false, or when the function
     * throws, the player loads the segment without P2P, and no peer gets it. All viewers must
     * decide in the same way.
     */
    public fun isShared(context: SegmentFilterContext): Boolean
}

/** What a [SwarmIdFunction] knows about the content. */
public data class SwarmIdContext(
    /** The URL of the manifest without its query: the default name of the content. */
    public val manifestUrl: String,
    /**
     * The URL of the manifest with its query, as the player requested it. The query can have values
     * that differ for each viewer, such as a token: do not use these.
     */
    public val requestedUrl: String,
)

/** What a [StreamIdBuilder] knows about the stream. */
public data class StreamIdBuilderContext(
    /** The name of the content. The library adds it to the name of the stream: do not repeat it. */
    public val swarmId: String,
    /**
     * The ID of the stream on this device. HLS: the URL of its playlist, which can differ for each
     * viewer. DASH: its ID in the MPD.
     */
    public val runtimeId: String,
    /** The type of the stream. */
    public val streamType: StreamType,
    /** What the manifest says about the stream. */
    public val properties: StreamProperties,
    /** The default name of the stream, such as `main0`. */
    public val defaultStreamId: String,
    /**
     * HLS: the place of the stream among the streams of its type in the master playlist, from 0.
     * Null for DASH, and for a playlist with no master.
     */
    public val index: Int?,
    /** The manifest that lists the stream. Null for an HLS playlist with no master. */
    public val manifest: ManifestInfo?,
)

/** The manifest that lists a stream, for a [StreamIdBuilder]. */
public data class ManifestInfo(
    /** The URL of the manifest. It can differ for each viewer. */
    public val url: String,
    /** The text of the HLS master playlist or of the MPD. */
    public val text: String,
    /** All streams of the manifest, in its order. */
    public val streams: List<ManifestStreamInfo>,
)

/** A stream of a [ManifestInfo]. */
public data class ManifestStreamInfo(
    /** The ID of the stream on this device: see [StreamIdBuilderContext.runtimeId]. */
    public val runtimeId: String,
    /** The type of the stream. */
    public val streamType: StreamType,
    /** The default name of the stream, such as `main0`. */
    public val defaultStreamId: String,
    /** HLS: the place among the streams of its type, from 0. DASH: null. */
    public val index: Int?,
    /** What the manifest says about the stream. */
    public val properties: StreamProperties,
)

/** What a [SegmentFilter] knows about the segment. */
public data class SegmentFilterContext(
    /** The type of the segment's stream. */
    public val streamType: StreamType,
    /** The ID of the stream. HLS: the URL of its playlist. DASH: its ID in the MPD. */
    public val runtimeId: String,
    /** The URL of the segment, as the player requests it. */
    public val url: String,
    /** The bytes of the segment in the file; null when the segment is the whole file. */
    public val byteRange: ByteRange?,
    /**
     * The start of the segment, in seconds, on the timeline of the manifest. In an HLS stream with
     * no `EXT-X-PROGRAM-DATE-TIME`, it differs for each viewer: do not decide by it there.
     */
    public val startTime: Double,
    /** The end of the segment, in seconds, on the timeline of [startTime]. */
    public val endTime: Double,
    /** HLS: the tags of ad breaks before the segment; null when there are none. DASH: null. */
    public val hls: HlsSegmentMarkers?,
    /** DASH: the period of the segment, where it is known. HLS: null. */
    public val dash: DashSegmentMarkers?,
)

/**
 * The tags before an HLS segment that can mark an ad break. The text of a tag is what comes after
 * its colon: empty when there is nothing, and null when the tag is not there.
 */
public data class HlsSegmentMarkers(
    /** Whether `EXT-X-DISCONTINUITY` is there. */
    public val discontinuity: Boolean,
    /** `EXT-X-CUE-OUT`: an ad break starts with this segment. */
    public val cueOut: String?,
    /** `EXT-X-CUE-OUT-CONT`: the segment is in an ad break. */
    public val cueOutCont: String?,
    /** `EXT-X-CUE-IN`: the ad break ended before this segment. */
    public val cueIn: String?,
)

/** The place of a DASH segment in the presentation. */
public data class DashSegmentMarkers(
    /** The start of the segment's period, in seconds. */
    public val periodStart: Double
)

/**
 * Changes the HTTP requests that the library makes, for [DynamicStreamConfig.httpRequestSetup],
 * such as for a token:
 * ```kotlin
 * val config = CoreConfig().apply {
 *     httpRequestSetup = HttpRequestSetup { request ->
 *         if (request.segmentUrl.startsWith("https://cdn.example.com/")) {
 *             val headers = mapOf("Authorization" to "Bearer ${tokens.current}")
 *             HttpRequest(request.segmentUrl, headers)
 *         } else {
 *             null
 *         }
 *     }
 * }
 * ```
 *
 * **Look at the host before you give a token,** as the example does. A playlist or a redirect can
 * lead to another host, and the token would go there.
 *
 * The library calls the function for segments. With the local server (`ProxyP2PEngine`), it also
 * calls it for playlists, keys and all other requests of the player to the server. Set it on
 * [CoreConfig] itself for this: a function in [CoreConfig.mainStream] or
 * [CoreConfig.secondaryStream] gets the segments only.
 *
 * Give the library one object, which reads the values that change. Each new object stays in memory
 * until the engine closes.
 */
public fun interface HttpRequestSetup {
    /**
     * Gives the request for the URL of [context], or null for the library's own request. When it
     * throws, the request fails as with an HTTP error. The message of your exception comes in the
     * events, such as [CoreEvent.OnSegmentError], and in the log of the device: do not put a secret
     * in it.
     *
     * The library calls it before each request, on background threads. It can wait, such as for a
     * new token, but it must return: set a timeout. It can run on more than one thread at the same
     * time.
     */
    public fun setUp(context: HttpRequestSetupContext): HttpRequest?
}

/** What an [HttpRequestSetup] knows about the request. */
public data class HttpRequestSetupContext(
    /**
     * The URL of the segment. With the local server, it can also be the URL of a playlist, a key or
     * another file: see [HttpRequestSetup].
     */
    public val segmentUrl: String,
    /** The bytes of the segment in the file; null when the segment is the whole file. */
    public val segmentByteRange: ByteRange?,
    /**
     * The bytes that this request asks for; null for the whole file. It can be a part of the
     * segment, when the library has the first bytes already.
     */
    public val requestByteRange: RequestByteRange?,
)

/** A part of a file that a request asks for. */
public data class RequestByteRange(
    /** The first byte, from 0. */
    public val start: Long,
    /** The last byte, which is a part of the range. Null means to the end of the file. */
    public val end: Long?,
)

/** A request that an [HttpRequestSetup] gives. */
public data class HttpRequest
@JvmOverloads
constructor(
    /** The URL to load the segment from, such as a signed one. */
    public val url: String,
    /**
     * The headers of the request. The library adds the `Range` header itself, unless there is one
     * here.
     *
     * On a redirect to another host, the library does not send `Authorization` and `Cookie`, but it
     * sends the other headers. With the local server, the function can be called again for the new
     * host.
     */
    public val headers: Map<String, String> = emptyMap(),
)

/**
 * Checks the segments that come from peers, for [DynamicStreamConfig.validateP2PSegment], such as
 * with a hash that the app gets from its own server.
 */
public fun interface P2PSegmentValidator {
    /**
     * Gives true when the bytes of [context] are correct. With false, or when the function throws,
     * the library drops the segment, closes the connection to the peer that sent it, and loads the
     * segment again.
     *
     * The library calls it on background threads, and the player waits for the segment meanwhile.
     * It can run on more than one thread at the same time, and it must return.
     */
    public fun isValid(context: P2PSegmentContext): Boolean
}

/** A segment from a peer, for a [P2PSegmentValidator]. */
public class P2PSegmentContext(
    /** The URL of the segment. */
    public val url: String,
    /** The bytes of the segment in the file; null when the segment is the whole file. */
    public val byteRange: ByteRange?,
    /** The bytes of the whole segment. */
    // Swift has a `Data`.
    @property:HiddenFromObjC public val data: ByteArray,
)

/**
 * The functions of a core's settings, by number, for the bridge (specs/engine.md): the settings'
 * JSON has `{"function": n}` in place of each. One function object is one number for each kind, so
 * that JS gets one function for it, as the JS core expects of a `swarmId` function shared by both
 * stream types. It takes functions while the core runs ([Core.applyDynamicConfig]): its lock guards
 * them. The async ones run on background threads, one for each call at once: a function must
 * return, such as with a timeout on its own I/O, because one that never returns holds its thread. A
 * throw there, out of the app's function, goes to [failed].
 */
internal class FunctionTable(private val failed: (Throwable) -> Unit = {}) {
    // A function object of a kind, and its call from JSON to JSON.
    private class Function(
        val kind: Kind,
        val function: Any,
        val call: (JsonObject, ByteArray?) -> JsonElement,
    )

    // One object can be a function of several kinds.
    private enum class Kind {
        SWARM_ID,
        STREAM_ID,
        FILTER,
        SETUP,
        VALIDATOR,
    }

    private val lock = SynchronizedObject()
    // By number. Under the lock.
    private val functions = ArrayList<Function>()
    private val scope =
        CoroutineScope(SupervisorJob() + ioDispatcher.limitedParallelism(ASYNC_FUNCTIONS))

    fun marker(function: SwarmIdFunction) =
        marker(Kind.SWARM_ID, function) { json, _ ->
            // A Java function can give null, which JS would read as no swarmId at all.
            val swarmId: String? = function.swarmId(json.toSwarmIdContext())
            JsonPrimitive(requireNotNull(swarmId) { "swarmIdFunction gave null" })
        }

    fun marker(function: StreamIdBuilder) =
        marker(Kind.STREAM_ID, function) { json, _ ->
            JsonPrimitive(function.streamId(json.toStreamIdBuilderContext()))
        }

    fun marker(function: SegmentFilter) =
        marker(Kind.FILTER, function) { json, _ ->
            JsonPrimitive(function.isShared(json.toSegmentFilterContext()))
        }

    fun marker(function: HttpRequestSetup) =
        marker(Kind.SETUP, function) { json, _ ->
            function.setUp(json.toHttpRequestSetupContext())?.let { request ->
                JsonObject(
                    mapOf(
                        "url" to JsonPrimitive(request.url),
                        "headers" to
                            JsonObject(request.headers.mapValues { JsonPrimitive(it.value) }),
                    )
                )
            } ?: JsonNull
        }

    fun marker(function: P2PSegmentValidator) =
        marker(Kind.VALIDATOR, function) { json, data ->
            JsonPrimitive(
                function.isValid(
                    P2PSegmentContext(json.text("url"), json.byteRangeOf(), data ?: ByteArray(0))
                )
            )
        }

    private fun marker(
        kind: Kind,
        function: Any,
        call: (JsonObject, ByteArray?) -> JsonElement,
    ): JsonObject {
        val number =
            synchronized(lock) {
                // By identity: two functions that are equal can still do different things.
                val known = functions.indexOfFirst { it.kind == kind && it.function === function }
                if (known >= 0) known
                else {
                    // After close, the number is of no function.
                    if (scope.isActive) functions += Function(kind, function, call)
                    functions.lastIndex
                }
            }
        return JsonObject(mapOf("function" to JsonPrimitive(number)))
    }

    /** The function object of [marker], `{"function": n}`; null for any other value. */
    fun functionOf(marker: JsonElement?): Any? =
        (marker as? JsonObject)?.numberOrNull("function")?.let { number ->
            synchronized(lock) { functions.getOrNull(number.toInt())?.function }
        }

    /**
     * Calls function [number] with its argument as [json]: `{"value": v}`, or `{"error": message}`
     * when it throws, with the throw's message (or its class, when it has none or a blank one);
     * `{"error": "no such function"}` for a number it does not have.
     */
    fun call(number: Int, json: String): String = answerOf(number, json, null)

    /**
     * Calls async function [number] with its argument as [json] and [data] on one of its threads,
     * and gives its answer, as [call]'s, to [answer] there. Nothing after [close].
     */
    fun callAsync(number: Int, json: String, data: ByteArray?, answer: (String) -> Unit) {
        scope.launch {
            // A throw here, such as an OutOfMemoryError, must not end the app. JS then has no
            // answer: a setup's request waits for the core's timeout, and a validation, which has
            // none, until the player aborts it.
            try {
                answer(answerOf(number, json, data))
            } catch (@Suppress("TooGenericExceptionCaught") e: Throwable) {
                runCatching { failed(e) }
            }
        }
    }

    /**
     * Drops the functions, as [EventHub.close] the listeners. It does not stop a function that
     * runs, whose answer the closed core drops anyway.
     */
    fun close() {
        scope.cancel()
        synchronized(lock) { functions.clear() }
    }

    private fun answerOf(number: Int, json: String, data: ByteArray?): String {
        val function = synchronized(lock) { functions.getOrNull(number) } ?: return NO_FUNCTION
        return try {
            answer("value", function.call(jsonObjectOf(json), data))
        } catch (@Suppress("TooGenericExceptionCaught") e: Throwable) {
            // Any throw goes to JS, as a throw of a JS function would: an Error too (such as
            // TODO()), which would end the app. The text of an app's exception can throw too: then
            // its class.
            val text = runCatching { e.message?.takeUnless { it.isBlank() } }.getOrNull()
            answer("error", JsonPrimitive(text ?: e.className()))
        }
    }

    private companion object {
        // Far more than the core asks for at once. Not the app's: see ioDispatcher.
        const val ASYNC_FUNCTIONS = 64

        val NO_FUNCTION = answer("error", JsonPrimitive("no such function"))

        fun answer(name: String, value: JsonElement) = JsonObject(mapOf(name to value)).toString()
    }
}

/** The class of an exception, for a report where its own text is missing or throws. */
internal fun Throwable.className(): String = this::class.qualifiedName ?: this::class.toString()

private fun JsonObject.toHttpRequestSetupContext() =
    HttpRequestSetupContext(
        segmentUrl = text("segmentUrl"),
        segmentByteRange = byteRangeOf("segmentByteRange"),
        requestByteRange =
            objectOrNull("requestByteRange")?.let {
                RequestByteRange(it.long("start"), it.numberOrNull("end")?.toLong())
            },
    )

private fun JsonObject.toSwarmIdContext() =
    SwarmIdContext(text("manifestUrl"), text("requestedUrl"))

private fun JsonObject.toStreamIdBuilderContext() =
    StreamIdBuilderContext(
        swarmId = text("swarmId"),
        runtimeId = text("runtimeId"),
        streamType = streamType("streamType"),
        properties = propertiesOf(),
        defaultStreamId = text("defaultStreamId"),
        index = numberOrNull("index")?.toInt(),
        manifest =
            objectOrNull("manifest")?.let { manifest ->
                ManifestInfo(
                    manifest.text("url"),
                    manifest.text("text"),
                    manifest.arrayOrNull("streams").orEmpty().map {
                        it.jsonObject.toManifestStreamInfo()
                    },
                )
            },
    )

private fun JsonObject.toManifestStreamInfo() =
    ManifestStreamInfo(
        runtimeId = text("runtimeId"),
        streamType = streamType("streamType"),
        defaultStreamId = text("defaultStreamId"),
        index = numberOrNull("index")?.toInt(),
        properties = propertiesOf(),
    )

private fun JsonObject.toSegmentFilterContext() =
    SegmentFilterContext(
        streamType = streamType("streamType"),
        runtimeId = text("runtimeId"),
        url = text("url"),
        byteRange = byteRangeOf(),
        startTime = number("startTime"),
        endTime = number("endTime"),
        hls =
            objectOrNull("hls")?.let {
                HlsSegmentMarkers(
                    it.booleanOrNull("discontinuity") ?: false,
                    it.textOrNull("cueOut"),
                    it.textOrNull("cueOutCont"),
                    it.textOrNull("cueIn"),
                )
            },
        dash = objectOrNull("dash")?.let { DashSegmentMarkers(it.number("periodStart")) },
    )
