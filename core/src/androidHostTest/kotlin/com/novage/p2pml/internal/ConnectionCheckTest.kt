package com.novage.p2pml.internal

import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.InetSocketAddress
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.port
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

// The rules are tested in C (native/test/peer_test.c): here, the JNI binding and the address.
@OptIn(InternalP2pmlApi::class)
class ConnectionCheckTest {
    @Test
    fun aSocketOfThisProcessIsOwn() = runBlocking {
        val check = assertNotNull(newConnectionCheck())
        val selector = SelectorManager()
        val server = aSocket(selector).tcp().bind("127.0.0.1", 0)
        val port = server.localAddress.port()
        val clientSelector = SelectorManager()
        val client = aSocket(clientSelector).tcp().connect("127.0.0.1", port)
        val connection = server.accept()
        val address = connection.remoteAddress as InetSocketAddress
        val loopback = assertNotNull(address.resolveAddress())

        assertTrue(check.isOwn(port, loopback, address.port))
        assertFalse(check.isOwn(port, loopback, address.port + 1))
        // A client of another process at this address can have the same port.
        assertFalse(check.isOwn(port, OTHER_LOOPBACK, address.port))
        client.close()
        // Java closes the descriptor when its selector lets go of it.
        clientSelector.close()
        withTimeout(TIMEOUT_MS) { while (check.isOwn(port, loopback, address.port)) delay(WAIT_MS) }
        connection.close()
        server.close()
        selector.close()
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
        const val WAIT_MS = 10L
        val OTHER_LOOPBACK = byteArrayOf(127, 0, 0, 2)
    }
}
