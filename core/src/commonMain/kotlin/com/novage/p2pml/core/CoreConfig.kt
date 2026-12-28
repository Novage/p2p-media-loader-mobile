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
 * The settings of a stream that the core can change while it runs, as the JS core's
 * `DynamicStreamConfig` (specs/api.md), with the same names and meanings. Null is unset: the core's
 * default, or with [Core.applyDynamicConfig] the value that the core has now. Numbers must be
 * finite, as JSON's. Its functions, [httpRequestSetup] and [validateP2PSegment], run on threads of
 * the library's (specs/api.md, "Functions in the settings").
 */
public open class DynamicStreamConfig {
    public var isP2PUploadDisabled: Boolean? = null
    public var isP2PDisabled: Boolean? = null
    public var urgentBufferThreshold: Double? = null
    public var httpDownloadTimeWindow: Double? = null
    public var httpDownloadInitialTimeoutMs: Long? = null
    public var p2pDownloadTimeWindow: Double? = null
    public var simultaneousHttpDownloads: Int? = null
    public var simultaneousP2PDownloads: Int? = null
    public var webRtcMaxMessageSize: Int? = null
    public var p2pNotReceivingBytesTimeoutMs: Long? = null
    public var p2pInactiveLoaderDestroyTimeoutMs: Long? = null
    public var httpNotReceivingBytesTimeoutMs: Long? = null
    public var httpFirstByteTimeoutMs: Long? = null

    /**
     * As in JS, the count of all HTTP tries of a prefetch; a request of the player gets one. 0
     * makes the core load nothing over HTTP.
     */
    public var httpErrorRetries: Int? = null
    public var p2pErrorRetries: Int? = null
    public var rtcConfig: RtcConfig? = null
    public var p2pMaxPeers: Int? = null
    public var p2pChurnMaxPeersMultiplier: Double? = null
    public var p2pChurnCleanupIntervalMs: Long? = null
    public var p2pChurnGracePeriodMs: Long? = null
    public var webRtcOffersCount: Int? = null
    public var webRtcOfferTimeoutMs: Long? = null
    public var webRtcIceGatheringTimeoutMs: Long? = null
    public var webRtcConnectionTimeoutMs: Long? = null
    public var httpRequestSetup: HttpRequestSetup? = null
    public var validateP2PSegment: P2PSegmentValidator? = null
}

/**
 * The settings of a stream, as the JS core's `StreamConfig` (specs/api.md): the dynamic ones, and
 * the ones that are not dynamic, as in JS: [announceTrackers], [swarmId] (or [swarmIdFunction]),
 * [streamIdBuilder] and [segmentFilter], whose functions run on the core's thread (specs/api.md,
 * "Functions in the settings").
 */
public open class StreamConfig : DynamicStreamConfig() {
    public var announceTrackers: List<String>? = null
    public var swarmId: String? = null

    /**
     * The JS core's `swarmId` as a function: a swarm for each source. Set it or [swarmId], not both
     * in one config: [Core]'s constructor refuses that.
     */
    public var swarmIdFunction: SwarmIdFunction? = null
    public var streamIdBuilder: StreamIdBuilder? = null
    public var segmentFilter: SegmentFilter? = null
}

/**
 * The settings of the core, as the JS core's `CoreConfig` (specs/api.md): the stream settings for
 * both streams, the common settings, and the settings of each stream type, which override the ones
 * for both.
 */
public class CoreConfig : StreamConfig() {
    /**
     * The memory for segments, in MiB. With null or 0, the library takes a tenth of the device's
     * memory, 1024 at most: [Core.getConfig] gives the value.
     */
    public var segmentMemoryStorageLimit: Double? = null
    public var trackerClientVersionPrefix: String? = null
    public var mainStream: StreamConfig? = null
    public var secondaryStream: StreamConfig? = null
}

/**
 * The changes of the core's settings while it runs, as the JS core's `DynamicCoreConfig`
 * (specs/api.md): for [Core.applyDynamicConfig]. Only the set (not null) fields change: the others
 * keep their values. Of a config given as [mainStream] or [secondaryStream], only the stream
 * settings apply: a [StreamConfig] goes without its `announceTrackers`, `swarmId` and its static
 * functions (`swarmIdFunction`, `streamIdBuilder`, `segmentFilter`), which do not change. As in JS,
 * [segmentMemoryStorageLimit] applies from the next segment storage that the core makes (at the
 * first load, and at the first after [Core.destroy]), and [trackerClientVersionPrefix] does not
 * apply.
 */
public class DynamicCoreConfig : DynamicStreamConfig() {
    /** The memory for segments, in MiB. With null or 0, it does not change. */
    public var segmentMemoryStorageLimit: Double? = null
    public var trackerClientVersionPrefix: String? = null
    public var mainStream: DynamicStreamConfig? = null
    public var secondaryStream: DynamicStreamConfig? = null
}

/** The WebRTC settings: the ICE servers, as `RTCConfiguration`'s. */
public class RtcConfig(public val iceServers: List<IceServer>)

/** An ICE server (STUN or TURN), as `RTCIceServer`. */
public class IceServer
@JvmOverloads
constructor(
    public val urls: List<String>,
    public val username: String? = null,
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
