package com.novage.p2pml.internal

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

// The rules are tested in C (native/test/peer_test.c): here, the JNI binding and the address.
@OptIn(InternalP2pmlApi::class)
class ConnectionCheckTest {
    @Test
    fun aSocketOfThisProcessIsOwn() {
        val check = assertNotNull(newConnectionCheck())
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            val port = server.localPort
            val client = Socket(server.inetAddress, port)
            server.accept().use { connection ->
                val loopback = connection.inetAddress.address
                assertTrue(check.isOwn(port, loopback, connection.port))
                assertFalse(check.isOwn(port, loopback, connection.port + 1))
                // A client of another process at this address can have the same port.
                assertFalse(check.isOwn(port, OTHER_LOOPBACK, connection.port))
                client.close()
                assertFalse(check.isOwn(port, loopback, connection.port))
            }
        }
    }

    private companion object {
        val OTHER_LOOPBACK = byteArrayOf(127, 0, 0, 2)
    }
}
