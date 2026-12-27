package com.novage.p2pml.internal

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.measureTime

// Android's own rules: what an app may read of its files, and a process of another user.
@OptIn(InternalP2pmlApi::class)
class ConnectionCheckDeviceTest {
    private val check = assertNotNull(newConnectionCheck())
    private val server =
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).apply { soTimeout = TIMEOUT_MS }

    @Test
    fun aRequestOfThisAppIsOwn() = server.use {
        // The HTTP client of Media3's default data source.
        val client = thread {
            val url = URL("http://127.0.0.1:${server.localPort}/")
            runCatching { (url.openConnection() as HttpURLConnection).responseCode }
        }
        server.accept().use { connection ->
            assertTrue(isOwn(connection))
            val time = measureTime { repeat(CALLS) { isOwn(connection) } }
            Log.i("p2pml", "A check of the connection takes ${time / CALLS}")
        }
        client.join()
    }

    @Test
    fun aConnectionOfAnotherAppIsNotOwn() = server.use {
        // The shell is another process, of another user.
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        automation.executeShellCommand("toybox nc 127.0.0.1 ${server.localPort}").use {
            server.accept().use { connection ->
                assertFalse(isOwn(connection))
            }
        }
    }

    @Test
    fun aConnectionWithThePortOfThePlayerAtAnotherAddressIsNotOwn() = server.use {
        Socket(server.inetAddress, server.localPort).use { player ->
            server.accept().use { assertTrue(isOwn(it)) }
            // Any app can take this address, and try all the ports.
            Socket().use { other ->
                other.bind(InetSocketAddress("127.0.0.2", player.localPort))
                other.connect(server.localSocketAddress)
                server.accept().use { connection ->
                    assertEquals(player.localPort, connection.port)
                    assertFalse(isOwn(connection))
                }
            }
        }
    }

    private fun isOwn(connection: Socket) =
        check.isOwn(server.localPort, connection.inetAddress.address, connection.port)

    private companion object {
        const val TIMEOUT_MS = 10_000
        const val CALLS = 100
    }
}
