package com.novage.p2pml.proxy

import com.novage.p2pml.core.Core
import com.novage.p2pml.core.PlaybackState
import java.io.IOException
import java.lang.ref.WeakReference
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail
import kotlinx.coroutines.Dispatchers

// What needs Java: its proxy selector, and its garbage collector. The rest is in
// ProxyP2PEngineTest.
@Suppress("MagicNumber")
class ProxyP2PEngineJvmTest {
    private val engine =
        ProxyP2PEngine(
            ProxyP2PEngineConfig(testConfig()),
            Core(testConfig()),
            { _, _, _ -> true },
            { @Suppress("InjectDispatcher") Dispatchers.Default },
        )

    @AfterTest
    fun stop() {
        engine.close()
    }

    @Test
    fun withAProxyForThisDeviceThePlayerGetsTheRealUrl() {
        val selector = ProxySelector.getDefault()
        try {
            ProxySelector.setDefault(EveryHostByProxy)
            assertEquals(URL, engine.openStream(URL) { PlaybackState(0.0, 1.0) }.localUrl)
        } finally {
            ProxySelector.setDefault(selector)
        }
    }

    @Test
    fun theEngineKeepsNoPlayerOfAClosedStream() {
        // A function of its own, so that no variable here holds the adapter.
        fun openAndClose(): WeakReference<PlayerAdapter> {
            val buffer = Math.random()
            val own = PlayerAdapter { PlaybackState(buffer, 1.0) }
            engine.openStream(URL, own).close()
            return WeakReference(own)
        }
        val player = openAndClose()
        repeat(50) {
            if (player.get() == null) return
            System.gc()
            Thread.sleep(20)
        }
        fail("the engine holds the adapter")
    }

    private object EveryHostByProxy : ProxySelector() {
        override fun select(uri: URI) =
            listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("proxy.example", 80)))

        override fun connectFailed(uri: URI, address: SocketAddress, error: IOException) = Unit
    }

    private companion object {
        const val URL = "http://127.0.0.1:1/master.m3u8"
    }
}
