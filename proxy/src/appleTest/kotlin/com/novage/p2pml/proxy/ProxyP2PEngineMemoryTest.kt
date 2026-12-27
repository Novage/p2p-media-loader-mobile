@file:OptIn(ExperimentalNativeApi::class, NativeRuntimeApi::class)

package com.novage.p2pml.proxy

import com.novage.p2pml.core.Core
import com.novage.p2pml.core.PlaybackState
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.ref.WeakReference
import kotlin.native.runtime.GC
import kotlin.native.runtime.NativeRuntimeApi
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.fail
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking

// ProxyP2PEngineJvmTest has the same test for Java, with one stream. Here a thread that waits for
// work holds its last task, and so perhaps the last player that it called: some can stay, and not
// all.
class ProxyP2PEngineMemoryTest {
    @Test
    fun theEngineKeepsNoPlayersOfClosedStreams() {
        val config = ProxyP2PEngineConfig(testConfig())
        ProxyP2PEngine(config, Core(testConfig()), { _, _, _ -> true }, { Dispatchers.Default })
            .use { engine ->
                val players = List(STREAMS) { openAndClose(engine) }
                var held = STREAMS
                repeat(TRIES) {
                    GC.collect()
                    held = players.count { it.value != null }
                    if (held < STREAMS / 2) return
                    runBlocking { delay(INTERVAL_MS) }
                }
                fail("the engine holds $held of $STREAMS adapters")
            }
    }

    // A function of its own, so that no variable of the test holds the adapter.
    private fun openAndClose(engine: ProxyP2PEngine): WeakReference<PlayerAdapter> {
        val buffer = Random.nextDouble()
        val own = PlayerAdapter { PlaybackState(buffer, 1.0) }
        engine.openStream("http://127.0.0.1:1/master.m3u8", own).close()
        return WeakReference(own)
    }

    private companion object {
        const val STREAMS = 50
        const val TRIES = 50
        const val INTERVAL_MS = 100L
    }
}
