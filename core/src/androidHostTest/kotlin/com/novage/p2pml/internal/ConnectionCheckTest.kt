package com.novage.p2pml.internal

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

// The rules are tested in C (native/test/peer_test.c): here, Java's sockets and JNI.
@OptIn(InternalP2pmlApi::class)
class ConnectionCheckTest {
    @Test
    fun aJavaSocketOfThisProcessIsOwn() {
        val check = assertNotNull(newConnectionCheck())
        val loopback = InetAddress.getByName("127.0.0.1")
        ServerSocket(0, 1, loopback).use { server ->
            Socket(loopback, server.localPort).use { client ->
                server.accept().use { connection ->
                    assertTrue(check.isOwn(server.localPort, loopback.address, connection.port))
                    assertFalse(
                        check.isOwn(server.localPort, loopback.address, connection.port + 1)
                    )
                    // A client of another process at this address can have the same port.
                    val other = byteArrayOf(127, 0, 0, 2)
                    assertFalse(check.isOwn(server.localPort, other, connection.port))
                }
                client.close()
                assertFalse(check.isOwn(server.localPort, loopback.address, client.localPort))
            }
        }
    }
}
