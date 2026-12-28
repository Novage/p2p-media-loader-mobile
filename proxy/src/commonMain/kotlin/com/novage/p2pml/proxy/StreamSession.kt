package com.novage.p2pml.proxy

import com.novage.p2pml.core.ByteRange
import com.novage.p2pml.core.Core
import com.novage.p2pml.core.CoreRequestError
import com.novage.p2pml.core.LiveDelay
import com.novage.p2pml.core.PlaybackState
import com.novage.p2pml.core.RequestByteRange
import com.novage.p2pml.core.SegmentResponse
import com.novage.p2pml.core.StreamType
import com.novage.p2pml.internal.ConnectionCheck
import com.novage.p2pml.internal.placementAfter
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One open stream of the engine: it gives the stream's playlists to [core], loads its segments
 * through it, and stands between it and the player's [adapter], which it calls on [caller].
 */
internal class StreamSession(
    private val core: Core,
    adapter: PlayerAdapter,
    caller: CoroutineDispatcher,
) : StreamCore, AutoCloseable {
    // The player's state, and when it was so.
    private class Playback(val state: PlaybackState, val since: TimeMark)

    private val scope = CoroutineScope(SupervisorJob() + caller)
    // Null after close: the app can keep the closed stream.
    @Volatile private var adapter: PlayerAdapter? = adapter
    @Volatile private var playback: Playback? = null
    // The core's last bandwidth of the main stream, in bits per second; 0 before it has one.
    @Volatile private var bandwidth = 0.0
    // Set once, before the engine gives the stream to the app.
    private var server: StreamServer? = null
    private val lock = SynchronizedObject()
    // Under the lock.
    private var isClosed = false
    private var placement: LiveDelay? = null
    // The adapter's call for the first one; null when it took too long.
    private var firstPlacing: Job? = null
    // The segments that neither the core nor the origin gave.
    private val failures = HashSet<String>()

    /** Opens the server for [url], and gives the URL for the player. */
    fun open(url: HttpUrl, check: ConnectionCheck, origin: Origin): String {
        val opened = StreamServer(url, origin, this, check, serverDispatcher, core::warn)
        server = opened
        val local = runBlocking(serverDispatcher) { opened.open() }
        scope.launch {
            while (true) {
                askPlayer()
                delay(REPORT_INTERVAL)
            }
        }
        return local
    }

    /** Ends the stream: the core is ready for the next one. Any thread, more than once. */
    override fun close() {
        synchronized(lock) {
            if (isClosed) return
            isClosed = true
            core.destroy()
        }
        scope.cancel()
        adapter = null
        server?.close()
    }

    private fun askPlayer() {
        val state =
            ofAdapter {
                playbackState().also {
                    check(it.bufferAhead.isFinite() && it.rate.isFinite()) { it }
                }
            } ?: return
        playback = Playback(state, TimeSource.Monotonic.markNow())
        core.updatePlayback(state)
    }

    // What the app's adapter throws would end the app here.
    private fun <T> ofAdapter(call: PlayerAdapter.() -> T): T? =
        try {
            adapter?.call()
        } catch (@Suppress("TooGenericExceptionCaught") e: Throwable) {
            core.warn("The player adapter failed: $e")
            null
        }

    override suspend fun takePlaylist(url: String, requestedUrl: String?, text: String) {
        val manifest = coroutineScope {
            // The core gets it before the lock opens: after a close, it would be a playlist of the
            // next stream.
            val call =
                synchronized(lock) {
                    if (isClosed) return@coroutineScope null
                    async(start = CoroutineStart.UNDISPATCHED) {
                        core.processManifest(url, requestedUrl, text)
                    }
                }
            call.await()
        }
        if (manifest == null) return
        val first =
            synchronized(lock) {
                val placed = placementAfter(placement, manifest)
                // Under the lock, so that the player gets the last one last.
                if (placed != null && placed != placement) {
                    val call = scope.launch { ofAdapter { setLiveDelay(placed) } }
                    if (placement == null) firstPlacing = call
                }
                placement = placed
                firstPlacing
            }
        // The player gets its first live main playlist after its place. When the place comes just
        // after it, such as from a busy main thread, AVPlayer stands still for half a minute. Not
        // for ever: that thread can wait for the player. And only once.
        if (first != null && withTimeoutOrNull(PLACE_LIMIT) { first.join() } == null) {
            synchronized(lock) { firstPlacing = null }
        }
    }

    override suspend fun answerSegment(
        request: LocalRequest,
        response: LocalResponse,
        fromOrigin: suspend (HttpStatusCode, BodyWriter) -> Unit,
    ): Boolean {
        val url = request.url.toString()
        val asked = rangeOf(request.headers)
        val range = asked?.end?.let { ByteRange(asked.start, it) }
        // Some players ask for a whole file with a range from 0; a 200 answers that too.
        val isWhole = HttpHeaders.Range !in request.headers || asked == RequestByteRange(0, null)
        val isForCore = request.method == HttpMethod.Get && (range != null || isWhole)
        if (!isForCore || takeFailure(url) || !core.isSegmentLoadable(url, range)) return false
        val status = if (range == null) HttpStatusCode.OK else HttpStatusCode.PartialContent
        val headers =
            listOfNotNull(
                range?.let { HttpHeaders.ContentRange to "bytes ${it.start}-${it.end}/*" }
            )
        // The headers go before the load, so that the player measures the time of the load too.
        val start = TimeSource.Monotonic.markNow()
        response.send(status.value, headers, length = null) { body ->
            val segment =
                try {
                    core.loadSegment(url, range)
                } catch (_: CoreRequestError) {
                    null
                }
            if (segment != null) {
                body.writeIn(timeFor(segment) - start.elapsedNow(), segment.data, ::buffered)
            } else {
                // When the origin fails too, the body breaks off, and the player's next request
                // for the segment gets the origin's own answer.
                synchronized(lock) { failures += url }
                fromOrigin(status, body)
                takeFailure(url)
            }
        }
        return true
    }

    private fun takeFailure(url: String): Boolean = synchronized(lock) { failures.remove(url) }

    // How long the player must wait for the segment in all, so that it measures the core's
    // bandwidth (specs/local-server.md, "Bandwidth").
    private fun timeFor(segment: SegmentResponse): Duration {
        if (segment.streamType == StreamType.MAIN && segment.bandwidth > 0) {
            bandwidth = segment.bandwidth
        }
        if (bandwidth == 0.0) return Duration.ZERO
        return (segment.data.size * BITS_PER_BYTE / bandwidth).seconds
    }

    // The player's buffer now, from its last state.
    private fun buffered(): Duration {
        val last = playback ?: return Duration.ZERO
        return last.state.bufferAhead.seconds - last.since.elapsedNow() * last.state.rate
    }

    private companion object {
        val REPORT_INTERVAL = 1.seconds
        val PLACE_LIMIT = 2.seconds
        const val BITS_PER_BYTE = 8.0

        // For all streams. It has threads of its own, because the app's httpRequestSetup can block.
        @Suppress("InjectDispatcher") // The one place that names it.
        val serverDispatcher = Dispatchers.IO.limitedParallelism(64)
    }
}

private val WRITE_INTERVAL = 50.milliseconds

/**
 * Writes [bytes] evenly over [time], the last ones at its end; at once when no time is left, or
 * when the rest of it is longer than what the player has [buffered].
 */
internal suspend fun BodyWriter.writeIn(
    time: Duration,
    bytes: ByteArray,
    buffered: () -> Duration,
) {
    val start = TimeSource.Monotonic.markNow()
    val count = (time / WRITE_INTERVAL).toInt().coerceIn(1, bytes.size.coerceAtLeast(1))
    for (i in 1..count) {
        val elapsed = start.elapsedNow()
        if (time - elapsed < buffered()) delay(time * i / count - elapsed)
        val from = (bytes.size.toLong() * (i - 1) / count).toInt()
        val to = (bytes.size.toLong() * i / count).toInt()
        write(bytes, from, to - from)
    }
}
