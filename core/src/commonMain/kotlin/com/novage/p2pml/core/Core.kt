package com.novage.p2pml.core

import com.novage.p2pml.engine.CoreEngine
import com.novage.p2pml.engine.newCoreEngine
import com.novage.p2pml.internal.InternalP2pmlApi
import com.novage.p2pml.player.Answer
import com.novage.p2pml.player.CoreSession
import kotlin.coroutines.cancellation.CancellationException
import kotlin.jvm.JvmOverloads
import kotlin.native.HiddenFromObjC
import kotlinx.serialization.json.jsonObject

/** A part of a file, in bytes. */
public data class ByteRange(
    /** The first byte, from 0. */
    public val start: Long,
    /** The last byte, which is a part of the range. */
    public val end: Long,
)

/**
 * What the player does now. The core uses it to decide what is urgent. Both values are finite and
 * not negative.
 */
public data class PlaybackState(
    /**
     * How many seconds the player has buffered after its position, without a gap. 0 when there is
     * nothing at the position.
     */
    public val bufferAhead: Double,
    /** The speed of the playback, such as 1. 0 when the player does not play. */
    public val rate: Double,
)

/** The type of a stream. */
public enum class StreamType {
    /** The main stream: the video, or the video with its audio. */
    MAIN,

    /** A stream beside the main one, such as audio with a playlist of its own. */
    SECONDARY,
}

/** A segment that [Core.loadSegment] loaded. */
public class SegmentResponse(
    /** The whole segment. */
    // Swift has a `Data`.
    @property:HiddenFromObjC public val data: ByteArray,
    /**
     * The bandwidth that the core measured, in bits per second. Use it for the choice of the
     * quality: the time of the load says nothing about the network when the segment came from the
     * memory.
     */
    public val bandwidth: Double,
    /**
     * The type of the segment's stream. Estimate the bandwidth of the player from the segments of
     * the main stream only.
     */
    public val streamType: StreamType,
)

/** The core did not load a segment. */
public class CoreRequestError(
    /** `"failed"`, or `"aborted"` when the app stopped the load or started another one. */
    public val type: String,
    message: String,
) : Exception(message)

/**
 * The P2P core, for an app that connects a player of its own. **Most apps do not need it:** the
 * engines `Media3P2PEngine` and `ProxyP2PEngine` have a core inside and call it for the app.
 *
 * The app gives the core each manifest with [processManifest]. For each segment, it asks
 * [isSegmentLoadable] and loads the segment with [loadSegment]; it loads all other requests itself.
 * It reports the state of the player with [updatePlayback]. For the next content, it calls
 * [destroy], and at the end [close].
 *
 * Call it from any thread. The core has a thread of its own, and a call that gives a value suspends
 * until that thread answers. In the functions [SwarmIdFunction], [StreamIdBuilder] and
 * [SegmentFilter], such a call throws [IllegalStateException].
 *
 * On a device with a 32-bit x86 processor, there is no P2P: [isSegmentLoadable] always gives false,
 * and the player loads each segment itself.
 */
// The JS core's calls, one function each.
@Suppress("TooManyFunctions")
public class Core
@Throws(IllegalArgumentException::class)
internal constructor(
    config: CoreConfig,
    defaultMemoryLimit: Double? = null,
    newEngine: () -> CoreEngine?,
) : AutoCloseable {
    /**
     * Starts a core with the settings of [config]. A later change of [config] has no effect: use
     * [applyDynamicConfig].
     *
     * @throws IllegalArgumentException when a part of [config] has both `swarmId` and
     *   `swarmIdFunction`, or a number that is not finite.
     */
    @JvmOverloads
    @Throws(IllegalArgumentException::class)
    public constructor(
        config: CoreConfig = CoreConfig()
    ) : this(config, defaultMemoryLimit(), ::newCoreEngine)

    // The functions of the settings, which the JSON names by number, with the threads of the async
    // ones.
    private val functions =
        FunctionTable(failed = { e -> engine?.warn("An async function's answer was lost: $e") })
    private val config = config.toJson(functions).withDefaultMemoryLimit(defaultMemoryLimit)
    private val engine: CoreEngine? = newEngine()
    // With no engine, a session that takes no call: each call fails at once, as after a close.
    private val session: CoreSession =
        engine?.player ?: CoreSession({ _, _, _, _, notTaken -> notTaken() })

    // The listeners of the core's events; JS forwards the events that they listen to.
    private val events =
        EventHub(
            subscribe = { name, listen ->
                session.send(if (listen) "listen" else "unlisten", listOf(name))
            },
            warn = { message -> engine?.warn(message) },
        )

    init {
        session.onEvent = events::post
        session.onCall = functions::call
        session.onCallAsync = { function, id, json, bytes ->
            functions.callAsync(function, json, bytes) { answer -> session.answerCall(id, answer) }
        }
        session.send("start", listOf(this.config.toString()))
    }

    /**
     * Calls [listener] for each [event], until [removeEventListener] or [close]. The listeners stay
     * after [destroy]. A listener that is added twice is called twice. See
     * [CoreEventListener.onEvent] for the thread.
     */
    // Swift has EventListener.
    @HiddenFromObjC
    public fun <T> addEventListener(event: CoreEvent<T>, listener: CoreEventListener<T>) {
        events.add(event, listener)
    }

    /**
     * Stops [listener] for [event]. It can still get an event that is on its way. A listener that
     * was added twice is removed once.
     */
    @HiddenFromObjC
    public fun <T> removeEventListener(event: CoreEvent<T>, listener: CoreEventListener<T>) {
        events.remove(event, listener)
    }

    /**
     * Gives the settings in use, with the defaults of the core. The stream settings are in
     * [CoreConfig.mainStream] and [CoreConfig.secondaryStream], also the ones that were given for
     * both.
     *
     * After [close], it gives the settings of the start, without the functions of the app.
     *
     * @throws IllegalStateException on the thread of the core: see [Core].
     */
    @Throws(IllegalStateException::class, CancellationException::class)
    public suspend fun getConfig(): CoreConfig {
        val json = session.query("config")
        return CoreConfig().readFrom(json?.let(::jsonObjectOf) ?: config.inConfigShape(), functions)
    }

    /**
     * Changes settings during the playback. Only the fields of [config] that are not null change. A
     * change for one type of stream goes into [DynamicCoreConfig.mainStream] or
     * [DynamicCoreConfig.secondaryStream]. After [close], it does nothing.
     *
     * @throws IllegalArgumentException when a number of [config] is not finite.
     */
    @Throws(IllegalArgumentException::class)
    public fun applyDynamicConfig(config: DynamicCoreConfig) {
        session.send("dynamicConfig", listOf(config.toJson(functions).toString()))
    }

    /**
     * Gives the streams that the core knows, in the order in which it found them. Empty after
     * [close].
     *
     * @throws IllegalStateException on the thread of the core: see [Core].
     */
    @Throws(IllegalStateException::class, CancellationException::class)
    public suspend fun getStreams(): List<Stream> {
        val streams = session.query("streams") ?: return emptyList()
        return jsonArrayOf(streams).map { it.jsonObject.toStream() }
    }

    /**
     * Gives the stream with [runtimeId] (see [Stream.runtimeId]), or null when the core does not
     * know it.
     *
     * @throws IllegalStateException on the thread of the core: see [Core].
     */
    @Throws(IllegalStateException::class, CancellationException::class)
    public suspend fun getStream(runtimeId: String): Stream? =
        session.query("stream", listOf(runtimeId))?.let { jsonObjectOf(it).toStream() }

    /**
     * Whether a manifest listed the segment [url]. Give [byteRange] when the segment is a part of a
     * file. To decide who loads a segment, use [isSegmentLoadable].
     *
     * @throws IllegalStateException on the thread of the core: see [Core].
     */
    @JvmOverloads
    @Throws(IllegalStateException::class, CancellationException::class)
    public suspend fun hasSegment(url: String, byteRange: ByteRange? = null): Boolean =
        session.query("hasSegment", listOf(url, byteRange?.text())) == "true"

    /**
     * Sets the default name of the content: [url] without its query, in place of the URL of the
     * manifest. Call it before the first [processManifest] of the content. [destroy] forgets it. A
     * name from [CoreConfig.swarmId] wins. After [close], it does nothing.
     */
    public fun setManifestResponseUrl(url: String) {
        session.send("manifestResponseUrl", listOf(url))
    }

    /**
     * Gives the core a manifest that the player loaded: an HLS playlist or a DASH MPD. Call it for
     * each one, and again at each update of a live stream.
     *
     * @param url the URL of the manifest after redirects.
     * @param requestedUrl the URL that the player requested, when a redirect changed it; else null.
     * @param data the text of the manifest.
     * @return what the core read. Null when it cannot use the manifest, and after [close]: the
     *   stream then plays without P2P.
     * @throws IllegalStateException on the thread of the core: see [Core].
     */
    @Throws(IllegalStateException::class, CancellationException::class)
    public suspend fun processManifest(
        url: String,
        requestedUrl: String? = null,
        data: String,
    ): ProcessedManifest? =
        session.query("manifest", listOf(url, requestedUrl, data))?.let {
            jsonObjectOf(it).toProcessedManifest()
        }

    /**
     * Gives the core the answer to a request for which [isSegmentIndex] is true. The core reads the
     * segments of the stream from it. For DASH with `SegmentBase` only.
     *
     * @param url the URL of the media file.
     * @param byteRange the bytes that the player requested; null for the whole file.
     * @param data the bytes of the answer. They can be more than the index.
     * @return the same as [processManifest]. Null when no stream needs this index, and after
     *   [close].
     * @throws IllegalStateException on the thread of the core: see [Core].
     */
    @Throws(IllegalStateException::class, CancellationException::class)
    public suspend fun processSegmentIndex(
        url: String,
        byteRange: ByteRange?,
        data: ByteArray,
    ): ProcessedManifest? =
        session.query("segmentIndex", listOf(url, byteRange?.text()), data)?.let {
            jsonObjectOf(it).toProcessedManifest()
        }

    /**
     * Whether the request [url] with [byteRange] loads the list of the segments of a DASH stream
     * with `SegmentBase`. Then the app loads it, and gives the answer to [processSegmentIndex].
     * Always false for HLS and after [close].
     *
     * @throws IllegalStateException on the thread of the core: see [Core].
     */
    @JvmOverloads
    @Throws(IllegalStateException::class, CancellationException::class)
    public suspend fun isSegmentIndex(url: String, byteRange: ByteRange? = null): Boolean =
        session.query("isIndex", listOf(url, byteRange?.text())) == "true"

    /**
     * Whether the core loads the segment [url]. With true, load it with [loadSegment]. With false,
     * such as when P2P is off for it, load it without the core. Give [byteRange] when the segment
     * is a part of a file.
     *
     * @throws IllegalStateException on the thread of the core: see [Core].
     */
    @JvmOverloads
    @Throws(IllegalStateException::class, CancellationException::class)
    public suspend fun isSegmentLoadable(url: String, byteRange: ByteRange? = null): Boolean =
        session.query("loadable", listOf(url, byteRange?.text())) == "true"

    /**
     * Loads segment [url], with its [byteRange] if it has one, through the core. Ask
     * [isSegmentLoadable] first. The core keeps one load for each stream type: a new load of the
     * same type aborts the open one. A cancel of the caller's coroutine aborts the load.
     *
     * @throws CoreRequestError when the load fails or is aborted.
     */
    @JvmOverloads
    @Throws(
        CoreRequestError::class,
        IllegalStateException::class,
        CancellationException::class,
    )
    /**
     * Loads the segment [url] from a peer or over HTTP. Ask [isSegmentLoadable] first. Give
     * [byteRange] when the segment is a part of a file.
     *
     * The core has one load for each [StreamType] at a time: a new load stops the open one of its
     * type. In Kotlin, a cancel of the coroutine stops the load. In Swift, use
     * [abortSegmentLoading].
     *
     * @throws CoreRequestError when the load fails or stops. After a failure, load the segment
     *   without the core.
     * @throws IllegalStateException on the thread of the core: see [Core].
     */
    public suspend fun loadSegment(url: String, byteRange: ByteRange? = null): SegmentResponse {
        val answer =
            session.call(
                "load",
                listOf(url, byteRange?.text()),
                onCancel = { abortSegmentLoading(url, byteRange) },
            )
        return when (answer) {
            is Answer.Segment ->
                SegmentResponse(
                    answer.bytes,
                    answer.bandwidth,
                    if (answer.main) StreamType.MAIN else StreamType.SECONDARY,
                )
            is Answer.Failed -> throw CoreRequestError(answer.type, answer.message)
            // The bridge answers a load with a segment or a failure only.
            is Answer.Value -> error("A load was answered with a value")
        }
    }

    /**
     * Stops the load of the segment [url], such as after a seek. [loadSegment] then throws a
     * [CoreRequestError]. It does nothing when there is no such load.
     */
    @JvmOverloads
    public fun abortSegmentLoading(url: String, byteRange: ByteRange? = null) {
        session.send("abort", listOf(url, byteRange?.text()))
    }

    /**
     * Tells the core what the player does. Call it when the player starts, stops, seeks or changes
     * its speed, and about once a second while the buffer changes.
     *
     * **Without it, there is almost no P2P:** the core thinks that the buffer is empty, and loads
     * each segment over HTTP at once.
     */
    public fun updatePlayback(state: PlaybackState) {
        session.send("playback", listOf(state.bufferAhead.toString(), state.rate.toString()))
    }

    /**
     * Ends the present content: the core leaves its peers, drops its segments and stops the open
     * loads. The core is then ready for the next content. Settings and listeners stay. To end the
     * core itself, use [close].
     */
    public fun destroy() {
        session.send("destroy")
    }

    /** Writes a warning of an integration to the engine's log. */
    @InternalP2pmlApi
    public fun warn(message: String) {
        engine?.warn(message)
    }

    /**
     * Ends the core for good and frees its thread and memory. Open calls fail, and later calls do
     * nothing. A listener that runs now ends as usual, and it gets no more events.
     */
    override fun close() {
        events.close()
        functions.close()
        engine?.close()
    }

    private fun ByteRange.text() = "$start-$end"
}
