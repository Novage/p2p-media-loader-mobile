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

/** The settings of a [ProxyP2PEngine], as the web library's `HlsJsP2PEngineConfig`. */
public class ProxyP2PEngineConfig
@JvmOverloads
constructor(
    /** The core's settings. */
    public var core: CoreConfig = CoreConfig()
)

/**
 * The changes of a [ProxyP2PEngine]'s settings while it plays, as the web library's
 * `DynamicHlsJsP2PEngineConfig`: for [ProxyP2PEngine.applyDynamicConfig].
 */
public class DynamicProxyP2PEngineConfig
@JvmOverloads
constructor(
    /** The changes of the core's settings; null changes nothing. */
    public var core: DynamicCoreConfig? = null
)

/**
 * What the engine needs from the app's player, and gives to it (specs/local-server.md, "The player
 * adapter"). The engine calls it on the thread that called [ProxyP2PEngine.openStream]; it must
 * return at once. A throw is only a warning in the log.
 */
public fun interface PlayerAdapter {
    /** The player's state now. The engine asks once a second while the stream is open. */
    public fun playbackState(): PlaybackState

    /**
     * Places the player in a live stream: how far behind the live edge it plays, and how much it
     * buffers. Called when the core has the values, before the player gets its first live main
     * playlist, and at each change; never for a stream that is not live. A player with no such
     * settings leaves it out: it plays, with less P2P. An app that plays one stream after another
     * in one player removes these settings itself. While a playlist grows, the delay grows with it:
     * a player that jumps at each change is placed once.
     */
    public fun setLiveDelay(delay: LiveDelay) {}
}

/** A stream that the engine opened for the app's player. */
public class ProxyStream
internal constructor(
    /**
     * The URL for the player. It is another one for each stream: do not build it or keep it. On
     * Apple platforms, it has a secret, which lets other apps use the server: do not log it.
     */
    public val localUrl: String,
    private val end: () -> Unit,
) : AutoCloseable {
    /**
     * Says that the player no longer plays the stream: stop the player first. The core leaves the
     * swarm, and the local URLs of the stream work no more.
     */
    override fun close() {
        end()
    }
}

/**
 * Plays HLS through the P2P Media Loader core in any player that plays a URL
 * (specs/local-server.md): [openStream] gives a URL of a server on this device, which passes the
 * player's requests to the origin, and loads the segments that the core knows through the core.
 *
 * The engine has one open stream. [close] ends the core; close the engine after the player.
 */
public class ProxyP2PEngine
internal constructor(
    config: ProxyP2PEngineConfig,
    internal val core: Core,
    // For each stream: a secret of one does not open the next one.
    private val newCheck: () -> PlayerCheck? = ::newPlayerCheck,
    // The dispatcher of the thread that calls it.
    private val callerDispatcher: () -> CoroutineDispatcher = ::callerDispatcher,
) : AutoCloseable {
    /**
     * @throws IllegalArgumentException when a config of [ProxyP2PEngineConfig.core] has both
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
     * The settings that the engine uses, as `HlsJsP2PEngine.getConfig()`: the core's, with its
     * defaults. It has the app's functions in `mainStream` and `secondaryStream` only, so a config
     * for another engine needs its own `httpRequestSetup`: the server uses the one of the core.
     * After [close], it has no functions.
     */
    @Throws(IllegalStateException::class, CancellationException::class)
    public suspend fun getConfig(): ProxyP2PEngineConfig = ProxyP2PEngineConfig(core.getConfig())

    /**
     * Changes the settings that the core can change while it plays, as
     * `HlsJsP2PEngine.applyDynamicConfig`: see [Core.applyDynamicConfig]. For example, P2P off on a
     * metered network.
     *
     * @throws IllegalArgumentException when a number of [config] is not finite.
     */
    @Throws(IllegalArgumentException::class)
    public fun applyDynamicConfig(config: DynamicProxyP2PEngineConfig) {
        val changes = config.core ?: return
        core.applyDynamicConfig(changes)
        changes.httpRequestSetup?.let { setup = it }
    }

    /** The core's events, as `HlsJsP2PEngine.addEventListener`: see [Core.addEventListener]. */
    // Swift has EventListener.
    @HiddenFromObjC
    public fun <T> addEventListener(event: CoreEvent<T>, listener: CoreEventListener<T>) {
        core.addEventListener(event, listener)
    }

    /** As `HlsJsP2PEngine.removeEventListener`: see [Core.removeEventListener]. */
    @HiddenFromObjC
    public fun <T> removeEventListener(event: CoreEvent<T>, listener: CoreEventListener<T>) {
        core.removeEventListener(event, listener)
    }

    /**
     * Opens the HLS stream [manifestUrl], the real URL of its master or media playlist, for the
     * player of [adapter], and closes the stream that was open. Give [ProxyStream.localUrl] to the
     * player.
     *
     * Where the local server cannot run, `localUrl` is [manifestUrl], and the player plays without
     * P2P: on 32-bit x86 (KNOWN-ISSUES.md), for a URL that is not `http` or `https`, on a network
     * whose proxy also takes the requests to `127.0.0.1`, and after [close]. When the device moves
     * to such a network later, the app opens the stream again.
     *
     * @throws IllegalStateException on a thread with no event loop (on Android, a `Looper`; on iOS,
     *   only the main thread has one): the engine calls [adapter] on this thread.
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
        val check = newCheck()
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

    /** Closes the open stream, and ends the core. */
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
