package com.novage.p2pml.core

import kotlin.jvm.JvmOverloads
import kotlin.reflect.KMutableProperty1
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The settings of a stream that can change during the playback, with [Core.applyDynamicConfig] or
 * the `applyDynamicConfig` of the player's engine.
 *
 * Null means "not set": the core uses its default, or in a change, it keeps the value that it has.
 * Numbers must be finite.
 */
public open class DynamicStreamConfig {
    /**
     * Stops the upload to peers. The device still downloads from peers. Default: false.
     *
     * For example, set it to true while the device uses a mobile network.
     */
    public var isP2PUploadDisabled: Boolean? = null

    /**
     * Stops P2P, the download and the upload. The segments then load over HTTP only. Default:
     * false.
     */
    public var isP2PDisabled: Boolean? = null

    /**
     * The buffer, in seconds, below which a segment that the player requests is urgent. The core
     * loads an urgent segment over HTTP at once. With more buffer, it tries the peers first. With
     * no peer, it always uses HTTP at once.
     *
     * Default: 15 seconds for VOD. For a live stream, half of what the player buffers, at least one
     * segment and at most 15 seconds. In a live stream, a value of the app also counts only up to
     * half of the player's buffer. A higher playback rate raises the threshold: at rate 2, it is
     * twice as high.
     *
     * After a change during the playback, the default of a live stream cannot come back.
     */
    public var urgentBufferThreshold: Double? = null

    /**
     * How far ahead of the last segment that the player requested the core loads segments over HTTP
     * for the swarm, in seconds. Default: 30.
     *
     * For each segment, the peers choose one device that loads it over HTTP, and the others get it
     * from that device. So this has an effect only while the device has a peer. A larger window
     * does not give more P2P. It costs more traffic of the origin when viewers leave before the
     * end.
     */
    public var httpDownloadTimeWindow: Double? = null

    /**
     * How long the first segments of a stream wait for a peer before they load over HTTP, in
     * milliseconds. Default: 0, no wait.
     *
     * A wait gives more P2P at the start, but the video can start later.
     */
    public var httpDownloadInitialTimeoutMs: Long? = null

    /**
     * How far ahead of the last segment that the player requested the core loads segments from
     * peers, in seconds. Default: 6000.
     *
     * With VOD, the device can load minutes that the viewer never plays, up to
     * [CoreConfig.segmentMemoryStorageLimit]. Set a smaller window to use less data and memory.
     * Keep it larger than [httpDownloadTimeWindow].
     */
    public var p2pDownloadTimeWindow: Double? = null

    /**
     * How many segments load over HTTP at the same time. Default: 2. An urgent segment (see
     * [urgentBufferThreshold]) does not wait for a free place.
     */
    public var simultaneousHttpDownloads: Int? = null

    /** How many segments load from peers at the same time, at most. Default: 3. */
    public var simultaneousP2PDownloads: Int? = null

    /**
     * The largest message that the core sends to a peer, in bytes. Default: 65535. A change applies
     * to the peers that connect after it.
     */
    public var webRtcMaxMessageSize: Int? = null

    /**
     * How long a download from a peer can stand still, in milliseconds. Then it fails, and the
     * segment loads from another peer or over HTTP. Default: 2000. A change applies to the peers
     * that connect after it.
     */
    public var p2pNotReceivingBytesTimeoutMs: Long? = null

    /**
     * How long the core stays in the swarm of a stream that the player no longer uses, such as the
     * previous video quality, in milliseconds. Default: 30000.
     */
    public var p2pInactiveLoaderDestroyTimeoutMs: Long? = null

    /**
     * How long an HTTP download can stand still after the headers of the response, in milliseconds.
     * Then it fails. Default: 3000. A value above 30000 counts as 30000.
     */
    public var httpNotReceivingBytesTimeoutMs: Long? = null

    /**
     * How long an HTTP request waits for the headers of the response, in milliseconds. Then it
     * fails. Default: 10000. A value above 30000 counts as 30000.
     */
    public var httpFirstByteTimeoutMs: Long? = null

    /**
     * How many times the core tries to load a segment over HTTP when it loads the segment ahead of
     * the player, the first try included. Default: 3.
     *
     * A segment that the player requests gets one HTTP try, and the player tries again by its own
     * rules. 0 stops HTTP in the core: then a segment comes only from peers. With no peer, the
     * player waits for it.
     */
    public var httpErrorRetries: Int? = null

    /**
     * How many downloads in a row can time out with one peer (see [p2pNotReceivingBytesTimeoutMs]).
     * Then the core closes that peer. Default: 3. A change applies to the peers that connect after
     * it.
     */
    public var p2pErrorRetries: Int? = null

    /**
     * The STUN and TURN servers, which help peers to connect through routers. Default: the public
     * STUN servers `stun:stun.l.google.com:19302` and `stun:global.stun.twilio.com:3478`.
     *
     * The library uses one of the STUN servers of the list for each connection. Servers over TCP or
     * TLS (`stuns:`, `turns:`, `transport=tcp`) do not work, and it leaves them out.
     */
    public var rtcConfig: RtcConfig? = null

    /**
     * How many peers a stream has, at most. At this number, the core asks for no new peers.
     * Default: 50.
     *
     * Peers that connect themselves can raise the number for a short time: see
     * [p2pChurnMaxPeersMultiplier].
     */
    public var p2pMaxPeers: Int? = null

    /**
     * How far the peers that connect to this device can raise the number of peers above
     * [p2pMaxPeers], as a factor. Default: 1.5.
     *
     * At each [p2pChurnCleanupIntervalMs], the core closes the slowest peers above [p2pMaxPeers]
     * that transfer nothing at that time. So new viewers find a place, and the swarm mixes.
     */
    public var p2pChurnMaxPeersMultiplier: Double? = null

    /**
     * How often the core closes the slowest peers above [p2pMaxPeers], in milliseconds. A value
     * below 1000 counts as 1000. The default is 30000.
     */
    public var p2pChurnCleanupIntervalMs: Long? = null

    /**
     * How long a new peer is safe from [p2pChurnCleanupIntervalMs], in milliseconds.
     * Default: 15000.
     */
    public var p2pChurnGracePeriodMs: Long? = null

    /**
     * How many offers of a connection the core sends to a tracker with each announce. More offers
     * can find peers faster. Default: 5.
     */
    public var webRtcOffersCount: Int? = null

    /** How long an offer waits for the answer of a peer, in milliseconds. Default: 50000. */
    public var webRtcOfferTimeoutMs: Long? = null

    /**
     * How long the core collects the network addresses of this device before it sends an offer, in
     * milliseconds. Default: 5000.
     */
    public var webRtcIceGatheringTimeoutMs: Long? = null

    /**
     * How long a connection to a peer can take to open after the answer, in milliseconds.
     * Default: 15000.
     */
    public var webRtcConnectionTimeoutMs: Long? = null

    /**
     * Changes the HTTP requests of the core, such as for a token or a signed URL. Default: none,
     * the core requests the URL of the segment with no headers of its own.
     *
     * A later change can replace the function, but cannot remove it.
     */
    public var httpRequestSetup: HttpRequestSetup? = null

    /**
     * Checks each segment that came from a peer, such as with a hash. Default: none.
     *
     * A later change can replace the function, but cannot remove it. It applies to the peers that
     * connect after it.
     */
    public var validateP2PSegment: P2PSegmentValidator? = null
}

/**
 * The settings of a stream: the ones of [DynamicStreamConfig], and the ones that cannot change
 * during the playback.
 */
public open class StreamConfig : DynamicStreamConfig() {
    /**
     * The WebTorrent trackers, through which peers find each other: URLs that start with `wss://`
     * or `ws://`. The core uses all of them.
     *
     * Default: the public trackers `wss://tracker.novage.com.ua`, `wss://tracker.webtorrent.dev`
     * and `wss://tracker.openwebtorrent.com`. Use a tracker of your own in production.
     */
    public var announceTrackers: List<String>? = null

    /**
     * The name of the content. Viewers with the same name share segments with each other. Default:
     * the URL of the manifest that the player requested, without its query.
     *
     * Set it when viewers of one content have different URLs, such as another host or a token in
     * the path. Use an ID that is the same for each viewer and belongs to this content only, such
     * as the ID in your database. Two contents with one name mix their segments.
     *
     * **When only the query says which content it is,** such as `live.m3u8?id=5`, the default is
     * the same for all of them. Set a name, or read this value of the query from
     * [SwarmIdContext.requestedUrl] in [swarmIdFunction].
     *
     * One text names every stream that the engine plays. For more than one content, use
     * [swarmIdFunction] in its place.
     */
    public var swarmId: String? = null

    /**
     * Gives each content its own name, where one engine plays more than one. Set this or [swarmId],
     * not both: the constructor of the engine then throws [IllegalArgumentException].
     */
    public var swarmIdFunction: SwarmIdFunction? = null

    /**
     * Names the streams of a manifest, such as its video qualities. Default: none, the core names
     * them by their place in the manifest.
     *
     * Set it only when the manifest lists its streams in another order for each viewer.
     */
    public var streamIdBuilder: StreamIdBuilder? = null

    /** Keeps some segments off P2P, such as ads for one viewer. Default: none, P2P for all. */
    public var segmentFilter: SegmentFilter? = null
}

/**
 * The settings of the library. A field that is null has the core's default, so an app sets only
 * what it wants to change:
 * ```kotlin
 * val config = CoreConfig().apply {
 *     announceTrackers = listOf("wss://tracker.example.com")
 *     swarmId = "movie-42"
 *     // For the audio only, where it has streams of its own.
 *     secondaryStream = StreamConfig().apply { p2pMaxPeers = 20 }
 * }
 * ```
 *
 * The stream settings here are for both types of streams. [mainStream] and [secondaryStream] have
 * the ones for one type, which win over the ones here.
 */
public class CoreConfig : StreamConfig() {
    /**
     * The memory for the segments that the core keeps for the player and for peers, in MiB.
     * Default, also for 0: a tenth of the device's memory, 1024 at most.
     *
     * With VOD and a peer, the core uses almost all of it. [Core.getConfig] gives the value in use.
     */
    public var segmentMemoryStorageLimit: Double? = null

    /**
     * The start of the ID that this device has for trackers and peers, such as `-AB0100-`. Default:
     * `-PM` and the version of the core.
     */
    public var trackerClientVersionPrefix: String? = null

    /** The settings for the main stream only: the video, or the video with its audio. */
    public var mainStream: StreamConfig? = null

    /** The settings for the secondary streams only, such as audio with a playlist of its own. */
    public var secondaryStream: StreamConfig? = null
}

/**
 * A change of the settings during the playback. Only the fields that are not null change:
 * ```kotlin
 * core.applyDynamicConfig(DynamicCoreConfig().apply { isP2PUploadDisabled = true })
 * ```
 *
 * To go back to a default, set the value of the default.
 */
public class DynamicCoreConfig : DynamicStreamConfig() {
    /**
     * The memory for segments, in MiB. Null or 0 changes nothing. A new value applies from the next
     * content, not to the one that plays.
     */
    public var segmentMemoryStorageLimit: Double? = null

    /** Has no effect: the core reads it only when it starts, from [CoreConfig]. */
    public var trackerClientVersionPrefix: String? = null

    /**
     * The changes for the main stream only. Of a [StreamConfig] given here, only the settings of
     * [DynamicStreamConfig] apply.
     */
    public var mainStream: DynamicStreamConfig? = null

    /**
     * The changes for the secondary streams only. Of a [StreamConfig] given here, only the settings
     * of [DynamicStreamConfig] apply.
     */
    public var secondaryStream: DynamicStreamConfig? = null
}

/** The servers that help peers to connect, for [DynamicStreamConfig.rtcConfig]. */
public class RtcConfig(
    /** The servers. An empty list uses none: then mostly peers of the same network connect. */
    public val iceServers: List<IceServer>
)

/** A STUN or a TURN server. */
public class IceServer
@JvmOverloads
constructor(
    /** The addresses of the server, such as `stun:stun.example.com:3478`. */
    public val urls: List<String>,
    /** The user name, for a TURN server. */
    public val username: String? = null,
    /** The password, for a TURN server. */
    public val credential: String? = null,
)

// The fields by type, for the JSON of the core's settings.
private val BOOLEANS: List<KMutableProperty1<DynamicStreamConfig, Boolean?>> =
    listOf(DynamicStreamConfig::isP2PUploadDisabled, DynamicStreamConfig::isP2PDisabled)
private val INTS: List<KMutableProperty1<DynamicStreamConfig, Int?>> =
    listOf(
        DynamicStreamConfig::simultaneousHttpDownloads,
        DynamicStreamConfig::simultaneousP2PDownloads,
        DynamicStreamConfig::webRtcMaxMessageSize,
        DynamicStreamConfig::httpErrorRetries,
        DynamicStreamConfig::p2pErrorRetries,
        DynamicStreamConfig::p2pMaxPeers,
        DynamicStreamConfig::webRtcOffersCount,
    )
private val LONGS: List<KMutableProperty1<DynamicStreamConfig, Long?>> =
    listOf(
        DynamicStreamConfig::httpDownloadInitialTimeoutMs,
        DynamicStreamConfig::p2pNotReceivingBytesTimeoutMs,
        DynamicStreamConfig::p2pInactiveLoaderDestroyTimeoutMs,
        DynamicStreamConfig::httpNotReceivingBytesTimeoutMs,
        DynamicStreamConfig::httpFirstByteTimeoutMs,
        DynamicStreamConfig::p2pChurnCleanupIntervalMs,
        DynamicStreamConfig::p2pChurnGracePeriodMs,
        DynamicStreamConfig::webRtcOfferTimeoutMs,
        DynamicStreamConfig::webRtcIceGatheringTimeoutMs,
        DynamicStreamConfig::webRtcConnectionTimeoutMs,
    )
private val DOUBLES: List<KMutableProperty1<DynamicStreamConfig, Double?>> =
    listOf(
        DynamicStreamConfig::urgentBufferThreshold,
        DynamicStreamConfig::httpDownloadTimeWindow,
        DynamicStreamConfig::p2pDownloadTimeWindow,
        DynamicStreamConfig::p2pChurnMaxPeersMultiplier,
    )

/**
 * The set fields as a JSON object, with the JS names, and the functions as their markers of
 * [functions]. With [static] false, only the dynamic settings: a [StreamConfig] given as a
 * [DynamicCoreConfig]'s stream goes without its others, which JS does not all ignore in a change.
 *
 * @throws IllegalArgumentException when a config has both [StreamConfig.swarmId] and
 *   [StreamConfig.swarmIdFunction], or a number that is not finite, which JSON cannot give.
 */
internal fun DynamicStreamConfig.toJson(
    functions: FunctionTable,
    static: Boolean = true,
): JsonObject {
    val json = LinkedHashMap<String, JsonElement>()
    for (field in BOOLEANS + INTS + LONGS + DOUBLES) {
        json.putOpt(field.name, field.get(this))
    }
    json.putOpt("rtcConfig", rtcConfig?.toJson())
    json.putOpt("httpRequestSetup", httpRequestSetup?.let { functions.marker(it) })
    json.putOpt("validateP2PSegment", validateP2PSegment?.let { functions.marker(it) })
    if (static && this is StreamConfig) {
        require(swarmId == null || swarmIdFunction == null) {
            "A config has both swarmId and swarmIdFunction"
        }
        json.putOpt("announceTrackers", announceTrackers?.toJson())
        json.putOpt("swarmId", swarmId ?: swarmIdFunction?.let { functions.marker(it) })
        json.putOpt("streamIdBuilder", streamIdBuilder?.let { functions.marker(it) })
        json.putOpt("segmentFilter", segmentFilter?.let { functions.marker(it) })
    }
    // The common settings, and the settings of each stream type.
    when (this) {
        is CoreConfig -> {
            json.putOpt("segmentMemoryStorageLimit", segmentMemoryStorageLimit.orNotSet())
            json.putOpt("trackerClientVersionPrefix", trackerClientVersionPrefix)
            json.putOpt("mainStream", mainStream?.toJson(functions))
            json.putOpt("secondaryStream", secondaryStream?.toJson(functions))
        }
        is DynamicCoreConfig -> {
            json.putOpt("segmentMemoryStorageLimit", segmentMemoryStorageLimit.orNotSet())
            json.putOpt("trackerClientVersionPrefix", trackerClientVersionPrefix)
            json.putOpt("mainStream", mainStream?.toJson(functions, static = false))
            json.putOpt("secondaryStream", secondaryStream?.toJson(functions, static = false))
        }
    }
    return JsonObject(json)
}

// The JS core takes a limit of 0 as no limit of the app, and then its own, which is a large one.
private fun Double?.orNotSet() = takeIf { it != 0.0 }

/** The settings with [limit] as the memory for segments, when they have no other. */
internal fun JsonObject.withDefaultMemoryLimit(limit: Double?): JsonObject =
    if (limit == null) this
    else JsonObject(mapOf("segmentMemoryStorageLimit" to JsonPrimitive(limit)) + this)

/** Puts [value]: a JSON element, a text, a number or a Boolean. Nothing for null. */
private fun MutableMap<String, JsonElement>.putOpt(name: String, value: Any?) {
    this[name] =
        when (value) {
            null -> return
            is JsonElement -> value
            is String -> JsonPrimitive(value)
            is Boolean -> JsonPrimitive(value)
            is Number -> {
                // JsonPrimitive takes NaN, and its text is then not JSON.
                require(value.toDouble().isFinite()) { "$name is not finite: $value" }
                JsonPrimitive(value)
            }
            else -> error("Not a value of JSON: $name")
        }
}

private fun List<String>.toJson() = JsonArray(map(::JsonPrimitive))

private fun RtcConfig.toJson() = buildJsonObject {
    put(
        "iceServers",
        JsonArray(
            iceServers.map { server ->
                buildJsonObject {
                    put("urls", server.urls.toJson())
                    server.username?.let { put("username", JsonPrimitive(it)) }
                    server.credential?.let { put("credential", JsonPrimitive(it)) }
                }
            }
        ),
    )
}

/**
 * Sets the fields that [json] has; a field it does not have stays null. A function is its marker of
 * [functions].
 */
internal fun <T : StreamConfig> T.readFrom(json: JsonObject, functions: FunctionTable): T {
    for (field in BOOLEANS) field.set(this, json.booleanOrNull(field.name))
    for (field in INTS) field.set(this, json.numberOrNull(field.name)?.toInt())
    for (field in LONGS) field.set(this, json.numberOrNull(field.name)?.toLong())
    for (field in DOUBLES) field.set(this, json.numberOrNull(field.name))
    announceTrackers = json.arrayOrNull("announceTrackers")?.strings()
    rtcConfig = json.objectOrNull("rtcConfig")?.toRtcConfig()
    swarmId = json.stringOrNull("swarmId")
    swarmIdFunction = functions.functionOf(json["swarmId"]) as? SwarmIdFunction
    streamIdBuilder = functions.functionOf(json["streamIdBuilder"]) as? StreamIdBuilder
    segmentFilter = functions.functionOf(json["segmentFilter"]) as? SegmentFilter
    httpRequestSetup = functions.functionOf(json["httpRequestSetup"]) as? HttpRequestSetup
    validateP2PSegment = functions.functionOf(json["validateP2PSegment"]) as? P2PSegmentValidator
    if (this is CoreConfig) {
        segmentMemoryStorageLimit = json.numberOrNull("segmentMemoryStorageLimit")
        trackerClientVersionPrefix = json.stringOrNull("trackerClientVersionPrefix")
        mainStream = json.objectOrNull("mainStream")?.let { StreamConfig().readFrom(it, functions) }
        secondaryStream =
            json.objectOrNull("secondaryStream")?.let { StreamConfig().readFrom(it, functions) }
    }
    return this
}

// The settings of the core, in the shape of the JS core's `getConfig()`: the common settings, and
// for each stream type its stream settings, its own over the ones for both.
internal fun JsonObject.inConfigShape(): JsonObject {
    val common = setOf("segmentMemoryStorageLimit", "trackerClientVersionPrefix")
    val types = setOf("mainStream", "secondaryStream")
    val forBoth = filterKeys { it !in common && it !in types }
    return JsonObject(
        filterKeys { it in common } +
            types.associateWith { JsonObject(forBoth + objectOrNull(it).orEmpty()) }
    )
}

private fun JsonArray.strings() = map { it.jsonPrimitive.content }

// `urls` is a string or a list of strings, as in RTCIceServer.
private fun JsonObject.toRtcConfig() =
    RtcConfig(
        arrayOrNull("iceServers").orEmpty().map { element ->
            val server = element.jsonObject
            IceServer(
                urls =
                    server.arrayOrNull("urls")?.strings()
                        ?: listOfNotNull(server.stringOrNull("urls")),
                username = server.stringOrNull("username"),
                credential = server.stringOrNull("credential"),
            )
        }
    )
