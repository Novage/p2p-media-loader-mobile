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

/** A byte range of a segment, as the JS core's `ByteRange`: [start] to [end], inclusive. */
public data class ByteRange(public val start: Long, public val end: Long)

/**
 * The player's playback state, as the JS core's `PlaybackState`: the seconds of media buffered
 * ahead of the playhead, in the buffered range that holds the playhead (0 when the playhead is in a
 * gap), and the playback rate, 0 when the player does not play. Both are finite, 0 or more.
 */
public data class PlaybackState(public val bufferAhead: Double, public val rate: Double)

/** The type of a stream, as the JS core's `StreamType`. */
public enum class StreamType {
    /** The main stream: the video, or the video and the audio together. */
    MAIN,

    /** A secondary stream, such as an audio rendition of its own. */
    SECONDARY,
}

/** A segment that the core loaded, as the JS core's `SegmentResponse`. */
public class SegmentResponse(
    /** The whole segment. */
    // Swift has a `Data`.
    @property:HiddenFromObjC public val data: ByteArray,
    /** The bandwidth that the core measured for it, in bits per second. */
    public val bandwidth: Double,
    /**
     * The type of the segment's stream. The core measures [bandwidth] for each stream type in its
     * own way: a player that estimates its bandwidth from every segment counts the main stream
     * only.
     */
    public val streamType: StreamType,
)

/**
 * A load that the core did not finish, as the JS core's `CoreRequestError`: [type] is the JS
 * error's type, such as `"failed"` or `"aborted"`.
 */
public class CoreRequestError(public val type: String, message: String) : Exception(message)

/**
 * The P2P Media Loader core, with the JS core's calls, names and meanings (specs/api.md). A player
 * integration gives it every manifest and loads its segments through it. Any thread. Each call that
 * gives a value suspends until the core's thread answers, also where JS answers at once (such as
 * [getStreams] or [hasSegment]).
 *
 * The core runs in a JS engine with a thread of its own: [close] ends it. The synchronous functions
 * of its settings run on that thread: a call that waits for the core throws [IllegalStateException]
 * there, and a wait for the core on another thread stops the core for good. The async ones run on
 * background threads. Without an engine (on 32-bit x86: see KNOWN-ISSUES.md), there is no core: no
 * segment is loadable, the functions are never called, and the player loads every request itself.
 *
 * @throws IllegalArgumentException when a config of [CoreConfig] has both `swarmId` and
 *   `swarmIdFunction`, or a number that is not finite.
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
     * Calls [listener] with the details of each [event] of the core, as the JS core's
     * `addEventListener`: until [removeEventListener] or [close], also across [destroy]. Any
     * thread. The listeners run one at a time, in order, on a background thread, never on the
     * core's: they can call the core, and take their time. The same listener added twice is called
     * twice, as in JS. With no core, nothing calls it.
     */
    // Swift has EventListener.
    @HiddenFromObjC
    public fun <T> addEventListener(event: CoreEvent<T>, listener: CoreEventListener<T>) {
        events.add(event, listener)
    }

    /** Stops [listener] for [event], as the JS core's `removeEventListener`. Any thread. */
    @HiddenFromObjC
    public fun <T> removeEventListener(event: CoreEvent<T>, listener: CoreEventListener<T>) {
        events.remove(event, listener)
    }

    /**
     * The settings that the core uses: the given ones and the core's defaults, as the JS core's
     * `getConfig()`, with the given functions. With no core, and after [close], the given settings
     * and the library's memory limit, in the same shape; after [close] with no functions, because a
     * closed core keeps nothing of the app.
     */
    @Throws(IllegalStateException::class, CancellationException::class)
    public suspend fun getConfig(): CoreConfig {
        val json = session.query("config")
        return CoreConfig().readFrom(json?.let(::jsonObjectOf) ?: config.inConfigShape(), functions)
    }

    /**
     * Changes the settings that the core can change while it runs, as the JS core's
     * `applyDynamicConfig`: the set fields of [config] replace the core's values, for both stream
     * types or for the one that [DynamicCoreConfig.mainStream] or
     * [DynamicCoreConfig.secondaryStream] names. To go back to a default, set the default's value;
     * the derived value of `urgentBufferThreshold` cannot come back (specs/api.md). With no core,
     * and after [close], nothing changes.
     *
     * @throws IllegalArgumentException when a number of [config] is not finite.
     */
    @Throws(IllegalArgumentException::class)
    public fun applyDynamicConfig(config: DynamicCoreConfig) {
        session.send("dynamicConfig", listOf(config.toJson(functions).toString()))
    }

    /**
     * The streams that the core registered, in the order of their registration, as the JS core's
     * `getStreams()`. Empty with no core, and after [close].
     */
    @Throws(IllegalStateException::class, CancellationException::class)
    public suspend fun getStreams(): List<Stream> {
        val streams = session.query("streams") ?: return emptyList()
        return jsonArrayOf(streams).map { it.jsonObject.toStream() }
    }

    /**
     * The stream [runtimeId] (for HLS, the media playlist's URL), as the JS core's `getStream`;
     * null when the core did not register it, with no core, and after [close].
     */
    @Throws(IllegalStateException::class, CancellationException::class)
    public suspend fun getStream(runtimeId: String): Stream? =
        session.query("stream", listOf(runtimeId))?.let { jsonObjectOf(it).toStream() }

    /**
     * Whether a stream that the core registered has segment [url], with its [byteRange] if it has
     * one, as the JS core's `hasSegment`. False with no core, and after [close].
     */
    @JvmOverloads
    @Throws(IllegalStateException::class, CancellationException::class)
    public suspend fun hasSegment(url: String, byteRange: ByteRange? = null): Boolean =
        session.query("hasSegment", listOf(url, byteRange?.text())) == "true"

    /**
     * Names the source's swarm by [url], without its query, in place of the first manifest's URL,
     * as the JS core's `setManifestResponseUrl`: call it before the first [processManifest] of the
     * source; a configured [CoreConfig.swarmId] string still wins. [destroy] forgets it. With no
     * core, and after [close], it does nothing.
     */
    public fun setManifestResponseUrl(url: String) {
        session.send("manifestResponseUrl", listOf(url))
    }

    /**
     * Gives the core a manifest: [url] after redirects, [requestedUrl] as the player asked for it
     * when a redirect changed it, and its text. From Java, [requestedUrl] is null when there was no
     * redirect: the call has no Java overload, which would be (url, data) and read as (url,
     * requestedUrl).
     *
     * @return what the core made of it, with the placement of a live player, as the JS core's
     *   `processManifest` and `liveDelayFor`; null when the core did not take it, with no core, and
     *   after [close].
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
     * Gives the core the response to a DASH `SegmentBase` index request ([isSegmentIndex]): the
     * media file [url], the [byteRange] that the request had, if one, and the response's [data],
     * which can be wider than the index, as the JS core's `processSegmentIndex`. The stream that
     * waits for the index gets its segments.
     *
     * @return what the presentation is after the index, with the placement of a live player, as
     *   [processManifest] gives; null when no stream waits for an index there, with no core, and
     *   after [close].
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
     * Whether request [url], with its [byteRange] if it has one, is for the external segment index
     * of a stream that the core registered, as the JS core's `isSegmentIndex`: a DASH `SegmentBase`
     * index, which the player loads and gives to [processSegmentIndex]. A range that holds the
     * index counts. False with no core, and after [close].
     */
    @JvmOverloads
    @Throws(IllegalStateException::class, CancellationException::class)
    public suspend fun isSegmentIndex(url: String, byteRange: ByteRange? = null): Boolean =
        session.query("isIndex", listOf(url, byteRange?.text())) == "true"

    /** Whether the core loads segment [url], with its [byteRange] if it has one. */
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

    /** Aborts the load of segment [url], with its [byteRange] if it has one. */
    @JvmOverloads
    public fun abortSegmentLoading(url: String, byteRange: ByteRange? = null) {
        session.send("abort", listOf(url, byteRange?.text()))
    }

    /**
     * Gives the core the player's playback state, as the JS core's `updatePlayback`: on each
     * change, and when the player buffers more. With no report, the core takes an empty buffer, and
     * every request is urgent (specs/api.md).
     */
    public fun updatePlayback(state: PlaybackState) {
        session.send("playback", listOf(state.bufferAhead.toString(), state.rate.toString()))
    }

    /**
     * Readies the core for the next source, as the JS core's `destroy()`: its streams, segments and
     * peers go, and the open loads are aborted.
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
     * Ends the core's engine: the open calls fail, and the core does nothing after it. The events
     * whose delivery has not started go; the event that is delivered now still reaches its other
     * listeners, and a listener that runs ends as usual.
     */
    override fun close() {
        events.close()
        functions.close()
        engine?.close()
    }

    private fun ByteRange.text() = "$start-$end"
}
