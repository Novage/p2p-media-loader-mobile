package com.novage.p2pml.media3

import android.os.Handler
import android.os.HandlerThread
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.source.WrappingMediaSource
import androidx.media3.exoplayer.source.preload.DefaultPreloadManager
import androidx.media3.exoplayer.source.preload.MediaSourceFactorySupplier
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.test.platform.app.InstrumentationRegistry
import com.novage.p2pml.core.Core
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okio.Buffer

// A player that the app builds with the engine's parts, and gives to bindPlayer.
@OptIn(UnstableApi::class)
class AppPlayerDeviceTest {
    // The path of each request, in order. The segments are missing.
    private val requests = ConcurrentLinkedQueue<String>()
    private val server =
        MockWebServer().apply {
            dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse =
                        when (request.url.encodedPath.also { requests += it }) {
                            "/master.m3u8" -> MockResponse.Builder().body(MASTER).build()
                            "/media.m3u8" -> MockResponse.Builder().body(MEDIA).build()
                            "/trailer.wav" ->
                                MockResponse.Builder().body(Buffer().write(silentWav())).build()
                            else -> MockResponse.Builder().code(NOT_FOUND).build()
                        }
                }
            start()
        }
    private val core = Core(testConfig())
    private val engine = Media3P2PEngine(core)
    private val looper = HandlerThread("media3-test").apply { start() }
    private val handler = Handler(looper.looper)
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @AfterTest
    fun stop() {
        looper.quitSafely()
        engine.close()
        server.close()
    }

    private fun url(path: String) = server.url(path).toString()

    private fun <T> onLooper(block: () -> T): T = handler.await(block)

    private fun awaitLoadable(url: String) = awaitUntil("$url is loadable") { core.canLoad(url) }

    // Waits after a load error, such as that of a missing segment, for longer than a test.
    private val patient =
        object : DefaultLoadErrorHandlingPolicy() {
            val failed = CompletableFuture<Unit>()

            override fun getRetryDelayMsFor(
                loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo
            ): Long {
                failed.complete(Unit)
                return TimeUnit.SECONDS.toMillis(SLOW_SECONDS)
            }
        }

    // As a player library does it: the engine gets the player when it has its item already.
    @Test
    fun aPlayerThatTheAppBuiltPlaysThroughTheCore() {
        val asked = AtomicInteger()
        val loadControl =
            object : DefaultLoadControl() {
                override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean {
                    asked.incrementAndGet()
                    return super.shouldContinueLoading(parameters)
                }
            }
        val meter = FixedMeter()
        val parts =
            engine.getPartsForExoPlayer(
                context,
                DefaultHttpDataSource.Factory(),
                loadControl,
                meter,
            )
        // The player waits, and has no more events, until the test ends.
        parts.mediaSourceFactory.setLoadErrorHandlingPolicy(patient)
        val player = onLooper {
            parts.applyTo(ExoPlayer.Builder(context).setLooper(looper.looper)).build().apply {
                setMediaItem(MediaItem.fromUri(url("/master.m3u8")))
                prepare()
            }
        }
        try {
            patient.failed.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            // The events that the loads left.
            onLooper {}
            assertTrue(asked.get() > 0, "the app's load control")
            assertTrue(meter.starts.isNotEmpty(), "the app's meter")
            assertFalse(core.canLoad(url("/seg0.ts")), "no core before bindPlayer")
            onLooper { engine.bindPlayer(player) }
            awaitLoadable(url("/seg0.ts"))
        } finally {
            onLooper { player.release() }
        }
    }

    // A trailer before a film: it plays as in Media3, and the core leaves the swarm while it does.
    @Test
    fun anItemOfAnotherTypePlaysWithoutTheCore() {
        val parts = engine.getPartsForExoPlayer(context, DefaultHttpDataSource.Factory())
        parts.mediaSourceFactory.setLoadErrorHandlingPolicy(patient)
        val player = onLooper {
            parts.applyTo(ExoPlayer.Builder(context).setLooper(looper.looper)).build()
        }
        fun awaitTheTrailer() =
            awaitUntil("the trailer is ready, without the core") {
                onLooper { player.playbackState == Player.STATE_READY } &&
                    !core.canLoad(url("/seg0.ts"))
            }
        try {
            onLooper {
                engine.bindPlayer(player)
                player.setMediaItems(
                    listOf("/trailer.wav", "/master.m3u8").map { MediaItem.fromUri(url(it)) }
                )
                player.prepare()
            }
            awaitTheTrailer()
            onLooper { player.seekTo(1, 0) }
            awaitLoadable(url("/seg0.ts"))
            onLooper { player.seekTo(0, 0) }
            awaitTheTrailer()
            assertNull(onLooper { player.playerError })
        } finally {
            onLooper { player.release() }
        }
    }

    @Test
    fun anItemOfAnotherTypeTakesTheAppsSettings() {
        val parts = engine.getPartsForExoPlayer(context, DefaultHttpDataSource.Factory())
        parts.mediaSourceFactory.setLoadErrorHandlingPolicy(patient)
        val player = onLooper {
            parts.applyTo(ExoPlayer.Builder(context).setLooper(looper.looper)).build().apply {
                setMediaItem(MediaItem.fromUri(url("/missing.wav")))
                prepare()
            }
        }
        try {
            patient.failed.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        } finally {
            onLooper { player.release() }
        }
    }

    // As in Media3: a URL that shows no type is a file's, unless the app names the type.
    @Test
    fun theMimeTypeNamesTheTypeThatTheUrlDoesNotShow() {
        val factory = engine.mediaSourceFactory(DefaultHttpDataSource.Factory())
        val item = MediaItem.Builder().setUri(url("/live?id=5"))
        assertTrue(factory.createMediaSource(item.build()) is ProgressiveMediaSource)
        for (type in listOf(MimeTypes.APPLICATION_M3U8, MimeTypes.APPLICATION_MPD)) {
            val source = factory.createMediaSource(item.setMimeType(type).build())
            assertTrue(source is WrappingMediaSource, "$type through the core")
        }
        val types = factory.supportedTypes.toSet()
        assertTrue(
            types.containsAll(listOf(C.CONTENT_TYPE_HLS, C.CONTENT_TYPE_DASH, C.CONTENT_TYPE_OTHER))
        )
    }

    // Media3's preload manager builds the player, and prepares the item before the player has it.
    @Test
    fun aPreloadManagerTakesTheParts() {
        val parts = engine.getPartsForExoPlayer(context, DefaultHttpDataSource.Factory())
        val supplier =
            object : MediaSourceFactorySupplier {
                override fun setCache(cache: Cache?) = this

                override fun setDataSourceFactory(factory: DataSource.Factory?) = this

                override fun get() = parts.mediaSourceFactory
            }
        val item = MediaItem.fromUri(url("/master.m3u8"))
        val (manager, player) =
            onLooper {
                val builder =
                    DefaultPreloadManager.Builder(context) {
                            DefaultPreloadManager.PreloadStatus.PRELOAD_STATUS_SOURCE_PREPARED
                        }
                        .setMediaSourceFactorySupplier(supplier)
                        .setLoadControl(parts.loadControl)
                        .setBandwidthMeter(parts.bandwidthMeter)
                builder.build() to
                    builder.buildExoPlayer(ExoPlayer.Builder(context).setLooper(looper.looper))
            }
        try {
            onLooper {
                engine.bindPlayer(player)
                manager.add(item, 0)
                manager.invalidate()
            }
            awaitUntil("the preload") { "/media.m3u8" in requests }
            assertFalse(core.canLoad(url("/seg0.ts")), "no core for a preload")
            onLooper {
                player.setMediaSource(assertNotNull(manager.getMediaSource(item)))
                player.prepare()
            }
            awaitLoadable(url("/seg0.ts"))
            assertEquals(1, requests.count { it == "/media.m3u8" }, "the playlist of the preload")
        } finally {
            onLooper {
                player.release()
                manager.release()
            }
        }
    }

    // A preload manager can prepare a source after the release: the engine then checks again.
    @Test
    fun aReleasedPlayerHasNoItemAlsoAfterAnError() {
        val impatient = DefaultLoadErrorHandlingPolicy(/* minimumLoadableRetryCount= */ 0)
        val current = AtomicReference<MediaItem?>()
        val player = onLooper {
            val sources = DefaultMediaSourceFactory(context).setLoadErrorHandlingPolicy(impatient)
            ExoPlayer.Builder(context, sources).setLooper(looper.looper).build()
        }
        val watch = PlayerWatch(player, {}, current::set) { null }
        try {
            onLooper {
                watch.start()
                player.setMediaItem(MediaItem.fromUri(url("/missing.m3u8")))
                player.prepare()
            }
            awaitUntil("the player's error") { onLooper { player.playerError } != null }
            onLooper { watch.check() }
            onLooper {}
            assertNotNull(current.get(), "an error keeps the item")
        } finally {
            onLooper { player.release() }
        }
        awaitUntil("the release") { current.get() == null }
        watch.check()
        onLooper {}
        assertNull(current.get())
    }

    @Test
    fun aWatchThatCannotStartLeavesNothingOnThePlayer() {
        val player = onLooper { ExoPlayer.Builder(context).setLooper(looper.looper).build() }
        try {
            val checks = AtomicInteger()
            val watch = PlayerWatch(player, {}, { checks.incrementAndGet() }) { null }
            assertFailsWith<IllegalStateException>("not the player's thread") { watch.start() }
            onLooper {
                player.setMediaItem(MediaItem.fromUri(url("/master.m3u8")))
                player.prepare()
            }
            onLooper {}
            assertEquals(0, checks.get())
            onLooper {
                watch.start()
                player.stop()
            }
            onLooper {}
            assertTrue(checks.get() > 0, "a second start works")
        } finally {
            onLooper { player.release() }
        }
    }
}
