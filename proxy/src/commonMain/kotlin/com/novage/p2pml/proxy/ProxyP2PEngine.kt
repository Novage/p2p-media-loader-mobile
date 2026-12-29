package com.novage.p2pml.proxy

import com.novage.p2pml.core.Core
import com.novage.p2pml.core.CoreConfig
import com.novage.p2pml.core.CoreEvent
import com.novage.p2pml.core.CoreEventListener
import com.novage.p2pml.core.DynamicCoreConfig
import com.novage.p2pml.core.HttpRequestSetup
import com.novage.p2pml.core.LiveDelay
import com.novage.p2pml.core.PlaybackState
import com.novage.p2pml.internal.sharedHttpClient
import kotlin.concurrent.Volatile
import kotlin.coroutines.cancellation.CancellationException
import kotlin.jvm.JvmOverloads
import kotlin.native.HiddenFromObjC
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineDispatcher

/** The settings of a [ProxyP2PEngine]. */
public class ProxyP2PEngineConfig
@JvmOverloads
constructor(
    /** The settings of P2P: trackers, the name of the content, limits. */
    public var core: CoreConfig = CoreConfig()
)

/** A change of the settings during the playback, for [ProxyP2PEngine.applyDynamicConfig]. */
public class DynamicProxyP2PEngineConfig
@JvmOverloads
constructor(
    /** The changes of the settings of P2P. Null changes nothing. */
    public var core: DynamicCoreConfig? = null
)

/**
 * Connects the engine to the player of the app. For AVPlayer, use the ready `AVPlayerAdapter`. For
 * another player, write one:
 * ```kotlin
 * class MyPlayerAdapter(private val player: MyPlayer) : PlayerAdapter {
 *     override fun playbackState() =
 *         PlaybackState(
 *             bufferAhead = player.bufferedSeconds,
 *             rate = if (player.isPlaying) player.speed else 0.0,
 *         )
 *
 *     // Optional, for a player that has these settings.
 *     override fun setLiveDelay(delay: LiveDelay) {
 *         player.setLiveOffset(delay.delay)
 *         player.setMaxBuffer(delay.playerBuffer)
 *     }
 * }
 * ```
 *
 * The engine calls it on the thread that called [ProxyP2PEngine.openStream]. Its functions must
 * return at once. When one throws, the log gets a warning, and the playback goes on.
 */
public fun interface PlayerAdapter {
    /**
     * Gives what the player does now. The engine asks once a second while the stream is open.
     *
     * **Give the real buffer:** with a buffer of 0, the engine loads each segment over HTTP at
     * once, and there is almost no P2P.
     */
    public fun playbackState(): PlaybackState

    /**
     * Places the player in a live stream: how far behind the live edge it plays, and how much it
     * buffers. The engine calls it before the player gets the first live playlist, and again when
     * the values change. It does not call it for VOD.
     *
     * Without it, a live stream plays with less P2P. In a stream that has just started, the values
     * grow for some time: a player that jumps at each change must take only the first ones. When
     * the player goes on to another content, the app removes these settings from the player.
     */
    public fun setLiveDelay(delay: LiveDelay) {}
}

/** A stream that [ProxyP2PEngine.openStream] opened. */
public class ProxyStream
internal constructor(
    /**
     * The URL to give to the player. It is another one for each stream: do not build it and do not
     * keep it.
     *
     * On Apple platforms, it contains a secret that keeps other apps out: do not log it and do not
     * send it away.
     */
    public val localUrl: String,
    private val end: () -> Unit,
) : AutoCloseable {
    /**
     * Ends the stream: the library leaves its peers, and the local URL works no more. Stop the
     * player first.
     */
    override fun close() {
        end()
    }
}

/**
 * Adds P2P to a player that plays an HLS URL, such as AVPlayer, ExoPlayer or VLC. [openStream]
 * gives a URL of a small HTTP server in the app, and the player plays this URL:
 * ```kotlin
 * val engine = ProxyP2PEngine(ProxyP2PEngineConfig(CoreConfig()))
 * val stream = engine.openStream(manifestUrl, MyPlayerAdapter(player))
 * player.play(stream.localUrl)
 *
 * // At the end of the stream: stop the player first.
 * stream.close()
 * // At the end of the engine.
 * engine.close()
 * ```
 *
 * In Swift, with AVPlayer:
 * ```swift
 * let engine = try ProxyP2PEngine(config: ProxyP2PEngineConfig(core: CoreConfig()))
 * let stream = try engine.openStream(
 *     manifestUrl: manifestUrl, adapter: AVPlayerAdapter(player: player))
 * player.replaceCurrentItem(with: AVPlayerItem(url: URL(string: stream.localUrl)!))
 * ```
 *
 * An engine has one open stream at a time. Use one engine for all contents of a player, one after
 * another. On Android, the app must allow HTTP without encryption to `127.0.0.1`. For Media3, the
 * engine `Media3P2PEngine` is the better choice.
 */
public class ProxyP2PEngine
internal constructor(
    config: ProxyP2PEngineConfig,
    internal val core: Core,
    private val check: PlayerCheck? = newPlayerCheck(),
    // The dispatcher of the thread that calls it.
    private val callerDispatcher: () -> CoroutineDispatcher = ::callerDispatcher,
) : AutoCloseable {
    /**
     * Makes an engine with the settings of [config].
     *
     * @throws IllegalArgumentException when a part of [ProxyP2PEngineConfig.core] has both
     *   `swarmId` and `swarmIdFunction`, or a number that is not finite.
     */
    @JvmOverloads
    @Throws(IllegalArgumentException::class)
    public constructor(
        config: ProxyP2PEngineConfig = ProxyP2PEngineConfig()
    ) : this(config, Core(config.core))

    // The function for both stream types: a request of the server belongs to none.
    @Volatile private var setup: HttpRequestSetup? = config.core.httpRequestSetup
    private val lock = SynchronizedObject()
    // Under the lock.
    private var session: StreamSession? = null
    private var isClosed = false

    /**
     * Gives the settings in use, with the defaults: see [Core.getConfig].
     *
     * The functions of the app are in `mainStream` and `secondaryStream` here. To make another
     * engine with these settings, set [CoreConfig.httpRequestSetup] again.
     *
     * @throws IllegalStateException in a function of the settings that runs on the thread of the
     *   core, such as [CoreConfig.swarmIdFunction].
     */
    @Throws(IllegalStateException::class, CancellationException::class)
    public suspend fun getConfig(): ProxyP2PEngineConfig = ProxyP2PEngineConfig(core.getConfig())

    /**
     * Changes settings during the playback, such as no upload on a mobile network:
     * ```kotlin
     * val changes = DynamicCoreConfig().apply { isP2PUploadDisabled = true }
     * engine.applyDynamicConfig(DynamicProxyP2PEngineConfig(changes))
     * ```
     *
     * Only the fields that are not null change.
     *
     * @throws IllegalArgumentException when a number of [config] is not finite.
     */
    @Throws(IllegalArgumentException::class)
    public fun applyDynamicConfig(config: DynamicProxyP2PEngineConfig) {
        val changes = config.core ?: return
        core.applyDynamicConfig(changes)
        changes.httpRequestSetup?.let { setup = it }
    }

    /**
     * Calls [listener] for each [event], until [removeEventListener] or [close], for all streams of
     * the engine. See [CoreEventListener.onEvent] for the thread.
     */
    // Swift has EventListener.
    @HiddenFromObjC
    public fun <T> addEventListener(event: CoreEvent<T>, listener: CoreEventListener<T>) {
        core.addEventListener(event, listener)
    }

    /** Stops [listener] for [event]. It can still get an event that is on its way. */
    @HiddenFromObjC
    public fun <T> removeEventListener(event: CoreEvent<T>, listener: CoreEventListener<T>) {
        core.removeEventListener(event, listener)
    }

    /**
     * Opens an HLS stream for the player of [adapter]. Give [ProxyStream.localUrl] to the player. A
     * stream that was open before closes.
     *
     * Sometimes the library cannot run its server. Then `localUrl` is [manifestUrl] itself, and the
     * stream plays without P2P. [CoreConfig.httpRequestSetup] is then not used: when your server
     * needs a token or a header, compare the two URLs, and give it to the player. This happens:
     * - for a URL that is not `http` or `https`
     * - in a network with a proxy that takes also the requests to `127.0.0.1`
     * - on a device with a 32-bit x86 processor
     * - when the system does not let the app open a port
     * - after [close] of the engine
     *
     * When the device moves to a network with such a proxy during the playback, open the stream
     * again.
     *
     * @param manifestUrl the public URL of the master or the media playlist.
     * @param adapter connects the engine to the player.
     * @throws IllegalStateException on a thread with no event loop. On Android, the thread needs a
     *   `Looper`. On Apple platforms, it must be the main thread.
     */
    @Throws(IllegalStateException::class)
    public fun openStream(manifestUrl: String, adapter: PlayerAdapter): ProxyStream {
        val caller = callerDispatcher()
        synchronized(lock) {
            session?.close()
            session = null
            val stream = if (isClosed) null else serve(manifestUrl, adapter, caller)
            return stream ?: ProxyStream(manifestUrl) {}
        }
    }

    // Starts the local server for [manifestUrl], or gives null where it cannot run. Under the lock.
    private fun serve(
        manifestUrl: String,
        adapter: PlayerAdapter,
        caller: CoroutineDispatcher,
    ): ProxyStream? {
        val url = httpUrlOf(manifestUrl)
        if (check == null || url == null) return null
        val opened = StreamSession(core, adapter, caller)
        return try {
            if (!isLocalhostReachable()) error("The network's proxy takes its requests")
            val local = opened.open(url, check, Origin(sharedHttpClient()) { setup })
            session = opened
            ProxyStream(local) {
                // The engine keeps no player of a stream that is closed.
                synchronized(lock) { if (session === opened) session = null }
                opened.close()
            }
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            // Such as in an app without the permission for the network.
            opened.close()
            core.warn("The local server did not start: $e")
            null
        }
    }

    /**
     * Ends the open stream and the engine, and frees its threads and memory. Stop the player first.
     * The engine cannot be used again.
     */
    override fun close() {
        synchronized(lock) {
            isClosed = true
            session?.close()
            session = null
        }
        core.close()
        setup = null
    }
}
